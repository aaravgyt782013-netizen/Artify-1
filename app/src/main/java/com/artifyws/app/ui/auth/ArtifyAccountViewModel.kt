package com.artifyws.app.ui.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artifyws.app.data.auth.ArtifyAuthApi
import com.artifyws.app.data.auth.ArtifyAuthCallbackCoordinator
import com.artifyws.app.data.auth.ArtifySessionStore
import com.artifyws.app.data.local.SessionPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import javax.inject.Inject

data class ArtifyDeviceRow(
    val sessionId: String,
    val device: String,
    val osVersion: String,
    val appVersion: String,
    val country: String,
    val region: String,
    val city: String,
    val lastSeen: String,
)

data class ArtifyAccountUiState(
    val busy: Boolean = false,
    val message: String? = null,
    val signedIn: Boolean = false,
    val devices: List<ArtifyDeviceRow> = emptyList(),
    val devicesLoading: Boolean = false,
)

/** The signed-in Artify account profile, exactly what GET /auth/me returns. */
data class ArtifyProfile(
    val id: String,
    val email: String,
    val displayName: String,
    val bio: String,
    val pictureUrl: String?,
    val emailProvider: Boolean,
    val discordProvider: Boolean,
    val googleProvider: Boolean,
    val memberSince: String?,
)

