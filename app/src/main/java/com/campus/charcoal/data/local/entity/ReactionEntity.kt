package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "reactions",
    primaryKeys = ["messageId", "senderId"],
    indices = [Index("messageId")]
)
data class ReactionEntity(
    val messageId: String,
    val senderId: String,
    val emoji: String,
    val timestampMillis: Long,
    val isMine: Boolean,
    val eventId: String = ""
)
