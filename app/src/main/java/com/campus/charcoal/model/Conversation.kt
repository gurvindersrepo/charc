package com.campus.charcoal.model

data class Conversation(
    val id: String,
    val contact: Contact,
    val lastMessagePreview: String,
    val lastMessageTimestamp: Long,
    val lastMessageTimeLabel: String,
    val unreadCount: Int = 0,
    val isLastMessageFromMe: Boolean = false,
    val lastMessageStatus: MessageStatus = MessageStatus.SENT,
    val isPinned: Boolean = false,
    val pinnedAtMillis: Long? = null,
    val isGroup: Boolean = false,
    val groupId: String? = null,
    val memberCount: Int = 0
)
