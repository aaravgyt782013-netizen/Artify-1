package com.artifyws.app.data.sync

import android.util.Log
import com.artifyws.app.data.auth.ArtifyAuthApi
import com.artifyws.app.data.auth.ArtifySessionStore
import com.artifyws.app.data.generate.GeneratedTrack
import com.artifyws.app.data.playlist.LIKED_SONGS_MODE
import com.artifyws.app.data.playlist.PlaylistRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spotify-like account sync: playlists (including Liked Songs) live with the
 * ACCOUNT on the auth API, not only on the phone. Reinstalling, switching
 * devices or signing in again restores everything automatically.
 *
 *  - PUSH: after any local playlist change (debounced 8 s), while signed in.
 *  - PULL: on app start and right after a successful sign-in. If the server
 *    copy has playlists the phone does not, they are restored locally.
 *
 * Server document shape (artify_user_data.data):
 * {"v":1,"playlists":[{"title","mode","tracks":[{"n","a","al","u","img","d"}]}]}
 */
@Singleton
class AccountDataSyncManager @Inject constructor(
    private val api: ArtifyAuthApi,
    private val sessionStore: ArtifySessionStore,
    private val playlistRepository: PlaylistRepository,
) {
    private var pushJob: Job? = null

    /** Collects playlist changes and pushes a debounced snapshot while signed in. Call once from app scope. */
    fun start(scope: CoroutineScope, changes: kotlinx.coroutines.flow.SharedFlow<Unit>) {
        scope.launch {
            changes.collect {
                pushJob?.cancel()
                pushJob = launch {
                    delay(PUSH_DEBOUNCE_MS)
                    runCatching { pushNow() }
                        .onFailure { Log.w(TAG, "account push failed: ${it.message}") }
                }
            }
        }
    }

    /** Snapshot of local playlists (custom + Liked Songs) -> server. */
    suspend fun pushNow() {
        val token = sessionStore.token() ?: return
        val playlists = playlistRepository.getAll().filter {
            it.mode == "custom" || it.mode == LIKED_SONGS_MODE
        }
        val payload = JSONObject().put("v", 1)
        val array = JSONArray()
        for (playlist in playlists) {
            val tracks = JSONArray()
            for (track in playlist.tracks) {
                tracks.put(
                    JSONObject()
                        .put("n", track.name)
                        .put("a", track.artist)
                        .putOpt("al", track.album?.takeIf { it.isNotBlank() })
                        .putOpt("img", track.artworkUrl?.takeIf { it.isNotBlank() })
                        .put("u", track.url)
                        .putOpt("d", track.durationMs),
                )
            }
            array.put(
                JSONObject()
                    .put("title", playlist.title)
                    .put("mode", playlist.mode)
                    .put("pinned", playlist.isPinned)
                    .put("tracks", tracks),
            )
        }
        payload.put("playlists", array)
        if (payload.toString().length > MAX_DOCUMENT_CHARS) return // too large; skip cycle
        runCatching { api.putUserData(token, payload) }
            .onFailure { Log.w(TAG, "account push failed: ${it.message}") }
    }

    /** Server -> phone. Restores playlists that are missing locally. Returns restored count or -1. */
    suspend fun pullAndRestore(): Int {
        val token = sessionStore.token() ?: return -1
        val response = runCatching { api.getUserData(token) }.getOrNull() ?: return -1
        val data = response.optJSONObject("data") ?: return 0
        val playlists = data.optJSONArray("playlists") ?: return 0
        val existing = playlistRepository.getAll().map { it.title.lowercase() }.toSet()
        var restored = 0
        for (i in 0 until playlists.length()) {
            val entry = playlists.optJSONObject(i) ?: continue
            val title = entry.optString("title").trim()
            val mode = entry.optString("mode")
            if (title.isEmpty()) continue
            // Liked Songs always exists locally; only merge its tracks.
            val playlist = if (mode == LIKED_SONGS_MODE) {
                runCatching { playlistRepository.ensureLikedSongs() }.getOrNull()
            } else {
                if (existing.contains(title.lowercase())) continue // local wins: newest edits already push upward
                runCatching { playlistRepository.createCustom(title) }.getOrNull()
            } ?: continue
            val tracks = entry.optJSONArray("tracks") ?: continue
            for (j in 0 until tracks.length()) {
                val row = tracks.optJSONObject(j) ?: continue
                val name = row.optString("n")
                if (name.isBlank()) continue
                val track = GeneratedTrack(
                    name = name,
                    artist = row.optString("a"),
                    album = row.optString("al").takeIf { it.isNotBlank() },
                    artworkUrl = row.optString("img").takeIf { it.startsWith("https://") },
                    url = row.optString("u"),
                    durationMs = row.optLong("d", 0L).takeIf { it > 0 },
                )
                runCatching { playlistRepository.addTrack(playlist.id, track, allowDuplicate = false) }
            }
            restored++
        }
        return restored
    }

    private companion object {
        const val TAG = "AccountSync"
        const val PUSH_DEBOUNCE_MS = 8_000L
        const val MAX_DOCUMENT_CHARS = 3_500_000
    }
}
