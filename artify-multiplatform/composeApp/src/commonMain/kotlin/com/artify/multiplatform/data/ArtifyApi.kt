package com.artify.multiplatform.data

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

fun JsonObject.string(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.array(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())

/** The only exception ArtifyApi throws on the happy-path-check. */
class ArtifyApiException(message: String) : Throwable(message)

/** The one client every Artify platform (desktop/iOS) talks to. Same base URL as Android. */
class ArtifyApi(
    private val client: HttpClient = platformHttpClient(),
    val tokenStore: TokenStore = TokenStore(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun login(email: String, password: String): Session {
        val root = call(
            HttpMethod.Post,
            "auth/email/login",
            body = buildJsonObject {
                put("email", email.trim())
                put("password", password)
            },
        )
        val token = root.string("token") ?: throw ArtifyApiException("Sign-in did not return a token.")
        return Session(token, root.obj("user") ?: buildJsonObject { put("email", email.trim()) })
    }

    suspend fun me(token: String): JsonObject = call(HttpMethod.Get, "auth/me", token)

    /** Personalized remote config: announcement, theme overrides, texts. Same as Android. */
    suspend fun configForMe(token: String): JsonObject = call(HttpMethod.Get, "config/me", token)

    /** Devices this account is signed in on. */
    suspend fun myDevices(token: String): JsonArray = call(HttpMethod.Get, "auth/me/devices", token).array("devices")

    private suspend fun call(
        method: HttpMethod,
        path: String,
        token: String? = null,
        body: JsonObject? = null,
    ): JsonObject {
        val response = client.request(BASE_URL + path) {
            this.method = method
            token?.let { bearerAuth(it) }
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }
        val text = response.bodyAsText()
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (!response.status.isSuccess()) {
            throw ArtifyApiException(root?.string("error") ?: "Request failed (HTTP ${response.status.value}).")
        }
        return root ?: JsonObject(emptyMap())
    }

    companion object {
        const val BASE_URL = "https://artify-auth-api.onrender.com/api/"
    }
}
