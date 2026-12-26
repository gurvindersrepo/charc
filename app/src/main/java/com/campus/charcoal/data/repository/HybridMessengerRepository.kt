package com.campus.charcoal.data.repository

import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.OfflineTransport
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.SendResult
import com.campus.charcoal.data.transport.TransportMessage
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.Contact
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import com.campus.charcoal.model.MessageStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Combines real direct 1-to-1 offline messaging ([OfflineTransport]) with the existing
 * local sample data ([DemoMessengerRepository]).
 *
 * - Real Bluetooth peer conversations use IDs prefixed with `conv-peer-`.
 * - Outbound messages in live peer conversations start as [MessageStatus.SENDING] (Pending),
 *   move to [MessageStatus.SENT] (Sent to peer) ONLY after the receiver sends back an explicit ACK,
 *   or move to [MessageStatus.FAILED] (Delivery failed) on disconnect, write error, or timeout.
 * - Demo conversations remain strictly local with no fake remote delivery.
 */
class HybridMessengerRepository(
    private val demoRepository: DemoMessengerRepository,
    private val transport: OfflineTransport,
    private val preferencesRepository: PreferencesRepository
) : MessengerRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timeFormatter = SimpleDateFormat("h:mm a", Locale.getDefault())

    private val _liveContacts = MutableStateFlow<List<Contact>>(emptyList())
    private val _liveConversations = MutableStateFlow<List<Conversation>>(emptyList())
    private val _liveMessages = MutableStateFlow<Map<String, List<Message>>>(emptyMap())
    private val seenLiveMessageIds = HashSet<String>()

    @Volatile
    private var activeConversationId: String? = null

    override val contacts: Flow<List<Contact>> = combine(
        _liveContacts,
        demoRepository.contacts
    ) { live, demo ->
        live + demo
    }

    override val conversations: Flow<List<Conversation>> = combine(
        _liveConversations,
        demoRepository.conversations
    ) { live, demo ->
        (live + demo).sortedWith(
            compareByDescending<Conversation> { it.isPinned }
                .thenByDescending { it.lastMessageTimestamp }
        )
    }

    init {
        scope.launch {
            transport.observeConnectionState().collect { status ->
                val connected = status.connectedPeer
                if (connected != null && status.state == PeerConnectionState.CONNECTED) {
                    ensureLivePeerConversation(connected, ConnectionState.DIRECT)
                } else {
                    markAllLivePeersOffline()
                }
            }
        }

        scope.launch {
            transport.observeIncomingMessages().collect { incoming ->
                handleIncomingMessage(incoming)
            }
        }
    }

    fun setActiveConversation(conversationId: String?) {
        activeConversationId = conversationId
        if (conversationId != null) {
            markConversationRead(conversationId)
        }
    }

    fun getOrCreateLiveConversationId(peer: DiscoveredPeer): String {
        ensureLivePeerConversation(peer, if (peer.state == PeerConnectionState.CONNECTED) ConnectionState.DIRECT else ConnectionState.OFFLINE)
        return liveConversationIdFor(peer.address)
    }

    private fun liveConversationIdFor(address: String): String {
        val sanitized = address.replace(":", "").lowercase(Locale.US)
        return "conv-peer-$sanitized"
    }

    private fun liveContactIdFor(address: String): String {
        val sanitized = address.replace(":", "").lowercase(Locale.US)
        return "peer-$sanitized"
    }

    private fun ensureLivePeerConversation(
        peer: DiscoveredPeer,
        connectionState: ConnectionState
    ) {
        val contactId = liveContactIdFor(peer.address)
        val conversationId = liveConversationIdFor(peer.address)
        val now = System.currentTimeMillis()

        val contact = Contact(
            id = contactId,
            displayName = peer.name,
            handle = peer.address,
            department = "Direct Bluetooth peer",
            locationHint = if (peer.isBonded) "Paired nearby" else "Nearby",
            connectionState = connectionState,
            lastSeenLabel = if (connectionState == ConnectionState.DIRECT) "Connected now" else "Offline",
            avatarColorIndex = kotlin.math.abs(peer.address.hashCode()) % 8,
            hopCount = if (connectionState == ConnectionState.DIRECT) 1 else 0
        )

        _liveContacts.update { list ->
            val without = list.filterNot { it.id == contactId }
            listOf(contact) + without
        }

        _liveConversations.update { list ->
            val existing = list.firstOrNull { it.id == conversationId }
            if (existing != null) {
                list.map { if (it.id == conversationId) it.copy(contact = contact, isPinned = true) else it }
            } else {
                listOf(
                    Conversation(
                        id = conversationId,
                        contact = contact,
                        lastMessagePreview = "Connected directly · ready to chat",
                        lastMessageTimestamp = now,
                        lastMessageTimeLabel = timeFormatter.format(Date(now)),
                        unreadCount = 0,
                        isPinned = true
                    )
                ) + list
            }
        }
    }

    private fun markAllLivePeersOffline() {
        _liveContacts.update { list ->
            list.map { it.copy(connectionState = ConnectionState.OFFLINE, lastSeenLabel = "Disconnected", hopCount = 0) }
        }
        _liveConversations.update { list ->
            list.map {
                it.copy(
                    contact = it.contact.copy(
                        connectionState = ConnectionState.OFFLINE,
                        lastSeenLabel = "Disconnected",
                        hopCount = 0
                    )
                )
            }
        }
    }

    private fun handleIncomingMessage(incoming: TransportMessage) {
        synchronized(seenLiveMessageIds) {
            if (!seenLiveMessageIds.add(incoming.id)) return
        }

        val conversationId = liveConversationIdFor(incoming.senderId)
        val peer = DiscoveredPeer(
            id = incoming.senderId,
            name = incoming.senderName,
            address = incoming.senderId,
            state = PeerConnectionState.CONNECTED
        )
        ensureLivePeerConversation(peer, ConnectionState.DIRECT)

        val timeLabel = timeFormatter.format(Date(incoming.timestampMillis))
        val message = Message(
            id = incoming.id,
            conversationId = conversationId,
            senderId = incoming.senderId,
            text = incoming.text,
            timestampMillis = incoming.timestampMillis,
            timeLabel = timeLabel,
            dateGroupLabel = "Today",
            isFromMe = false,
            status = MessageStatus.SENT
        )

        _liveMessages.update { current ->
            val existing = current[conversationId].orEmpty()
            if (existing.any { it.id == message.id }) current
            else current + (conversationId to (existing + message))
        }

        val isOpen = activeConversationId == conversationId
        _liveConversations.update { list ->
            list.map { conv ->
                if (conv.id == conversationId) {
                    conv.copy(
                        lastMessagePreview = incoming.text,
                        lastMessageTimestamp = incoming.timestampMillis,
                        lastMessageTimeLabel = timeLabel,
                        isLastMessageFromMe = false,
                        unreadCount = if (isOpen) 0 else conv.unreadCount + 1
                    )
                } else {
                    conv
                }
            }
        }
    }

    override fun observeMessages(conversationId: String): Flow<List<Message>> {
        return if (isLiveConversation(conversationId)) {
            _liveMessages.map { it[conversationId].orEmpty() }
        } else {
            demoRepository.observeMessages(conversationId)
        }
    }

    override fun observeConversation(conversationId: String): Flow<Conversation?> {
        return if (isLiveConversation(conversationId)) {
            _liveConversations.map { list -> list.firstOrNull { it.id == conversationId } }
        } else {
            demoRepository.observeConversation(conversationId)
        }
    }

    override fun sendMessage(conversationId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        if (!isLiveConversation(conversationId)) {
            demoRepository.sendMessage(conversationId, trimmed)
            return
        }

        val now = System.currentTimeMillis()
        val timeLabel = timeFormatter.format(Date(now))
        val messageId = "bt-${UUID.randomUUID()}"
        val pendingMessage = Message(
            id = messageId,
            conversationId = conversationId,
            senderId = "local-self",
            text = trimmed,
            timestampMillis = now,
            timeLabel = timeLabel,
            dateGroupLabel = "Today",
            isFromMe = true,
            status = MessageStatus.SENDING // Pending until peer ACKs
        )

        synchronized(seenLiveMessageIds) {
            seenLiveMessageIds.add(messageId)
        }

        _liveMessages.update { current ->
            val existing = current[conversationId].orEmpty()
            current + (conversationId to (existing + pendingMessage))
        }

        updateLiveConversationPreview(
            conversationId = conversationId,
            text = trimmed,
            timestamp = now,
            timeLabel = timeLabel,
            status = MessageStatus.SENDING
        )

        val localName = preferencesRepository.userProfile.value.displayName
            .ifBlank { "Charcoal peer" }

        val transportMsg = TransportMessage(
            id = messageId,
            senderId = "local-self",
            senderName = localName,
            text = trimmed,
            timestampMillis = now
        )

        scope.launch {
            val result = transport.sendMessage(transportMsg)
            val finalStatus = when (result) {
                is SendResult.SentToPeer -> MessageStatus.SENT
                is SendResult.Failed -> MessageStatus.FAILED
            }

            _liveMessages.update { current ->
                val list = current[conversationId].orEmpty()
                current + (conversationId to list.map { msg ->
                    if (msg.id == messageId) msg.copy(status = finalStatus) else msg
                })
            }

            _liveConversations.update { list ->
                list.map { conv ->
                    if (conv.id == conversationId && conv.isLastMessageFromMe && conv.lastMessageTimestamp == now) {
                        conv.copy(lastMessageStatus = finalStatus)
                    } else {
                        conv
                    }
                }
            }
        }
    }

    private fun updateLiveConversationPreview(
        conversationId: String,
        text: String,
        timestamp: Long,
        timeLabel: String,
        status: MessageStatus
    ) {
        _liveConversations.update { list ->
            list.map { conv ->
                if (conv.id == conversationId) {
                    conv.copy(
                        lastMessagePreview = text,
                        lastMessageTimestamp = timestamp,
                        lastMessageTimeLabel = timeLabel,
                        isLastMessageFromMe = true,
                        lastMessageStatus = status,
                        unreadCount = 0
                    )
                } else {
                    conv
                }
            }
        }
    }

    override fun markConversationRead(conversationId: String) {
        if (isLiveConversation(conversationId)) {
            _liveConversations.update { list ->
                list.map { if (it.id == conversationId) it.copy(unreadCount = 0) else it }
            }
        } else {
            demoRepository.markConversationRead(conversationId)
        }
    }

    override fun startOrGetConversation(contactId: String): Conversation {
        val liveExisting = _liveConversations.value.firstOrNull { it.contact.id == contactId }
        if (liveExisting != null) return liveExisting
        return demoRepository.startOrGetConversation(contactId)
    }

    override fun clearAllConversations() {
        _liveConversations.value = emptyList()
        _liveMessages.value = emptyMap()
        demoRepository.clearAllConversations()
    }

    private fun isLiveConversation(conversationId: String): Boolean {
        return conversationId.startsWith("conv-peer-")
    }
}
