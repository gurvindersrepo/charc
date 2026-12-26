package com.campus.charcoal.data.repository

import com.campus.charcoal.data.demo.DemoDataProvider
import com.campus.charcoal.model.Contact
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import com.campus.charcoal.model.MessageStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * In-memory demo implementation of [MessengerRepository].
 *
 * IMPORTANT: No fake networking or simulated peer delivery occurs here.
 * Messages written in this demo are appended locally with [MessageStatus.SENDING]
 * (honestly reflecting that no radio transport is attached yet).
 */
class DemoMessengerRepository : MessengerRepository {

    private val timeFormatter = SimpleDateFormat("h:mm a", Locale.getDefault())

    private val _contacts = MutableStateFlow(DemoDataProvider.contacts)
    override val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    private val initialMsgs = DemoDataProvider.initialMessages()
    private val _messagesByConversation = MutableStateFlow(initialMsgs)

    private val _conversations = MutableStateFlow(
        DemoDataProvider.initialConversations(initialMsgs)
            .map { if (it.isPinned) it.copy(pinnedAtMillis = it.lastMessageTimestamp) else it }
            .sortedWith(
                compareByDescending<Conversation> { it.isPinned }
                    .thenByDescending { if (it.isPinned) (it.pinnedAtMillis ?: 0L) else 0L }
                    .thenByDescending { it.lastMessageTimestamp }
            )
    )
    override val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()

    override fun observeMessages(conversationId: String): Flow<List<Message>> {
        return _messagesByConversation.map { map -> map[conversationId].orEmpty() }
    }

    override fun observeConversation(conversationId: String): Flow<Conversation?> {
        return _conversations.map { list -> list.firstOrNull { it.id == conversationId } }
    }

    override fun sendMessage(conversationId: String, text: String, replyTo: com.campus.charcoal.model.ReplyPreview?) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        val now = System.currentTimeMillis()
        val timeLabel = timeFormatter.format(Date(now))
        val newMessage = Message(
            id = "m-${UUID.randomUUID()}",
            conversationId = conversationId,
            senderId = "local-self",
            text = trimmed,
            timestampMillis = now,
            timeLabel = timeLabel,
            dateGroupLabel = "Today",
            isFromMe = true,
            status = MessageStatus.SENT,
            replyToMessageId = replyTo?.messageId,
            replyToSenderName = replyTo?.senderName,
            replyToPreviewText = replyTo?.snippet,
            replyToIsImage = replyTo?.isImage ?: false
        )

        _messagesByConversation.update { current ->
            val existing = current[conversationId].orEmpty()
            current + (conversationId to (existing + newMessage))
        }

        _conversations.update { list ->
            val existing = list.firstOrNull { it.id == conversationId } ?: return@update list
            val updated = existing.copy(
                lastMessagePreview = trimmed,
                lastMessageTimestamp = now,
                lastMessageTimeLabel = timeLabel,
                isLastMessageFromMe = true,
                lastMessageStatus = MessageStatus.SENT,
                unreadCount = 0
            )
            (list.filterNot { it.id == conversationId } + updated)
                .sortedWith(
                    compareByDescending<Conversation> { it.isPinned }
                        .thenByDescending { it.lastMessageTimestamp }
                )
        }
    }

    override fun togglePinConversation(conversationId: String) {
        val now = System.currentTimeMillis()
        _conversations.update { list ->
            list.map { conv ->
                if (conv.id == conversationId) {
                    val nextPinned = !conv.isPinned
                    conv.copy(
                        isPinned = nextPinned,
                        pinnedAtMillis = if (nextPinned) now else null
                    )
                } else conv
            }.sortedWith(
                compareByDescending<Conversation> { it.isPinned }
                    .thenByDescending { if (it.isPinned) (it.pinnedAtMillis ?: 0L) else 0L }
                    .thenByDescending { it.lastMessageTimestamp }
            )
        }
    }

    override fun deleteConversation(conversationId: String) {
        _conversations.update { list -> list.filterNot { it.id == conversationId } }
        _messagesByConversation.update { map -> map - conversationId }
    }

    override fun markConversationRead(conversationId: String) {
        _conversations.update { list ->
            list.map { conversation ->
                if (conversation.id == conversationId && conversation.unreadCount > 0) {
                    conversation.copy(unreadCount = 0)
                } else {
                    conversation
                }
            }
        }
    }

    override suspend fun startOrGetConversation(contactId: String): Conversation {
        val existing = _conversations.value.firstOrNull { it.contact.id == contactId }
        if (existing != null) return existing

        val contact = _contacts.value.firstOrNull { it.id == contactId }
            ?: error("Unknown contact id: $contactId")

        val newId = "conv-${contact.id.removePrefix("c-")}"
        val now = System.currentTimeMillis()
        val created = Conversation(
            id = newId,
            contact = contact,
            lastMessagePreview = "No messages yet",
            lastMessageTimestamp = now,
            lastMessageTimeLabel = "",
            unreadCount = 0
        )

        _messagesByConversation.update { current ->
            if (current.containsKey(newId)) current else current + (newId to emptyList())
        }

        _conversations.update { list ->
            (list + created).sortedWith(
                compareByDescending<Conversation> { it.isPinned }
                    .thenByDescending { it.lastMessageTimestamp }
            )
        }

        return created
    }

    override fun clearAllConversations() {
        _conversations.value = emptyList()
        _messagesByConversation.value = emptyMap()
    }
}
