package com.artify.multiplatform.data

import io.ktor.client.HttpClient

/** Platform HTTP engine: OkHttp on the JVM/desktop, Darwin (URLSession) on iOS. */
expect fun platformHttpClient(): HttpClient

/** Where the session token is persisted on each platform (file / NSUserDefaults). */
expect class TokenStore() {
    fun load(): String?
    fun save(token: String)
    fun clear()
}
