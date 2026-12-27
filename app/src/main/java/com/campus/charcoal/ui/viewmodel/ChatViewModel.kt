package com.campus.charcoal.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.data.transport.OfflineTransport
import com.campus.charcoal.data.transport.TransferProgress
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import com.campus.charcoal.model.ReplyPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn

data class ChatUiState(
    val conversation: Conversation? = null,
    val messages: List<Message> = emptyList(),
    val composerText: String = "",
    val emojiBarVisible: Boolean = false,
    val transferProgress: Map<String, TransferProgress> = emptyMap(),
    val replyTarget: ReplyPreview? = null,
    val transportStatus: TransportStatus = TransportStatus(),
    val isLiveConversation: Boolean = false
)

class ChatViewModel(
    private val conversationId: String,
    private val messengerRepository: MessengerRepository,
    private val transport: OfflineTransport? = null
) : ViewModel() {

    private val composerText = MutableStateFlow("")
    private val emojiBarVisible = MutableStateFlow(false)
    private val replyTarget = MutableStateFlow<ReplyPreview?>(null)
    private val isLive = conversationId.startsWith("conv-peer-") || conversationId.startsWith("conv-group-")

    private val transportStatusFlow = transport?.observeConnectionState() ?: emptyFlow()

    val uiState: StateFlow<ChatUiState> = combine(
        combine(
            messengerRepository.observeConversation(conversationId),
            messengerRepository.observeMessages(conversationId),
            composerText,
            emojiBarVisible
        ) { conversation, messages, text, showEmoji ->
            Triple(conversation to messages, text, showEmoji)
        },
        combine(
            messengerRepository.observeTransferProgress(),
            replyTarget,
            if (transport != null) transport.observeConnectionState() else MutableStateFlow(TransportStatus())
        ) { progress, reply, status ->
            Triple(progress, reply, status)
        }
    ) { (convAndMsgs, text, showEmoji), (progress, reply, status) ->
        ChatUiState(
            conversation = convAndMsgs.first,
            messages = convAndMsgs.second,
            composerText = text,
            emojiBarVisible = showEmoji,
            transferProgress = progress,
            replyTarget = reply,
            transportStatus = status,
            isLiveConversation = isLive
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ChatUiState(isLiveConversation = isLive)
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

    fun startReply(message: Message) {
        val peerName = uiState.value.conversation?.contact?.displayName ?: "Peer"
        replyTarget.value = ReplyPreview(
            messageId = message.id,
            senderName = if (message.isFromMe) "You" else peerName,
            snippet = when {
                message.isImage -> "Photo"
                message.isAudio -> "Voice message"
                else -> message.text.take(90)
            },
            isImage = message.isImage
        )
    }

    fun clearReply() {
        replyTarget.value = null
    }

    fun sendMessage() {
        val currentText = composerText.value
        if (currentText.isBlank()) return
        messengerRepository.sendMessage(conversationId, currentText, replyTarget.value)
        composerText.value = ""
        replyTarget.value = null
        emojiBarVisible.value = false
    }

    fun sendAudio(localPath: String, durationMs: Long) {
        messengerRepository.sendAudio(conversationId, localPath, durationMs, replyTarget.value)
        replyTarget.value = null
    }

    fun sendImage(uri: Uri) {
        messengerRepository.sendImage(conversationId, uri, replyTarget.value)
        replyTarget.value = null
    }

    fun toggleReaction(messageId: String, emoji: String) {
        messengerRepository.toggleReaction(conversationId, messageId, emoji)
    }

    fun cancelTransfer(messageId: String) {
        messengerRepository.cancelTransfer(messageId)
    }

    fun retryMessage(messageId: String) {
        messengerRepository.retryMessage(conversationId, messageId)
    }

    fun reconnectPeer() {
        val peerAddress = uiState.value.conversation?.contact?.handle ?: return
        transport?.connect(peerAddress)
    }

    fun disconnectPeer() {
        transport?.disconnect()
    }

    companion object {
        fun factory(
            conversationId: String,
            messengerRepository: MessengerRepository,
            transport: OfflineTransport? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ChatViewModel(conversationId, messengerRepository, transport) as T
            }
        }
    }
}
