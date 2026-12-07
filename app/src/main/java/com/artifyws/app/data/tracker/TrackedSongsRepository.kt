package com.artifyws.app.data.tracker

import com.artifyws.app.data.generate.GeneratedTrack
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

/**
 * Songs collected by the daily YouTube Music tracker (GitHub Actions cron ->
 * auth API). The tracker follows YouTube's music section — the chart of the
 * most popular music videos per region, enriched with yt-dlp — and the auth
 * API stores the catalog. The app fetches it and streams every song through
 * the normal YouTube Music pipeline by video id; audio is cached offline on
 * demand (hybrid mode: catalog on the server, files only as in-app cache).
 */
@Singleton
class TrackedSongsRepository @Inject constructor(
    private val client: OkHttpClient,
) {
    private val _tracks = MutableStateFlow<List<GeneratedTrack>>(emptyList())
    val tracks: StateFlow<List<GeneratedTrack>> = _tracks.asStateFlow()

    /** Fetches the catalog; failures leave the previous cache in place. */
    suspend fun refresh() {
        withContext(Dispatchers.IO) {
            runCatching {
                // Hard bound so a cold Render instance can never stall the
                // Discover screen (the caller's cache stays in place).
                withTimeoutOrNull(12_000L) {
                    val request = Request.Builder()
                        .url("$BASE_URL/tracker/songs?limit=150")
                        .header("Accept", "application/json")
                        .build()
                    client.newCall(request).execute().use { response ->
                        check(response.isSuccessful) { "HTTP ${response.code}" }
                        val body = response.body?.string().orEmpty()
                        val array = JSONObject(body).optJSONArray("tracks") ?: JSONArray()
                        val parsed = (0 until array.length()).mapNotNull { index ->
                            val row = array.optJSONObject(index) ?: return@mapNotNull null
                            val videoId = row.optString("videoId").trim()
                            val title = row.optString("title").trim()
                            if (videoId.isEmpty() || title.isEmpty()) return@mapNotNull null
                            GeneratedTrack(
                                name = title,
                                artist = row.optString("artist", "").trim(),
                                artworkUrl = row.optString("thumbnailUrl", "").takeIf { it.startsWith("https://") },
                                url = "https://music.youtube.com/watch?v=$videoId",
                                album = row.optString("album", "").takeIf { it.isNotBlank() },
                                durationMs = row.optLong("durationMs", 0L).takeIf { it > 0 },
                            )
                        }
                        _tracks.value = parsed
                    }
                }
            }
        }
    }

    companion object {
        const val BASE_URL = "https://artify-auth-api.onrender.com/api/"
    }
}
