package com.campus.charcoal.data.repository

import android.net.Uri
import androidx.room.withTransaction
import com.campus.charcoal.data.local.CharcoalDatabase
import com.campus.charcoal.data.local.dao.ContactDao
import com.campus.charcoal.data.local.dao.ConversationDao
import com.campus.charcoal.data.local.dao.DeletedConversationDao
import com.campus.charcoal.data.local.dao.MessageDao
import com.campus.charcoal.data.local.dao.OutboxDao
import com.campus.charcoal.data.local.dao.ReactionDao
import com.campus.charcoal.data.local.entity.ContactEntity
import com.campus.charcoal.data.local.entity.ConversationEntity
import com.campus.charcoal.data.local.entity.DeletedConversationEntity
import com.campus.charcoal.data.local.entity.MessageEntity
import com.campus.charcoal.data.local.entity.OutboxEventEntity
import com.campus.charcoal.data.local.entity.ReactionEntity
import com.campus.charcoal.data.mesh.MeshDeliveryState
import com.campus.charcoal.data.mesh.MeshJson
import com.campus.charcoal.data.mesh.MeshPayloadType
import com.campus.charcoal.data.mesh.MeshRelayEngine
import com.campus.charcoal.data.storage.ImageStorageHelper
import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.IncomingPersistResult
import com.campus.charcoal.data.transport.OfflineTransport
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.SendResult
import com.campus.charcoal.data.transport.TransferProgress
import com.campus.charcoal.data.transport.TransportAvatarMeta
import com.campus.charcoal.data.transport.TransportAvatarReceived
import com.campus.charcoal.data.transport.TransportImageMessage
import com.campus.charcoal.data.transport.TransportMessage
import com.campus.charcoal.data.transport.TransportReaction
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.Contact
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import com.campus.charcoal.model.MessageReaction
import com.campus.charcoal.model.MessageStatus
import com.campus.charcoal.model.MessageType
import com.campus.charcoal.model.ReplyPreview
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Room-backed repository for real direct 1-to-1 offline messaging, durable outbox,
 * reaction ACK & stale protection, cached avatar sync, pin/unpin, and safe local deletion.
 */
