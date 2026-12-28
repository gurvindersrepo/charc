package com.campus.charcoal.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.mesh.MeshNetworkStatus
import com.campus.charcoal.data.mesh.TopologyLinkState
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.data.transport.OfflineTransport
import com.campus.charcoal.data.transport.TransferProgress
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import com.campus.charcoal.model.ReplyPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class ChatPeerConnectionStatus(
    val dotState: ConnectionState = ConnectionState.OFFLINE,
    val statusLabel: String = "Disconnected · Tap to reconnect",
    val sheetBadgeLabel: String = "Disconnected",
    val detailMessage: String = "Currently offline. Tap Reconnect to try Bluetooth.",
    val isConnected: Boolean = false,
    val isConnectedViaWifiDirect: Boolean = false,
    val isConnectedViaBluetooth: Boolean = false,
    val isConnecting: Boolean = false,
    val isRelayed: Boolean = false,
    val hopDistance: Int? = null
)

/**
 * Computes the authoritative live connection status for a 1-to-1 chat peer using actual
 * transport state (Wi-Fi Direct, Bluetooth RFCOMM, and mesh topology) instead of stale DB rows.
 */
fun resolveChatPeerStatus(
    contactHandle: String,
    resolvedNodeId: String? = null,
    resolvedBtAddress: String? = null,
    transportStatus: TransportStatus = TransportStatus(),
    wifiConnectedNodeIds: Set<String> = emptySet(),
    topologyStatus: MeshNetworkStatus = MeshNetworkStatus(),
    connectedBtNodeIds: Set<String> = emptySet()
): ChatPeerConnectionStatus {
    val handle = contactHandle.trim()
    val effectiveNodeId = resolvedNodeId?.takeIf { it.isNotBlank() }
        ?: handle.takeIf { it.startsWith("node-") }
        ?: topologyStatus.connectedPeers.firstOrNull {
            handle.isNotBlank() && it.address.equals(handle, ignoreCase = true)
        }?.nodeId
        ?: topologyStatus.knownPeers.firstOrNull {
            handle.isNotBlank() && it.address.equals(handle, ignoreCase = true)
        }?.nodeId

    val effectiveBtAddress = resolvedBtAddress?.takeIf {
        it.isNotBlank() && !it.startsWith("wifi:") && !it.startsWith("node-")
    } ?: handle.takeIf {
        it.isNotBlank() && !it.startsWith("wifi:") && !it.startsWith("node-")
    } ?: topologyStatus.connectedPeers.firstOrNull {
        effectiveNodeId != null &&
            it.nodeId == effectiveNodeId &&
            !it.address.isNullOrBlank() &&
            !it.address.startsWith("wifi:")
    }?.address

    val isWifiConnected = (effectiveNodeId != null && effectiveNodeId in wifiConnectedNodeIds) ||
        (handle.isNotBlank() && handle in wifiConnectedNodeIds)

    val isBtConnected = transportStatus.connectedPeers.any { peer ->
        (effectiveBtAddress != null && peer.address.equals(effectiveBtAddress, ignoreCase = true)) ||
            (handle.isNotBlank() && peer.address.equals(handle, ignoreCase = true))
    } || (effectiveNodeId != null && effectiveNodeId in connectedBtNodeIds)

    val isConnecting = !isWifiConnected && !isBtConnected &&
        transportStatus.connectingPeerAddresses.any { addr ->
            (effectiveBtAddress != null && addr.equals(effectiveBtAddress, ignoreCase = true)) ||
                (handle.isNotBlank() && addr.equals(handle, ignoreCase = true))
        }

    val relayedPeer = if (!isWifiConnected && !isBtConnected && !isConnecting) {
        topologyStatus.knownPeers.firstOrNull { peer ->
            val matches = (effectiveNodeId != null && peer.nodeId == effectiveNodeId) ||
                (handle.isNotBlank() && peer.address.equals(handle, ignoreCase = true))
            matches &&
                peer.linkState == TopologyLinkState.REACHABLE_VIA_RELAY &&
                peer.viaPeerId != null &&
                topologyStatus.connectedPeers.any { it.nodeId == peer.viaPeerId } &&
                peer.hopDistance in 1..100
        }
    } else {
        null
    }

    return when {
        isWifiConnected -> ChatPeerConnectionStatus(
            dotState = ConnectionState.DIRECT,
            statusLabel = "Connected via Wi-Fi Direct",
            sheetBadgeLabel = "Connected via Wi-Fi Direct",
            detailMessage = if (isBtConnected) {
                "Connected over Wi-Fi Direct (TCP) and Bluetooth. Using Wi-Fi Direct."
            } else {
                "Connected directly over Wi-Fi Direct (TCP)."
            },
            isConnected = true,
            isConnectedViaWifiDirect = true,
            isConnectedViaBluetooth = isBtConnected
        )
        isBtConnected -> ChatPeerConnectionStatus(
            dotState = ConnectionState.DIRECT,
            statusLabel = "Connected · Tap for details",
            sheetBadgeLabel = "Connected",
            detailMessage = "Connected directly over Bluetooth.",
            isConnected = true,
            isConnectedViaBluetooth = true
        )
        isConnecting -> ChatPeerConnectionStatus(
            dotState = ConnectionState.SEARCHING,
            statusLabel = "Connecting…",
            sheetBadgeLabel = "Connecting",
            detailMessage = "Establishing Bluetooth connection…",
            isConnecting = true
        )
        relayedPeer != null -> {
            val hops = relayedPeer.hopDistance
            val hopText = if (hops == 1) "1 hop" else "$hops hops"
            ChatPeerConnectionStatus(
                dotState = ConnectionState.RELAYED,
                statusLabel = "Via relay ($hopText)",
                sheetBadgeLabel = "Via relay",
                detailMessage = "Reachable via mesh relay ($hopText).",
                isRelayed = true,
                hopDistance = hops
            )
        }
        else -> ChatPeerConnectionStatus()
    }
}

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

    fun reconnectPeer(resolvedAddress: String? = null) {
        val peerAddress = resolvedAddress?.takeIf { it.isNotBlank() }
            ?: uiState.value.conversation?.contact?.handle
            ?: return
        transport?.connect(peerAddress)
    }

    fun disconnectPeer() {
        val peerId = uiState.value.conversation?.contact?.handle ?: return
        transport?.disconnectPeer(peerId)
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
