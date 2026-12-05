package com.artifyws.app.data.admin

/** The account allowed to see and use the in-app Admin Panel. */
object AdminGate {
    const val EMAIL = "aaravg78201333@gmail.com"

    fun isAllowed(email: String?): Boolean =
        email?.trim()?.lowercase() == EMAIL
}
