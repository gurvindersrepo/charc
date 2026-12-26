package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val contactId: String,
    val lastMessagePreview: String,
    val lastMessageTimestamp: Long,
    val unreadCount: Int,
    val isLastMessageFromMe: Boolean,
    val lastMessageStatus: String,
    val isPinned: Boolean,
    val pinnedAtMillis: Long? = null
)
