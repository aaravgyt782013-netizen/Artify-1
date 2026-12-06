package com.artifyws.app.data.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ArtifyAuthApi @Inject constructor(
    private val client: OkHttpClient,
    private val authEvents: com.artifyws.app.data.auth.AuthEvents,
) {
    suspend fun discordStart(): JSONObject = request("GET", "auth/discord/start")

    suspend fun discordExchange(code: String) =
        post("auth/discord/exchange", JSONObject().put("code", code))

    suspend fun googleStart(): JSONObject = request("GET", "auth/google/start")

    /** Lightweight liveness probe used to wake a sleeping host before sign-in. */
    suspend fun health(): JSONObject = request("GET", "health")

    /** Native Credential Manager sign-in: id_token verified server-side. */
    suspend fun googleNative(idToken: String): JSONObject =
        request("POST", "auth/google/native", body = JSONObject().put("id_token", idToken))

    suspend fun googleExchange(code: String) =
        post("auth/google/exchange", JSONObject().put("code", code))

    suspend fun me(token: String) = request("GET", "auth/me", token)

    // ---- Admin panel (server decides by ADMIN_EMAILS allowlist + session JWT) ----

    suspend fun adminStats(token: String) = request("GET", "auth/admin/stats", token)

    suspend fun adminUsers(token: String, query: String = "", limit: Int = 50): JSONObject {
        val suffix = if (query.isBlank()) "?limit=$limit" else "?query=${android.net.Uri.encode(query)}&limit=$limit"
        return request("GET", "auth/admin/users$suffix", token)
    }

    suspend fun adminGetConfig(token: String) = request("GET", "auth/admin/config", token)

    suspend fun adminAuditFeed(token: String, limit: Int = 60): JSONObject =
        request("GET", "auth/admin/audit?limit=$limit", token)

    /**
     * Uploads a release APK to the auth API in 512 KB chunks with hard
     * timeouts, retry (only on recoverable errors), and per-chunk progress.
     * Returns {url, sha256, size} — the URL goes into update_override and the
     * SHA-256 is verified before installing. [onProgress] reports 0..100.
     */
    suspend fun adminUploadApk(
        token: String,
        bytes: ByteArray,
        fileName: String,
        onProgress: (suspend (Int) -> Unit)? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        check(bytes.isNotEmpty()) { "The selected APK file is empty." }
        onProgress?.invoke(0)
        val init = request(
            "POST", "auth/admin/apk/init", token,
            JSONObject().put("filename", fileName).put("size", bytes.size),
        )
        val id = init.optString("id")
        check(id.isNotBlank()) { "The server did not start the upload session." }
        val chunkSize = init.optInt("chunkSize", 512 * 1024).coerceIn(256 * 1024, 768 * 1024)
        val chunkCount = init.optInt("chunkCount", (bytes.size + chunkSize - 1) / chunkSize)
        for (index in 0 until chunkCount) {
            val from = index * chunkSize
            val to = minOf(bytes.size, from + chunkSize)
            postChunkWithRetry(token, "auth/admin/apk/chunk?id=$id&index=$index", bytes.copyOfRange(from, to))
            onProgress?.invoke(((index + 1) * 100) / chunkCount)
        }
        request("POST", "auth/admin/apk/finalize", token, JSONObject().put("id", id))
    }

    /**
     * One chunk, up to 4 attempts. Timeouts are HARD (45 s cap per request) so
     * a dead connection can never make the upload look stuck. Definitive
     * client errors (400/404/409/413) fail immediately with the server's
     * message; only network errors, 5xx and 429 are retried.
     */
    private suspend fun postChunkWithRetry(token: String, pathWithQuery: String, chunk: ByteArray) {
        var lastError: Exception? = null
        repeat(4) { attempt ->
            try {
                val builder = Request.Builder()
                    .url("${BASE_URL}$pathWithQuery")
                    .header("Authorization", "Bearer $token")
                    .post(chunk.toRequestBody("application/octet-stream".toMediaType()))
                chunkClient.newCall(builder.build()).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    val payload = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
                    when {
                        response.isSuccessful -> return
                        response.code in listOf(400, 404, 409, 413) ->
                            throw IllegalStateException(
                                payload.optString("error").ifBlank { "Upload rejected (${response.code})." },
                            )
                        else -> throw java.io.IOException("HTTP ${response.code}: ${payload.optString("error")}")
                    }
                }
            } catch (error: IllegalStateException) {
                throw error // definitive rejection — retrying cannot help
            } catch (error: Exception) {
                lastError = error
                if (attempt < 3) kotlinx.coroutines.delay(1_000L shl attempt)
            }
        }
        throw lastError ?: java.io.IOException("APK chunk upload failed after retries.")
    }

    suspend fun adminSetConfig(token: String, key: String, value: JSONObject) =
        post("auth/admin/config/set", JSONObject().put("key", key).put("value", value), token)

    suspend fun adminBan(token: String, email: String, reason: String) =
        post("auth/admin/ban", JSONObject().put("email", email.trim()).put("reason", reason), token)

    suspend fun adminUnban(token: String, email: String) =
        post("auth/admin/unban", JSONObject().put("email", email.trim()), token)

    suspend fun adminRevokeSessions(token: String, email: String) =
        post("auth/admin/sessions/revoke", JSONObject().put("email", email.trim()), token)

    suspend fun adminDevices(token: String, email: String): JSONObject =
        request("GET", "auth/admin/devices?email=" + android.net.Uri.encode(email.trim()), token)

    // ---- Admin-panel access management (writes are owner-only, server-enforced) ----

    suspend fun adminAccessList(token: String): JSONObject =
        request("GET", "auth/admin/access", token)

    suspend fun adminAccessMe(token: String): JSONObject =
        request("GET", "auth/admin/access/me", token)

    suspend fun adminAccessSet(token: String, email: String, role: String, perms: List<String>?): JSONObject {
        val body = JSONObject().put("email", email.trim()).put("role", role)
        perms?.let { list -> body.put("perms", org.json.JSONArray(list)) }
        return post("auth/admin/access/set", body, token)
    }

    suspend fun adminAccessRemove(token: String, email: String): JSONObject =
        post("auth/admin/access/remove", JSONObject().put("email", email.trim()), token)

    /** Personalized remote config: global overrides + this account's theme. */
    suspend fun configForMe(token: String) = request("GET", "config/me", token)

    /** Devices this account is signed in on (coarse location, last seen). */
    suspend fun myDevices(token: String) = request("GET", "auth/me/devices", token)

    /** Self-service "sign out everywhere": revokes every issued session. */
    suspend fun revokeMySessions(token: String) =
        post("auth/sessions/revoke", JSONObject(), token)

    /** Public remote config every app fetches on launch (theme, announcement, update override). */
    suspend fun fetchAppConfig(): JSONObject = request("GET", "config/app")

    /** Spotify-like account sync: the app's playlists/likes/settings document. */
    suspend fun getUserData(token: String): JSONObject = request("GET", "user/data", token)

    suspend fun putUserData(token: String, data: JSONObject): JSONObject =
        post("user/data", JSONObject().put("data", data), token)

    /** Live-usage ping; identity is optional and only feeds the admin devices list. */
    suspend fun heartbeat(
        sessionId: String,
        playing: Boolean,
        version: String,
        userEmail: String? = null,
        device: String? = null,
        osVersion: String? = null,
    ) {
        val body = JSONObject()
            .put("session_id", sessionId)
            .put("playing", playing)
            .put("version", version)
        if (userEmail != null) body.put("user_email", userEmail)
        if (device != null) body.put("device", device)
        if (osVersion != null) body.put("os_version", osVersion)
        post("analytics/heartbeat", body)
    }

    /** Edits the account profile. Absent fields keep their value; [clearPicture] removes the picture. */
    suspend fun updateProfile(
        token: String,
        displayName: String? = null,
        bio: String? = null,
        pictureDataUri: String? = null,
        clearPicture: Boolean = false,
    ): JSONObject {
        val body = JSONObject()
        if (displayName != null) body.put("display_name", displayName)
        if (bio != null) body.put("bio", bio)
        when {
            clearPicture -> body.putOpt("picture", JSONObject.NULL)
            pictureDataUri != null -> body.put("picture", pictureDataUri)
        }
        return post("auth/profile/update", body, token)
    }

    private suspend fun post(path: String, body: JSONObject, token: String? = null) =
        request("POST", path, token, body)

    private suspend fun request(method: String, path: String, token: String? = null, body: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url("$BASE_URL$path").header("Accept", "application/json")
            if (token != null) builder.header("Authorization", "Bearer $token")
            if (method == "POST") {
                builder.post((body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA_TYPE))
            } else builder.get()

            authClient.newCall(builder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val payload = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
                if (!response.isSuccessful) {
                    val serverError = payload.optString("error")
                    // Account suspended: raise the account event so the app
                    // signs out and locks to the login screen with the reason.
                    if (response.code == 403 && serverError.contains("suspend", ignoreCase = true)) {
                        authEvents.reportSuspended(serverError)
                    }
                    throw IllegalStateException(serverError.ifBlank { "Aaravune sign-in failed (${response.code})." })
                }
                payload
            }
        }

    companion object {
        // Render production service (migrated off Vercel to escape the free-tier
        // daily deploy cap). Keep-warm cron keeps the free instance awake; the
        // generous timeouts below also tolerate a cold start if it ever sleeps.
        const val BASE_URL = "https://artify-auth-api.onrender.com/api/"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    // Auth endpoints go to Render's free tier: tolerate up to a ~75s cold start
    // on the first call after idle without touching the shared client's timeouts.
    private val authClient: OkHttpClient = client.newBuilder()
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(75, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    // APK uploads are tens of MB on mobile data. Each chunk request is HARD
    // CAPPED at 45 s total so a hung connection can never make the upload sit
    // at 0% — the retry loop moves on or fails with a clear error instead.
    private val chunkClient: OkHttpClient = client.newBuilder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(40, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
        .build()
}
