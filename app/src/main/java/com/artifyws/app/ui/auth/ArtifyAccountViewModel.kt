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

data class ArtifyAccountUiState(
    val busy: Boolean = false,
    val message: String? = null,
    val needsVerification: Boolean = false,
    val signedIn: Boolean = false,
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
    val memberSince: String?,
) {
    val hasPasswordLogin: Boolean get() = emailProvider
}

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
            callback.pendingCode.collect { code ->
                if (code.isNullOrBlank()) return@collect
                callback.consume(code)
                runCatching { api.discordExchange(code) }
                    .onSuccess { completeLogin(it) }
                    .onFailure { showError(it) }
            }
        }
    }

    fun register(email: String, password: String) = runRequest {
        api.emailRegister(email.trim(), password)
        _state.value = ArtifyAccountUiState(
            message = "Verification code sent. Check your email. The code expires in 10 minutes.",
            needsVerification = true,
        )
    }

    fun verify(email: String, code: String) = runRequest {
        val result = api.emailVerify(email.trim(), code.trim())
        completeLogin(result)
    }

    fun login(email: String, password: String) = runRequest {
        val result = api.emailLogin(email.trim(), password)
        completeLogin(result)
    }

    fun beginDiscordLogin() = runRequest {
        val result = api.discordStart()
        val url = result.optString("authorization_url")
        check(url.startsWith("https://discord.com/oauth2/authorize")) { "Discord sign-in link was not returned." }
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        _state.value = _state.value.copy(message = "Finish signing in with Discord in your browser.")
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
                .onFailure { if (showError) showError(it) }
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

    fun changePassword(current: String, next: String) = runProfileRequest {
        val token = requireToken()
        val result = api.changePassword(token, current, next)
        _state.value = _state.value.copy(message = result.optString("message").ifBlank { "Password updated." })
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
                _state.value = ArtifyAccountUiState(
                    message = error.message ?: "Something went wrong.",
                    needsVerification = _state.value.needsVerification,
                )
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
        _state.value = _state.value.copy(message = error.message ?: "Artify sign-in failed.")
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
        memberSince = optString("member_since").takeIf { it.isNotBlank() },
    )
}