class HybridMessengerRepository(
    private val contactDao: ContactDao,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val reactionDao: ReactionDao,
    private val outboxDao: OutboxDao,
    private val deletedConversationDao: DeletedConversationDao,
    private val demoRepository: DemoMessengerRepository,
    private val transport: OfflineTransport,
    private val preferencesRepository: PreferencesRepository,
    private val imageStorage: ImageStorageHelper? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val transactionRunner: suspend (suspend () -> Unit) -> Unit = { block -> block() }
) : MessengerRepository {

    constructor(
        database: CharcoalDatabase,
        demoRepository: DemoMessengerRepository,
        transport: OfflineTransport,
        preferencesRepository: PreferencesRepository,
        imageStorage: ImageStorageHelper? = null
    ) : this(
        contactDao = database.contactDao(),
        conversationDao = database.conversationDao(),
        messageDao = database.messageDao(),
        reactionDao = database.reactionDao(),
        outboxDao = database.outboxDao(),
        deletedConversationDao = database.deletedConversationDao(),
        demoRepository = demoRepository,
        transport = transport,
        preferencesRepository = preferencesRepository,
        imageStorage = imageStorage,
        transactionRunner = { block ->
            database.withTransaction { block() }
        }
    )

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    @Volatile
    private var activeConversationId: String? = null

    @Volatile
    private var meshRelayEngine: MeshRelayEngine? = null

    fun attachMeshRelayEngine(engine: MeshRelayEngine) {
        meshRelayEngine = engine
    }

    suspend fun getOrCreateRelayedConversationId(
        nodeId: String,
        displayName: String,
        hopDistance: Int
    ): String = withContext(ioDispatcher) {
        val peer = DiscoveredPeer(
            id = nodeId,
            name = displayName.ifBlank { nodeId },
            address = nodeId,
            state = PeerConnectionState.AVAILABLE
        )
        val contactId = liveContactIdFor(nodeId)
        val conversationId = liveConversationIdFor(nodeId)
        deletedConversationDao.delete(conversationId)
        val existingContact = contactDao.getById(contactId)
        contactDao.upsert(
            ContactEntity(
                id = contactId,
                displayName = peer.name,
                handle = nodeId,
                department = "Mesh peer ($hopDistance hops)",
                locationHint = "Via relay",
                connectionState = ConnectionState.RELAYED.name,
                lastSeenLabel = "Via relay ($hopDistance hops)",
                avatarColorIndex = kotlin.math.abs(nodeId.hashCode()) % 8,
                hopCount = hopDistance,
                isTrusted = true,
                avatarLocalPath = existingContact?.avatarLocalPath,
                avatarSha256 = existingContact?.avatarSha256
            )
        )
        if (conversationDao.getById(conversationId) == null) {
            conversationDao.upsert(
                ConversationEntity(
                    id = conversationId,
                    contactId = contactId,
                    lastMessagePreview = "Reachable via relay ($hopDistance hops)",
                    lastMessageTimestamp = System.currentTimeMillis(),
                    unreadCount = 0,
                    isLastMessageFromMe = false,
                    lastMessageStatus = MessageStatus.SENT.name,
                    isPinned = false,
                    pinnedAtMillis = null
                )
            )
        }
        conversationId
    }

    suspend fun markMeshMessageDelivered(messageId: String) = withContext(ioDispatcher) {
        val entity = messageDao.getById(messageId) ?: return@withContext
        outboxDao.updateStatus(messageId, OUTBOX_ACKED, null, System.currentTimeMillis())
        updateMessageAndPreviewStatus(
            conversationId = entity.conversationId,
            messageId = messageId,
            expectedTimestamp = entity.timestampMillis,
            status = MessageStatus.DELIVERED,
            errorReason = null
        )
    }

    private val _reconnectedFailedCount = MutableStateFlow(0)
    val reconnectedFailedCount: StateFlow<Int> = _reconnectedFailedCount.asStateFlow()

    override fun observeTransferProgress(): Flow<Map<String, TransferProgress>> =
        transport.observeTransferProgress()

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
                .thenByDescending { if (it.isPinned) (it.pinnedAtMillis ?: 0L) else 0L }
                .thenByDescending { it.lastMessageTimestamp }
        )
    }

    init {
        transport.setIncomingMessageHandler { incoming ->
            persistIncomingAndConfirm(incoming)
        }
        transport.setIncomingImageHandler { incomingImage ->
            persistIncomingImageAndConfirm(incomingImage)
        }
        transport.setIncomingReactionHandler { reaction ->
            persistIncomingReaction(reaction)
        }
        transport.setIncomingAvatarMetaHandler { meta ->
            shouldFetchPeerAvatar(meta)
        }
        transport.setIncomingAvatarReceivedHandler { received ->
            savePeerAvatar(received)
        }
        transport.setLocalDisplayNameProvider {
            preferencesRepository.userProfile.value.displayName.ifBlank { "Charcoal peer" }
        }
        transport.setLocalAvatarProvider {
            val profile = preferencesRepository.userProfile.value
            val path = profile.avatarLocalPath ?: return@setLocalAvatarProvider null
            val sha = profile.avatarSha256 ?: return@setLocalAvatarProvider null
            val file = File(path)
            if (!file.exists() || file.length() <= 0L) return@setLocalAvatarProvider null
            TransportImageMessage(
                id = "avatar-${sha.take(12)}",
                senderId = SELF_SENDER_ID,
                senderName = profile.displayName.ifBlank { "Charcoal peer" },
                localPath = path,
                fileName = file.name,
                mimeType = "image/jpeg",
                sizeBytes = file.length(),
                sha256 = sha,
                timestampMillis = System.currentTimeMillis()
            )
        }

        scope.launch {
            runCatching {
                messageDao.reconcileInFlightMessages(
                    inFlightStatuses = listOf(
                        MessageStatus.PENDING.name,
                        MessageStatus.SENDING.name
                    ),
                    failedStatus = MessageStatus.FAILED.name,
                    reason = "Interrupted by app restart"
                )
                outboxDao.resetInFlightToQueued(System.currentTimeMillis())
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
                    runCatching {
                        val convId = liveConversationIdFor(connected.address)
                        // Respect deletion tombstones on passive reconnect events!
                        if (!deletedConversationDao.isDeleted(convId)) {
                            ensureLivePeerConversation(connected, ConnectionState.DIRECT, allowResurrect = false)
                            _reconnectedFailedCount.value = messageDao.countOutgoingByStatus(
                                conversationId = convId,
                                statuses = listOf(MessageStatus.FAILED.name, MessageStatus.PENDING.name)
                            )
                            // Safely retry queued TEXT, IMAGE, and REACTION events for this exact peer
                            flushPendingOutboxForPeer(connected.address)
                        } else {
                            _reconnectedFailedCount.value = 0
                        }
                    }
                } else {
                    _reconnectedFailedCount.value = 0
                    runCatching {
                        contactDao.markAllConnectionState(
                            state = ConnectionState.OFFLINE.name,
                            lastSeen = "Disconnected"
                        )
                    }
                }
            }
        }
    }

    fun setActiveConversation(conversationId: String?) {
        activeConversationId = conversationId
        if (conversationId != null) {
            markConversationRead(conversationId)
        }
    }

    suspend fun getOrCreateLiveConversationId(peer: DiscoveredPeer): String = withContext(ioDispatcher) {
        val connectionState = if (peer.state == PeerConnectionState.CONNECTED) {
            ConnectionState.DIRECT
        } else {
            ConnectionState.OFFLINE
        }
        // Explicit user tap on "Open chat" clears any prior deletion tombstone
        ensureLivePeerConversation(peer, connectionState, allowResurrect = true)
        liveConversationIdFor(peer.address)
    }

    internal fun liveConversationIdFor(address: String): String {
        val sanitized = address.replace(":", "").lowercase(Locale.US)
        return "conv-peer-$sanitized"
    }

    private fun liveContactIdFor(address: String): String {
        val sanitized = address.replace(":", "").lowercase(Locale.US)
        return "peer-$sanitized"
    }

    private suspend fun ensureLivePeerConversation(
        peer: DiscoveredPeer,
        connectionState: ConnectionState,
        allowResurrect: Boolean = false
    ): Boolean {
        val contactId = liveContactIdFor(peer.address)
        val conversationId = liveConversationIdFor(peer.address)

        if (!allowResurrect && deletedConversationDao.isDeleted(conversationId)) {
            return false
        }
        if (allowResurrect) {
            deletedConversationDao.delete(conversationId)
        }

        val existingContact = contactDao.getById(contactId)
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
            isTrusted = true,
            avatarLocalPath = existingContact?.avatarLocalPath,
            avatarSha256 = existingContact?.avatarSha256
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
                    isPinned = false,
                    pinnedAtMillis = null
                )
            )
        }
        return true
    }

    private suspend fun shouldFetchPeerAvatar(meta: TransportAvatarMeta): Boolean {
        val contactId = liveContactIdFor(meta.peerId)
        val existing = contactDao.getById(contactId) ?: return true
        val cachedFileExists = !existing.avatarLocalPath.isNullOrBlank() && File(existing.avatarLocalPath).exists()
        val sameHash = !existing.avatarSha256.isNullOrBlank() &&
            existing.avatarSha256.equals(meta.sha256, ignoreCase = true)
        return !(cachedFileExists && sameHash)
    }

    private suspend fun savePeerAvatar(received: TransportAvatarReceived) {
        val contactId = liveContactIdFor(received.peerId)
        contactDao.updateAvatar(
            id = contactId,
            localPath = received.localPath,
            sha256 = received.sha256
        )
    }

    private suspend fun nextLocalTimestamp(conversationId: String): Long {
        val now = System.currentTimeMillis()
        val last = messageDao.getMaxTimestampForConversation(conversationId) ?: 0L
        return if (now > last) now else last + 1L
    }

    internal suspend fun persistIncomingAndConfirm(incoming: TransportMessage): IncomingPersistResult {
        if (incoming.id.isBlank() || incoming.senderId.isBlank() || incoming.text.isBlank()) {
            return IncomingPersistResult.FAILED
        }

        return try {
            val conversationId = liveConversationIdFor(incoming.senderId)
            val peer = DiscoveredPeer(
                id = incoming.senderId,
                name = incoming.senderName.ifBlank { "Bluetooth peer" },
                address = incoming.senderId,
                state = PeerConnectionState.CONNECTED
            )
            // Ignore stale incoming messages for deleted conversations?
            // Actually if the conversation was deleted locally, only a brand-new message re-opens it?
            // Strict requirement: "Ensure deleted conversations do not reappear due to stale Bluetooth sync or reconnect events."
            if (deletedConversationDao.isDeleted(conversationId)) {
                return IncomingPersistResult.DUPLICATE_EXISTS
            }
            ensureLivePeerConversation(peer, ConnectionState.DIRECT)

            if (messageDao.getById(incoming.id) != null) {
                return IncomingPersistResult.DUPLICATE_EXISTS
            }

            val localTimestamp = nextLocalTimestamp(conversationId)
            val entity = MessageEntity(
                id = incoming.id,
                conversationId = conversationId,
                senderId = incoming.senderId,
                text = incoming.text,
                timestampMillis = localTimestamp,
                dateGroupLabel = formatDateGroup(localTimestamp),
                isFromMe = false,
                status = MessageStatus.DELIVERED.name,
                errorReason = null,
                messageType = MessageType.TEXT.name,
                replyToMessageId = incoming.replyToMessageId,
                replyToSenderName = incoming.replyToSenderName,
                replyToPreviewText = incoming.replyToPreviewText,
                replyToIsImage = incoming.replyToIsImage
            )

            val rowId = messageDao.insertIgnore(entity)
            if (rowId == -1L) {
                return if (messageDao.getById(incoming.id) != null) {
                    IncomingPersistResult.DUPLICATE_EXISTS
                } else {
                    IncomingPersistResult.FAILED
                }
            }

            val isOpen = activeConversationId == conversationId
            conversationDao.updateLatestMessage(
                conversationId = conversationId,
                preview = incoming.text,
                timestamp = localTimestamp,
                isFromMe = false,
                status = MessageStatus.DELIVERED.name,
                incrementUnread = !isOpen
            )
            IncomingPersistResult.PERSISTED
        } catch (t: Throwable) {
            IncomingPersistResult.FAILED
        }
    }

    internal suspend fun persistIncomingImageAndConfirm(
        incoming: TransportImageMessage
    ): IncomingPersistResult {
        if (incoming.id.isBlank() ||
            incoming.senderId.isBlank() ||
            incoming.localPath.isBlank() ||
            incoming.sha256.isBlank()
        ) {
            return IncomingPersistResult.FAILED
        }

        return try {
            val conversationId = liveConversationIdFor(incoming.senderId)
            if (deletedConversationDao.isDeleted(conversationId)) {
                return IncomingPersistResult.DUPLICATE_EXISTS
            }
            val peer = DiscoveredPeer(
                id = incoming.senderId,
                name = incoming.senderName.ifBlank { "Bluetooth peer" },
                address = incoming.senderId,
                state = PeerConnectionState.CONNECTED
            )
            ensureLivePeerConversation(peer, ConnectionState.DIRECT)

            if (messageDao.getById(incoming.id) != null) {
                return IncomingPersistResult.DUPLICATE_EXISTS
            }

            val localTimestamp = nextLocalTimestamp(conversationId)
            val entity = MessageEntity(
                id = incoming.id,
                conversationId = conversationId,
                senderId = incoming.senderId,
                text = "Photo",
                timestampMillis = localTimestamp,
                dateGroupLabel = formatDateGroup(localTimestamp),
                isFromMe = false,
                status = MessageStatus.DELIVERED.name,
                errorReason = null,
                messageType = MessageType.IMAGE.name,
                imageLocalPath = incoming.localPath,
                imageMimeType = incoming.mimeType,
                imageSizeBytes = incoming.sizeBytes,
                imageSha256 = incoming.sha256,
                replyToMessageId = incoming.replyToMessageId,
                replyToSenderName = incoming.replyToSenderName,
                replyToPreviewText = incoming.replyToPreviewText,
                replyToIsImage = incoming.replyToIsImage
            )

            val rowId = messageDao.insertIgnore(entity)
            if (rowId == -1L) {
                return if (messageDao.getById(incoming.id) != null) {
                    IncomingPersistResult.DUPLICATE_EXISTS
                } else {
                    IncomingPersistResult.FAILED
                }
            }

            val isOpen = activeConversationId == conversationId
            conversationDao.updateLatestMessage(
                conversationId = conversationId,
                preview = "Photo",
                timestamp = localTimestamp,
                isFromMe = false,
                status = MessageStatus.DELIVERED.name,
                incrementUnread = !isOpen
            )
            IncomingPersistResult.PERSISTED
        } catch (t: Throwable) {
            IncomingPersistResult.FAILED
        }
    }

    /**
     * Persists an incoming reaction with stale-event protection and returns an
     * [IncomingPersistResult] so the transport ACKs ONLY after confirmed storage.
     * Reactions arriving before their referenced message are safely persisted.
     */
    internal suspend fun persistIncomingReaction(reaction: TransportReaction): IncomingPersistResult {
        if (reaction.messageId.isBlank() || reaction.senderId.isBlank()) {
            return IncomingPersistResult.FAILED
        }
        return try {
            val conversationId = liveConversationIdFor(reaction.senderId)
            if (deletedConversationDao.isDeleted(conversationId)) {
                return IncomingPersistResult.DUPLICATE_EXISTS
            }

            val existing = reactionDao.getForUser(reaction.messageId, reaction.senderId)
            if (existing != null) {
                if (reaction.eventId.isNotBlank() && existing.eventId == reaction.eventId) {
                    return IncomingPersistResult.DUPLICATE_EXISTS
                }
                // Stale reaction event must never overwrite newer state
                if (reaction.timestampMillis < existing.timestampMillis) {
                    return IncomingPersistResult.DUPLICATE_EXISTS
                }
            }

            if (reaction.emoji.isBlank()) {
                reactionDao.deleteForUser(reaction.messageId, reaction.senderId)
            } else {
                reactionDao.upsert(
                    ReactionEntity(
                        messageId = reaction.messageId,
                        senderId = reaction.senderId,
                        emoji = reaction.emoji,
                        timestampMillis = reaction.timestampMillis,
                        isMine = false,
                        eventId = reaction.eventId
                    )
                )
            }
            IncomingPersistResult.PERSISTED
        } catch (t: Throwable) {
            IncomingPersistResult.FAILED
        }
    }

    internal suspend fun flushPendingOutboxForPeer(peerId: String) {
        val pending = outboxDao.getRetryableForPeer(
            peerId = peerId,
            statuses = listOf(OUTBOX_QUEUED, OUTBOX_FAILED)
        )
        val localName = preferencesRepository.userProfile.value.displayName
            .ifBlank { "Charcoal peer" }

        for (event in pending) {
            when (event.eventType) {
                EVENT_REACTION -> {
                    val messageId = extractJsonString(event.payloadJson, "messageId") ?: continue
                    val emoji = extractJsonString(event.payloadJson, "emoji").orEmpty()
                    val ts = extractJsonLong(event.payloadJson, "ts") ?: event.createdAtMillis
                    val reaction = TransportReaction(
                        messageId = messageId,
                        senderId = SELF_SENDER_ID,
                        emoji = emoji,
                        timestampMillis = ts,
                        eventId = event.eventId
                    )
                    outboxDao.markRetryAttempt(event.eventId, OUTBOX_SENDING, null, System.currentTimeMillis())
                    val acked = transport.sendReaction(reaction)
                    if (acked) {
                        outboxDao.updateStatus(event.eventId, OUTBOX_ACKED, null, System.currentTimeMillis())
                    } else {
                        outboxDao.updateStatus(event.eventId, OUTBOX_FAILED, "No reaction ACK", System.currentTimeMillis())
                    }
                }

                EVENT_TEXT -> {
                    val entity = messageDao.getById(event.eventId) ?: continue
                    if (entity.status == MessageStatus.DELIVERED.name) {
                        outboxDao.updateStatus(event.eventId, OUTBOX_ACKED, null, System.currentTimeMillis())
                        continue
                    }
                    transmitPersistedMessage(event.conversationId, entity, localName)
                }

                EVENT_IMAGE -> {
                    val entity = messageDao.getById(event.eventId) ?: continue
                    if (entity.status == MessageStatus.DELIVERED.name) {
                        outboxDao.updateStatus(event.eventId, OUTBOX_ACKED, null, System.currentTimeMillis())
                        continue
                    }
                    transmitPersistedImage(event.conversationId, entity, localName)
                }
            }
        }
    }

    internal suspend fun flushQueuedReactionsForPeer(peerId: String) {
        flushPendingOutboxForPeer(peerId)
    }

    override fun observeMessages(conversationId: String): Flow<List<Message>> {
        return if (isLiveConversation(conversationId)) {
            combine(
                messageDao.observeForConversation(conversationId),
                reactionDao.observeAll()
            ) { entities, allReactions ->
                val reactionsByMessage = allReactions.groupBy { it.messageId }
                entities.map { entity ->
                    val grouped = reactionsByMessage[entity.id].orEmpty()
                        .groupBy { it.emoji }
                        .map { (emoji, list) ->
                            MessageReaction(
                                emoji = emoji,
                                count = list.size,
                                isMine = list.any { it.isMine }
                            )
                        }
                    entity.toDomain(grouped)
                }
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

    override fun toggleReaction(conversationId: String, messageId: String, emoji: String) {
        if (!isLiveConversation(conversationId)) return
        scope.launch {
            val conv = conversationDao.getById(conversationId) ?: return@launch
            val contact = contactDao.getById(conv.contactId) ?: return@launch
            val peerId = contact.handle

            val existing = reactionDao.getForUser(messageId, SELF_SENDER_ID)
            val newEmoji = if (existing != null && existing.emoji == emoji) "" else emoji
            val now = System.currentTimeMillis()
            val eventId = "rx-${UUID.randomUUID()}"

            if (newEmoji.isEmpty()) {
                reactionDao.deleteForUser(messageId, SELF_SENDER_ID)
            } else {
                reactionDao.upsert(
                    ReactionEntity(
                        messageId = messageId,
                        senderId = SELF_SENDER_ID,
                        emoji = newEmoji,
                        timestampMillis = now,
                        isMine = true,
                        eventId = eventId
                    )
                )
            }

            // Persist reaction in durable outbox BEFORE attempting transmission
            val payload = """{"messageId":"${escapeJson(messageId)}","emoji":"${escapeJson(newEmoji)}","ts":$now}"""

            outboxDao.upsert(
                OutboxEventEntity(
                    eventId = eventId,
                    conversationId = conversationId,
                    peerId = peerId,
                    eventType = EVENT_REACTION,
                    payloadJson = payload,
                    status = OUTBOX_QUEUED,
                    createdAtMillis = now,
                    updatedAtMillis = now
                )
            )

            outboxDao.markRetryAttempt(eventId, OUTBOX_SENDING, null, System.currentTimeMillis())
            val acked = transport.sendReaction(
                TransportReaction(
                    messageId = messageId,
                    senderId = SELF_SENDER_ID,
                    emoji = newEmoji,
                    timestampMillis = now,
                    eventId = eventId
                )
            )
            if (acked) {
                outboxDao.updateStatus(eventId, OUTBOX_ACKED, null, System.currentTimeMillis())
            } else {
                outboxDao.updateStatus(eventId, OUTBOX_FAILED, "Waiting for peer reconnect", System.currentTimeMillis())
            }
        }
    }

    override fun togglePinConversation(conversationId: String) {
        if (!isLiveConversation(conversationId)) {
            demoRepository.togglePinConversation(conversationId)
            return
        }
        scope.launch {
            val conv = conversationDao.getById(conversationId) ?: return@launch
            val nextPinned = !conv.isPinned
            conversationDao.updatePinState(
                conversationId = conversationId,
                pinned = nextPinned,
                pinnedAtMillis = if (nextPinned) System.currentTimeMillis() else null
            )
        }
    }

    /**
     * Local-only deletion inside a Room transaction.
     * Records a tombstone so stale Bluetooth sync/reconnect events never resurrect the chat.
     * Deletes local media files ONLY when no other message references them.
     */
    override fun deleteConversation(conversationId: String) {
        if (!isLiveConversation(conversationId)) {
            demoRepository.deleteConversation(conversationId)
            return
        }
        scope.launch {
            val pathsToCheck = mutableListOf<String>()
            transactionRunner {
                val conv = conversationDao.getById(conversationId)
                val peerId = conv?.let { contactDao.getById(it.contactId)?.handle }.orEmpty()
                pathsToCheck.addAll(messageDao.getImagePathsForConversation(conversationId))

                deletedConversationDao.insert(
                    DeletedConversationEntity(
                        conversationId = conversationId,
                        peerId = peerId,
                        deletedAtMillis = System.currentTimeMillis()
                    )
                )
                reactionDao.deleteForConversation(conversationId)
                outboxDao.deleteForConversation(conversationId)
                messageDao.deleteForConversation(conversationId)
                conversationDao.deleteById(conversationId)
            }

            // Safely delete unreferenced local media files AFTER transaction commits
            for (path in pathsToCheck.distinct()) {
                if (messageDao.countByImageLocalPath(path) == 0) {
                    runCatching {
                        val file = File(path)
                        if (file.exists()) file.delete()
                    }
                }
            }
        }
    }

    override fun sendMessage(conversationId: String, text: String, replyTo: ReplyPreview?) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return

        if (!isLiveConversation(conversationId)) {
            demoRepository.sendMessage(conversationId, trimmed, replyTo)
            return
        }

        val messageId = "bt-${UUID.randomUUID()}"
        val localName = preferencesRepository.userProfile.value.displayName
            .ifBlank { "Charcoal peer" }

        scope.launch {
            val localTimestamp = nextLocalTimestamp(conversationId)
            val peerId = conversationDao.getById(conversationId)
                ?.let { contactDao.getById(it.contactId)?.handle }
                .orEmpty()

            val pendingEntity = MessageEntity(
                id = messageId,
                conversationId = conversationId,
                senderId = SELF_SENDER_ID,
                text = trimmed,
                timestampMillis = localTimestamp,
                dateGroupLabel = formatDateGroup(localTimestamp),
                isFromMe = true,
                status = MessageStatus.PENDING.name,
                errorReason = null,
                messageType = MessageType.TEXT.name,
                replyToMessageId = replyTo?.messageId,
                replyToSenderName = replyTo?.senderName,
                replyToPreviewText = replyTo?.snippet,
                replyToIsImage = replyTo?.isImage ?: false
            )

            val insertedRow = messageDao.insertIgnore(pendingEntity)
            if (insertedRow == -1L) return@launch

            outboxDao.upsert(
                OutboxEventEntity(
                    eventId = messageId,
                    conversationId = conversationId,
                    peerId = peerId,
                    eventType = EVENT_TEXT,
                    payloadJson = """{"messageId":"${escapeJson(messageId)}"}""",
                    status = OUTBOX_QUEUED,
                    createdAtMillis = localTimestamp,
                    updatedAtMillis = localTimestamp
                )
            )

            conversationDao.updateLatestMessage(
                conversationId = conversationId,
                preview = trimmed,
                timestamp = localTimestamp,
                isFromMe = true,
                status = MessageStatus.PENDING.name,
                incrementUnread = false
            )

            transmitPersistedMessage(conversationId, pendingEntity, localName)
        }
    }

    override fun sendImage(conversationId: String, imageUri: Uri, replyTo: ReplyPreview?) {
        if (!isLiveConversation(conversationId)) return
        val storage = imageStorage ?: return

        val messageId = "img-${UUID.randomUUID()}"
        val localName = preferencesRepository.userProfile.value.displayName
            .ifBlank { "Charcoal peer" }

        scope.launch {
            val prepared = storage.prepareOutgoingImage(imageUri, messageId) ?: return@launch
            val localTimestamp = nextLocalTimestamp(conversationId)
            val peerId = conversationDao.getById(conversationId)
                ?.let { contactDao.getById(it.contactId)?.handle }
                .orEmpty()

            val pendingEntity = MessageEntity(
                id = messageId,
                conversationId = conversationId,
                senderId = SELF_SENDER_ID,
                text = "Photo",
                timestampMillis = localTimestamp,
                dateGroupLabel = formatDateGroup(localTimestamp),
                isFromMe = true,
                status = MessageStatus.PENDING.name,
                errorReason = null,
                messageType = MessageType.IMAGE.name,
                imageLocalPath = prepared.localPath,
                imageMimeType = prepared.mimeType,
                imageSizeBytes = prepared.sizeBytes,
                imageSha256 = prepared.sha256,
                replyToMessageId = replyTo?.messageId,
                replyToSenderName = replyTo?.senderName,
                replyToPreviewText = replyTo?.snippet,
                replyToIsImage = replyTo?.isImage ?: false
            )

            val insertedRow = messageDao.insertIgnore(pendingEntity)
            if (insertedRow == -1L) return@launch

            outboxDao.upsert(
                OutboxEventEntity(
                    eventId = messageId,
                    conversationId = conversationId,
                    peerId = peerId,
                    eventType = EVENT_IMAGE,
                    payloadJson = """{"messageId":"${escapeJson(messageId)}","sha256":"${escapeJson(prepared.sha256)}","sizeBytes":${prepared.sizeBytes}}""",
                    status = OUTBOX_QUEUED,
                    createdAtMillis = localTimestamp,
                    updatedAtMillis = localTimestamp
                )
            )

            conversationDao.updateLatestMessage(
                conversationId = conversationId,
                preview = "Photo",
                timestamp = localTimestamp,
                isFromMe = true,
                status = MessageStatus.PENDING.name,
                incrementUnread = false
            )

            transmitPersistedImage(conversationId, pendingEntity, localName)
        }
    }

    override fun cancelTransfer(messageId: String) {
        transport.cancelTransfer(messageId)
    }

    override fun retryMessage(conversationId: String, messageId: String) {
        if (!isLiveConversation(conversationId)) return

        scope.launch {
            val existing = messageDao.getById(messageId) ?: return@launch
            if (!existing.isFromMe || existing.status != MessageStatus.FAILED.name) return@launch

            val localName = preferencesRepository.userProfile.value.displayName
                .ifBlank { "Charcoal peer" }

            updateMessageAndPreviewStatus(
                conversationId = conversationId,
                messageId = messageId,
                expectedTimestamp = existing.timestampMillis,
                status = MessageStatus.PENDING,
                errorReason = null
            )

            if (existing.messageType == MessageType.IMAGE.name) {
                transmitPersistedImage(conversationId, existing, localName)
            } else {
                transmitPersistedMessage(conversationId, existing, localName)
            }
        }
    }

    private suspend fun transmitPersistedMessage(
        conversationId: String,
        entity: MessageEntity,
        senderName: String
    ) {
        val targetHandle = conversationDao.getById(conversationId)
            ?.let { contactDao.getById(it.contactId)?.handle }
            .orEmpty()
        val relay = meshRelayEngine
        if (targetHandle.startsWith("node-") && relay != null) {
            outboxDao.markRetryAttempt(entity.id, OUTBOX_SENDING, null, System.currentTimeMillis())
            updateMessageAndPreviewStatus(
                conversationId = conversationId,
                messageId = entity.id,
                expectedTimestamp = entity.timestampMillis,
                status = MessageStatus.SENDING,
                errorReason = null
            )
            val payload = buildString {
                append("{\"text\":")
                append(MeshJson.quote(entity.text))
                if (!entity.replyToMessageId.isNullOrBlank()) {
                    append(",\"replyToId\":").append(MeshJson.quote(entity.replyToMessageId))
                    append(",\"replyToSender\":").append(MeshJson.quote(entity.replyToSenderName.orEmpty()))
                    append(",\"replyToPreview\":").append(MeshJson.quote(entity.replyToPreviewText.orEmpty()))
                    append(",\"replyToIsImage\":").append(entity.replyToIsImage)
                }
                append('}')
            }
            val outcome = relay.originateEnvelope(
                messageId = entity.id,
                destinationPeerId = targetHandle,
                payloadType = MeshPayloadType.TEXT,
                payloadJson = payload
            )
            val currentStatus = messageDao.getById(entity.id)?.status
            if (currentStatus == MessageStatus.DELIVERED.name) {
                return // End-to-end ACK already arrived synchronously
            }
            when (outcome.deliveryState) {
                MeshDeliveryState.FORWARDED_TO_RELAY -> {
                    outboxDao.updateStatus(entity.id, OUTBOX_SENDING, null, System.currentTimeMillis())
                    updateMessageAndPreviewStatus(
                        conversationId = conversationId,
                        messageId = entity.id,
                        expectedTimestamp = entity.timestampMillis,
                        status = MessageStatus.SENT,
                        errorReason = null
                    )
                }
                MeshDeliveryState.ACCEPTED_LOCAL -> {
                    outboxDao.updateStatus(entity.id, OUTBOX_QUEUED, outcome.reason, System.currentTimeMillis())
                    updateMessageAndPreviewStatus(
                        conversationId = conversationId,
                        messageId = entity.id,
                        expectedTimestamp = entity.timestampMillis,
                        status = MessageStatus.PENDING,
                        errorReason = outcome.reason ?: "Queued for relay"
                    )
                }
                MeshDeliveryState.ACKNOWLEDGED_BY_DESTINATION,
                MeshDeliveryState.REACHED_DESTINATION -> {
                    outboxDao.updateStatus(entity.id, OUTBOX_ACKED, null, System.currentTimeMillis())
                    updateMessageAndPreviewStatus(
                        conversationId = conversationId,
                        messageId = entity.id,
                        expectedTimestamp = entity.timestampMillis,
                        status = MessageStatus.DELIVERED,
                        errorReason = null
                    )
                }
                else -> {
                    outboxDao.updateStatus(entity.id, OUTBOX_FAILED, outcome.reason ?: "Relay failed", System.currentTimeMillis())
                    updateMessageAndPreviewStatus(
                        conversationId = conversationId,
                        messageId = entity.id,
                        expectedTimestamp = entity.timestampMillis,
                        status = MessageStatus.FAILED,
                        errorReason = outcome.reason ?: "Relay failed"
                    )
                }
            }
            return
        }

        outboxDao.markRetryAttempt(entity.id, OUTBOX_SENDING, null, System.currentTimeMillis())
        updateMessageAndPreviewStatus(
            conversationId = conversationId,
            messageId = entity.id,
            expectedTimestamp = entity.timestampMillis,
            status = MessageStatus.SENDING,
            errorReason = null
        )

        val transportMsg = TransportMessage(
            id = entity.id,
            senderId = SELF_SENDER_ID,
            senderName = senderName,
            text = entity.text,
            timestampMillis = entity.timestampMillis,
            replyToMessageId = entity.replyToMessageId,
            replyToSenderName = entity.replyToSenderName,
            replyToPreviewText = entity.replyToPreviewText,
            replyToIsImage = entity.replyToIsImage
        )

        val result = transport.sendMessage(
            message = transportMsg,
            onLocalSent = { id ->
                updateMessageAndPreviewStatus(
                    conversationId = conversationId,
                    messageId = id,
                    expectedTimestamp = entity.timestampMillis,
                    status = MessageStatus.SENT,
                    errorReason = null
                )
            }
        )

        applySendResult(conversationId, entity.id, entity.timestampMillis, result)
    }

    private suspend fun transmitPersistedImage(
        conversationId: String,
        entity: MessageEntity,
        senderName: String
    ) {
        val localPath = entity.imageLocalPath
        val sha256 = entity.imageSha256
        if (localPath.isNullOrBlank() || sha256.isNullOrBlank() || !File(localPath).exists()) {
            outboxDao.updateStatus(entity.id, OUTBOX_FAILED, "Local image file missing", System.currentTimeMillis())
            updateMessageAndPreviewStatus(
                conversationId = conversationId,
                messageId = entity.id,
                expectedTimestamp = entity.timestampMillis,
                status = MessageStatus.FAILED,
                errorReason = "Local image file missing"
            )
            return
        }

        outboxDao.markRetryAttempt(entity.id, OUTBOX_SENDING, null, System.currentTimeMillis())
        updateMessageAndPreviewStatus(
            conversationId = conversationId,
            messageId = entity.id,
            expectedTimestamp = entity.timestampMillis,
            status = MessageStatus.SENDING,
            errorReason = null
        )

        val imageMsg = TransportImageMessage(
            id = entity.id,
            senderId = SELF_SENDER_ID,
            senderName = senderName,
            localPath = localPath,
            fileName = File(localPath).name,
            mimeType = entity.imageMimeType ?: "image/jpeg",
            sizeBytes = entity.imageSizeBytes ?: File(localPath).length(),
            sha256 = sha256,
            timestampMillis = entity.timestampMillis,
            replyToMessageId = entity.replyToMessageId,
            replyToSenderName = entity.replyToSenderName,
            replyToPreviewText = entity.replyToPreviewText,
            replyToIsImage = entity.replyToIsImage
        )

        val result = transport.sendImage(
            image = imageMsg,
            onLocalSent = { id ->
                updateMessageAndPreviewStatus(
                    conversationId = conversationId,
                    messageId = id,
                    expectedTimestamp = entity.timestampMillis,
                    status = MessageStatus.SENT,
                    errorReason = null
                )
            }
        )

        applySendResult(conversationId, entity.id, entity.timestampMillis, result)
    }

    private suspend fun applySendResult(
        conversationId: String,
        messageId: String,
        timestamp: Long,
        result: SendResult
    ) {
        val now = System.currentTimeMillis()
        when (result) {
            is SendResult.Delivered -> {
                outboxDao.updateStatus(messageId, OUTBOX_ACKED, null, now)
                updateMessageAndPreviewStatus(
                    conversationId = conversationId,
                    messageId = messageId,
                    expectedTimestamp = timestamp,
                    status = MessageStatus.DELIVERED,
                    errorReason = null
                )
            }

            is SendResult.Failed -> {
                outboxDao.updateStatus(messageId, OUTBOX_FAILED, result.reason, now)
                updateMessageAndPreviewStatus(
                    conversationId = conversationId,
                    messageId = messageId,
                    expectedTimestamp = timestamp,
                    status = MessageStatus.FAILED,
                    errorReason = result.reason
                )
            }
        }
    }

    private suspend fun updateMessageAndPreviewStatus(
        conversationId: String,
        messageId: String,
        expectedTimestamp: Long,
        status: MessageStatus,
        errorReason: String?
    ) {
        messageDao.updateStatusAndError(messageId, status.name, errorReason)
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

    override suspend fun startOrGetConversation(contactId: String): Conversation = withContext(ioDispatcher) {
        val conv = conversationDao.getById("conv-$contactId")
        val contact = contactDao.getById(contactId)?.toDomain()
        if (conv != null && contact != null) {
            conv.toDomain(contact)
        } else {
            demoRepository.startOrGetConversation(contactId)
        }
    }

    override fun clearAllConversations() {
        scope.launch {
            reactionDao.deleteAll()
            outboxDao.deleteAll()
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
            isTrusted = isTrusted,
            avatarLocalPath = avatarLocalPath,
            avatarSha256 = avatarSha256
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
            isPinned = isPinned,
            pinnedAtMillis = pinnedAtMillis
        )
    }

    private fun MessageEntity.toDomain(reactions: List<MessageReaction>): Message {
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
                .getOrDefault(MessageStatus.FAILED),
            errorReason = errorReason,
            messageType = runCatching { MessageType.valueOf(messageType) }
                .getOrDefault(MessageType.TEXT),
            imageLocalPath = imageLocalPath,
            imageMimeType = imageMimeType,
            imageSizeBytes = imageSizeBytes,
            imageSha256 = imageSha256,
            replyToMessageId = replyToMessageId,
            replyToSenderName = replyToSenderName,
            replyToPreviewText = replyToPreviewText,
            replyToIsImage = replyToIsImage,
            reactions = reactions
        )
    }

    private fun formatTime(timestampMillis: Long): String {
        return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestampMillis))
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

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun extractJsonString(json: String, key: String): String? {
        val regex = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""")
        return regex.find(json)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")
            ?.replace("\\\\", "\\")
    }

    private fun extractJsonLong(json: String, key: String): Long? {
        val regex = Regex(""""$key"\s*:\s*(-?\d+)""")
        return regex.find(json)?.groupValues?.get(1)?.toLongOrNull()
    }

    companion object {
        private const val SELF_SENDER_ID = "local-self"
        const val EVENT_TEXT = "TEXT"
        const val EVENT_IMAGE = "IMAGE"
        const val EVENT_REACTION = "REACTION"
        const val OUTBOX_QUEUED = "QUEUED"
        const val OUTBOX_SENDING = "SENDING"
        const val OUTBOX_ACKED = "ACKNOWLEDGED"
        const val OUTBOX_FAILED = "FAILED"
    }
}
