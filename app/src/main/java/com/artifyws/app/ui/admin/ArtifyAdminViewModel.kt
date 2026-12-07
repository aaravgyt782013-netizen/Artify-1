package com.artifyws.app.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artifyws.app.data.auth.ArtifyAuthApi
import com.artifyws.app.data.auth.ArtifySessionStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject

data class AdminUserRow(
    val id: String,
    val email: String,
    val displayName: String,
    val banned: Boolean,
    val banReason: String?,
    val viaDiscord: Boolean,
    val viaGoogle: Boolean,
    val viaEmail: Boolean,
    val createdAt: String,
)

data class AdminDeviceRow(
    val sessionId: String,
    val device: String,
    val osVersion: String,
    val appVersion: String,
    val country: String,
    val region: String,
    val city: String,
    val lastSeen: String,
)

data class AdminAuditRow(
    val action: String,
    val details: String?,
    val ip: String?,
    val createdAt: String,
)

data class AdminAccessRow(
    val email: String,
    val role: String,
    val perms: List<String>?,
    val createdBy: String?,
    val createdAt: String,
)

data class AdminUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val notice: String? = null,
    val totalUsers: Int = 0,
    val banned: Int = 0,
    val viaDiscord: Int = 0,
    val viaGoogle: Int = 0,
    val viaEmail: Int = 0,
    val created24h: Int = 0,
    val created7d: Int = 0,
    val active15m: Int = 0,
    val active5m: Int = 0,
    val playing5m: Int = 0,
    val lockouts24h: Int = 0,
    val blockedAgents24h: Int = 0,
    val users: List<AdminUserRow> = emptyList(),
    val usersLoading: Boolean = false,
    /** email -> that user's personal theme override ("primary" etc. hex). */
    val userThemes: Map<String, Map<String, String>> = emptyMap(),
    val loginTitle: String = "",
    val loginSubtitle: String = "",
    val customTexts: List<Triple<String, String, Boolean>> = emptyList(),
    val devices: List<AdminDeviceRow> = emptyList(),
    val devicesLoading: Boolean = false,
    val devicesEmail: String? = null,
    val audit: List<AdminAuditRow> = emptyList(),
    val auditLoading: Boolean = false,
    /** Staff accounts allowed into the admin panel, with effective permissions. */
    val accessAdmins: List<AdminAccessRow> = emptyList(),
    val accessLoading: Boolean = false,
    val accessCallerIsOwner: Boolean = false,
    val accessPermissions: List<String> = emptyList(),
    val accessRoles: List<String> = emptyList(),
    /** The signed-in staff member's own permissions (tab filtering). */
    val myPerms: Set<String> = emptySet(),
    val iAmOwner: Boolean = false,
    val accessMeLoaded: Boolean = false,
)

