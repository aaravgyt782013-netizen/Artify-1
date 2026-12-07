package com.artifyws.app.data.tracker

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** One artist the daily yt-dlp tracker has discovered. */
data class TrackedArtist(
    val slug: String,
    val name: String,
    val avatarUrl: String?,
    val songCount: Int,
)

/** A song recorded by the tracker, grouped under its artist. */
data class TrackedArtistSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationSeconds: Int?,
    val artworkUrl: String?,
)

/** Full archive of one tracked artist (every song the tracker recorded). */
data class TrackedArtistCatalog(
    val slug: String,
    val name: String,
    val avatarUrl: String?,
    val songs: List<TrackedArtistSong>,
)

/**
 * Artist catalog built by the daily yt-dlp ingest workflow
 * (catalog/artists.json + catalog/artists/<slug>.json, committed to main and
 * served via raw.githubusercontent — the Vercel domain is SSO-protected so
 * the app reads the same files from the public repo).
 *
 * Whenever a tracked artist uploads a song, the ingest files it under the
 * artist's archive; whenever a brand-new artist uploads, the roster gains a
 * new entry — the app then shows the artist with artwork and a playlist of
 * all their recorded songs, exactly like every other artist page.
 */
@Singleton
class TrackedArtistsRepository @Inject constructor(
    private val client: OkHttpClient,
) {
    private val _artists = MutableStateFlow<List<TrackedArtist>>(emptyList())
    val artists: StateFlow<List<TrackedArtist>> = _artists.asStateFlow()

    @Volatile private var rosterFetchedAt: Long = 0L
    @Volatile private var rosterByName: Map<String, TrackedArtist> = emptyMap()
    @Volatile private var catalogsBySlug: Map<String, TrackedArtistCatalog> = emptyMap()

    /** Fetches the roster; failures leave the previous cache in place. */
    suspend fun refresh() {
        withContext(Dispatchers.IO) {
            runCatching {
                if (_artists.value.isNotEmpty() &&
                    System.currentTimeMillis() - rosterFetchedAt < ROSTER_TTL_MILLIS
                ) return@runCatching
                // Hard bound: the roster can never hang the caller (ANR guard).
                val body = withTimeoutOrNull(10_000L) { fetch("$CATALOG_BASE/artists.json") }
                    ?: return@runCatching
                val payload = JSONObject(body)
                val array = payload.optJSONArray("artists") ?: JSONArray()
                val parsed = (0 until array.length()).mapNotNull { index ->
                    val row = array.optJSONObject(index) ?: return@mapNotNull null
                    val slug = row.optString("slug").orEmpty().trim()
                    val name = row.optString("name").orEmpty().trim()
                    if (slug.isEmpty() || name.isEmpty()) return@mapNotNull null
                    TrackedArtist(
                        slug = slug,
                        name = name,
                        avatarUrl = row.optString("avatar").orEmpty()
                            .takeIf { it.startsWith("https://") },
                        songCount = row.optInt("song_count", 0),
                    )
                }
                if (parsed.isNotEmpty()) {
                    _artists.value = parsed
                    rosterByName = parsed.associateBy { normalize(it.name) }
                    rosterFetchedAt = System.currentTimeMillis()
                }
            }
        }
    }

    /** Roster entry for an artist name (case/space-insensitive match). */
    suspend fun byName(name: String): TrackedArtist? {
        if (rosterByName.isEmpty() || System.currentTimeMillis() - rosterFetchedAt > ROSTER_TTL_MILLIS) {
            refresh()
        }
        val clean = normalize(name)
        return rosterByName[clean]
            ?: rosterByName.entries.firstOrNull { it.key.startsWith(clean) || clean.startsWith(it.key) }?.value
    }

    /**
     * Roster search for the in-app ARTISTS tab: every artist the daily
     * tracker recorded, matched case-insensitively — including artists
     * YouTube Music's own search may omit (indie/regional channels).
     */
    suspend fun searchArtists(query: String, limit: Int = 20): List<TrackedArtist> {
        if (rosterByName.isEmpty()) refresh()
        val clean = normalize(query)
        if (clean.isEmpty()) return emptyList()
        return _artists.value
            .filter { normalized ->
                val name = normalize(normalized.name)
                name.contains(clean) || clean.contains(name)
            }
            .sortedByDescending { it.songCount }
            .take(limit)
    }

    /** Every recorded song of one tracked artist (from artists/<slug>.json). */
    suspend fun artistCatalog(slug: String): TrackedArtistCatalog? {
        catalogsBySlug[slug]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                withTimeoutOrNull(8_000L) {
                    val body = fetch("$CATALOG_BASE/artists/$slug.json") ?: return@withTimeoutOrNull null
                    val payload = JSONObject(body)
                    val items = payload.optJSONArray("items") ?: JSONArray()
                    val songs = (0 until items.length()).mapNotNull { index ->
                        val row = items.optJSONObject(index) ?: return@mapNotNull null
                        val videoId = row.optString("id").orEmpty().trim()
                        val title = row.optString("title").orEmpty().trim()
                        if (videoId.isEmpty() || title.isEmpty()) return@mapNotNull null
                        TrackedArtistSong(
                            videoId = videoId,
                            title = title,
                            artist = row.optString("artist").orEmpty().trim(),
                            durationSeconds = row.optInt("duration_seconds", -1).takeIf { it > 0 },
                            artworkUrl = row.optString("artwork").orEmpty().takeIf { it.startsWith("https://") },
                        )
                    }
                    val catalog = TrackedArtistCatalog(
                        slug = slug,
                        name = payload.optString("name").orEmpty().trim(),
                        avatarUrl = payload.optString("avatar").orEmpty().takeIf { it.startsWith("https://") },
                        songs = songs,
                    )
                    catalogsBySlug = catalogsBySlug + (slug to catalog)
                    catalog
                }
            }.getOrNull()
        }
    }

    private fun fetch(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            return body.ifBlank { null }
        }
    }

    companion object {
        // The Vercel *.vercel.app domain is SSO-protected; the same catalog
        // files are read from the public GitHub repo instead.
        const val CATALOG_BASE =
            "https://raw.githubusercontent.com/aaravgyt782013-netizen/Artify-1/main/website/public/catalog"
        private const val ROSTER_TTL_MILLIS = 10 * 60 * 1000L

        fun normalize(name: String): String =
            name.trim().lowercase().replace(Regex("\\s+"), " ")
    }
}
