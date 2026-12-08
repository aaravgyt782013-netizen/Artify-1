package com.artify.desktop.engine.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Items of new-songs.json / all-songs.json produced by the daily ingest. */
data class CatalogSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSeconds: Int?,
    val artworkUrl: String?,
    val source: String?,
    val addedAt: String?,
)

/**
 * Reads the same tracker catalog the Android app uses (committed to main by
 * the daily yt-dlp ingest and served from raw.githubusercontent):
 * new-songs.json (fresh uploads) and all-songs.json (full archive).
 */
class CatalogFeed(private val client: OkHttpClient) {

    @Volatile private var newSongsCache: List<CatalogSong> = emptyList()
    @Volatile private var newSongsFetchedAt: Long = 0L

    suspend fun newSongs(force: Boolean = false): List<CatalogSong> = withContext(Dispatchers.IO) {
        if (!force && newSongsCache.isNotEmpty() &&
            System.currentTimeMillis() - newSongsFetchedAt < TTL_MILLIS
        ) return@withContext newSongsCache
        val fetched = runCatching {
            withTimeoutOrNull(12_000L) { fetch("$CATALOG_BASE/new-songs.json") }
        }.getOrNull() ?: return@withContext newSongsCache
        val parsed = parseItems(fetched)
        if (parsed.isNotEmpty()) {
            newSongsCache = parsed
            newSongsFetchedAt = System.currentTimeMillis()
        }
        newSongsCache
    }

    suspend fun allSongs(): List<CatalogSong> = withContext(Dispatchers.IO) {
        val body = runCatching {
            withTimeoutOrNull(20_000L) { fetch("$CATALOG_BASE/all-songs.json") }
        }.getOrNull() ?: return@withContext emptyList()
        parseItems(body)
    }

    private fun parseItems(body: String): List<CatalogSong> {
        val payload = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val array = payload.optJSONArray("items") ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            val id = row.optString("id").orEmpty().trim()
            val title = row.optString("title").orEmpty().trim()
            if (id.isEmpty() || title.isEmpty()) return@mapNotNull null
            CatalogSong(
                videoId = id,
                title = title,
                artist = row.optString("artist").orEmpty().trim().ifBlank { "Unknown artist" },
                durationSeconds = row.optInt("duration_seconds", -1).takeIf { it > 0 },
                artworkUrl = row.optString("artwork").orEmpty().takeIf { it.startsWith("https://") },
                source = row.optString("source").orEmpty().takeIf { it.isNotBlank() },
                addedAt = row.optString("added_at").orEmpty().takeIf { it.isNotBlank() },
            )
        }
    }

    private fun fetch(url: String): String? {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.string()?.takeIf { it.isNotBlank() }
        }
    }

    companion object {
        const val CATALOG_BASE =
            "https://raw.githubusercontent.com/aaravgyt782013-netizen/Artify-1/main/website/public/catalog"
        private const val TTL_MILLIS = 5 * 60 * 1000L
    }
}
