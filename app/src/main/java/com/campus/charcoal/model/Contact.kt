package com.campus.charcoal.model

data class Contact(
    val id: String,
    val displayName: String,
    val handle: String,
    val department: String,
    val locationHint: String,
    val connectionState: ConnectionState,
    val lastSeenLabel: String,
    val avatarColorIndex: Int,
    val hopCount: Int = 1,
    val isTrusted: Boolean = true,
    val avatarLocalPath: String? = null,
    val avatarSha256: String? = null
) {
    val initials: String
        get() = displayName
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifEmpty { "?" }
}
