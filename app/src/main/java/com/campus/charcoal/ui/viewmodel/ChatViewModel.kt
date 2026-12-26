package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class ChatUiState(
    val conversation: Conversation? = null,
    val messages: List<Message> = emptyList(),
    val composerText: String = "",
    val emojiBarVisible: Boolean = false
)

class ChatViewModel(
    private val conversationId: String,
    private val messengerRepository: MessengerRepository
) : ViewModel() {

    private val composerText = MutableStateFlow("")
    private val emojiBarVisible = MutableStateFlow(false)

    val uiState: StateFlow<ChatUiState> = combine(
        messengerRepository.observeConversation(conversationId),
        messengerRepository.observeMessages(conversationId),
        composerText,
        emojiBarVisible
    ) { conversation, messages, text, showEmoji ->
        ChatUiState(
            conversation = conversation,
            messages = messages,
            composerText = text,
            emojiBarVisible = showEmoji
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ChatUiState()
    )

    init {
        (messengerRepository as? HybridMessengerRepository)?.setActiveConversation(conversationId)
        messengerRepository.markConversationRead(conversationId)
    }

    override fun onCleared() {
        (messengerRepository as? HybridMessengerRepository)?.setActiveConversation(null)
        super.onCleared()
    }

    fun onComposerTextChange(value: String) {
        composerText.value = value
    }

    fun toggleEmojiBar() {
        emojiBarVisible.value = !emojiBarVisible.value
    }

    fun hideEmojiBar() {
        emojiBarVisible.value = false
    }

    fun sendMessage() {
        val currentText = composerText.value
        if (currentText.isBlank()) return
        messengerRepository.sendMessage(conversationId, currentText)
        composerText.value = ""
        emojiBarVisible.value = false
    }

    fun markRead() {
        messengerRepository.markConversationRead(conversationId)
    }

    companion object {
        fun factory(
            conversationId: String,
            messengerRepository: MessengerRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ChatViewModel(conversationId, messengerRepository) as T
            }
        }
    }
}
