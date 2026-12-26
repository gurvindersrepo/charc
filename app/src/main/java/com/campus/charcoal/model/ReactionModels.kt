package com.campus.charcoal.model

data class MessageReaction(
    val emoji: String,
    val count: Int,
    val isMine: Boolean
)

data class ReplyPreview(
    val messageId: String,
    val senderName: String,
    val snippet: String,
    val isImage: Boolean = false
)