@HiltViewModel
class ArtifyAccountViewModel @Inject constructor(
    private val api: ArtifyAuthApi,
    private val sessionStore: ArtifySessionStore,
    private val callback: ArtifyAuthCallbackCoordinator,
    private val sessionPreferences: SessionPreferences,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(ArtifyAccountUiState())
    val state = _state.asStateFlow()

    private val _profile = MutableStateFlow<ArtifyProfile?>(null)
    val profile: StateFlow<ArtifyProfile?> = _profile.asStateFlow()

    val isSignedIn: Boolean get() = sessionStore.token() != null

    init {
        loadCachedProfile()
        refreshProfile(showError = false)
        viewModelScope.launch {
            callback.pending.collect { pending ->
                if (pending == null) return@collect
                callback.consume(pending.code)
                val result = runCatching {
                    when (pending.provider) {
                        com.artifyws.app.data.auth.ArtifyAuthProvider.GOOGLE -> api.googleExchange(pending.code)
                        com.artifyws.app.data.auth.ArtifyAuthProvider.DISCORD -> api.discordExchange(pending.code)
                    }
                }
                result.onSuccess { completeLogin(it) }
                    .onFailure { showError(it) }
            }
        }
    }

    fun beginDiscordLogin() = runRequest {
        val result = api.discordStart()
        val url = result.optString("authorization_url")
        check(url.startsWith("https://discord.com/oauth2/authorize")) { "Discord sign-in link was not returned." }
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        _state.value = _state.value.copy(message = "Finish signing in with Discord in your browser.")
    }

    fun beginGoogleLogin() = runRequest {
        val result = api.googleStart()
        val url = result.optString("authorization_url")
        check(url.startsWith("https://accounts.google.com/o/oauth2")) { "Google sign-in link was not returned." }
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        _state.value = _state.value.copy(message = "Finish signing in with Google in your browser.")
    }

    /** Re-syncs the profile from the server. [showError] = surface failures as UI messages. */
    fun refreshProfile(showError: Boolean = true) {
        val token = sessionStore.token() ?: return
        viewModelScope.launch {
            runCatching { api.me(token) }
                .onSuccess { payload ->
                    payload.optJSONObject("user")?.let { user ->
                        _profile.value = user.toProfile()
                        sessionStore.saveProfile(user.toString())
                    }
                }
                .onFailure { failure ->
                    // "Please sign in again." = session revoked remotely (admin
                    // sign-out-all) or expired: clear locally so the auth gate
                    // immediately flips this device back to the login page.
                    if (failure.message == "Please sign in again.") {
                        sessionStore.clear()
                        _profile.value = null
                    } else if (showError) {
                        showError(failure)
                    }
                }
        }
    }

    fun saveNameBio(name: String, bio: String) = runProfileRequest {
        val token = requireToken()
        val result = api.updateProfile(token, displayName = name.trim(), bio = bio.trim())
        applyProfileResult(result, "Profile updated.")
    }

    /** [dataUri] = base64 data URI; null clears the custom picture. */
    fun savePicture(dataUri: String?) = runProfileRequest {
        val token = requireToken()
        val result = api.updateProfile(token, clearPicture = dataUri == null, pictureDataUri = dataUri)
        applyProfileResult(result, if (dataUri == null) "Profile picture removed." else "Profile picture updated.")
    }

    fun signOut() {
        sessionStore.clear()
        _profile.value = null
        _state.value = ArtifyAccountUiState(message = "Signed out.")
        viewModelScope.launch { runCatching { sessionPreferences.exitGuestMode() } }
    }

    fun dismissMessage() {
        _state.value = _state.value.copy(message = null)
    }

    /** Devices this account has been used on recently (coarse location). */
    fun loadDevices() {
        val token = sessionStore.token() ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(devicesLoading = true)
            runCatching { api.myDevices(token) }
                .onSuccess { json ->
                    val rows = json.optJSONArray("devices") ?: org.json.JSONArray()
                    val list = buildList {
                        for (i in 0 until rows.length()) {
                            val row = rows.optJSONObject(i) ?: continue
                            add(
                                ArtifyDeviceRow(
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
                .onFailure {
                    _state.value = _state.value.copy(devicesLoading = false, message = it.message ?: "Could not load devices.")
                }
        }
    }

    /**
     * Sign this account out of EVERY phone. The remote session boundary is
     * bumped on the server; this device clears immediately and the caller
     * navigates to login. Other phones clear on their next app check.
     */
    fun signOutAllDevices(onSignedOut: () -> Unit) {
        val token = sessionStore.token() ?: return
        viewModelScope.launch {
            runCatching { api.revokeMySessions(token) }
                .onSuccess {
                    sessionStore.clear()
                    _profile.value = null
                    _state.value = ArtifyAccountUiState()
                    onSignedOut()
                }
                .onFailure { showError(it) }
        }
    }

    private fun loadCachedProfile() {
        sessionStore.cachedProfile()?.let { cached ->
            runCatching { JSONObject(cached).toProfile() }.getOrNull()?.let { _profile.value = it }
        }
    }

    private suspend fun requireToken(): String =
        sessionStore.token() ?: error("You are signed out. Sign in again to continue.")

    private fun applyProfileResult(result: JSONObject, fallbackMessage: String) {
        val user = result.optJSONObject("user")
        if (user != null) {
            _profile.value = user.toProfile()
            sessionStore.saveProfile(user.toString())
        }
        _state.value = _state.value.copy(
            message = result.optString("message").ifBlank { fallbackMessage },
        )
    }

    private fun runProfileRequest(block: suspend () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                block()
            } catch (error: Throwable) {
                _state.value = _state.value.copy(message = error.message ?: "Something went wrong.")
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }

    private fun runRequest(block: suspend () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.value = _state.value.copy(busy = true, message = null)
            try {
                block()
            } catch (error: Throwable) {
                _state.value = _state.value.copy(message = error.message ?: "Something went wrong.")
            } finally {
                if (!_state.value.signedIn) _state.value = _state.value.copy(busy = false)
            }
        }
    }

    private suspend fun completeLogin(payload: JSONObject) {
        val token = payload.optString("token")
        val user = payload.optJSONObject("user") ?: JSONObject()
        check(token.isNotBlank()) { "The server did not return a sign-in token." }
        sessionStore.save(token, user.optString("email"), user.optString("display_name"))
        sessionStore.saveProfile(user.toString())
        _profile.value = runCatching { user.toProfile() }.getOrNull()
        // Existing onboarding gate accepts an account-backed session as an onboarded state.
        sessionPreferences.enterGuestMode()
        _state.value = ArtifyAccountUiState(signedIn = true, message = "Signed in successfully.")
        refreshProfile(showError = false)
    }

    private fun showError(error: Throwable) {
        _state.value = _state.value.copy(message = error.message ?: "Aaravune sign-in failed.")
    }
}

private fun JSONObject.toProfile(): ArtifyProfile {
    val providers = optJSONObject("providers") ?: JSONObject()
    return ArtifyProfile(
        id = optString("id"),
        email = optString("email"),
        displayName = optString("display_name").ifBlank { optString("email") },
        bio = optString("bio"),
        pictureUrl = optString("picture_url").takeIf { it.isNotBlank() },
        emailProvider = providers.optBoolean("email"),
        discordProvider = providers.optBoolean("discord"),
        googleProvider = providers.optBoolean("google"),
        memberSince = optString("member_since").takeIf { it.isNotBlank() },
    )
}
