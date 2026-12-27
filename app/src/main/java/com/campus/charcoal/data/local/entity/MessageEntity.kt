package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "messages",
    indices = [Index("conversationId"), Index("timestampMillis")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val senderId: String,
    val text: String,
    val timestampMillis: Long,
    val dateGroupLabel: String,
    val isFromMe: Boolean,
    val status: String,
    val errorReason: String? = null,
    val messageType: String = "TEXT",
    val imageLocalPath: String? = null,
    val imageMimeType: String? = null,
    val imageSizeBytes: Long? = null,
    val imageSha256: String? = null,
    val replyToMessageId: String? = null,
    val replyToSenderName: String? = null,
    val replyToPreviewText: String? = null,
    val replyToIsImage: Boolean = false,
    val senderDisplayName: String? = null,
    val audioDurationMs: Long? = null
)
