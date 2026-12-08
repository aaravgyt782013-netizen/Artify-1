package com.artify.desktop.engine.potoken

/**
 * Desktop stand-in for the WebView-based YouTube BotGuard PoToken minter.
 * Without a WebView there is no attestation token; the engine treats a null
 * result as "proceed without PoToken", which the WEB/WEB_REMIX client paths
 * support.
 */
data class PoTokenResult(
    val playerToken: String,
    val sessionToken: String,
)

object BotGuardTokenGenerator {
    /** Never mints on desktop — engine falls back to PoToken-free playback. */
    suspend fun mintToken(videoId: String, visitorData: String?): PoTokenResult? = null

    suspend fun preWarm(videoId: String? = null) { /* nothing to warm without a WebView */ }

    fun releaseForMemoryPressure() { /* nothing held */ }
}
