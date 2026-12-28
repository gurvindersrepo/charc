package com.campus.charcoal.data.repository

import android.net.Uri
import androidx.room.withTransaction
import com.campus.charcoal.data.local.CharcoalDatabase
import com.campus.charcoal.data.local.dao.ContactDao
import com.campus.charcoal.data.local.dao.ConversationDao
import com.campus.charcoal.data.local.dao.DeletedConversationDao
import com.campus.charcoal.data.local.dao.GroupDao
import com.campus.charcoal.data.local.dao.MeshRelayDao
import com.campus.charcoal.data.local.dao.MessageDao
import com.campus.charcoal.data.local.dao.OutboxDao
import com.campus.charcoal.data.local.dao.ReactionDao
import com.campus.charcoal.data.local.entity.ContactEntity
import com.campus.charcoal.data.local.entity.ConversationEntity
import com.campus.charcoal.data.local.entity.DeletedConversationEntity
import com.campus.charcoal.data.local.entity.GroupEntity
import com.campus.charcoal.data.local.entity.GroupMemberEntity
import com.campus.charcoal.data.local.entity.GroupMessageDeliveryEntity
import com.campus.charcoal.data.local.entity.MessageEntity
import com.campus.charcoal.data.local.entity.OutboxEventEntity
import com.campus.charcoal.data.local.entity.ReactionEntity
import com.campus.charcoal.data.group.GroupDeliveryStatus
import com.campus.charcoal.data.group.GroupDeliverySummary
import com.campus.charcoal.data.group.GroupInfo
import com.campus.charcoal.data.group.GroupMember
import com.campus.charcoal.data.group.GroupMessagePayload
import com.campus.charcoal.data.group.GroupProtocol
import com.campus.charcoal.data.group.GroupRole
import com.campus.charcoal.data.group.GroupSyncAction
import com.campus.charcoal.data.group.GroupSyncPayload
import com.campus.charcoal.data.mesh.MeshDeliveryState
import com.campus.charcoal.data.mesh.MeshJson
import com.campus.charcoal.data.mesh.MeshPayloadType
import com.campus.charcoal.data.mesh.MeshRelayEngine
import com.campus.charcoal.data.notifications.MessageNotificationManager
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
import kotlinx.coroutines.flow.first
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
    private val groupDao: GroupDao? = null,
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
        groupDao = database.groupDao(),
        transactionRunner = { block ->
            database.withTransaction { block() }
        }
    )

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    @Volatile
    private var activeConversationId: String? = null

    @Volatile
    private var meshRelayEngine: MeshRelayEngine? = null

    @Volatile
    private var notificationManager: MessageNotificationManager? = null

    @Volatile
    private var mediaSenderOverride: (suspend (
        peerNodeIdOrAddress: String,
        image: TransportImageMessage,
        onProgress: (TransferProgress) -> Unit,
        onLocalSent: suspend (String) -> Unit
    ) -> SendResult)? = null

    @Volatile
    private var resolveNodeIdForPeer: (String) -> String? = { handle ->
        if (handle.startsWith("node-")) handle else null
    }

    @Volatile
    private var resolveBtAddressForNode: (String) -> String? = { null }

    @Volatile
    private var isWifiPeerConnected: (String) -> Boolean = { false }

    fun attachPeerRoutingHooks(
        resolveNodeId: (String) -> String?,
        isWifiConnected: (String) -> Boolean,
        resolveBtAddress: (String) -> String? = { null }
    ) {
        resolveNodeIdForPeer = resolveNodeId
        isWifiPeerConnected = isWifiConnected
        resolveBtAddressForNode = resolveBtAddress
    }

    /**
     * Resolves a single canonical conversation key for a person across Bluetooth and Wi-Fi Direct
     * so switching transports never creates duplicate chats for the same user.
     */
    internal suspend fun resolveCanonicalPeerKey(idOrAddress: String): String {
        val nodeId = resolveNodeIdForPeer(idOrAddress)
        val btAddress = if (idOrAddress.startsWith("node-")) {
            resolveBtAddressForNode(idOrAddress)
        } else {
            idOrAddress
        }

        // 1. Prefer an existing conversation keyed by nodeId
        if (!nodeId.isNullOrBlank()) {
            val nodeConvId = liveConversationIdFor(nodeId)
            if (conversationDao.getById(nodeConvId) != null) return nodeId
        }
        // 2. Otherwise reuse an existing conversation keyed by Bluetooth MAC address
        if (!btAddress.isNullOrBlank()) {
            val btConvId = liveConversationIdFor(btAddress)
            if (conversationDao.getById(btConvId) != null) return btAddress
        }
        // 3. New peer: always key by stable nodeId when known
        return nodeId ?: idOrAddress
    }

    fun attachMeshRelayEngine(engine: MeshRelayEngine) {
        meshRelayEngine = engine
    }

    fun attachNotificationManager(manager: MessageNotificationManager) {
        notificationManager = manager
    }

    fun attachMediaSender(
        sender: suspend (
            peerNodeIdOrAddress: String,
            image: TransportImageMessage,
            onProgress: (TransferProgress) -> Unit,
            onLocalSent: suspend (String) -> Unit
        ) -> SendResult
    ) {
        mediaSenderOverride = sender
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
        val parsedGroup = GroupProtocol.parseEnvelopeId(messageId)
        if (parsedGroup != null) {
            markGroupRecipientDelivered(parsedGroup.first, parsedGroup.second)
            return@withContext
        }
        val entity = messageDao.getById(messageId)
        if (entity == null) {
            // Outbox-only events (e.g. REACTION envelopes keyed by eventId) still get ACKed
            outboxDao.updateStatus(messageId, OUTBOX_ACKED, null, System.currentTimeMillis())
            return@withContext
        }
        outboxDao.updateStatus(messageId, OUTBOX_ACKED, null, System.currentTimeMillis())
        updateMessageAndPreviewStatus(
            conversationId = entity.conversationId,
            messageId = messageId,
            expectedTimestamp = entity.timestampMillis,
            status = MessageStatus.DELIVERED,
            errorReason = null
        )
    }

    // ---- Stage 7: Offline Group Messaging & Membership Sync ----

    fun observeAllGroups(): Flow<List<GroupInfo>> {
        val dao = groupDao ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        return dao.observeAllGroups().map { entities ->
            entities.map { entity ->
                val members = dao.getMembers(entity.groupId).map { it.toDomain() }
                entity.toDomain(members)
            }
        }
    }

    fun observeGroup(groupId: String): Flow<GroupInfo?> {
        val dao = groupDao ?: return kotlinx.coroutines.flow.flowOf(null)
        return combine(dao.observeGroup(groupId), dao.observeMembers(groupId)) { group, members ->
            group?.toDomain(members.map { it.toDomain() })
        }
    }

    fun observeGroupDeliveries(groupId: String): Flow<Map<String, GroupDeliverySummary>> {
        val dao = groupDao ?: return kotlinx.coroutines.flow.flowOf(emptyMap())
        return dao.observeDeliveriesForGroup(groupId).map { rows ->
            rows.groupBy { it.messageId }.mapValues { (msgId, list) ->
                GroupDeliverySummary(
                    messageId = msgId,
                    totalRecipients = list.size,
                    deliveredCount = list.count { it.status == GroupDeliveryStatus.DELIVERED.name },
                    sentCount = list.count { it.status == GroupDeliveryStatus.SENT.name },
                    queuedCount = list.count { it.status == GroupDeliveryStatus.QUEUED.name },
                    failedCount = list.count { it.status == GroupDeliveryStatus.FAILED.name }
                )
            }
        }
    }

    suspend fun createGroup(name: String, selectedMembers: List<GroupMember>): GroupInfo? =
        withContext(ioDispatcher) {
            val dao = groupDao ?: return@withContext null
            val trimmedName = name.trim()
            if (trimmedName.isEmpty()) return@withContext null
            val now = System.currentTimeMillis()
            val myNodeId = preferencesRepository.localNodeId.value
            val myName = preferencesRepository.userProfile.value.displayName.ifBlank { "Me" }
            val groupId = "${GroupProtocol.GROUP_ID_PREFIX}${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val colorIndex = kotlin.math.abs(groupId.hashCode()) % 8

            val memberMap = LinkedHashMap<String, GroupMember>()
            memberMap[myNodeId] = GroupMember(myNodeId, myName, GroupRole.OWNER, now)
            selectedMembers.forEach { m ->
                if (m.peerId.isNotBlank() && m.peerId != myNodeId) {
                    memberMap[m.peerId] = m.copy(role = GroupRole.MEMBER, joinedAtMillis = now)
                }
            }
            val members = memberMap.values.toList()
            val info = GroupInfo(
                groupId = groupId,
                name = trimmedName,
                ownerPeerId = myNodeId,
                version = 1,
                avatarColorIndex = colorIndex,
                members = members,
                createdAtMillis = now,
                updatedAtMillis = now
            )

            persistGroupAndConversation(info, "Group created · ${members.size} members", now)
            propagateGroupSync(
                info = info,
                action = GroupSyncAction.CREATE,
                recipients = members.filter { it.peerId != myNodeId }.map { it.peerId }
            )
            info
        }

    suspend fun addMembersToGroup(groupId: String, newMembers: List<GroupMember>): Boolean =
        withContext(ioDispatcher) {
            val dao = groupDao ?: return@withContext false
            val existing = dao.getGroup(groupId) ?: return@withContext false
            val myNodeId = preferencesRepository.localNodeId.value
            if (existing.ownerPeerId != myNodeId) return@withContext false
            val currentMembers = dao.getMembers(groupId).map { it.toDomain() }
            val existingIds = currentMembers.map { it.peerId }.toSet()
            val now = System.currentTimeMillis()
            val additions = newMembers
                .filter { it.peerId.isNotBlank() && it.peerId !in existingIds }
                .map { it.copy(role = GroupRole.MEMBER, joinedAtMillis = now) }
            if (additions.isEmpty()) return@withContext false

            val updatedMembers = currentMembers + additions
            val updated = existing.copy(version = existing.version + 1, updatedAtMillis = now)
                .toDomain(updatedMembers)
            persistGroupAndConversation(updated, "${additions.size} member(s) added", now)
            propagateGroupSync(
                info = updated,
                action = GroupSyncAction.UPDATE_MEMBERS,
                recipients = updatedMembers.filter { it.peerId != myNodeId }.map { it.peerId }
            )
            true
        }

    suspend fun removeMemberFromGroup(groupId: String, targetPeerId: String): Boolean =
        withContext(ioDispatcher) {
            val dao = groupDao ?: return@withContext false
            val existing = dao.getGroup(groupId) ?: return@withContext false
            val myNodeId = preferencesRepository.localNodeId.value
            if (existing.ownerPeerId != myNodeId || targetPeerId == myNodeId) return@withContext false
            val currentMembers = dao.getMembers(groupId).map { it.toDomain() }
            if (currentMembers.none { it.peerId == targetPeerId }) return@withContext false

            val now = System.currentTimeMillis()
            val updatedMembers = currentMembers.filter { it.peerId != targetPeerId }
            val updated = existing.copy(version = existing.version + 1, updatedAtMillis = now)
                .toDomain(updatedMembers)
            persistGroupAndConversation(updated, "Member removed", now)
            val notifyList = (updatedMembers.map { it.peerId } + targetPeerId)
                .filter { it != myNodeId }
                .distinct()
            propagateGroupSync(
                info = updated,
                action = GroupSyncAction.REMOVE_MEMBER,
                recipients = notifyList,
                targetPeerId = targetPeerId
            )
            true
        }

    suspend fun renameGroup(groupId: String, newName: String): Boolean =
        withContext(ioDispatcher) {
            val dao = groupDao ?: return@withContext false
            val trimmed = newName.trim()
            if (trimmed.isEmpty() || trimmed.length > 48) return@withContext false
            val existing = dao.getGroup(groupId) ?: return@withContext false
            val myNodeId = preferencesRepository.localNodeId.value
            if (existing.ownerPeerId != myNodeId) return@withContext false
            if (existing.name == trimmed) return@withContext true

            val members = dao.getMembers(groupId).map { it.toDomain() }
            val now = System.currentTimeMillis()
            val updated = existing.copy(
                name = trimmed,
                version = existing.version + 1,
                updatedAtMillis = now
            ).toDomain(members)
            persistGroupAndConversation(updated, "Renamed to $trimmed", now)
            propagateGroupSync(
                info = updated,
                action = GroupSyncAction.RENAME,
                recipients = members.filter { it.peerId != myNodeId }.map { it.peerId }
            )
            true
        }

    suspend fun leaveGroup(groupId: String): Boolean = withContext(ioDispatcher) {
        val dao = groupDao ?: return@withContext false
        val existing = dao.getGroup(groupId) ?: return@withContext false
        val myNodeId = preferencesRepository.localNodeId.value
        val currentMembers = dao.getMembers(groupId).map { it.toDomain() }
        val remaining = currentMembers.filter { it.peerId != myNodeId }
        val now = System.currentTimeMillis()
        val updated = existing.copy(version = existing.version + 1, updatedAtMillis = now)
            .toDomain(remaining)
        propagateGroupSync(
            info = updated,
            action = GroupSyncAction.LEAVE,
            recipients = remaining.map { it.peerId },
            targetPeerId = myNodeId
        )
        deleteGroupLocally(groupId)
        true
    }

    suspend fun deleteGroupLocally(groupId: String) = withContext(ioDispatcher) {
        val dao = groupDao ?: return@withContext
        val convId = GroupProtocol.conversationIdFor(groupId)
        transactionRunner {
            dao.clearDeliveriesForGroup(groupId)
            dao.clearMembers(groupId)
            dao.deleteGroup(groupId)
            reactionDao.deleteForConversation(convId)
            outboxDao.deleteForConversation(convId)
            messageDao.deleteForConversation(convId)
            conversationDao.deleteById(convId)
        }
    }

    internal suspend fun applyIncomingGroupSync(
        sync: GroupSyncPayload,
        originPeerId: String
    ): IncomingPersistResult {
        val dao = groupDao ?: return IncomingPersistResult.FAILED
        val existingEntity = dao.getGroup(sync.groupId)
        val existing = existingEntity?.let { entity ->
            entity.toDomain(dao.getMembers(entity.groupId).map { it.toDomain() })
        }
        if (!GroupProtocol.validateIncomingSync(existing, sync, originPeerId)) {
            return IncomingPersistResult.DUPLICATE_EXISTS
        }

        val myNodeId = preferencesRepository.localNodeId.value
        val info = GroupInfo(
            groupId = sync.groupId,
            name = sync.name,
            ownerPeerId = sync.ownerPeerId,
            version = sync.version,
            avatarColorIndex = sync.avatarColorIndex,
            members = sync.members,
            createdAtMillis = existing?.createdAtMillis ?: sync.timestampMillis,
            updatedAtMillis = sync.timestampMillis
        )
        val preview = when (sync.action) {
            GroupSyncAction.CREATE -> "Group created · ${sync.members.size} members"
            GroupSyncAction.UPDATE_MEMBERS -> "Group members updated"
            GroupSyncAction.REMOVE_MEMBER -> if (sync.targetPeerId == myNodeId) "You were removed" else "Member removed"
            GroupSyncAction.LEAVE -> "A member left the group"
            GroupSyncAction.RENAME -> "Renamed to ${sync.name}"
        }
        persistGroupAndConversation(info, preview, sync.timestampMillis)
        return IncomingPersistResult.PERSISTED
    }

    internal suspend fun applyIncomingGroupMessage(msg: GroupMessagePayload): IncomingPersistResult {
        val dao = groupDao ?: return IncomingPersistResult.FAILED
        val convId = GroupProtocol.conversationIdFor(msg.groupId)
        if (deletedConversationDao.isDeleted(convId)) return IncomingPersistResult.DUPLICATE_EXISTS

        // Ensure group conversation exists even if GROUP_MESSAGE arrives before GROUP_SYNC
        if (dao.getGroup(msg.groupId) == null) {
            val myNodeId = preferencesRepository.localNodeId.value
            val myName = preferencesRepository.userProfile.value.displayName.ifBlank { "Me" }
            val stub = GroupInfo(
                groupId = msg.groupId,
                name = "Group (${msg.groupId.takeLast(6)})",
                ownerPeerId = msg.senderId,
                version = 1,
                avatarColorIndex = kotlin.math.abs(msg.groupId.hashCode()) % 8,
                members = listOf(
                    GroupMember(msg.senderId, msg.senderName, GroupRole.OWNER, msg.timestampMillis),
                    GroupMember(myNodeId, myName, GroupRole.MEMBER, msg.timestampMillis)
                ),
                createdAtMillis = msg.timestampMillis,
                updatedAtMillis = msg.timestampMillis
            )
            persistGroupAndConversation(stub, msg.text, msg.timestampMillis)
        }

        if (messageDao.getById(msg.messageId) != null) {
            return IncomingPersistResult.DUPLICATE_EXISTS
        }

        val localTs = nextLocalTimestamp(convId)
        val entity = MessageEntity(
            id = msg.messageId,
            conversationId = convId,
            senderId = msg.senderId,
            text = msg.text,
            timestampMillis = localTs,
            dateGroupLabel = formatDateGroup(localTs),
            isFromMe = false,
            status = MessageStatus.DELIVERED.name,
            errorReason = null,
            messageType = MessageType.TEXT.name,
            replyToMessageId = msg.replyToMessageId,
            replyToSenderName = msg.replyToSenderName,
            replyToPreviewText = msg.replyToPreviewText,
            replyToIsImage = msg.replyToIsImage,
            senderDisplayName = msg.senderName
        )
        val rowId = messageDao.insertIgnore(entity)
        if (rowId == -1L) {
            return if (messageDao.getById(msg.messageId) != null) {
                IncomingPersistResult.DUPLICATE_EXISTS
            } else {
                IncomingPersistResult.FAILED
            }
        }
        val isOpen = activeConversationId == convId
        conversationDao.updateLatestMessage(
            conversationId = convId,
            preview = "${msg.senderName}: ${msg.text}",
            timestamp = localTs,
            isFromMe = false,
            status = MessageStatus.DELIVERED.name,
            incrementUnread = !isOpen
        )
        val groupName = dao.getGroup(msg.groupId)?.name
        notificationManager?.notifyIncomingMessage(
            conversationId = convId,
            messageId = msg.messageId,
            senderName = msg.senderName,
            previewText = msg.text,
            groupName = groupName,
            isFromMe = false,
            isActiveConversation = isOpen
        )
        return IncomingPersistResult.PERSISTED
    }

    internal suspend fun markGroupRecipientDelivered(messageId: String, recipientPeerId: String) {
        val dao = groupDao ?: return
        val now = System.currentTimeMillis()
        dao.updateDeliveryStatus(messageId, recipientPeerId, GroupDeliveryStatus.DELIVERED.name, now)
        val all = dao.getDeliveriesForMessage(messageId)
        if (all.isNotEmpty() && all.all { it.status == GroupDeliveryStatus.DELIVERED.name }) {
            val entity = messageDao.getById(messageId) ?: return
            outboxDao.updateStatus(messageId, OUTBOX_ACKED, null, now)
            updateMessageAndPreviewStatus(
                conversationId = entity.conversationId,
                messageId = messageId,
                expectedTimestamp = entity.timestampMillis,
                status = MessageStatus.DELIVERED,
                errorReason = null
            )
        }
    }

    private suspend fun persistGroupAndConversation(info: GroupInfo, preview: String, ts: Long) {
        val dao = groupDao ?: return
        val contactId = GroupProtocol.contactIdFor(info.groupId)
        val convId = GroupProtocol.conversationIdFor(info.groupId)
        transactionRunner {
            dao.upsertGroup(
                GroupEntity(
                    groupId = info.groupId,
                    name = info.name,
                    ownerPeerId = info.ownerPeerId,
                    version = info.version,
                    avatarColorIndex = info.avatarColorIndex,
                    createdAtMillis = info.createdAtMillis,
                    updatedAtMillis = info.updatedAtMillis
                )
            )
            dao.clearMembers(info.groupId)
            dao.upsertMembers(
                info.members.map { m ->
                    GroupMemberEntity(
                        groupId = info.groupId,
                        peerId = m.peerId,
                        displayName = m.displayName,
                        role = m.role.name,
                        joinedAtMillis = m.joinedAtMillis
                    )
                }
            )
            contactDao.upsert(
                ContactEntity(
                    id = contactId,
                    displayName = info.name,
                    handle = info.groupId,
                    department = "${info.members.size} members",
                    locationHint = "Group chat",
                    connectionState = ConnectionState.RELAYED.name,
                    lastSeenLabel = "${info.members.size} members",
                    avatarColorIndex = info.avatarColorIndex,
                    hopCount = 0,
                    isTrusted = true
                )
            )
            val existingConv = conversationDao.getById(convId)
            if (existingConv == null) {
                conversationDao.upsert(
                    ConversationEntity(
                        id = convId,
                        contactId = contactId,
                        lastMessagePreview = preview,
                        lastMessageTimestamp = ts,
                        unreadCount = 0,
                        isLastMessageFromMe = false,
                        lastMessageStatus = MessageStatus.SENT.name,
                        isPinned = false,
                        pinnedAtMillis = null
                    )
                )
            }
        }
    }

    private suspend fun propagateGroupSync(
        info: GroupInfo,
        action: GroupSyncAction,
        recipients: List<String>,
        targetPeerId: String? = null
    ) {
        val relay = meshRelayEngine ?: return
        val syncPayload = GroupSyncPayload(
            groupId = info.groupId,
            name = info.name,
            ownerPeerId = info.ownerPeerId,
            version = info.version,
            action = action,
            avatarColorIndex = info.avatarColorIndex,
            members = info.members,
            targetPeerId = targetPeerId,
            timestampMillis = info.updatedAtMillis
        ).toJsonString()
        recipients.distinct().forEach { peerId ->
            relay.originateEnvelope(
                messageId = "gsync|${info.groupId}|v${info.version}|$peerId",
                destinationPeerId = peerId,
                payloadType = MeshPayloadType.GROUP_SYNC,
                payloadJson = syncPayload
            )
        }
    }

    private fun GroupEntity.toDomain(members: List<GroupMember>) = GroupInfo(
        groupId = groupId,
        name = name,
        ownerPeerId = ownerPeerId,
        version = version,
        avatarColorIndex = avatarColorIndex,
        members = members,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis
    )

    private fun GroupMemberEntity.toDomain() = GroupMember(
        peerId = peerId,
        displayName = displayName,
        role = runCatching { GroupRole.valueOf(role) }.getOrDefault(GroupRole.MEMBER),
        joinedAtMillis = joinedAtMillis
    )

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

    override val contacts: Flow<List<Contact>> = liveContactsFlow

    override val conversations: Flow<List<Conversation>> = liveConversationsFlow.map { list ->
        list.sortedWith(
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
                val connectedPeers = status.connectedPeers
                val connectedBtAddrs = connectedPeers.map { it.address.lowercase(Locale.US) }.toSet()
                val connectedBtNodeIds = connectedPeers.mapNotNull { resolveNodeIdForPeer(it.address) }.toSet()
                val connectedCanonicalKeys = connectedPeers
                    .mapNotNull { runCatching { resolveCanonicalPeerKey(it.address).lowercase(Locale.US) }.getOrNull() }
                    .toSet()

                if (connectedPeers.isNotEmpty() && status.state == PeerConnectionState.CONNECTED) {
                    var totalPending = 0
                    for (connected in connectedPeers) {
                        runCatching {
                            val canonicalKey = resolveCanonicalPeerKey(connected.address)
                            val convId = liveConversationIdFor(canonicalKey)
                            // Respect deletion tombstones on passive reconnect events!
                            if (!deletedConversationDao.isDeleted(convId)) {
                                ensureLivePeerConversation(
                                    connected.copy(id = canonicalKey, address = canonicalKey),
                                    ConnectionState.DIRECT,
                                    allowResurrect = false
                                )
                                totalPending += messageDao.countOutgoingByStatus(
                                    conversationId = convId,
                                    statuses = listOf(MessageStatus.FAILED.name, MessageStatus.PENDING.name)
                                )
                                // Safely retry queued TEXT, IMAGE, AUDIO, and REACTION events for this peer
                                flushPendingOutboxForPeer(connected.address)
                            }
                        }
                    }
                    _reconnectedFailedCount.value = totalPending
                } else {
                    _reconnectedFailedCount.value = 0
                }

                // Always reconcile every existing non-group contact against both BT and Wi-Fi Direct
                // so disconnecting one peer marks it OFFLINE even if another peer remains connected.
                runCatching {
                    val allContacts = contactDao.observeAll().first()
                    for (c in allContacts) {
                        val isGroup = c.handle.startsWith(GroupProtocol.GROUP_ID_PREFIX)
                        if (isGroup) continue
                        val handleLower = c.handle.lowercase(Locale.US)
                        val mappedNodeId = resolveNodeIdForPeer(c.handle)
                        val mappedBtAddr = resolveBtAddressForNode(c.handle)?.lowercase(Locale.US)
                        val isBt = handleLower in connectedBtAddrs ||
                            handleLower in connectedCanonicalKeys ||
                            c.handle in connectedBtNodeIds ||
                            (mappedNodeId != null && mappedNodeId in connectedBtNodeIds) ||
                            (mappedBtAddr != null && mappedBtAddr in connectedBtAddrs)
                        val isWifi = isWifiPeerConnected(c.handle) ||
                            (mappedNodeId != null && isWifiPeerConnected(mappedNodeId))
                        if (!isBt && !isWifi && c.connectionState == ConnectionState.DIRECT.name) {
                            contactDao.upsert(
                                c.copy(
                                    connectionState = ConnectionState.OFFLINE.name,
                                    lastSeenLabel = "Disconnected",
                                    hopCount = 0
                                )
                            )
                        } else if ((isBt || isWifi) && c.connectionState != ConnectionState.DIRECT.name) {
                            contactDao.upsert(
                                c.copy(
                                    connectionState = ConnectionState.DIRECT.name,
                                    lastSeenLabel = "Connected now",
                                    hopCount = 1
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Updates the persisted connection state for an existing non-group peer contact across
     * all known aliases (nodeId / Bluetooth MAC) without resurrecting deleted conversations.
     */
    suspend fun updatePeerConnectionState(
        peerKey: String,
        state: ConnectionState,
        hopCount: Int = if (state == ConnectionState.DIRECT) 1 else 0
    ) = withContext(ioDispatcher) {
        if (peerKey.isBlank() || peerKey.startsWith(GroupProtocol.GROUP_ID_PREFIX)) return@withContext
        val aliases = linkedSetOf(peerKey)
        runCatching { resolveCanonicalPeerKey(peerKey) }.getOrNull()?.let { aliases.add(it) }
        resolveNodeIdForPeer(peerKey)?.let { nodeId ->
            aliases.add(nodeId)
            resolveBtAddressForNode(nodeId)?.let { aliases.add(it) }
        }
        resolveBtAddressForNode(peerKey)?.let { aliases.add(it) }

        val lastSeen = when (state) {
            ConnectionState.DIRECT -> "Connected now"
            ConnectionState.RELAYED -> if (hopCount > 0) "Via relay ($hopCount hops)" else "Via relay"
            ConnectionState.SEARCHING -> "Connecting…"
            ConnectionState.OFFLINE -> "Disconnected"
        }
        for (alias in aliases) {
            val contact = contactDao.getById(liveContactIdFor(alias)) ?: continue
            if (contact.handle.startsWith(GroupProtocol.GROUP_ID_PREFIX)) continue
            if (contact.connectionState != state.name || contact.hopCount != hopCount || contact.lastSeenLabel != lastSeen) {
                contactDao.upsert(
                    contact.copy(
                        connectionState = state.name,
                        lastSeenLabel = lastSeen,
                        hopCount = hopCount
                    )
                )
            }
        }
    }

    fun setActiveConversation(conversationId: String?) {
        activeConversationId = conversationId
        if (conversationId != null) {
            markConversationRead(conversationId)
            notificationManager?.clearConversation(conversationId)
        }
    }

    suspend fun getOrCreateLiveConversationId(peer: DiscoveredPeer): String = withContext(ioDispatcher) {
        val connectionState = if (peer.state == PeerConnectionState.CONNECTED) {
            ConnectionState.DIRECT
        } else {
            ConnectionState.OFFLINE
        }
        val canonicalKey = resolveCanonicalPeerKey(peer.address)
        val canonicalPeer = peer.copy(id = canonicalKey, address = canonicalKey)
        // Explicit user tap on "Open chat" clears any prior deletion tombstone
        ensureLivePeerConversation(canonicalPeer, connectionState, allowResurrect = true)
        liveConversationIdFor(canonicalKey)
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
            val canonicalSenderKey = resolveCanonicalPeerKey(incoming.senderId)
            val conversationId = liveConversationIdFor(canonicalSenderKey)
            val peer = DiscoveredPeer(
                id = canonicalSenderKey,
                name = incoming.senderName.ifBlank { "Bluetooth peer" },
                address = canonicalSenderKey,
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
            notificationManager?.notifyIncomingMessage(
                conversationId = conversationId,
                messageId = incoming.id,
                senderName = incoming.senderName.ifBlank { "Charcoal peer" },
                previewText = incoming.text,
                groupName = null,
                isFromMe = false,
                isActiveConversation = isOpen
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
            val isGroupMedia = !incoming.groupId.isNullOrBlank()
            val canonicalSenderKey = if (isGroupMedia) incoming.senderId else resolveCanonicalPeerKey(incoming.senderId)
            val conversationId = if (isGroupMedia) {
                GroupProtocol.conversationIdFor(incoming.groupId!!)
            } else {
                liveConversationIdFor(canonicalSenderKey)
            }
            if (deletedConversationDao.isDeleted(conversationId)) {
                return IncomingPersistResult.DUPLICATE_EXISTS
            }

            if (isGroupMedia) {
                val gId = incoming.groupId!!
                val dao = groupDao
                if (dao != null && dao.getGroup(gId) == null) {
                    val myNodeId = preferencesRepository.localNodeId.value
                    val myName = preferencesRepository.userProfile.value.displayName.ifBlank { "Me" }
                    val stub = GroupInfo(
                        groupId = gId,
                        name = "Group (${gId.takeLast(6)})",
                        ownerPeerId = incoming.senderId,
                        version = 1,
                        avatarColorIndex = kotlin.math.abs(gId.hashCode()) % 8,
                        members = listOf(
                            GroupMember(incoming.senderId, incoming.senderName, GroupRole.OWNER, incoming.timestampMillis),
                            GroupMember(myNodeId, myName, GroupRole.MEMBER, incoming.timestampMillis)
                        ),
                        createdAtMillis = incoming.timestampMillis,
                        updatedAtMillis = incoming.timestampMillis
                    )
                    persistGroupAndConversation(stub, "Voice message", incoming.timestampMillis)
                }
            } else {
                val peer = DiscoveredPeer(
                    id = canonicalSenderKey,
                    name = incoming.senderName.ifBlank { "Bluetooth peer" },
                    address = canonicalSenderKey,
                    state = PeerConnectionState.CONNECTED
                )
                ensureLivePeerConversation(peer, ConnectionState.DIRECT)
            }

            if (messageDao.getById(incoming.id) != null) {
                return IncomingPersistResult.DUPLICATE_EXISTS
            }

            val localTimestamp = nextLocalTimestamp(conversationId)
            val isIncomingAudio = incoming.mimeType.startsWith("audio/", ignoreCase = true) ||
                incoming.id.startsWith("aud-")
            val displayText = if (isIncomingAudio) "Voice message" else "Photo"
            val previewText = if (isGroupMedia) "${incoming.senderName}: $displayText" else displayText
            val entity = MessageEntity(
                id = incoming.id,
                conversationId = conversationId,
                senderId = incoming.senderId,
                text = displayText,
                timestampMillis = localTimestamp,
                dateGroupLabel = formatDateGroup(localTimestamp),
                isFromMe = false,
                status = MessageStatus.DELIVERED.name,
                errorReason = null,
                messageType = if (isIncomingAudio) MessageType.AUDIO.name else MessageType.IMAGE.name,
                imageLocalPath = incoming.localPath,
                imageMimeType = incoming.mimeType,
                imageSizeBytes = incoming.sizeBytes,
                imageSha256 = incoming.sha256,
                replyToMessageId = incoming.replyToMessageId,
                replyToSenderName = incoming.replyToSenderName,
                replyToPreviewText = incoming.replyToPreviewText,
                replyToIsImage = incoming.replyToIsImage,
                senderDisplayName = if (isGroupMedia) incoming.senderName else null,
                audioDurationMs = incoming.durationMs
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
                preview = previewText,
                timestamp = localTimestamp,
                isFromMe = false,
                status = MessageStatus.DELIVERED.name,
                incrementUnread = !isOpen
            )
            val groupName = if (isGroupMedia) groupDao?.getGroup(incoming.groupId!!)?.name else null
            notificationManager?.notifyIncomingMessage(
                conversationId = conversationId,
                messageId = incoming.id,
                senderName = incoming.senderName.ifBlank { "Charcoal peer" },
                previewText = displayText,
                groupName = groupName,
                isFromMe = false,
                isActiveConversation = isOpen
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
            val canonicalSenderKey = resolveCanonicalPeerKey(reaction.senderId)
            val conversationId = liveConversationIdFor(canonicalSenderKey)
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
        val statuses = listOf(OUTBOX_QUEUED, OUTBOX_FAILED)
        val aliases = linkedSetOf(peerId)
        resolveNodeIdForPeer(peerId)?.let { aliases.add(it) }
        resolveBtAddressForNode(peerId)?.let { aliases.add(it) }
        val pending = aliases
            .flatMap { alias -> outboxDao.getRetryableForPeer(peerId = alias, statuses = statuses) }
            .distinctBy { it.eventId }
            .sortedBy { it.createdAtMillis }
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
                    dispatchReaction(event.peerId, reaction)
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
            dispatchReaction(
                peerId = peerId,
                reaction = TransportReaction(
                    messageId = messageId,
                    senderId = SELF_SENDER_ID,
                    emoji = newEmoji,
                    timestampMillis = now,
                    eventId = eventId
                )
            )
        }
    }

    /**
     * Routes reaction updates through the existing [MeshRelayEngine] + [CompositeMeshSink]
     * (Wi-Fi Direct preferred, Bluetooth RFCOMM fallback, no duplicate send) whenever the
     * peer has a known stable `nodeId`. Falls back to direct Bluetooth RFCOMM only for
     * legacy peers without a mapped `nodeId`.
     */
    internal suspend fun dispatchReaction(peerId: String, reaction: TransportReaction): Boolean {
        val relay = meshRelayEngine
        val resolvedNodeId = resolveNodeIdForPeer(peerId)
        if (relay != null && resolvedNodeId != null) {
            val payload = """{"messageId":${MeshJson.quote(reaction.messageId)},"emoji":${MeshJson.quote(reaction.emoji)}}"""
            val outcome = relay.originateEnvelope(
                messageId = reaction.eventId,
                destinationPeerId = resolvedNodeId,
                payloadType = MeshPayloadType.REACTION,
                payloadJson = payload
            )
            val currentOutboxStatus = outboxDao.getById(reaction.eventId)?.status
            if (currentOutboxStatus == OUTBOX_ACKED) {
                return true // Synchronous E2E ACK already marked outbox ACKNOWLEDGED
            }
            return when (outcome.deliveryState) {
                MeshDeliveryState.ACKNOWLEDGED_BY_DESTINATION,
                MeshDeliveryState.REACHED_DESTINATION -> {
                    outboxDao.updateStatus(reaction.eventId, OUTBOX_ACKED, null, System.currentTimeMillis())
                    true
                }
                MeshDeliveryState.FORWARDED_TO_RELAY -> {
                    // Handed off to transport/relay; wait for E2E ACK to mark OUTBOX_ACKED
                    outboxDao.updateStatus(reaction.eventId, OUTBOX_QUEUED, null, System.currentTimeMillis())
                    true
                }
                MeshDeliveryState.ACCEPTED_LOCAL -> {
                    outboxDao.updateStatus(reaction.eventId, OUTBOX_QUEUED, outcome.reason, System.currentTimeMillis())
                    false
                }
                else -> {
                    outboxDao.updateStatus(reaction.eventId, OUTBOX_FAILED, outcome.reason ?: "Reaction send failed", System.currentTimeMillis())
                    false
                }
            }
        }

        val acked = transport.sendReaction(reaction)
        if (acked) {
            outboxDao.updateStatus(reaction.eventId, OUTBOX_ACKED, null, System.currentTimeMillis())
        } else {
            outboxDao.updateStatus(reaction.eventId, OUTBOX_FAILED, "Waiting for peer reconnect", System.currentTimeMillis())
        }
        return acked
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
    override fun deleteConversations(conversationIds: Set<String>) {
        conversationIds.toList().forEach { deleteConversation(it) }
    }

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

    override fun sendAudio(
        conversationId: String,
        localPath: String,
        durationMs: Long,
        replyTo: ReplyPreview?
    ) {
        if (!isLiveConversation(conversationId)) return
        val file = File(localPath)
        if (!file.exists() || file.length() <= 0L) return

        val messageId = "aud-${UUID.randomUUID()}"
        val localName = preferencesRepository.userProfile.value.displayName
            .ifBlank { "Charcoal peer" }

        scope.launch {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(8 * 1024)
                var read = input.read(buf)
                while (read != -1) {
                    digest.update(buf, 0, read)
                    read = input.read(buf)
                }
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val localTimestamp = nextLocalTimestamp(conversationId)
            val peerId = conversationDao.getById(conversationId)
                ?.let { contactDao.getById(it.contactId)?.handle }
                .orEmpty()

            val pendingEntity = MessageEntity(
                id = messageId,
                conversationId = conversationId,
                senderId = SELF_SENDER_ID,
                text = "Voice message",
                timestampMillis = localTimestamp,
                dateGroupLabel = formatDateGroup(localTimestamp),
                isFromMe = true,
                status = MessageStatus.PENDING.name,
                errorReason = null,
                messageType = MessageType.AUDIO.name,
                imageLocalPath = file.absolutePath,
                imageMimeType = "audio/mp4",
                imageSizeBytes = file.length(),
                imageSha256 = sha256,
                replyToMessageId = replyTo?.messageId,
                replyToSenderName = replyTo?.senderName,
                replyToPreviewText = replyTo?.snippet,
                replyToIsImage = replyTo?.isImage ?: false,
                audioDurationMs = durationMs.coerceAtLeast(0L)
            )

            val insertedRow = messageDao.insertIgnore(pendingEntity)
            if (insertedRow == -1L) return@launch

            outboxDao.upsert(
                OutboxEventEntity(
                    eventId = messageId,
                    conversationId = conversationId,
                    peerId = peerId,
                    eventType = EVENT_IMAGE, // Reuses the existing chunked binary transfer pipeline
                    payloadJson = """{"messageId":"${escapeJson(messageId)}"}""",
                    status = OUTBOX_QUEUED,
                    createdAtMillis = localTimestamp,
                    updatedAtMillis = localTimestamp
                )
            )

            conversationDao.updateLatestMessage(
                conversationId = conversationId,
                preview = "Voice message",
                timestamp = localTimestamp,
                isFromMe = true,
                status = MessageStatus.PENDING.name,
                incrementUnread = false
            )

            transmitPersistedImage(conversationId, pendingEntity, localName)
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

            if (existing.messageType == MessageType.IMAGE.name || existing.messageType == MessageType.AUDIO.name) {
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
        val groupId = GroupProtocol.groupIdFromConversation(conversationId)
        if (groupId != null) {
            transmitGroupMessage(groupId, conversationId, entity, senderName)
            return
        }

        val targetHandle = conversationDao.getById(conversationId)
            ?.let { contactDao.getById(it.contactId)?.handle }
            .orEmpty()
        val resolvedNodeId = resolveNodeIdForPeer(targetHandle)
        val relay = meshRelayEngine
        if (resolvedNodeId != null && relay != null &&
            (targetHandle.startsWith("node-") || isWifiPeerConnected(resolvedNodeId))
        ) {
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
                destinationPeerId = resolvedNodeId,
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

    private suspend fun transmitGroupMessage(
        groupId: String,
        conversationId: String,
        entity: MessageEntity,
        senderName: String
    ) {
        val dao = groupDao
        val relay = meshRelayEngine
        if (dao == null || relay == null) {
            updateMessageAndPreviewStatus(
                conversationId = conversationId,
                messageId = entity.id,
                expectedTimestamp = entity.timestampMillis,
                status = MessageStatus.FAILED,
                errorReason = "Group mesh relay unavailable"
            )
            return
        }

        val myNodeId = preferencesRepository.localNodeId.value
        val recipients = dao.getMembers(groupId)
            .map { it.peerId }
            .filter { it != myNodeId }
            .distinct()

        if (recipients.isEmpty()) {
            updateMessageAndPreviewStatus(
                conversationId = conversationId,
                messageId = entity.id,
                expectedTimestamp = entity.timestampMillis,
                status = MessageStatus.SENT,
                errorReason = null
            )
            return
        }

        val payloadJson = GroupMessagePayload(
            groupId = groupId,
            messageId = entity.id,
            senderId = myNodeId,
            senderName = senderName,
            text = entity.text,
            timestampMillis = entity.timestampMillis,
            replyToMessageId = entity.replyToMessageId,
            replyToSenderName = entity.replyToSenderName,
            replyToPreviewText = entity.replyToPreviewText,
            replyToIsImage = entity.replyToIsImage
        ).toJsonString()

        var sentCount = 0
        var queuedCount = 0
        var deliveredCount = 0
        val now = System.currentTimeMillis()

        // Recipient-based delivery: send individually to each intended group member (no blind broadcast)
        for (recipientId in recipients) {
            dao.upsertDelivery(
                GroupMessageDeliveryEntity(
                    messageId = entity.id,
                    groupId = groupId,
                    recipientPeerId = recipientId,
                    status = GroupDeliveryStatus.QUEUED.name,
                    updatedAtMillis = now
                )
            )
            val envId = GroupProtocol.envelopeIdForRecipient(entity.id, recipientId)
            val outcome = relay.originateEnvelope(
                messageId = envId,
                destinationPeerId = recipientId,
                payloadType = MeshPayloadType.GROUP_MESSAGE,
                payloadJson = payloadJson
            )
            // Respect synchronous E2E ACK that may already have marked this recipient DELIVERED
            val existingRow = dao.getDeliveriesForMessage(entity.id)
                .firstOrNull { it.recipientPeerId == recipientId }
            if (existingRow?.status == GroupDeliveryStatus.DELIVERED.name) {
                deliveredCount += 1
                continue
            }
            when (outcome.deliveryState) {
                MeshDeliveryState.ACKNOWLEDGED_BY_DESTINATION,
                MeshDeliveryState.REACHED_DESTINATION -> {
                    dao.updateDeliveryStatus(entity.id, recipientId, GroupDeliveryStatus.DELIVERED.name, now)
                    deliveredCount += 1
                }
                MeshDeliveryState.FORWARDED_TO_RELAY -> {
                    dao.updateDeliveryStatus(entity.id, recipientId, GroupDeliveryStatus.SENT.name, now)
                    sentCount += 1
                }
                MeshDeliveryState.ACCEPTED_LOCAL -> {
                    dao.updateDeliveryStatus(entity.id, recipientId, GroupDeliveryStatus.QUEUED.name, now)
                    queuedCount += 1
                }
                else -> {
                    dao.updateDeliveryStatus(entity.id, recipientId, GroupDeliveryStatus.FAILED.name, now)
                }
            }
        }

        val overallStatus = when {
            deliveredCount == recipients.size -> MessageStatus.DELIVERED
            sentCount > 0 || deliveredCount > 0 -> MessageStatus.SENT
            queuedCount > 0 -> MessageStatus.PENDING
            else -> MessageStatus.FAILED
        }
        val err = if (overallStatus == MessageStatus.FAILED) "No recipients reachable" else null
        outboxDao.updateStatus(
            entity.id,
            if (overallStatus == MessageStatus.DELIVERED) OUTBOX_ACKED else if (overallStatus == MessageStatus.FAILED) OUTBOX_FAILED else OUTBOX_QUEUED,
            err,
            System.currentTimeMillis()
        )
        updateMessageAndPreviewStatus(
            conversationId = conversationId,
            messageId = entity.id,
            expectedTimestamp = entity.timestampMillis,
            status = overallStatus,
            errorReason = err
        )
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

        val groupId = GroupProtocol.groupIdFromConversation(conversationId)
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
            replyToIsImage = entity.replyToIsImage,
            groupId = groupId,
            durationMs = entity.audioDurationMs
        )

        if (groupId != null) {
            val dao = groupDao
            val myNodeId = preferencesRepository.localNodeId.value
            val recipients = dao?.getMembers(groupId)
                ?.map { it.peerId }
                ?.filter { it != myNodeId }
                ?.distinct()
                .orEmpty()
            if (recipients.isEmpty()) {
                applySendResult(
                    conversationId,
                    entity.id,
                    entity.timestampMillis,
                    SendResult.Failed(entity.id, "No group members to send to")
                )
                return
            }
            var deliveredCount = 0
            val sender = mediaSenderOverride
            for (recipientId in recipients) {
                val res = if (sender != null) {
                    sender(
                        recipientId,
                        imageMsg,
                        {},
                        { id ->
                            updateMessageAndPreviewStatus(
                                conversationId = conversationId,
                                messageId = id,
                                expectedTimestamp = entity.timestampMillis,
                                status = MessageStatus.SENT,
                                errorReason = null
                            )
                        }
                    )
                } else {
                    transport.sendMediaToPeer(
                        peerNodeIdOrAddress = recipientId,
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
                }
                if (res is SendResult.Delivered) {
                    deliveredCount += 1
                    dao?.updateDeliveryStatus(
                        entity.id,
                        recipientId,
                        GroupDeliveryStatus.DELIVERED.name,
                        System.currentTimeMillis()
                    )
                }
            }
            val finalResult = when {
                deliveredCount == recipients.size -> SendResult.Delivered(entity.id)
                deliveredCount > 0 -> {
                    updateMessageAndPreviewStatus(
                        conversationId = conversationId,
                        messageId = entity.id,
                        expectedTimestamp = entity.timestampMillis,
                        status = MessageStatus.SENT,
                        errorReason = "Sent to $deliveredCount/${recipients.size} directly connected members"
                    )
                    return
                }
                else -> SendResult.Failed(
                    entity.id,
                    "Group members not directly connected (multi-hop media relay not yet supported)"
                )
            }
            applySendResult(conversationId, entity.id, entity.timestampMillis, finalResult)
            return
        }

        val targetHandle = conversationDao.getById(conversationId)
            ?.let { contactDao.getById(it.contactId)?.handle }
            .orEmpty()
        val resolvedTarget = resolveNodeIdForPeer(targetHandle) ?: targetHandle
        val sender = mediaSenderOverride
        val result = if (sender != null && resolvedTarget.isNotBlank()) {
            sender(
                resolvedTarget,
                imageMsg,
                {},
                { id ->
                    updateMessageAndPreviewStatus(
                        conversationId = conversationId,
                        messageId = id,
                        expectedTimestamp = entity.timestampMillis,
                        status = MessageStatus.SENT,
                        errorReason = null
                    )
                }
            )
        } else {
            transport.sendImage(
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
        }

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
        return conversationId.startsWith("conv-peer-") || GroupProtocol.isGroupConversation(conversationId)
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
        val groupId = GroupProtocol.groupIdFromConversation(id)
        val parsedMembers = if (groupId != null) {
            contact.department.substringBefore(" ").toIntOrNull() ?: 0
        } else {
            0
        }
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
            pinnedAtMillis = pinnedAtMillis,
            isGroup = groupId != null,
            groupId = groupId,
            memberCount = parsedMembers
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
            reactions = reactions,
            senderDisplayName = senderDisplayName,
            audioDurationMs = audioDurationMs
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
