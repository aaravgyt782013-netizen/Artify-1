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
     * Uploads a release APK to the auth API (stored server-side, only the two
     * newest kept). Returns {url, sha256, size} — the URL goes into
     * update_override and the app verifies the SHA-256 before installing.
     */
    suspend fun adminUploadApk(token: String, bytes: ByteArray, fileName: String): JSONObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url("${BASE_URL}auth/admin/apk")
                .header("Authorization", "Bearer $token")
                .header("x-filename", fileName)
                .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
            uploadClient.newCall(builder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val payload = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
                if (!response.isSuccessful) {
                    throw IllegalStateException(payload.optString("error").ifBlank { "APK upload failed (${response.code})." })
                }
                payload
            }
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

    /** Personalized remote config: global overrides + this account's theme. */
    suspend fun configForMe(token: String) = request("GET", "config/me", token)

    /** Devices this account is signed in on (coarse location, last seen). */
    suspend fun myDevices(token: String) = request("GET", "auth/me/devices", token)

    /** Self-service "sign out everywhere": revokes every issued session. */
    suspend fun revokeMySessions(token: String) =
        post("auth/sessions/revoke", JSONObject(), token)

    /** Public remote config every app fetches on launch (theme, announcement, update override). */
    suspend fun fetchAppConfig(): JSONObject = request("GET", "config/app")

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
                    throw IllegalStateException(payload.optString("error").ifBlank { "Aaravune sign-in failed (${response.code})." })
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

    // APK uploads are tens of MB on mobile data: long write window, no overall cap.
    private val uploadClient: OkHttpClient = client.newBuilder()
        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(10, java.util.concurrent.TimeUnit.MINUTES)
        .readTimeout(2, java.util.concurrent.TimeUnit.MINUTES)
        .callTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
        .build()
}
