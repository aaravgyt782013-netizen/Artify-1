package com.artify.desktop.engine.ytmusic

/**
 * Desktop stand-in for the YouTube Music connection model. Google account
 * surfaces (Credential Manager + WebView cookies) are Android-only; on
 * desktop the app runs anonymous, so the engine sees a disconnected session.
 */
data class YtConnection(
    val cookies: Map<String, String> = emptyMap(),
    val accountName: String = "",
    val channelHandle: String? = null,
    val photoUrl: String? = null,
    val connectedAtMillis: Long = 0L,
    val onBehalfOfUser: String? = null,
    val authUserIndex: Int? = null,
    val pageId: String = "",
) {
    val isConnected: Boolean
        get() = cookies.isNotEmpty() && accountName.isNotBlank()

    companion object {
        val DISCONNECTED = YtConnection()
    }
}

/**
 * Same public surface the engine uses ([connection], header builders, cookie
 * refresh), backed by a permanently anonymous session on desktop.
 */
class YtMusicAuthManager {
    /** Same surface as Android: a StateFlow the engine reads (.value). Anonymous on desktop. */
    private val _connection = kotlinx.coroutines.flow.MutableStateFlow(YtConnection.DISCONNECTED)
    val connection: kotlinx.coroutines.flow.StateFlow<YtConnection> = _connection

    suspend fun awaitLoadedConnection(): YtConnection = connection.value

    fun cookieHeaderValue(account: YtConnection? = null): String? = null

    fun authorizationHeaderValue(account: YtConnection? = null, requestUrl: String? = null): String? = null

    fun refreshCookiesFromCookieManager(): Boolean = false
}
