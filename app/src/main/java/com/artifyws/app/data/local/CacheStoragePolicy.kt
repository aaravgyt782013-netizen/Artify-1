package com.artifyws.app.data.local

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Coordinates the combined on-disk budget for artwork and streamed audio. */
object CacheStoragePolicy {
    const val MEGABYTE_BYTES = 1_000_000L
    const val DEFAULT_LIMIT_MB = 320
    const val MIN_LIMIT_MB = 128
    const val MAX_LIMIT_MB = 4000
    private val configuredLimitMb = AtomicInteger(DEFAULT_LIMIT_MB)
    private val artworkBytes = AtomicLong(0L)
    private val streamLimitListener = AtomicReference<((Long) -> Unit)?>(null)

    // Mirrors the DataStore limit in a plain SharedPreferences file so startup
    // readers get the previous launch's value with zero disk I/O on the main
    // thread (DataStore's first read would otherwise runBlocking the loader).
    private const val MIRROR_PREFS = "artify_cache_policy"
    private const val MIRROR_KEY = "image_cache_limit_mb"

    fun setLimitMb(limitMb: Int) {
        val safeLimit = limitMb.coerceIn(MIN_LIMIT_MB, MAX_LIMIT_MB)
        mirrorLimit(safeLimit)
        if (configuredLimitMb.getAndSet(safeLimit) != safeLimit) notifyStreamLimitChanged()
    }

    fun totalLimitBytes(): Long = configuredLimitMb.get().toLong() * MEGABYTE_BYTES

    /** Startup path: instant mirror read (SharedPreferences), never DataStore. */
    fun lastKnownLimitMb(): Int =
        runCatching {
            val prefs = appContext?.getSharedPreferences(MIRROR_PREFS, android.content.Context.MODE_PRIVATE)
            prefs?.getInt(MIRROR_KEY, DEFAULT_LIMIT_MB) ?: DEFAULT_LIMIT_MB
        }.getOrDefault(DEFAULT_LIMIT_MB)

    private fun mirrorLimit(limitMb: Int) {
        runCatching {
            appContext?.getSharedPreferences(MIRROR_PREFS, android.content.Context.MODE_PRIVATE)
                ?.edit()?.putInt(MIRROR_KEY, limitMb)?.apply()
        }
    }

    /** Set once from Application.onCreate so mirrors resolve without Hilt. */
    @Volatile
    private var appContext: android.content.Context? = null

    fun attachContext(context: android.content.Context) {
        appContext = context.applicationContext
    }

    /** The image cache may use the full pool, subject to a tighter low-RAM cap. */
    fun imageCacheBytes(lowRamDevice: Boolean): Long {
        val totalBytes = totalLimitBytes()
        return if (lowRamDevice) minOf(totalBytes, LOW_RAM_IMAGE_CACHE_BYTES) else totalBytes
    }

    fun streamCacheLimitBytes(): Long = (totalLimitBytes() - artworkBytes.get()).coerceAtLeast(0L)

    fun setArtworkCacheBytes(bytes: Long) {
        val safeBytes = bytes.coerceAtLeast(0L)
        if (artworkBytes.getAndSet(safeBytes) != safeBytes) notifyStreamLimitChanged()
    }

    /** Registers the single playback cache and immediately gives it its current share. */
    fun setStreamLimitListener(listener: ((Long) -> Unit)?) {
        streamLimitListener.set(listener)
        listener?.invoke(streamCacheLimitBytes())
    }

    private fun notifyStreamLimitChanged() {
        streamLimitListener.get()?.invoke(streamCacheLimitBytes())
    }

    private const val LOW_RAM_IMAGE_CACHE_BYTES = 96L * 1024 * 1024
}
