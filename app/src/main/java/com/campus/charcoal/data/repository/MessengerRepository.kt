package com.campus.charcoal.data.repository

import com.campus.charcoal.model.Contact
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import kotlinx.coroutines.flow.Flow

interface MessengerRepository {
    val conversations: Flow<List<Conversation>>
    val contacts: Flow<List<Contact>>

    fun observeMessages(conversationId: String): Flow<List<Message>>
    fun observeConversation(conversationId: String): Flow<Conversation?>

    fun sendMessage(conversationId: String, text: String)
    fun markConversationRead(conversationId: String)
    fun startOrGetConversation(contactId: String): Conversation
    fun clearAllConversations()
}
