package com.campus.charcoal.data.repository

import com.campus.charcoal.data.local.CharcoalDatabase
import com.campus.charcoal.data.local.entity.ContactEntity
import com.campus.charcoal.data.local.entity.ConversationEntity
import com.campus.charcoal.data.local.entity.MessageEntity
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Room-backed repository for real direct 1-to-1 offline messaging combined with
 * the existing sample data ([DemoMessengerRepository]).
 *
 * - All real peer contacts, conversations, and messages are persisted in SQLite via Room
 *   and restored automatically after app restarts.
 * - Duplicate messages are prevented at the SQLite layer via primary key + IGNORE strategy.
 * - Outgoing messages follow the strict state lifecycle:
 *   [MessageStatus.PENDING] (saved locally before transmit)
 *     -> [MessageStatus.SENDING] (writing to socket)
 *     -> [MessageStatus.SENT] (local socket flush succeeded, awaiting ACK)
 *     -> [MessageStatus.DELIVERED] (receiver explicitly returned ACK)
 *     or [MessageStatus.FAILED] (write error, disconnected, timeout, or interrupted by restart).
 */
class HybridMessengerRepository(
    private val database: CharcoalDatabase,
    private val demoRepository: DemoMessengerRepository,
    private val transport: OfflineTransport,
    private val preferencesRepository: PreferencesRepository
) : MessengerRepository {

    private val contactDao = database.contactDao()
    private val conversationDao = database.conversationDao()
    private val messageDao = database.messageDao()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeConversationId: String? = null

    private val liveContactsFlow: Flow<List<Contact>> = contactDao.observeAll().map { entities ->
        entities.map { it.toDomain() }
    }

    private val liveConversationsFlow: Flow<List<Conversation>> = combine(
        conversationDao.observeAll(),
        contactDao.observeAll()
    ) { convEntities, contactEntities ->
        val contactMap = contactEntities.associateBy { it.id }
        convEntities.mapNotNull { conv ->
            val contact = contactMap[conv.contactId]?.toDomain() ?: return@mapNotNull null
            conv.toDomain(contact)
        }
    }

    override val contacts: Flow<List<Contact>> = combine(
        liveContactsFlow,
        demoRepository.contacts
    ) { live, demo ->
        live + demo
    }

    override val conversations: Flow<List<Conversation>> = combine(
        liveConversationsFlow,
        demoRepository.conversations
    ) { live, demo ->
        (live + demo).sortedWith(
            compareByDescending<Conversation> { it.isPinned }
                .thenByDescending { it.lastMessageTimestamp }
        )
    }

    init {
        scope.launch {
            runCatching {
                // Reconcile any messages interrupted when the app was closed mid-send
                messageDao.reconcileInFlightMessages(
                    inFlightStatuses = listOf(
                        MessageStatus.PENDING.name,
                        MessageStatus.SENDING.name
                    ),
                    failedStatus = MessageStatus.FAILED.name
                )
                // Persisted peers start offline until a real Bluetooth link is re-established
                contactDao.markAllConnectionState(
                    state = ConnectionState.OFFLINE.name,
                    lastSeen = "Offline"
                )
            }
        }

        scope.launch {
            transport.observeConnectionState().collect { status ->
                val connected = status.connectedPeer
                if (connected != null && status.state == PeerConnectionState.CONNECTED) {
                    ensureLivePeerConversation(connected, ConnectionState.DIRECT)
                } else {
                    contactDao.markAllConnectionState(
                        state = ConnectionState.OFFLINE.name,
                        lastSeen = "Disconnected"
                    )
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
        val connectionState = if (peer.state == PeerConnectionState.CONNECTED) {
            ConnectionState.DIRECT
        } else {
            ConnectionState.OFFLINE
        }
        runBlocking(Dispatchers.IO) {
            ensureLivePeerConversation(peer, connectionState)
        }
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

    private suspend fun ensureLivePeerConversation(
        peer: DiscoveredPeer,
        connectionState: ConnectionState
    ) {
        val contactId = liveContactIdFor(peer.address)
        val conversationId = liveConversationIdFor(peer.address)

        val contactEntity = ContactEntity(
            id = contactId,
            displayName = peer.name,
            handle = peer.address,
            department = "Direct Bluetooth peer",
            locationHint = if (peer.isBonded) "Paired nearby" else "Nearby",
            connectionState = connectionState.name,
            lastSeenLabel = if (connectionState == ConnectionState.DIRECT) "Connected now" else "Offline",
            avatarColorIndex = kotlin.math.abs(peer.address.hashCode()) % 8,
            hopCount = if (connectionState == ConnectionState.DIRECT) 1 else 0,
            isTrusted = true
        )
        contactDao.upsert(contactEntity)

        if (conversationDao.getById(conversationId) == null) {
            conversationDao.upsert(
                ConversationEntity(
                    id = conversationId,
                    contactId = contactId,
                    lastMessagePreview = "Connected directly · ready to chat",
                    lastMessageTimestamp = System.currentTimeMillis(),
                    unreadCount = 0,
                    isLastMessageFromMe = false,
                    lastMessageStatus = MessageStatus.SENT.name,
                    isPinned = true
                )
            )
        }
    }

    /**
     * Generates a strictly monotonic local timestamp for a conversation so that
     * clock skew between two physical phones never interleaves newer messages
     * into the middle of older history.
     */
    private suspend fun nextLocalTimestamp(conversationId: String): Long {
        val now = System.currentTimeMillis()
        val last = messageDao.getMaxTimestampForConversation(conversationId) ?: 0L
        return if (now > last) now else last + 1L
    }

    private suspend fun handleIncomingMessage(incoming: TransportMessage) {
        val conversationId = liveConversationIdFor(incoming.senderId)
        val peer = DiscoveredPeer(
            id = incoming.senderId,
            name = incoming.senderName,
            address = incoming.senderId,
            state = PeerConnectionState.CONNECTED
        )
        ensureLivePeerConversation(peer, ConnectionState.DIRECT)

        val localTimestamp = nextLocalTimestamp(conversationId)
        val entity = MessageEntity(
            id = incoming.id,
            conversationId = conversationId,
            senderId = incoming.senderId,
            text = incoming.text,
            timestampMillis = localTimestamp,
            dateGroupLabel = formatDateGroup(localTimestamp),
            isFromMe = false,
            status = MessageStatus.DELIVERED.name
        )

        // SQLite IGNORE prevents duplicate messages even if the same packet arrives twice
        val rowId = messageDao.insertIgnore(entity)
        if (rowId == -1L) return

        val isOpen = activeConversationId == conversationId
        conversationDao.updateLatestMessage(
            conversationId = conversationId,
            preview = incoming.text,
            timestamp = localTimestamp,
            isFromMe = false,
            status = MessageStatus.DELIVERED.name,
            incrementUnread = !isOpen
        )
    }

    override fun observeMessages(conversationId: String): Flow<List<Message>> {
        return if (isLiveConversation(conversationId)) {
            messageDao.observeForConversation(conversationId).map { entities ->
                entities.map { it.toDomain() }
            }
        } else {
            demoRepository.observeMessages(conversationId)
        }
    }

    override fun observeConversation(conversationId: String): Flow<Conversation?> {
        return if (isLiveConversation(conversationId)) {
            liveConversationsFlow.map { list -> list.firstOrNull { it.id == conversationId } }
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

        val messageId = "bt-${UUID.randomUUID()}"
        val localName = preferencesRepository.userProfile.value.displayName
            .ifBlank { "Charcoal peer" }

        scope.launch {
            val localTimestamp = nextLocalTimestamp(conversationId)
            val pendingEntity = MessageEntity(
                id = messageId,
                conversationId = conversationId,
                senderId = "local-self",
                text = trimmed,
                timestampMillis = localTimestamp,
                dateGroupLabel = formatDateGroup(localTimestamp),
                isFromMe = true,
                status = MessageStatus.PENDING.name
            )

            val transportMsg = TransportMessage(
                id = messageId,
                senderId = "local-self",
                senderName = localName,
                text = trimmed,
                timestampMillis = localTimestamp
            )

            // 1. Persist locally as PENDING BEFORE attempting transmission
            val insertedRow = messageDao.insertIgnore(pendingEntity)
            if (insertedRow == -1L) return@launch

            conversationDao.updateLatestMessage(
                conversationId = conversationId,
                preview = trimmed,
                timestamp = localTimestamp,
                isFromMe = true,
                status = MessageStatus.PENDING.name,
                incrementUnread = false
            )

            // 2. Transition to SENDING right before socket write
            updateMessageAndPreviewStatus(
                conversationId = conversationId,
                messageId = messageId,
                expectedTimestamp = localTimestamp,
                status = MessageStatus.SENDING
            )

            // 3. Transmit over transport; move to SENT on local flush, DELIVERED only on peer ACK
            val result = transport.sendMessage(
                message = transportMsg,
                onLocalSent = { id ->
                    scope.launch {
                        updateMessageAndPreviewStatus(
                            conversationId = conversationId,
                            messageId = id,
                            expectedTimestamp = localTimestamp,
                            status = MessageStatus.SENT
                        )
                    }
                }
            )

            val finalStatus = when (result) {
                is SendResult.Delivered -> MessageStatus.DELIVERED
                is SendResult.Failed -> MessageStatus.FAILED
            }

            updateMessageAndPreviewStatus(
                conversationId = conversationId,
                messageId = messageId,
                expectedTimestamp = localTimestamp,
                status = finalStatus
            )
        }
    }

    private suspend fun updateMessageAndPreviewStatus(
        conversationId: String,
        messageId: String,
        expectedTimestamp: Long,
        status: MessageStatus
    ) {
        messageDao.updateStatus(messageId, status.name)
        conversationDao.updateLatestMessageStatusIfMatches(
            conversationId = conversationId,
            expectedTimestamp = expectedTimestamp,
            status = status.name
        )
    }

    override fun markConversationRead(conversationId: String) {
        if (isLiveConversation(conversationId)) {
            scope.launch {
                conversationDao.clearUnread(conversationId)
            }
        } else {
            demoRepository.markConversationRead(conversationId)
        }
    }

    override fun startOrGetConversation(contactId: String): Conversation {
        val liveExisting = runBlocking(Dispatchers.IO) {
            val conv = conversationDao.getById("conv-$contactId")
            val contact = contactDao.getById(contactId)?.toDomain()
            if (conv != null && contact != null) conv.toDomain(contact) else null
        }
        if (liveExisting != null) return liveExisting
        return demoRepository.startOrGetConversation(contactId)
    }

    override fun clearAllConversations() {
        scope.launch {
            messageDao.deleteAll()
            conversationDao.deleteAll()
        }
        demoRepository.clearAllConversations()
    }

    private fun isLiveConversation(conversationId: String): Boolean {
        return conversationId.startsWith("conv-peer-")
    }

    private fun ContactEntity.toDomain(): Contact {
        return Contact(
            id = id,
            displayName = displayName,
            handle = handle,
            department = department,
            locationHint = locationHint,
            connectionState = runCatching { ConnectionState.valueOf(connectionState) }
                .getOrDefault(ConnectionState.OFFLINE),
            lastSeenLabel = lastSeenLabel,
            avatarColorIndex = avatarColorIndex,
            hopCount = hopCount,
            isTrusted = isTrusted
        )
    }

    private fun ConversationEntity.toDomain(contact: Contact): Conversation {
        return Conversation(
            id = id,
            contact = contact,
            lastMessagePreview = lastMessagePreview,
            lastMessageTimestamp = lastMessageTimestamp,
            lastMessageTimeLabel = formatTime(lastMessageTimestamp),
            unreadCount = unreadCount,
            isLastMessageFromMe = isLastMessageFromMe,
            lastMessageStatus = runCatching { MessageStatus.valueOf(lastMessageStatus) }
                .getOrDefault(MessageStatus.SENT),
            isPinned = isPinned
        )
    }

    private fun MessageEntity.toDomain(): Message {
        return Message(
            id = id,
            conversationId = conversationId,
            senderId = senderId,
            text = text,
            timestampMillis = timestampMillis,
            timeLabel = formatTime(timestampMillis),
            dateGroupLabel = formatDateGroup(timestampMillis),
            isFromMe = isFromMe,
            status = runCatching { MessageStatus.valueOf(status) }
                .getOrDefault(MessageStatus.FAILED)
        )
    }

    private fun formatTime(timestampMillis: Long): String {
        val formatter = SimpleDateFormat("h:mm a", Locale.getDefault())
        return formatter.format(Date(timestampMillis))
    }

    private fun formatDateGroup(timestampMillis: Long): String {
        val msgCal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val today = Calendar.getInstance()
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }

        return when {
            msgCal.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
                msgCal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR) -> "Today"
            msgCal.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) &&
                msgCal.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR) -> "Yesterday"
            else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestampMillis))
        }
    }
}
