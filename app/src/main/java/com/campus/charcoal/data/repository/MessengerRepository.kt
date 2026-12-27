package com.campus.charcoal.data.repository

import android.net.Uri
import com.campus.charcoal.data.transport.TransferProgress
import com.campus.charcoal.model.Contact
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import com.campus.charcoal.model.ReplyPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

interface MessengerRepository {
    val conversations: Flow<List<Conversation>>
    val contacts: Flow<List<Contact>>

    fun observeMessages(conversationId: String): Flow<List<Message>>
    fun observeConversation(conversationId: String): Flow<Conversation?>
    fun observeTransferProgress(): Flow<Map<String, TransferProgress>> = emptyFlow()

    fun sendMessage(conversationId: String, text: String, replyTo: ReplyPreview? = null)
    fun sendImage(conversationId: String, imageUri: Uri, replyTo: ReplyPreview? = null) {}
    fun toggleReaction(conversationId: String, messageId: String, emoji: String) {}
    fun cancelTransfer(messageId: String) {}
    fun retryMessage(conversationId: String, messageId: String) {}
    fun togglePinConversation(conversationId: String) {}
    fun deleteConversation(conversationId: String) {}
    fun deleteConversations(conversationIds: Set<String>) {
        conversationIds.forEach { deleteConversation(it) }
    }
    fun sendAudio(conversationId: String, localPath: String, durationMs: Long, replyTo: ReplyPreview? = null) {}
    fun markConversationRead(conversationId: String)
    suspend fun startOrGetConversation(contactId: String): Conversation
    fun clearAllConversations()
}
