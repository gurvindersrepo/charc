package com.campus.charcoal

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
import com.campus.charcoal.data.repository.DemoMessengerRepository
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.repository.PreferencesRepository
import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.IncomingPersistResult
import com.campus.charcoal.data.transport.OfflineTransport
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.SendResult
import com.campus.charcoal.data.transport.TransferProgress
import com.campus.charcoal.data.transport.TransportImageMessage
import com.campus.charcoal.data.transport.TransportMessage
import com.campus.charcoal.data.transport.TransportReaction
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.MessageStatus
import com.campus.charcoal.model.ReplyPreview
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReliabilityUnitTest {

    private class FakeContactDao : ContactDao {
        val items = MutableStateFlow<Map<String, ContactEntity>>(emptyMap())
        override fun observeAll(): Flow<List<ContactEntity>> = items.map { it.values.toList() }
        override suspend fun getById(id: String): ContactEntity? = items.value[id]
        override suspend fun upsert(contact: ContactEntity) {
            items.value = items.value + (contact.id to contact)
        }
        override suspend fun upsertAll(contacts: List<ContactEntity>) {
            items.value = items.value + contacts.associateBy { it.id }
        }
        override suspend fun markAllConnectionState(state: String, lastSeen: String) {
            items.value = items.value.mapValues { (_, v) ->
                v.copy(connectionState = state, lastSeenLabel = lastSeen, hopCount = 0)
            }
        }
        override suspend fun updateAvatar(id: String, localPath: String, sha256: String) {
            items.value[id]?.let { existing ->
                items.value = items.value + (id to existing.copy(avatarLocalPath = localPath, avatarSha256 = sha256))
            }
        }
    }

    private class FakeConversationDao : ConversationDao {
        val items = MutableStateFlow<Map<String, ConversationEntity>>(emptyMap())
        override fun observeAll(): Flow<List<ConversationEntity>> = items.map { map ->
            map.values.sortedWith(
                compareByDescending<ConversationEntity> { it.isPinned }
                    .thenByDescending { if (it.isPinned) (it.pinnedAtMillis ?: 0L) else 0L }
                    .thenByDescending { it.lastMessageTimestamp }
            )
        }
        override suspend fun getById(id: String): ConversationEntity? = items.value[id]
        override suspend fun clearUnread(conversationId: String) {
            items.value[conversationId]?.let { upsert(it.copy(unreadCount = 0)) }
        }
        override suspend fun updatePinState(conversationId: String, pinned: Boolean, pinnedAtMillis: Long?) {
            items.value[conversationId]?.let {
                upsert(it.copy(isPinned = pinned, pinnedAtMillis = pinnedAtMillis))
            }
        }
        override suspend fun updateLatestMessage(
            conversationId: String,
            preview: String,
            timestamp: Long,
            isFromMe: Boolean,
            status: String,
            incrementUnread: Boolean
        ) {
            items.value[conversationId]?.let { existing ->
                upsert(
                    existing.copy(
                        lastMessagePreview = preview,
                        lastMessageTimestamp = timestamp,
                        isLastMessageFromMe = isFromMe,
                        lastMessageStatus = status,
                        unreadCount = if (incrementUnread) existing.unreadCount + 1 else 0
                    )
                )
            }
        }
        override suspend fun updateLatestMessageStatusIfMatches(
            conversationId: String,
            expectedTimestamp: Long,
            status: String
        ) {
            items.value[conversationId]?.let { existing ->
                if (existing.isLastMessageFromMe && existing.lastMessageTimestamp == expectedTimestamp) {
                    upsert(existing.copy(lastMessageStatus = status))
                }
            }
        }
        override suspend fun upsert(conversation: ConversationEntity) {
            items.value = items.value + (conversation.id to conversation)
        }
        override suspend fun deleteById(conversationId: String) {
            items.value = items.value - conversationId
        }
        override suspend fun deleteAll() {
            items.value = emptyMap()
        }
    }

    private class FakeMessageDao : MessageDao {
        val items = MutableStateFlow<Map<String, MessageEntity>>(emptyMap())
        var failNextInsert: Boolean = false
        val statusHistory = mutableListOf<Pair<String, String>>()

        override fun observeForConversation(conversationId: String): Flow<List<MessageEntity>> =
            items.map { map ->
                map.values
                    .filter { it.conversationId == conversationId }
                    .sortedWith(compareBy<MessageEntity> { it.timestampMillis }.thenBy { it.id })
            }

        override suspend fun getById(messageId: String): MessageEntity? = items.value[messageId]

        override suspend fun getImagePathsForConversation(conversationId: String): List<String> =
            items.value.values.filter { it.conversationId == conversationId }.mapNotNull { it.imageLocalPath }

        override suspend fun countByImageLocalPath(path: String): Int =
            items.value.values.count { it.imageLocalPath == path }

        override suspend fun insertIgnore(message: MessageEntity): Long {
            if (failNextInsert) {
                failNextInsert = false
                throw RuntimeException("Simulated SQLite write failure")
            }
            if (items.value.containsKey(message.id)) return -1L
            items.value = items.value + (message.id to message)
            return 1L
        }

        override suspend fun updateStatusAndError(messageId: String, status: String, errorReason: String?) {
            statusHistory.add(messageId to status)
            items.value[messageId]?.let { existing ->
                items.value = items.value + (messageId to existing.copy(status = status, errorReason = errorReason))
            }
        }

        override fun observeOutgoingCountByStatus(conversationId: String, statuses: List<String>): Flow<Int> =
            items.map { map ->
                map.values.count { it.conversationId == conversationId && it.isFromMe && it.status in statuses }
            }

        override suspend fun countOutgoingByStatus(conversationId: String, statuses: List<String>): Int =
            items.value.values.count { it.conversationId == conversationId && it.isFromMe && it.status in statuses }

        override suspend fun reconcileInFlightMessages(
            inFlightStatuses: List<String>,
            failedStatus: String,
            reason: String
        ) {
            items.value = items.value.mapValues { (_, msg) ->
                if (msg.status in inFlightStatuses) {
                    msg.copy(status = failedStatus, errorReason = reason)
                } else msg
            }
        }

        override suspend fun getMaxTimestampForConversation(conversationId: String): Long? =
            items.value.values.filter { it.conversationId == conversationId }.maxOfOrNull { it.timestampMillis }

        override suspend fun deleteForConversation(conversationId: String) {
            items.value = items.value.filterValues { it.conversationId != conversationId }
        }

        override suspend fun deleteAll() {
            items.value = emptyMap()
        }
    }

    private class FakeReactionDao(
        private val messageDao: FakeMessageDao? = null
    ) : ReactionDao {
        val items = MutableStateFlow<Map<Pair<String, String>, ReactionEntity>>(emptyMap())
        override fun observeAll(): Flow<List<ReactionEntity>> = items.map { it.values.toList() }
        override fun observeForMessage(messageId: String): Flow<List<ReactionEntity>> =
            items.map { map -> map.values.filter { it.messageId == messageId } }
        override suspend fun getForUser(messageId: String, senderId: String): ReactionEntity? =
            items.value[messageId to senderId]
        override suspend fun upsert(reaction: ReactionEntity) {
            items.value = items.value + ((reaction.messageId to reaction.senderId) to reaction)
        }
        override suspend fun deleteForUser(messageId: String, senderId: String) {
            items.value = items.value - (messageId to senderId)
        }
        override suspend fun deleteForConversation(conversationId: String) {
            val msgIds = messageDao?.items?.value?.values
                ?.filter { it.conversationId == conversationId }
                ?.map { it.id }?.toSet().orEmpty()
            items.value = items.value.filterKeys { it.first !in msgIds }
        }
        override suspend fun deleteAll() {
            items.value = emptyMap()
        }
    }

    private class FakeOutboxDao : OutboxDao {
        val items = MutableStateFlow<Map<String, OutboxEventEntity>>(emptyMap())
        override suspend fun getRetryableForPeer(peerId: String, statuses: List<String>): List<OutboxEventEntity> =
            items.value.values.filter { it.peerId == peerId && it.status in statuses && it.retryCount < it.maxRetries }
                .sortedBy { it.createdAtMillis }
        override suspend fun getById(eventId: String): OutboxEventEntity? = items.value[eventId]
        override fun observeForConversation(conversationId: String): Flow<List<OutboxEventEntity>> =
            items.map { map -> map.values.filter { it.conversationId == conversationId } }
        override suspend fun upsert(event: OutboxEventEntity) {
            items.value = items.value + (event.eventId to event)
        }
        override suspend fun updateStatus(eventId: String, status: String, error: String?, updatedAt: Long) {
            items.value[eventId]?.let {
                items.value = items.value + (eventId to it.copy(status = status, lastError = error, updatedAtMillis = updatedAt))
            }
        }
        override suspend fun markRetryAttempt(eventId: String, status: String, error: String?, updatedAt: Long) {
            items.value[eventId]?.let {
                items.value = items.value + (eventId to it.copy(status = status, retryCount = it.retryCount + 1, lastError = error, updatedAtMillis = updatedAt))
            }
        }
        override suspend fun resetInFlightToQueued(updatedAt: Long) {
            items.value = items.value.mapValues { (_, v) ->
                if (v.status == "SENDING") v.copy(status = "QUEUED", updatedAtMillis = updatedAt) else v
            }
        }
        override suspend fun deleteById(eventId: String) {
            items.value = items.value - eventId
        }
        override suspend fun deleteForConversation(conversationId: String) {
            items.value = items.value.filterValues { it.conversationId != conversationId }
        }
        override suspend fun deleteAll() {
            items.value = emptyMap()
        }
    }

    private class FakeDeletedConversationDao : DeletedConversationDao {
        val items = mutableMapOf<String, DeletedConversationEntity>()
        override suspend fun isDeleted(conversationId: String): Boolean = items.containsKey(conversationId)
        override suspend fun getById(conversationId: String): DeletedConversationEntity? = items[conversationId]
        override suspend fun insert(tombstone: DeletedConversationEntity) {
            items[tombstone.conversationId] = tombstone
        }
        override suspend fun delete(conversationId: String) {
            items.remove(conversationId)
        }
    }

    private class FakeTransport : OfflineTransport {
        val status = MutableStateFlow(TransportStatus())
        val incoming = MutableSharedFlow<TransportMessage>(extraBufferCapacity = 16)
        val progress = MutableStateFlow<Map<String, TransferProgress>>(emptyMap())
        var handler: (suspend (TransportMessage) -> IncomingPersistResult)? = null
        var imageHandler: (suspend (TransportImageMessage) -> IncomingPersistResult)? = null
        var reactionHandler: (suspend (TransportReaction) -> IncomingPersistResult)? = null
        var sentMessages = mutableListOf<TransportMessage>()
        var sentReactions = mutableListOf<TransportReaction>()
        var nextSendResult: (TransportMessage) -> SendResult = { SendResult.Delivered(it.id) }
        var nextReactionAck: Boolean = true

        override fun startListening() {}
        override fun stopListening() {}
        override fun startDiscovery() {}
        override fun stopDiscovery() {}
        override fun connect(peerId: String) {}
        override fun setIncomingMessageHandler(handler: suspend (TransportMessage) -> IncomingPersistResult) {
            this.handler = handler
        }
        override fun setIncomingImageHandler(handler: suspend (TransportImageMessage) -> IncomingPersistResult) {
            this.imageHandler = handler
        }
        override fun setIncomingReactionHandler(handler: suspend (TransportReaction) -> IncomingPersistResult) {
            this.reactionHandler = handler
        }
        override fun observeTransferProgress(): Flow<Map<String, TransferProgress>> = progress
        override suspend fun sendReaction(reaction: TransportReaction): Boolean {
            sentReactions.add(reaction)
            return nextReactionAck
        }
        override suspend fun sendMessage(
            message: TransportMessage,
            onLocalSent: suspend (String) -> Unit
        ): SendResult {
            sentMessages.add(message)
            val result = nextSendResult(message)
            if (result is SendResult.Delivered) {
                onLocalSent(message.id)
            }
            return result
        }
        override fun disconnect() {
            status.value = status.value.copy(state = PeerConnectionState.DISCONNECTED, connectedPeer = null)
        }
        override fun observeConnectionState(): Flow<TransportStatus> = status
        override fun observeIncomingMessages(): Flow<TransportMessage> = incoming
    }

    private fun createRepo(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        contactDao: FakeContactDao = FakeContactDao(),
        convDao: FakeConversationDao = FakeConversationDao(),
        msgDao: FakeMessageDao = FakeMessageDao(),
        reactionDao: FakeReactionDao = FakeReactionDao(msgDao),
        outboxDao: FakeOutboxDao = FakeOutboxDao(),
        deletedDao: FakeDeletedConversationDao = FakeDeletedConversationDao(),
        transport: FakeTransport = FakeTransport()
    ): HybridMessengerRepository {
        return HybridMessengerRepository(
            contactDao = contactDao,
            conversationDao = convDao,
            messageDao = msgDao,
            reactionDao = reactionDao,
            outboxDao = outboxDao,
            deletedConversationDao = deletedDao,
            demoRepository = DemoMessengerRepository(),
            transport = transport,
            preferencesRepository = PreferencesRepository(),
            ioDispatcher = dispatcher
        )
    }

    @Test
    fun incomingMessage_persistsBeforeAuthorizingAck() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val repo = createRepo(dispatcher, msgDao = msgDao)
        advanceUntilIdle()

        val result = repo.persistIncomingAndConfirm(
            TransportMessage("msg-1", "AA:BB:CC:DD:EE:FF", "Phone B", "Hello offline", 1_000L)
        )
        assertEquals(IncomingPersistResult.PERSISTED, result)
        assertNotNull(msgDao.getById("msg-1"))
    }

    @Test
    fun incomingMessage_databaseFailureDoesNotAck() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val repo = createRepo(dispatcher, msgDao = msgDao)
        advanceUntilIdle()

        msgDao.failNextInsert = true
        val result = repo.persistIncomingAndConfirm(
            TransportMessage("msg-db-fail", "AA:BB:CC:DD:EE:FF", "Phone B", "Should not ACK", 1_000L)
        )
        assertEquals(IncomingPersistResult.FAILED, result)
        assertNull(msgDao.getById("msg-db-fail"))
    }

    @Test
    fun duplicateIncomingMessage_storedOnceAndStillAcknowledged() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val repo = createRepo(dispatcher, msgDao = msgDao)
        advanceUntilIdle()

        val incoming = TransportMessage("msg-dup", "AA:BB:CC:DD:EE:FF", "Phone B", "Only once", 2_000L)
        assertEquals(IncomingPersistResult.PERSISTED, repo.persistIncomingAndConfirm(incoming))
        assertEquals(IncomingPersistResult.DUPLICATE_EXISTS, repo.persistIncomingAndConfirm(incoming))
        assertEquals(1, msgDao.items.value.values.count { it.id == "msg-dup" })
    }

    @Test
    fun outgoingMessage_disconnectTransitionsToFailedWithReason() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val transport = FakeTransport()
        val repo = createRepo(dispatcher, msgDao = msgDao, transport = transport)
        val peer = DiscoveredPeer("11:22:33:44:55:66", "Phone B", "11:22:33:44:55:66", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)
        transport.nextSendResult = { SendResult.Failed(it.id, "Disconnected before acknowledgement") }

        repo.sendMessage(convId, "Will fail")
        advanceUntilIdle()

        val stored = msgDao.items.value.values.single()
        assertEquals(MessageStatus.FAILED.name, stored.status)
        assertEquals("Disconnected before acknowledgement", stored.errorReason)
    }

    @Test
    fun retryMessage_reusesSameIdAndReachesDelivered() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val transport = FakeTransport()
        val repo = createRepo(dispatcher, msgDao = msgDao, transport = transport)
        val peer = DiscoveredPeer("11:22:33:44:55:66", "Phone B", "11:22:33:44:55:66", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)

        transport.nextSendResult = { SendResult.Failed(it.id, "Write failed") }
        repo.sendMessage(convId, "Retry me")
        advanceUntilIdle()

        val original = msgDao.items.value.values.single()
        assertEquals(MessageStatus.FAILED.name, original.status)

        transport.nextSendResult = { SendResult.Delivered(it.id) }
        repo.retryMessage(convId, original.id)
        advanceUntilIdle()

        assertEquals(1, msgDao.items.value.size)
        assertEquals(transport.sentMessages[0].id, transport.sentMessages[1].id)
        assertEquals(MessageStatus.DELIVERED.name, msgDao.getById(original.id)?.status)
    }

    @Test
    fun reactionOutbox_persistsOfflineAndRetriesOnlyForMatchingPeer() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val outboxDao = FakeOutboxDao()
        val transport = FakeTransport()
        transport.nextReactionAck = false
        val repo = createRepo(dispatcher, outboxDao = outboxDao, transport = transport)
        val peerA = DiscoveredPeer("AA:AA:AA:AA:AA:AA", "Phone A", "AA:AA:AA:AA:AA:AA", state = PeerConnectionState.CONNECTED)
        val convA = repo.getOrCreateLiveConversationId(peerA)

        repo.toggleReaction(convA, "m-1", "🔥")
        advanceUntilIdle()

        val event = outboxDao.items.value.values.single()
        assertEquals("FAILED", event.status)
        assertEquals("AA:AA:AA:AA:AA:AA", event.peerId)

        // Wrong peer must NOT retry peerA's reaction
        transport.nextReactionAck = true
        transport.sentReactions.clear()
        repo.flushQueuedReactionsForPeer("BB:BB:BB:BB:BB:BB")
        assertTrue(transport.sentReactions.isEmpty())

        // Matching peer retries and acknowledges
        repo.flushQueuedReactionsForPeer("AA:AA:AA:AA:AA:AA")
        assertEquals(1, transport.sentReactions.size)
        assertEquals("ACKNOWLEDGED", outboxDao.getById(event.eventId)?.status)
    }

    @Test
    fun staleIncomingReaction_doesNotOverwriteNewerState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val reactionDao = FakeReactionDao(msgDao)
        val repo = createRepo(dispatcher, msgDao = msgDao, reactionDao = reactionDao)
        advanceUntilIdle()

        repo.persistIncomingReaction(TransportReaction("m-1", "AA:BB:CC:DD:EE:FF", "❤️", 2_000L, "e-new"))
        repo.persistIncomingReaction(TransportReaction("m-1", "AA:BB:CC:DD:EE:FF", "😢", 1_000L, "e-old"))

        val stored = reactionDao.getForUser("m-1", "AA:BB:CC:DD:EE:FF")
        assertEquals("❤️", stored?.emoji)
    }

    @Test
    fun pinConversation_persistsAndSortsByPinTime() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val convDao = FakeConversationDao()
        val repo = createRepo(dispatcher, convDao = convDao)
        val p1 = DiscoveredPeer("11:11:11:11:11:11", "One", "11:11:11:11:11:11", state = PeerConnectionState.CONNECTED)
        val p2 = DiscoveredPeer("22:22:22:22:22:22", "Two", "22:22:22:22:22:22", state = PeerConnectionState.CONNECTED)
        val c1 = repo.getOrCreateLiveConversationId(p1)
        val c2 = repo.getOrCreateLiveConversationId(p2)

        convDao.updatePinState(c1, true, 100L)
        convDao.updatePinState(c2, true, 200L)

        val ordered = convDao.observeAll().first()
        assertEquals(c2, ordered[0].id)
        assertEquals(c1, ordered[1].id)
    }

    @Test
    fun deleteConversation_cleansDataAndPreventsStaleResurrection() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val contactDao = FakeContactDao()
        val convDao = FakeConversationDao()
        val msgDao = FakeMessageDao()
        val reactionDao = FakeReactionDao(msgDao)
        val outboxDao = FakeOutboxDao()
        val deletedDao = FakeDeletedConversationDao()
        val repo = createRepo(
            dispatcher,
            contactDao = contactDao,
            convDao = convDao,
            msgDao = msgDao,
            reactionDao = reactionDao,
            outboxDao = outboxDao,
            deletedDao = deletedDao
        )
        val peer = DiscoveredPeer("CC:CC:CC:CC:CC:CC", "Phone C", "CC:CC:CC:CC:CC:CC", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)
        repo.persistIncomingAndConfirm(TransportMessage("m-del", "CC:CC:CC:CC:CC:CC", "Phone C", "Bye", 1000L))
        repo.persistIncomingReaction(TransportReaction("m-del", "CC:CC:CC:CC:CC:CC", "👍", 1001L, "r-1"))

        repo.deleteConversation(convId)
        advanceUntilIdle()

        assertNull(convDao.getById(convId))
        assertTrue(msgDao.items.value.isEmpty())
        assertTrue(reactionDao.items.value.isEmpty())
        assertTrue(deletedDao.isDeleted(convId))

        // Stale Bluetooth message must NOT resurrect deleted conversation
        val staleResult = repo.persistIncomingAndConfirm(
            TransportMessage("m-stale", "CC:CC:CC:CC:CC:CC", "Phone C", "Ghost", 1002L)
        )
        assertEquals(IncomingPersistResult.DUPLICATE_EXISTS, staleResult)
        assertNull(convDao.getById(convId))
        assertFalse(msgDao.items.value.containsKey("m-stale"))
    }

    @Test
    fun startupReconcilesStuckInFlightMessagesAndOutbox() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        msgDao.insertIgnore(
            MessageEntity("m-pending", "conv-peer-aa", "local-self", "Stuck pending", 100L, "Today", true, MessageStatus.PENDING.name)
        )
        outboxDao.upsert(
            OutboxEventEntity("ev-1", "conv-peer-aa", "AA:BB", "REACTION", "{}", "SENDING", 0, 3, null, 100L, 100L)
        )

        createRepo(dispatcher, msgDao = msgDao, outboxDao = outboxDao)
        advanceUntilIdle()

        assertEquals(MessageStatus.FAILED.name, msgDao.getById("m-pending")?.status)
        assertEquals("QUEUED", outboxDao.getById("ev-1")?.status)
    }

    @Test
    fun skewedRemoteTimestampNeverInterleavesMessageOrder() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val transport = FakeTransport()
        val repo = createRepo(dispatcher, transport = transport)
        val peer = DiscoveredPeer("AA:BB:CC:DD:EE:FF", "Phone B", "AA:BB:CC:DD:EE:FF", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)
        transport.nextSendResult = { SendResult.Delivered(it.id) }

        repo.sendMessage(convId, "First (local)")
        advanceUntilIdle()

        repo.persistIncomingAndConfirm(
            TransportMessage(
                id = "m-past-clock",
                senderId = "AA:BB:CC:DD:EE:FF",
                senderName = "Phone B",
                text = "Second (skewed clock)",
                timestampMillis = System.currentTimeMillis() - 600_000L
            )
        )

        val ordered = repo.observeMessages(convId).first()
        assertEquals(2, ordered.size)
        assertEquals("First (local)", ordered[0].text)
        assertEquals("Second (skewed clock)", ordered[1].text)
        assertTrue(ordered[1].timestampMillis > ordered[0].timestampMillis)
    }

    @Test
    fun incomingImage_persistsMetadataOnlyAndDeduplicates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val repo = createRepo(dispatcher, msgDao = msgDao)
        advanceUntilIdle()

        val incomingImage = TransportImageMessage(
            id = "img-test-1",
            senderId = "AA:BB:CC:DD:EE:FF",
            senderName = "Phone B",
            localPath = "/data/user/0/com.campus.charcoal/files/images/img-test-1.jpg",
            fileName = "img-test-1.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 48_123L,
            sha256 = "abc123def456",
            timestampMillis = 5_000L
        )

        assertEquals(IncomingPersistResult.PERSISTED, repo.persistIncomingImageAndConfirm(incomingImage))
        assertEquals(IncomingPersistResult.DUPLICATE_EXISTS, repo.persistIncomingImageAndConfirm(incomingImage))
        assertEquals("IMAGE", msgDao.getById("img-test-1")?.messageType)
    }

    @Test
    fun replyMessage_persistsReplyReferenceAndSendsOverTransport() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val transport = FakeTransport()
        val repo = createRepo(dispatcher, msgDao = msgDao, transport = transport)
        val peer = DiscoveredPeer("AA:BB:CC:DD:EE:FF", "Phone B", "AA:BB:CC:DD:EE:FF", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)
        transport.nextSendResult = { SendResult.Delivered(it.id) }

        val replyTarget = ReplyPreview("orig-1", "Phone B", "Original message", isImage = false)
        repo.sendMessage(convId, "Replying here", replyTarget)
        advanceUntilIdle()

        assertEquals("orig-1", transport.sentMessages.single().replyToMessageId)
        assertEquals("orig-1", msgDao.items.value.values.single().replyToMessageId)
    }

    @Test
    fun textOutbox_retriesForMatchingPeerWithSameIdAndRespectsMaxRetries() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        val outboxDao = FakeOutboxDao()
        val transport = FakeTransport()
        val repo = createRepo(dispatcher, msgDao = msgDao, outboxDao = outboxDao, transport = transport)
        val peerA = DiscoveredPeer("AA:AA:AA:AA:AA:AA", "Phone A", "AA:AA:AA:AA:AA:AA", state = PeerConnectionState.CONNECTED)
        val convA = repo.getOrCreateLiveConversationId(peerA)

        // First send fails -> stored in outbox as FAILED with retryCount=1
        transport.nextSendResult = { SendResult.Failed(it.id, "Disconnected") }
        repo.sendMessage(convA, "Reconnect retry text")
        advanceUntilIdle()

        val msg = msgDao.items.value.values.single()
        assertEquals(MessageStatus.FAILED.name, msg.status)
        assertEquals(1, outboxDao.getById(msg.id)?.retryCount)

        // Wrong peer must NOT flush peerA's message
        transport.nextSendResult = { SendResult.Delivered(it.id) }
        repo.flushPendingOutboxForPeer("BB:BB:BB:BB:BB:BB")
        assertEquals(1, transport.sentMessages.size)

        // Matching peer flushes using the EXACT SAME messageId -> DELIVERED + ACKNOWLEDGED
        repo.flushPendingOutboxForPeer("AA:AA:AA:AA:AA:AA")
        assertEquals(2, transport.sentMessages.size)
        assertEquals(transport.sentMessages[0].id, transport.sentMessages[1].id)
        assertEquals(MessageStatus.DELIVERED.name, msgDao.getById(msg.id)?.status)
        assertEquals("ACKNOWLEDGED", outboxDao.getById(msg.id)?.status)

        // Event at maxRetries must NOT be retried infinitely
        outboxDao.upsert(
            OutboxEventEntity("ev-maxed", convA, "AA:AA:AA:AA:AA:AA", "TEXT", "{}", "FAILED", 3, 3, "Timeout", 1L, 1L)
        )
        val sentBefore = transport.sentMessages.size
        repo.flushPendingOutboxForPeer("AA:AA:AA:AA:AA:AA")
        assertEquals(sentBefore, transport.sentMessages.size)
    }
}
