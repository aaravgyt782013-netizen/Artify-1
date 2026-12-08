package com.artify.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.artify.desktop.engine.InnerTubeMusicApi
import com.artify.desktop.engine.YouTubeStreamExtractor
import com.artify.desktop.engine.InnerTubeXStreamExtractor
import com.artify.desktop.engine.YouTubeMusicEntity
import com.artify.desktop.engine.YouTubeMusicTrack
import com.artify.desktop.engine.catalog.CatalogFeed
import com.artify.desktop.engine.catalog.CatalogSong
import com.artify.desktop.engine.catalog.TrackedArtistsRepository
import com.artify.desktop.engine.model.ArtistPageData
import com.artify.desktop.engine.ytmusic.YtMusicAuthManager
import com.artify.desktop.player.DesktopPlayer
import com.artify.desktop.player.PlayerTrack
import com.artify.desktop.player.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Stack-based navigation: Home → Search → Artist. */
sealed interface Dest {
    data object Home : Dest
    data object Search : Dest
    data class Artist(val name: String, val browseId: String?, val slug: String? = null) : Dest
}

data class ArtistCard(
    val name: String,
    val browseId: String? = null,
    val slug: String? = null,
    val artworkUrl: String? = null,
    val subtitle: String? = null,
)

class AppViewModel {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val ytAuth = YtMusicAuthManager()
    private val streamExtractor = YouTubeStreamExtractor(http)
    private val xExtractor = InnerTubeXStreamExtractor(ytAuth)
    val api = InnerTubeMusicApi(http, streamExtractor, xExtractor, ytAuth, com.artify.desktop.engine.local.SettingsPreferences())

    private val trackedArtists = TrackedArtistsRepository(http)
    private val catalogFeed = CatalogFeed(http)

    val player = DesktopPlayer()

    val backStack = mutableStateListOf<Dest>(Dest.Home)
    val dest: Dest get() = backStack.last()

    // --- navigation -------------------------------------------------------
    fun navigate(d: Dest) { backStack.add(d) }
    fun back() { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }

    // --- home -------------------------------------------------------------
    var newSongs by mutableStateOf<List<CatalogSong>>(emptyList())
        private set
    var topArtists by mutableStateOf<List<ArtistCard>>(emptyList())
        private set
    var homeLoading by mutableStateOf(true)
        private set

    // --- search -----------------------------------------------------------
    var searchQuery by mutableStateOf("")
    var searchSongs by mutableStateOf<List<YouTubeMusicTrack>>(emptyList())
        private set
    var searchArtistResults by mutableStateOf<List<ArtistCard>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var searchTab by mutableStateOf(0) // 0 songs, 1 artists

    private var searchJob: kotlinx.coroutines.Job? = null

    // --- artist page ------------------------------------------------------
    var artistPage by mutableStateOf<ArtistPageData?>(null)
        private set
    var artistCatalogSongs by mutableStateOf<List<CatalogSong>>(emptyList())
        private set
    var artistLoading by mutableStateOf(false)
        private set

    // --- queue ------------------------------------------------------------
    private val queue = mutableStateListOf<PlayerTrack>()
    var queueIndex by mutableStateOf(-1)
        private set

    init {
        player.onEnded = { onTrackEnded() }
        scope.launch { loadHome() }
    }

    private suspend fun loadHome() {
        homeLoading = true
        val songs = runCatching { catalogFeed.newSongs(force = true) }.getOrDefault(emptyList())
        newSongs = songs
        runCatching { trackedArtists.refresh() }
        topArtists = trackedArtists.artists.value
            .sortedByDescending { it.songCount }
            .take(14)
            .map { ArtistCard(it.name, slug = it.slug, artworkUrl = it.avatarUrl, subtitle = "${it.songCount} songs") }
        homeLoading = false
    }

    fun refreshHome() { scope.launch { loadHome() } }

    // --- search -----------------------------------------------------------
    fun onSearchChanged(q: String) {
        searchQuery = q
        searchJob?.cancel()
        if (q.isBlank()) {
            searchSongs = emptyList()
            searchArtistResults = emptyList()
            searching = false
            return
        }
        searching = true
        searchJob = scope.launch {
            delay(350) // debounce
            val query = q
            val songs = withContext(Dispatchers.IO) {
                runCatching { api.searchSongs(query, limit = 30) }.getOrDefault(emptyList())
            }
            val tracked = runCatching { trackedArtists.searchArtists(query, limit = 12) }
                .getOrDefault(emptyList())
                .map { ArtistCard(it.name, slug = it.slug, artworkUrl = it.avatarUrl, subtitle = "${it.songCount} songs") }
            val yt = withContext(Dispatchers.IO) {
                runCatching { api.searchArtists(query, limit = 12) }.getOrDefault(emptyList())
            }.map { it.toArtistCard() }
            if (query != searchQuery) return@launch // stale
            searchSongs = songs
            searchArtistResults = mergeArtists(tracked, yt)
            searching = false
        }
    }

    private fun YouTubeMusicEntity.toArtistCard() = ArtistCard(
        name = name,
        browseId = browseId.takeIf { it.isNotBlank() },
        artworkUrl = artworkUrl,
        subtitle = subtitle,
    )

