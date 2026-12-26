package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Local tombstone recording deleted conversations so stale Bluetooth sync or
 * reconnect events cannot resurrect a conversation the user deleted locally.
 */
@Entity(tableName = "deleted_conversations")
data class DeletedConversationEntity(
    @PrimaryKey val conversationId: String,
    val peerId: String,
    val deletedAtMillis: Long
)
