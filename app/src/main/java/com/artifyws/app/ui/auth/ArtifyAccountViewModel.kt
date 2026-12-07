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
    private val accountDataSync: com.artifyws.app.data.sync.AccountDataSyncManager,
    private val musicPlayer: com.artifyws.app.playback.MusicPlayer,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(ArtifyAccountUiState())
    val state = _state.asStateFlow()

    private val _profile = MutableStateFlow<ArtifyProfile?>(null)
    val profile: StateFlow<ArtifyProfile?> = _profile.asStateFlow()

    val isSignedIn: Boolean get() = sessionStore.token() != null

    /** Permissions granted via the admin Access tab (null = none / unknown). */
    private val _adminAccessPerms = MutableStateFlow<List<String>?>(null)
    val adminAccessPerms: StateFlow<List<String>?> = _adminAccessPerms.asStateFlow()

    /** Owner email accounts pass locally; everyone else needs a remote grant. */
    private fun loadAdminAccess() {
        if (sessionStore.token() == null) return
        viewModelScope.launch {
            runCatching { api.adminAccessMe(sessionStore.token()!!) }
                .onSuccess { json ->
                    val perms = json.optJSONArray("perms")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }
                    } ?: emptyList()
                    _adminAccessPerms.value = perms
                }
                .onFailure { _adminAccessPerms.value = null }
        }
    }

    init {
        loadAdminAccess()
        loadCachedProfile()
        refreshProfile(showError = false)
        // Surface a suspension reason (if any) directly on the login screen.
        viewModelScope.launch {
            val notice = runCatching { sessionPreferences.suspensionNotice() }.getOrNull()
            if (!notice.isNullOrBlank() && sessionStore.token() == null) {
                _state.value = _state.value.copy(message = notice)
            }
        }
        // PRE-WARM: fire a liveness probe the moment the login surface exists.
        // A sleeping free-tier host takes ~50s to wake; by the time the user
        // reads the screen and taps a sign-in button, the host is already up
        // and sign-in completes in one round trip.
        viewModelScope.launch {
            kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                runCatching { api.health() }
            }
        }
        viewModelScope.launch {
            callback.pending.collect { pending ->
                if (pending == null) return@collect
                callback.consume(pending.code)
                val result = runCatching {
                    // Bounded wait sized for a sleeping free-tier host (~50s
                    // wake): never spin forever, but give the first attempt a
                    // real chance before asking for a retry.
                    when (pending.provider) {
                        com.artifyws.app.data.auth.ArtifyAuthProvider.GOOGLE ->
                            kotlinx.coroutines.withTimeoutOrNull(70_000L) { api.googleExchange(pending.code) }
                        com.artifyws.app.data.auth.ArtifyAuthProvider.DISCORD ->
                            kotlinx.coroutines.withTimeoutOrNull(70_000L) { api.discordExchange(pending.code) }
                    } ?: error("Sign-in took too long — the service may be waking up. Please try again.")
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

    /** Google's public OAuth web client id — the audience native id_tokens carry. */
    private val googleWebClientId = "626295839911-ebbfpe92vkjiet12aehj1i7ml0gen228.apps.googleusercontent.com"

    fun beginGoogleLogin() = runRequest {
        // NATIVE PATH (Android Credential Manager): the account picker is a
        // system dialog and the id_token is verified by the API server-side —
        // no browser, so a "Dangerous site" interstitial can never interrupt
        // sign-in again.
        // The account picker MUST be presented from an Activity — an
        // application context silently fails and nothing opens. Use the
        // foreground activity when we have one; otherwise skip straight to
        // the browser flow.
        val activity = com.artifyws.app.util.AppVisibility.currentActivity
        val nativeToken = if (activity == null) {
            null
        } else runCatching {
            val option = com.google.android.libraries.identity.googleid.GetGoogleIdOption.Builder()
                .setServerClientId(googleWebClientId)
                .setFilterByAuthorizedAccounts(false)
                .build()
            val request = androidx.credentials.GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            // Bound the system account picker: if Google Play services stalls
            // (no dialog, silent update, etc.) fall back to the browser flow
            // quickly instead of leaving the user staring at a spinner.
            val response = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                androidx.credentials.CredentialManager
                    .create(context)
                    .getCredential(activity, request)
            } ?: return@runCatching null
            val credential = response.credential
            when (credential) {
                is androidx.credentials.CustomCredential ->
                    if (credential.type == com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
                        com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.createFrom(credential.data).idToken
                    else null
                else -> null
            }
        }.getOrNull()

        if (!nativeToken.isNullOrBlank()) {
            // Bounded wait sized for a sleeping free-tier host (~50s wake) so
            // the first attempt usually completes instead of bouncing the
            // user to a manual retry.
            val nativeResult = kotlinx.coroutines.withTimeoutOrNull(70_000L) { api.googleNative(nativeToken) }
                ?: error("Sign-in took too long — the service may be waking up. Please try again.")
            completeLogin(nativeResult)
            return@runRequest
        }

        // FALLBACK: browser flow (works on devices without Play Services or
        // when Google Play isn't signed in). It traverses the auth API's
        // public callback URL, which fresh hosts can trigger a Safe Browsing
        // false positive on — tell the user the exact bypass up front.
        val result = api.googleStart()
        val url = result.optString("authorization_url")
        check(url.startsWith("https://accounts.google.com/o/oauth2")) { "Google sign-in link was not returned." }
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        _state.value = _state.value.copy(
            message = "Finish signing in with Google in your browser. If the browser warns about the sign-in service, tap Details → Visit this unsafe site — it is Aaravune's own API.",
        )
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
                        // Remote revocation (admin "sign out everywhere" or
                        // session expiry): this device is locked to login too.
                        runCatching { sessionPreferences.setForceAccountLogin(true) }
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
        // Signed out = playback stops immediately; the service/notification
        // must not keep playing music for a signed-out account.
        runCatching { musicPlayer.stopAndClear() }
        sessionStore.clear()
        _profile.value = null
        _state.value = ArtifyAccountUiState(message = "Signed out.")
        viewModelScope.launch {
            runCatching { sessionPreferences.exitGuestMode() }
            // Lock the app to the login screen until the next account login.
            runCatching { sessionPreferences.setForceAccountLogin(true) }
        }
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
                    runCatching { musicPlayer.stopAndClear() }
                    sessionStore.clear()
                    _profile.value = null
                    _state.value = ArtifyAccountUiState()
                    runCatching { sessionPreferences.setForceAccountLogin(true) }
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
        // Successful account login releases the forced-login lock.
        runCatching {
            sessionPreferences.setForceAccountLogin(false)
            sessionPreferences.setSuspensionNotice(null)
        }
        // Spotify-like restore: pull this account's playlists/likes right away.
        viewModelScope.launch { runCatching { accountDataSync.pullAndRestore() } }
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