    private fun mergeArtists(a: List<ArtistCard>, b: List<ArtistCard>): List<ArtistCard> {
        val out = ArrayList<ArtistCard>(a.size + b.size)
        val seen = HashSet<String>()
        (a + b).forEach { card ->
            val key = card.name.trim().lowercase()
            if (seen.add(key)) out += card
        }
        return out
    }

    // --- artist page ------------------------------------------------------
    fun openArtist(name: String, browseId: String?, slug: String?) {
        navigate(Dest.Artist(name, browseId, slug))
        artistPage = null
        artistCatalogSongs = emptyList()
        artistLoading = true
        scope.launch {
            val catalogJob = launch {
                if (slug != null) {
                    val cat = runCatching { trackedArtists.artistCatalog(slug) }.getOrNull()
                    artistCatalogSongs = cat?.songs?.map {
                        CatalogSong(it.videoId, it.title, it.artist, it.durationSeconds, it.artworkUrl, null, null)
                    } ?: emptyList()
                }
            }
            val page = withContext(Dispatchers.IO) {
                runCatching {
                    api.fetchArtistPage(browseId ?: "", artistNameFallback = name, includeFullDiscography = true)
                }.getOrNull()
            }
            artistPage = page
            artistLoading = false
            catalogJob.join()
        }
    }

    // --- playback ---------------------------------------------------------
    fun playCatalogSong(song: CatalogSong, context: List<CatalogSong>) {
        val tracks = context.map { it.toPlayerTrack() }
        val index = tracks.indexOfFirst { it.videoId == song.videoId }
        queue.clear(); queue.addAll(tracks); queueIndex = index
        startCurrent()
    }

    fun playYouTubeTrack(track: YouTubeMusicTrack, context: List<YouTubeMusicTrack>) {
        val tracks = context.map { it.toPlayerTrack() }
        val index = tracks.indexOfFirst { it.videoId == track.videoId }
        queue.clear(); queue.addAll(tracks); queueIndex = index
        startCurrent()
    }

    fun playPlayableTrack(track: com.artify.desktop.engine.playback.PlayableTrack, context: List<com.artify.desktop.engine.playback.PlayableTrack>) {
        val tracks = context.filter { it.videoId != null }.map { it.toPlayerTrack() }
        val index = tracks.indexOfFirst { it.videoId == track.videoId }
        queue.clear(); queue.addAll(tracks); queueIndex = index
        startCurrent()
    }

    fun playPause() = player.togglePause()

    fun next() {
        if (queue.isEmpty()) return
        val s = player.state.value
        if (s.repeat == RepeatMode.ONE) { replayCurrent(); return }
        var i = queueIndex + 1
        if (i >= queue.size) {
            if (s.repeat == RepeatMode.ALL) i = 0 else return
        }
        queueIndex = i
        startCurrent()
    }

    fun prev() {
        if (queue.isEmpty()) return
        val i = if (player.state.value.positionMs > 3_000) queueIndex
        else (queueIndex - 1).coerceAtLeast(0)
        queueIndex = i
        startCurrent()
    }

    fun playQueueIndex(i: Int) {
        if (i in queue.indices) {
            queueIndex = i
            startCurrent()
        }
    }

    private fun onTrackEnded() {
        val s = player.state.value
        if (s.repeat == RepeatMode.ONE) { replayCurrent(); return }
        var i = queueIndex + 1
        if (i >= queue.size) {
            if (s.repeat == RepeatMode.ALL) i = 0
            else { player.stop(); return }
        }
        queueIndex = i
        startCurrent()
    }

    private fun replayCurrent() {
        player.seekTo(0)
        player.resume()
    }

    private fun startCurrent() {
        val track = queue.getOrNull(queueIndex) ?: return
        scope.launch {
            val stream = withContext(Dispatchers.IO) {
                runCatching { api.resolveAudioStream(track.videoId) }.getOrNull()
            }
            if (stream == null) {
                // Skip to the next playable song rather than stalling.
                val fallback = (queueIndex + 1 until queue.size) + (0 until queueIndex)
                val idx = fallback.firstOrNull { it != queueIndex } ?: return@launch
                queueIndex = idx
                startCurrent()
                return@launch
            }
            player.play(
                track.copy(
                    streamUrl = stream.url,
                    headers = stream.requestHeaders,
                    userAgent = stream.userAgent,
                )
            )
        }
    }

    fun seekTo(fraction: Float) {
        val dur = player.state.value.durationMs
        if (dur > 0) player.seekTo((fraction * dur).toLong().coerceIn(0, dur))
    }

    fun setVolume(v: Float) = player.setVolume(v)
    fun toggleShuffle() = player.setShuffle(!player.state.value.shuffle)
    fun cycleRepeat() {
        val mode = when (player.state.value.repeat) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        player.setRepeat(mode)
    }
}

private fun CatalogSong.toPlayerTrack() = PlayerTrack(
    videoId = videoId,
    title = title,
    artist = artist,
    artworkUrl = artworkUrl,
)

private fun YouTubeMusicTrack.toPlayerTrack() = PlayerTrack(
    videoId = videoId,
    title = title,
    artist = artist,
    artworkUrl = artworkUrl,
)

private fun com.artify.desktop.engine.playback.PlayableTrack.toPlayerTrack() = PlayerTrack(
    videoId = videoId.orEmpty(),
    title = title,
    artist = artist,
    artworkUrl = artworkUrl,
)
