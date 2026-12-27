package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.data.repository.NetworkStatusRepository
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.NetworkInfo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class ConversationsUiState(
    val conversations: List<Conversation> = emptyList(),
    val totalUnread: Int = 0,
    val networkInfo: NetworkInfo = NetworkInfo()
)

class ConversationsViewModel(
    private val messengerRepository: MessengerRepository,
    networkStatusRepository: NetworkStatusRepository
) : ViewModel() {

    val uiState: StateFlow<ConversationsUiState> = messengerRepository.conversations
        .map { list ->
            ConversationsUiState(
                conversations = list,
                totalUnread = list.sumOf { it.unreadCount },
                networkInfo = networkStatusRepository.networkInfo.value
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ConversationsUiState(networkInfo = networkStatusRepository.networkInfo.value)
        )

    fun togglePin(conversationId: String) {
        messengerRepository.togglePinConversation(conversationId)
    }

    fun deleteConversation(conversationId: String) {
        messengerRepository.deleteConversation(conversationId)
    }

    fun deleteConversations(conversationIds: Set<String>) {
        messengerRepository.deleteConversations(conversationIds)
    }

    fun clearAll() {
        messengerRepository.clearAllConversations()
    }

    companion object {
        fun factory(
            messengerRepository: MessengerRepository,
            networkStatusRepository: NetworkStatusRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ConversationsViewModel(messengerRepository, networkStatusRepository) as T
            }
        }
    }
}
