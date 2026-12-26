package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "outbox_events",
    indices = [Index("peerId"), Index("conversationId"), Index("status")]
)
data class OutboxEventEntity(
    @PrimaryKey val eventId: String,
    val conversationId: String,
    val peerId: String,
    val eventType: String, // "TEXT", "IMAGE", "REACTION"
    val payloadJson: String,
    val status: String, // "QUEUED", "SENDING", "ACKNOWLEDGED", "FAILED"
    val retryCount: Int = 0,
    val maxRetries: Int = 3,
    val lastError: String? = null,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)
