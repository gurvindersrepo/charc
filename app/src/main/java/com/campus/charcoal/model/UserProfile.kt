package com.campus.charcoal.model

data class UserProfile(
    val id: String = "local-self",
    val displayName: String = "",
    val handle: String = "",
    val department: String = "",
    val statusNote: String = "On campus · offline mesh ready",
    val avatarColorIndex: Int = 0
) {
    val initials: String
        get() = displayName
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifEmpty { "ME" }
}
