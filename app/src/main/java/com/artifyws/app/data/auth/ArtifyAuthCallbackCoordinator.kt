package com.artifyws.app.data.auth

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Which Artify sign-in provider a pending deep-link OAuth code belongs to. */
enum class ArtifyAuthProvider { DISCORD, INSTAGRAM }

data class PendingAuthCode(val code: String, val provider: ArtifyAuthProvider)

@Singleton
class ArtifyAuthCallbackCoordinator @Inject constructor() {
    private val _pending = MutableStateFlow<PendingAuthCode?>(null)
    val pending = _pending.asStateFlow()

    fun capture(intent: Intent?) {
        val uri: Uri = intent?.data ?: return
        if (uri.scheme != "artify" || uri.host != "auth-callback") return
        val code = uri.getQueryParameter("code") ?: return
        if (code.length !in 20..200) return
        val provider = when (uri.getQueryParameter("provider")) {
            "instagram" -> ArtifyAuthProvider.INSTAGRAM
            else -> ArtifyAuthProvider.DISCORD
        }
        _pending.value = PendingAuthCode(code, provider)
    }

    fun consume(code: String) {
        if (_pending.value?.code == code) _pending.value = null
    }
}
