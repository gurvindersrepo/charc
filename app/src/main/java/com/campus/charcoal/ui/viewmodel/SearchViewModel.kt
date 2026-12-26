package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.model.Contact
import com.campus.charcoal.model.Conversation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val matchingConversations: List<Conversation> = emptyList(),
    val matchingContacts: List<Contact> = emptyList()
)

class SearchViewModel(
    private val messengerRepository: MessengerRepository
) : ViewModel() {

    private val _query = MutableStateFlow("")

    val uiState: StateFlow<SearchUiState> = combine(
        _query,
        messengerRepository.conversations,
        messengerRepository.contacts
    ) { query, conversations, contacts ->
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            SearchUiState(
                query = query,
                matchingConversations = conversations,
                matchingContacts = emptyList()
            )
        } else {
            val matchedConvs = conversations.filter { conv ->
                conv.contact.displayName.lowercase().contains(q) ||
                    conv.contact.handle.lowercase().contains(q) ||
                    conv.contact.department.lowercase().contains(q) ||
                    conv.lastMessagePreview.lowercase().contains(q)
            }
            val matchedContactIds = matchedConvs.map { it.contact.id }.toSet()
            val matchedContacts = contacts.filter { contact ->
                contact.id !in matchedContactIds && (
                    contact.displayName.lowercase().contains(q) ||
                        contact.handle.lowercase().contains(q) ||
                        contact.department.lowercase().contains(q) ||
                        contact.locationHint.lowercase().contains(q)
                    )
            }
            SearchUiState(
                query = query,
                matchingConversations = matchedConvs,
                matchingContacts = matchedContacts
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SearchUiState()
    )

    fun onQueryChange(value: String) {
        _query.value = value
    }

    fun startOrGetConversation(contactId: String, onReady: (String) -> Unit) {
        viewModelScope.launch {
            val id = messengerRepository.startOrGetConversation(contactId).id
            onReady(id)
        }
    }

    companion object {
        fun factory(messengerRepository: MessengerRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SearchViewModel(messengerRepository) as T
                }
            }
    }
}
