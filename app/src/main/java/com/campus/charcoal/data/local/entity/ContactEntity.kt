package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "contacts")
data class ContactEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val handle: String,
    val department: String,
    val locationHint: String,
    val connectionState: String,
    val lastSeenLabel: String,
    val avatarColorIndex: Int,
    val hopCount: Int,
    val isTrusted: Boolean,
    val avatarLocalPath: String? = null,
    val avatarSha256: String? = null
)
