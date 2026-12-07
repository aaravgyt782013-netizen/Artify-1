package com.artify.multiplatform.data

import kotlinx.serialization.json.JsonObject

/** A signed-in user: the bearer token plus the raw user JSON from the API. */
data class Session(
    val token: String,
    val user: JsonObject,
) {
    val email: String get() = user.string("email") ?: "—"
    val displayName: String get() = user.string("display_name")?.takeIf { it.isNotBlank() } ?: email
}
