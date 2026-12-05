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
)

@HiltViewModel
class ArtifyAdminViewModel @Inject constructor(
    private val api: ArtifyAuthApi,
    private val sessionStore: ArtifySessionStore,
) : ViewModel() {

    private val _state = MutableStateFlow(AdminUiState())
    val state = _state.asStateFlow()

    init {
        refreshStats()
        searchUsers("")
    }

    private fun token(): String = sessionStore.token() ?: ""

    fun refreshStats() {
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, error = null)
            runCatching { api.adminStats(token()) }
                .onSuccess { json ->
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
                .onFailure { _state.value = _state.value.copy(loading = false, error = it.message ?: "Could not load stats.") }
        }
    }

    fun searchUsers(query: String) {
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
                    _state.value = _state.value.copy(usersLoading = false, users = list)
                }
                .onFailure { _state.value = _state.value.copy(usersLoading = false, error = it.message ?: "Could not load users.") }
        }
    }

    fun ban(user: AdminUserRow, reason: String) = adminAction {
        api.adminBan(token(), user.email, reason)
        "Banned ${user.email}"
    }

    fun unban(user: AdminUserRow) = adminAction {
        api.adminUnban(token(), user.email)
        "Unbanned ${user.email}"
    }

    fun publishTheme(primary: String, secondary: String, background: String, surface: String) = adminAction {
        val value = JSONObject()
        if (primary.isNotBlank()) value.put("primary", primary)
        if (secondary.isNotBlank()) value.put("secondary", secondary)
        if (background.isNotBlank()) value.put("background", background)
        if (surface.isNotBlank()) value.put("surface", surface)
        api.adminSetConfig(token(), "theme_overrides", value)
        "Colors published — every app applies them on the next launch or config refresh."
    }

    fun publishUpdate(version: String, url: String, notes: String, force: Boolean) = adminAction {
        api.adminSetConfig(
            token(),
            "update_override",
            JSONObject().put("version", version.trim()).put("url", url.trim()).put("notes", notes).put("force", force),
        )
        "Update published — it now appears in every app's About → Update section."
    }

    fun publishAnnouncement(message: String) = adminAction {
        api.adminSetConfig(
            token(),
            "announcement",
            JSONObject().put("message", message.trim()).put("enabled", message.isNotBlank()),
        )
        if (message.isBlank()) "Announcement cleared." else "Announcement published."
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
                }
                .onFailure { _state.value = _state.value.copy(loading = false, error = it.message ?: "Action failed.") }
        }
    }
}
