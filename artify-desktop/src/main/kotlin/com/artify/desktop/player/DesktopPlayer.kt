package com.artify.desktop.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.Frame
import org.bytedeco.javacv.ShortBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.roundToInt

/** One playable item handed to the desktop audio engine. */
data class PlayerTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val userAgent: String = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0",
)

enum class RepeatMode { OFF, ALL, ONE }

/**
 * FFmpeg decode -> Java Sound playback. Runs entirely in-process; native
 * FFmpeg libraries ship inside the installers (bytedeco bundles), so no
 * external VLC/codec installation is needed.
 */
class DesktopPlayer(private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {

    data class PlayerState(
        val track: PlayerTrack? = null,
        val isPlaying: Boolean = false,
        val isBuffering: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val volume: Float = 1f,
        val shuffle: Boolean = false,
        val repeat: RepeatMode = RepeatMode.OFF,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    /** Fired when the current track finishes naturally (EOF). */
    var onEnded: (() -> Unit)? = null

    private val controlMutex = Mutex()
    private var decodeJob: Job? = null
    @Volatile private var stopRequested = false
    @Volatile private var paused = false
    @Volatile private var pendingSeekMs: Long? = null

    fun play(track: PlayerTrack) {
        scope.launch {
            controlMutex.withLock {
                stopCurrentLocked()
                _state.value = PlayerState(
                    track = track,
                    isPlaying = false,
                    isBuffering = true,
                    volume = _state.value.volume,
                    shuffle = _state.value.shuffle,
                    repeat = _state.value.repeat,
                )
                stopRequested = false
                paused = false
                decodeJob = scope.launch { decodeLoop(track) }
            }
        }
    }

    fun togglePause() {
        val s = _state.value
        if (s.track == null) return
        paused = !s.isPlaying
        _state.value = s.copy(isPlaying = !s.isPlaying)
    }

    fun pause() {
        if (_state.value.isPlaying) togglePause()
    }

    fun resume() {
        if (!_state.value.isPlaying && _state.value.track != null) togglePause()
    }

    fun seekTo(positionMs: Long) {
        pendingSeekMs = positionMs
        if (!_state.value.isPlaying) togglePause()
    }

    fun setVolume(volume: Float) {
        _state.value = _state.value.copy(volume = volume.coerceIn(0f, 1f))
    }

    fun setShuffle(enabled: Boolean) {
        _state.value = _state.value.copy(shuffle = enabled)
    }

    fun setRepeat(mode: RepeatMode) {
        _state.value = _state.value.copy(repeat = mode)
    }

    fun stop() {
        scope.launch { controlMutex.withLock { stopCurrentLocked() } }
    }

    private fun stopCurrentLocked() {
        stopRequested = true
        decodeJob?.cancel()
        decodeJob = null
    }

    private fun httpHeaders(track: PlayerTrack): String {
        val sb = StringBuilder("User-Agent: ").append(track.userAgent).append("\r\n")
        track.headers.forEach { (k, v) -> sb.append(k).append(": ").append(v).append("\r\n") }
        return sb.toString()
    }

    private fun decodeLoop(track: PlayerTrack) = try {
        avutil.av_log_set_level(avutil.AV_LOG_ERROR)
        FFmpegFrameGrabber(track.streamUrl).use { grabber ->
            grabber.setOption("user_agent", track.userAgent)
            grabber.setOption("headers", httpHeaders(track))
            grabber.setOption("reconnect", "1")
            grabber.setOption("reconnect_streamed", "1")
            grabber.setOption("multiple_requests", "1")
            grabber.setSampleFormat(avutil.AV_SAMPLE_FMT_S16)
            grabber.start()

            val channels = grabber.audioChannels.coerceIn(1, 2)
            val sampleRate = grabber.sampleRate.takeIf { it > 0 } ?: 44_100
            val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
            val line = AudioSystem.getSourceDataLine(format)
            line.open(format, 64 * 1024)
            line.start()

            _state.value = _state.value.copy(
                isBuffering = false,
                isPlaying = true,
                durationMs = grabber.lengthInTime / 1_000L,
            )

            val pcm = ByteArray(16 * 1024)
            try {
                while (!stopRequested && !Thread.currentThread().isInterrupted) {
                    pendingSeekMs?.let { target ->
                        runCatching { grabber.timestamp = target / 1000.0 }
                            .onFailure { println("DesktopPlayer: seek failed $it") }
                        pendingSeekMs = null
                        line.flush()
                    }
                    if (paused) {
                        if (line.isOpen && line.isRunning) line.stop()
                        Thread.sleep(50)
                        continue
                    }
                    if (!line.isRunning) line.start()

                    val frame: Frame? = grabber.grab()
                    if (frame == null) {
                        // EOF — treat as natural end.
                        _state.value = _state.value.copy(isPlaying = false, positionMs = _state.value.durationMs)
                        val cb = onEnded
                        cb?.invoke()
                        break
                    }
                    val samples = frame.samples?.firstOrNull() as? ShortBuffer ?: continue

                    var written = 0
                    val volume = _state.value.volume
                    while (samples.hasRemaining()) {
                        var n = 0
                        while (n < pcm.size / 2 && samples.hasRemaining()) {
                            var v = samples.get().roundToInt()
                            if (volume < 0.999f) v = (v * volume).roundToInt()
                            v = v.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            pcm[n * 2] = (v and 0xFF).toByte()
                            pcm[n * 2 + 1] = ((v shr 8) and 0xFF).toByte()
                            n++
                        }
                        if (n > 0) {
                            line.write(pcm, 0, n * 2)
                            written += n * 2
                        }
                    }
                    _state.value = _state.value.copy(
                        positionMs = (grabber.timestamp * 1000.0).toLong(),
                        durationMs = grabber.lengthInTime / 1_000L,
                    )
                }
            } finally {
                runCatching { line.stop() }
                runCatching { line.close() }
            }
        }
    } catch (t: Throwable) {
        if (!stopRequested) {
            println("DesktopPlayer: playback error $t")
            _state.value = _state.value.copy(isPlaying = false, isBuffering = false, error = t.message ?: "Playback failed")
        }
    }

    /** Convenience: buffer→bytes helper kept for future crossfading. */
    private fun shortToBytes(sb: ShortBuffer, out: ByteArray): Int {
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        var n = 0
        while (sb.hasRemaining() && buf.remaining() >= 2) {
            buf.putShort(sb.get()); n++
        }
        return n * 2
    }
}