@HiltViewModel
class ArtifyAdminViewModel @Inject constructor(
    private val api: ArtifyAuthApi,
    private val sessionStore: ArtifySessionStore,
    private val remoteConfigRepository: com.artifyws.app.data.admin.RemoteConfigRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AdminUiState())
    val state = _state.asStateFlow()

    private var rawUserThemes = JSONObject()
    private var rawTextOverrides = JSONObject()
    private var rawCustomTexts = JSONArray()

    init {
        refreshStats()
        searchUsers("")
        loadConfig()
        loadAccessMe()
    }

    /** Which tabs may THIS caller see? Owner/token → everything. */
    private fun loadAccessMe() {
        viewModelScope.launch {
            runCatching { api.adminAccessMe(token()) }
                .onSuccess { json ->
                    val perms = json.optJSONArray("perms")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }
                    } ?: emptyList()
                    _state.value = _state.value.copy(
                        myPerms = perms.toSet(),
                        iAmOwner = json.optBoolean("isOwner", false),
                        accessMeLoaded = true,
                    )
                }
                .onFailure {
                    _state.value = _state.value.copy(
                        iAmOwner = com.artifyws.app.data.admin.AdminGate.isAllowed(sessionStore.email()),
                        accessMeLoaded = true,
                    )
                }
        }
    }

    private fun token(): String = sessionStore.token() ?: ""

    private var statsRetried = false
    private var usersRetried = false
    private var lastUsersQuery = ""

    fun refreshStats() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            runCatching { api.adminStats(token()) }
                .onSuccess { json ->
                    statsRetried = false
                    val users = json.optJSONObject("users") ?: JSONObject()
                    val sessions = json.optJSONObject("sessions") ?: JSONObject()
                    val security = json.optJSONObject("security") ?: JSONObject()
                    _state.value = _state.value.copy(
                        loading = false,
                        totalUsers = users.optInt("total_users"),
                        banned = users.optInt("banned"),
                        viaDiscord = users.optInt("via_discord"),
                        viaGoogle = users.optInt("via_google"),
                        viaEmail = users.optInt("via_email"),
                        created24h = users.optInt("created_24h"),
                        created7d = users.optInt("created_7d"),
                        active15m = sessions.optInt("active_15m"),
                        active5m = sessions.optInt("active_5m"),
                        playing5m = sessions.optInt("playing_5m"),
                        lockouts24h = security.optInt("lockouts_24h"),
                        blockedAgents24h = security.optInt("blocked_agents_24h"),
                    )
                }
                .onFailure {
                    _state.value = _state.value.copy(loading = false, error = it.message ?: "Could not load stats.")
                    // One automatic retry (the API host can be waking up);
                    // surfaced as a Retry button if even that fails.
                    if (!statsRetried) {
                        statsRetried = true
                        kotlinx.coroutines.delay(2_500L)
                        refreshStats()
                    }
                }
        }
    }

    fun retryUsers() = searchUsers(lastUsersQuery)

    fun searchUsers(query: String) {
        lastUsersQuery = query
        viewModelScope.launch {
            _state.value = _state.value.copy(usersLoading = true)
            runCatching { api.adminUsers(token(), query) }
                .onSuccess { json ->
                    val rows = json.optJSONArray("users") ?: JSONArray()
                    val list = buildList {
                        for (i in 0 until rows.length()) {
                            val row = rows.optJSONObject(i) ?: continue
                            add(
                                AdminUserRow(
                                    id = row.optString("id"),
                                    email = row.optString("email"),
                                    displayName = row.optString("display_name").ifBlank { "—" },
                                    banned = !row.isNull("banned_at") && row.opt("banned_at") != JSONObject.NULL,
                                    banReason = row.optString("ban_reason").takeIf { it.isNotBlank() },
                                    viaDiscord = !row.isNull("discord_id") && row.opt("discord_id") != JSONObject.NULL,
                                    viaGoogle = !row.isNull("google_id") && row.opt("google_id") != JSONObject.NULL,
                                    viaEmail = row.optBoolean("has_password", false),
                                    createdAt = row.optString("created_at").take(10),
                                ),
                            )
                        }
                    }
                    usersRetried = false
                    _state.value = _state.value.copy(usersLoading = false, users = list)
                }
                .onFailure {
                    _state.value = _state.value.copy(usersLoading = false, error = it.message ?: "Could not load users.")
                    if (!usersRetried) {
                        usersRetried = true
                        kotlinx.coroutines.delay(2_500L)
                        searchUsers(lastUsersQuery)
                    }
                }
        }
    }

    // ---------- Admin access (who may open the panel, and which tabs) ----------

    private var accessRetried = false

    fun refreshAccess() {
        viewModelScope.launch {
            _state.value = _state.value.copy(accessLoading = true)
            runCatching { api.adminAccessList(token()) }
                .onSuccess { json ->
                    val rows = json.optJSONArray("admins") ?: JSONArray()
                    val list = buildList {
                        for (i in 0 until rows.length()) {
                            val row = rows.optJSONObject(i) ?: continue
                            val permsArray = row.optJSONArray("perms")
                            add(
                                AdminAccessRow(
                                    email = row.optString("email"),
                                    role = row.optString("role"),
                                    perms = if (permsArray == null) null else List(permsArray.length()) { permsArray.optString(it) },
                                    createdBy = row.optString("created_by").takeIf { it.isNotBlank() },
                                    createdAt = row.optString("created_at").take(10),
                                ),
                            )
                        }
                    }
                    val caller = json.optJSONObject("caller") ?: JSONObject()
                    accessRetried = false
                    _state.value = _state.value.copy(
                        accessLoading = false,
                        accessAdmins = list,
                        accessCallerIsOwner = caller.optBoolean("isOwner", false),
                        accessPermissions = json.optJSONArray("permissions")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
                        accessRoles = json.optJSONArray("roles")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
                    )
                }
                .onFailure {
                    _state.value = _state.value.copy(accessLoading = false, error = it.message ?: "Could not load admin access.")
                    if (!accessRetried) {
                        accessRetried = true
                        kotlinx.coroutines.delay(2_500L)
                        refreshAccess()
                    }
                }
        }
    }

    fun grantAccess(email: String, role: String, perms: List<String>?) {
        viewModelScope.launch {
            runCatching { api.adminAccessSet(token(), email, role, perms) }
                .onSuccess { json ->
                    _state.value = _state.value.copy(notice = "Access granted for " + email.trim() + ".")
                    refreshAccess()
                }
                .onFailure { _state.value = _state.value.copy(error = it.message ?: "Could not grant access.") }
        }
    }

    fun revokeAccess(email: String) {
        viewModelScope.launch {
            runCatching { api.adminAccessRemove(token(), email) }
                .onSuccess {
                    _state.value = _state.value.copy(notice = "Access removed for " + email.trim() + ".")
                    refreshAccess()
                }
                .onFailure { _state.value = _state.value.copy(error = it.message ?: "Could not remove access.") }
        }
    }

    // ---------- Config (user themes, texts, custom texts) ----------

    private fun loadConfig() {
        viewModelScope.launch {
            runCatching { api.adminGetConfig(token()) }
                .onSuccess { json ->
                    val config = json.optJSONArray("config") ?: JSONArray()
                    for (i in 0 until config.length()) {
                        val entry = config.optJSONObject(i) ?: continue
                        when (entry.optString("key")) {
                            "user_themes" -> rawUserThemes = entry.optJSONObject("value") ?: JSONObject()
                            "text_overrides" -> rawTextOverrides = entry.optJSONObject("value") ?: JSONObject()
                            "custom_texts" -> rawCustomTexts = (entry.optJSONObject("value") ?: JSONObject()).optJSONArray("items") ?: JSONArray()
                        }
                    }
                    publishConfigState()
                }
        }
    }

    private fun publishConfigState() {
        val themes = buildMap {
            val keys = rawUserThemes.keys()
            while (keys.hasNext()) {
                val email = keys.next()
                val theme = rawUserThemes.optJSONObject(email) ?: continue
                put(email, buildMap {
                    val tkeys = theme.keys()
                    while (tkeys.hasNext()) {
                        val key = tkeys.next()
                        val value = theme.optString(key, "")
                        if (value.isNotBlank()) put(key, value)
                    }
                })
            }
        }
        val customs = buildList {
            for (i in 0 until rawCustomTexts.length()) {
                val item = rawCustomTexts.optJSONObject(i) ?: continue
                add(Triple(item.optString("id"), item.optString("text"), item.optBoolean("enabled", true)))
            }
        }
        _state.value = _state.value.copy(
            userThemes = themes,
            loginTitle = rawTextOverrides.optString("login_title", ""),
            loginSubtitle = rawTextOverrides.optString("login_subtitle", ""),
            customTexts = customs,
        )
    }

    /** Publishes a personal theme for one account; blank color = keep global. */
    fun publishUserTheme(rawEmail: String, colors: Map<String, String>) {
        // Normalize: the server matches the signed-in email case-insensitively,
        // so publish under one canonical lowercase key.
        val email = rawEmail.trim().lowercase()
        val value = JSONObject()
        for ((key, hex) in colors) if (hex.isNotBlank()) value.put(key, hex)
        if (value.length() == 0) {
            rawUserThemes.remove(email)
        } else {
            rawUserThemes.put(email, value)
        }
        saveConfigKey("user_themes", normalizedUserThemes(), "Theme published for $email.")
    }

    fun removeUserTheme(rawEmail: String) {
        val email = rawEmail.trim().lowercase()
        rawUserThemes.remove(email)
        saveConfigKey("user_themes", normalizedUserThemes(), "Personal theme removed — $email sees the default black & yellow theme again.")
    }

    /** user_themes with every key lowercased, so lookups always match. */
    private fun normalizedUserThemes(): JSONObject {
        val out = JSONObject()
        val keys = rawUserThemes.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = rawUserThemes.optJSONObject(k) ?: continue
            out.put(k.trim().lowercase(), v)
        }
        return out
    }

    /** Global theme (every user) — per-user overrides take precedence. */
    fun publishTheme(primary: String, secondary: String, tertiary: String, background: String, surface: String) = adminAction {
        val value = JSONObject()
        if (primary.isNotBlank()) value.put("primary", primary)
        if (secondary.isNotBlank()) value.put("secondary", secondary)
        if (tertiary.isNotBlank()) value.put("tertiary", tertiary)
        if (background.isNotBlank()) value.put("background", background)
        if (surface.isNotBlank()) value.put("surface", surface)
        api.adminSetConfig(token(), "theme_overrides", value)
        "Colors published — every app applies them on the next launch or config refresh."
    }

    /** Recent security/management events from the server audit log. */
    fun loadAudit() {
        viewModelScope.launch {
            _state.value = _state.value.copy(auditLoading = true)
            runCatching { api.adminAuditFeed(token()) }
                .onSuccess { json ->
                    val events = json.optJSONArray("events") ?: org.json.JSONArray()
                    val list = buildList {
                        for (i in 0 until events.length()) {
                            val row = events.optJSONObject(i) ?: continue
                            add(
                                AdminAuditRow(
                                    action = row.optString("action"),
                                    details = row.optString("details").takeIf { it.isNotBlank() },
                                    ip = row.optString("ip").takeIf { it.isNotBlank() && it != "unknown" },
                                    createdAt = row.optString("created_at").replace("T", " ").take(19),
                                ),
                            )
                        }
                    }
                    _state.value = _state.value.copy(auditLoading = false, audit = list)
                }
                .onFailure { _state.value = _state.value.copy(auditLoading = false) }
        }
    }

    fun reportAdminError(message: String) {
        _state.value = _state.value.copy(error = message)
    }

    fun publishApkUpdate(version: String, notes: String, auto: Boolean, apk: ByteArray, fileName: String) = adminAction {
        val uploaded = runCatching {
            api.adminUploadApk(token(), apk, fileName) { percent ->
                _state.value = _state.value.copy(notice = "Uploading APK… $percent%")
            }
        }.getOrElse { error ->
            // Make upload failures actionable instead of a bare HTTP code.
            val raw = error.message.orEmpty()
            val hint = when {
                raw.contains("413") || raw.contains("payload", ignoreCase = true) || raw.contains("too large", ignoreCase = true) ->
                    " — this Artify build is outdated for publishing. Install the newest APK and publish from it."
                raw.contains("session") || raw.contains("expired") ->
                    " — start the publish again (the upload session timed out)."
                raw.contains("HTTP 5") || raw.contains("502") || raw.contains("503") ->
                    " — the server was busy, try again in a minute."
                raw.contains("timeout") || raw.contains("Timeout") ->
                    " — your connection stalled too long. Check the network and publish again."
                else -> ""
            }
            throw IllegalStateException("APK upload failed$hint", error)
        }
        val url = uploaded.optString("url")
        check(url.startsWith("https://")) { "The upload did not return a download URL." }
        api.adminSetConfig(
            token(),
            "update_override",
            JSONObject()
                .put("version", version.trim())
                .put("url", url)
                .put("notes", notes)
                .put("auto", auto)
                .put("sha256", uploaded.optString("sha256")),
        )
        if (auto) {
            "AUTO-UPDATE published — every app downloads and installs it on its next launch and restarts updated."
        } else {
            "Update published — every app shows it in About → Update."
        }
    }

    fun publishAnnouncement(message: String) = adminAction {
        api.adminSetConfig(
            token(),
            "announcement",
            JSONObject().put("message", message.trim()).put("enabled", message.isNotBlank()),
        )
        if (message.isBlank()) "Announcement cleared." else "Announcement published."
    }

    fun publishTexts(loginTitle: String, loginSubtitle: String) {
        if (loginTitle.isNotBlank()) rawTextOverrides.put("login_title", loginTitle.trim()) else rawTextOverrides.remove("login_title")
        if (loginSubtitle.isNotBlank()) rawTextOverrides.put("login_subtitle", loginSubtitle.trim()) else rawTextOverrides.remove("login_subtitle")
        saveConfigKey("text_overrides", rawTextOverrides, "Texts published — apps show them on next launch.")
    }

    fun addCustomText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val item = JSONObject().put("id", "text_" + System.currentTimeMillis()).put("text", trimmed).put("enabled", true)
        rawCustomTexts.put(item)
        saveConfigKey("custom_texts", JSONObject().put("items", rawCustomTexts), "Text added.")
    }

    fun removeCustomText(id: String) {
        val kept = JSONArray()
        for (i in 0 until rawCustomTexts.length()) {
            val item = rawCustomTexts.optJSONObject(i) ?: continue
            if (item.optString("id") != id) kept.put(item)
        }
        rawCustomTexts = kept
        saveConfigKey("custom_texts", JSONObject().put("items", rawCustomTexts), "Text removed.")
    }

    private fun saveConfigKey(key: String, value: JSONObject, notice: String) = adminAction {
        api.adminSetConfig(token(), key, value)
        notice
    }

    // ---------- Per-user actions ----------

    fun ban(user: AdminUserRow, reason: String) = adminAction {
        api.adminBan(token(), user.email, reason)
        "Suspended ${user.email}"
    }

    fun unban(user: AdminUserRow) = adminAction {
        api.adminUnban(token(), user.email)
        "Resumed ${user.email}"
    }

    fun revokeSessions(user: AdminUserRow) = adminAction {
        api.adminRevokeSessions(token(), user.email)
        "Signed ${user.email} out of every device."
    }

    fun loadDevices(email: String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(devicesLoading = true, devicesEmail = email, devices = emptyList())
            runCatching { api.adminDevices(token(), email) }
                .onSuccess { json ->
                    val rows = json.optJSONArray("devices") ?: JSONArray()
                    val list = buildList {
                        for (i in 0 until rows.length()) {
                            val row = rows.optJSONObject(i) ?: continue
                            add(
                                AdminDeviceRow(
                                    sessionId = row.optString("session_id").take(8),
                                    device = row.optString("device").ifBlank { "Unknown device" },
                                    osVersion = row.optString("os_version").ifBlank { "—" },
                                    appVersion = row.optString("app_version").ifBlank { "—" },
                                    country = row.optString("country").ifBlank { "—" },
                                    region = row.optString("region").ifBlank { "" },
                                    city = row.optString("city").ifBlank { "" },
                                    lastSeen = row.optString("last_seen").replace("T", " ").take(19),
                                ),
                            )
                        }
                    }
                    _state.value = _state.value.copy(devicesLoading = false, devices = list)
                }
                .onFailure { _state.value = _state.value.copy(devicesLoading = false, error = it.message ?: "Could not load devices.") }
        }
    }

    fun clearDevices() {
        _state.value = _state.value.copy(devices = emptyList(), devicesEmail = null)
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    private fun adminAction(block: suspend () -> String) {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null, notice = null)
            runCatching { block() }
                .onSuccess { message ->
                    _state.value = _state.value.copy(loading = false, notice = message)
                    refreshStats()
                    publishConfigState()
                    // Apply every admin change on THIS device immediately
                    // (theme publish, overrides, announcements); other open
                    // apps pick it up within seconds via live refresh.
                    runCatching { remoteConfigRepository.refresh(sessionStore.token()) }
                }
                .onFailure { _state.value = _state.value.copy(loading = false, error = it.message ?: "Action failed.") }
        }
    }
}
