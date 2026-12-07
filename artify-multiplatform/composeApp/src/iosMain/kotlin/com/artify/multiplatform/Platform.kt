package com.artify.multiplatform

import com.artify.multiplatform.data.TokenStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.NSUserDefaults

actual fun platformHttpClient(): HttpClient = HttpClient(Darwin)

actual class TokenStore actual constructor() {
    private val defaults = NSUserDefaults.standardUserDefaults
    private val key = "artify_token"

    actual fun load(): String? = defaults.stringForKey(key)

    actual fun save(token: String) {
        defaults.setObject(token, key)
    }

    actual fun clear() {
        defaults.removeObjectForKey(key)
    }
}
