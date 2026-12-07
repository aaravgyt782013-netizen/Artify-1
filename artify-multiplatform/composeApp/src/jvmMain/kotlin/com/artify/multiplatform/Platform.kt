package com.artify.multiplatform

import com.artify.multiplatform.data.TokenStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

actual fun platformHttpClient(): HttpClient = HttpClient(OkHttp)

actual class TokenStore actual constructor() {
    private val file = java.io.File(System.getProperty("user.home"), ".artify/token")

    actual fun load(): String? = runCatching {
        file.takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null }
    }.getOrNull()

    actual fun save(token: String) {
        runCatching {
            file.parentFile.mkdirs()
            file.writeText(token)
        }
    }

    actual fun clear() {
        runCatching { file.delete() }
    }
}
