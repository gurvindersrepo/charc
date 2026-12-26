package com.campus.charcoal.model

enum class MessageType {
    TEXT,
    IMAGE
}

data class Message(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val text: String,
    val timestampMillis: Long,
    val timeLabel: String,
    val dateGroupLabel: String,
    val isFromMe: Boolean,
    val status: MessageStatus = MessageStatus.SENT,
    val errorReason: String? = null,
    val messageType: MessageType = MessageType.TEXT,
    val imageLocalPath: String? = null,
    val imageMimeType: String? = null,
    val imageSizeBytes: Long? = null,
    val imageSha256: String? = null,
    val replyToMessageId: String? = null,
    val replyToSenderName: String? = null,
    val replyToPreviewText: String? = null,
    val replyToIsImage: Boolean = false,
    val reactions: List<MessageReaction> = emptyList()
) {
    val isImage: Boolean get() = messageType == MessageType.IMAGE
    val hasReply: Boolean get() = !replyToMessageId.isNullOrBlank()
}
