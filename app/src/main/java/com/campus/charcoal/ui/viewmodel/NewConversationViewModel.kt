package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.Contact
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class NewConversationUiState(
    val query: String = "",
    val nearbyContacts: List<Contact> = emptyList(),
    val otherContacts: List<Contact> = emptyList()
)

class NewConversationViewModel(
    private val messengerRepository: MessengerRepository
) : ViewModel() {

    private val _query = MutableStateFlow("")

    val uiState: StateFlow<NewConversationUiState> = combine(
        _query,
        messengerRepository.contacts
    ) { query, contacts ->
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            contacts
        } else {
            contacts.filter { contact ->
                contact.displayName.lowercase().contains(q) ||
                    contact.handle.lowercase().contains(q) ||
                    contact.department.lowercase().contains(q) ||
                    contact.locationHint.lowercase().contains(q)
            }
        }
        val (nearby, others) = filtered.partition {
            it.connectionState == ConnectionState.DIRECT || it.connectionState == ConnectionState.RELAYED
        }
        NewConversationUiState(
            query = query,
            nearbyContacts = nearby.sortedBy { it.hopCount },
            otherContacts = others.sortedBy { it.displayName }
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NewConversationUiState()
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
                    return NewConversationViewModel(messengerRepository) as T
                }
            }
    }
}
