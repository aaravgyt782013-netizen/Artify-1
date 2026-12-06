package com.artifyws.app.data.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cross-cutting account events raised by the auth API client. When the server
 * answers any authenticated call with a suspension, every listener reacts:
 * the app signs out, locks to the login screen, and shows the reason there.
 */
@Singleton
class AuthEvents @Inject constructor() {
    private val _accountSuspended = MutableStateFlow<String?>(null)
    val accountSuspended: StateFlow<String?> = _accountSuspended.asStateFlow()

    fun reportSuspended(message: String) {
        _accountSuspended.value = message.ifBlank { "Your account has been suspended." }
    }
}
