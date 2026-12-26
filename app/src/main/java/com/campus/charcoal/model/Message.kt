package com.campus.charcoal.model

data class Message(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val text: String,
    val timestampMillis: Long,
    val timeLabel: String,
    val dateGroupLabel: String,
    val isFromMe: Boolean,
    val status: MessageStatus = MessageStatus.SENT
)
