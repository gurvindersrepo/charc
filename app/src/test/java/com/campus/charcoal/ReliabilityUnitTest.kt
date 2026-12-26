package com.campus.charcoal

import com.campus.charcoal.data.local.dao.ContactDao
import com.campus.charcoal.data.local.dao.ConversationDao
import com.campus.charcoal.data.local.dao.MessageDao
import com.campus.charcoal.data.local.dao.ReactionDao
import com.campus.charcoal.data.local.entity.ContactEntity
import com.campus.charcoal.data.local.entity.ConversationEntity
import com.campus.charcoal.data.local.entity.MessageEntity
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

    private class FakeReactionDao : ReactionDao {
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
        override suspend fun deleteAll() {
            items.value = emptyMap()
        }
    }

    private class FakeConversationDao : ConversationDao {
        val items = MutableStateFlow<Map<String, ConversationEntity>>(emptyMap())
        override fun observeAll(): Flow<List<ConversationEntity>> = items.map { it.values.toList() }
        override suspend fun getById(id: String): ConversationEntity? = items.value[id]
        override suspend fun clearUnread(conversationId: String) {
            items.value[conversationId]?.let { upsert(it.copy(unreadCount = 0)) }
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

        override suspend fun deleteAll() {
            items.value = emptyMap()
        }
    }

    private class FakeTransport : OfflineTransport {
        val status = MutableStateFlow(TransportStatus())
        val incoming = MutableSharedFlow<TransportMessage>(extraBufferCapacity = 16)
        val progress = MutableStateFlow<Map<String, TransferProgress>>(emptyMap())
        var handler: (suspend (TransportMessage) -> IncomingPersistResult)? = null
        var imageHandler: (suspend (TransportImageMessage) -> IncomingPersistResult)? = null
        var sentMessages = mutableListOf<TransportMessage>()
        var nextSendResult: (TransportMessage) -> SendResult = { SendResult.Delivered(it.id) }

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
        override fun observeTransferProgress(): Flow<Map<String, TransferProgress>> = progress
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
        reactionDao: FakeReactionDao = FakeReactionDao(),
        transport: FakeTransport = FakeTransport()
    ): Triple<HybridMessengerRepository, FakeMessageDao, FakeTransport> {
        val repo = HybridMessengerRepository(
            contactDao = contactDao,
            conversationDao = convDao,
            messageDao = msgDao,
            reactionDao = reactionDao,
            demoRepository = DemoMessengerRepository(),
            transport = transport,
            preferencesRepository = PreferencesRepository(),
            ioDispatcher = dispatcher
        )
        return Triple(repo, msgDao, transport)
    }

    @Test
    fun incomingMessage_persistsBeforeAuthorizingAck() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (repo, msgDao, _) = createRepo(dispatcher)
        advanceUntilIdle()

        val incoming = TransportMessage(
            id = "msg-1",
            senderId = "AA:BB:CC:DD:EE:FF",
            senderName = "Phone B",
            text = "Hello offline",
            timestampMillis = 1_000L
        )

        val result = repo.persistIncomingAndConfirm(incoming)
        assertEquals(IncomingPersistResult.PERSISTED, result)
        assertNotNull(msgDao.getById("msg-1"))
        assertEquals("Hello offline", msgDao.getById("msg-1")?.text)
    }

    @Test
    fun incomingMessage_databaseFailureDoesNotAck() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (repo, msgDao, _) = createRepo(dispatcher)
        advanceUntilIdle()

        msgDao.failNextInsert = true
        val incoming = TransportMessage(
            id = "msg-db-fail",
            senderId = "AA:BB:CC:DD:EE:FF",
            senderName = "Phone B",
            text = "Should not ACK",
            timestampMillis = 1_000L
        )

        val result = repo.persistIncomingAndConfirm(incoming)
        assertEquals(IncomingPersistResult.FAILED, result)
        assertNull(msgDao.getById("msg-db-fail"))
    }

    @Test
    fun duplicateIncomingMessage_storedOnceAndStillAcknowledged() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (repo, msgDao, _) = createRepo(dispatcher)
        advanceUntilIdle()

        val incoming = TransportMessage(
            id = "msg-dup",
            senderId = "AA:BB:CC:DD:EE:FF",
            senderName = "Phone B",
            text = "Only once",
            timestampMillis = 2_000L
        )

        val first = repo.persistIncomingAndConfirm(incoming)
        val second = repo.persistIncomingAndConfirm(incoming)

        assertEquals(IncomingPersistResult.PERSISTED, first)
        assertEquals(IncomingPersistResult.DUPLICATE_EXISTS, second)
        val all = msgDao.items.value.values.filter { it.id == "msg-dup" }
        assertEquals(1, all.size)
    }

    @Test
    fun outgoingMessage_disconnectTransitionsToFailedWithReason() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (repo, msgDao, transport) = createRepo(dispatcher)
        val peer = DiscoveredPeer("11:22:33:44:55:66", "Phone B", "11:22:33:44:55:66", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)
        transport.nextSendResult = { SendResult.Failed(it.id, "Disconnected before acknowledgement") }

        repo.sendMessage(convId, "Will fail")
        advanceUntilIdle()

        val stored = msgDao.items.value.values.first()
        assertEquals(MessageStatus.FAILED.name, stored.status)
        assertEquals("Disconnected before acknowledgement", stored.errorReason)
    }

    @Test
    fun retryMessage_reusesSameIdAndReachesDelivered() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (repo, msgDao, transport) = createRepo(dispatcher)
        val peer = DiscoveredPeer("11:22:33:44:55:66", "Phone B", "11:22:33:44:55:66", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)

        // First attempt fails
        transport.nextSendResult = { SendResult.Failed(it.id, "Write failed") }
        repo.sendMessage(convId, "Retry me")
        advanceUntilIdle()

        val original = msgDao.items.value.values.first()
        assertEquals(MessageStatus.FAILED.name, original.status)

        // Second attempt succeeds with the SAME message ID
        transport.nextSendResult = { SendResult.Delivered(it.id) }
        repo.retryMessage(convId, original.id)
        advanceUntilIdle()

        assertEquals(1, msgDao.items.value.size)
        assertEquals(2, transport.sentMessages.size)
        assertEquals(transport.sentMessages[0].id, transport.sentMessages[1].id)

        val updated = msgDao.getById(original.id)
        assertEquals(MessageStatus.DELIVERED.name, updated?.status)
        assertNull(updated?.errorReason)

        val statuses = msgDao.statusHistory.filter { it.first == original.id }.map { it.second }
        assertTrue(statuses.contains(MessageStatus.SENDING.name))
        assertTrue(statuses.contains(MessageStatus.SENT.name))
        assertTrue(statuses.contains(MessageStatus.DELIVERED.name))
    }

    @Test
    fun startupReconcilesStuckInFlightMessagesAsFailed() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val msgDao = FakeMessageDao()
        msgDao.insertIgnore(
            MessageEntity("m-pending", "conv-peer-aa", "local-self", "Stuck pending", 100L, "Today", true, MessageStatus.PENDING.name)
        )
        msgDao.insertIgnore(
            MessageEntity("m-sending", "conv-peer-aa", "local-self", "Stuck sending", 101L, "Today", true, MessageStatus.SENDING.name)
        )

        createRepo(dispatcher, msgDao = msgDao)
        advanceUntilIdle()

        assertEquals(MessageStatus.FAILED.name, msgDao.getById("m-pending")?.status)
        assertEquals(MessageStatus.FAILED.name, msgDao.getById("m-sending")?.status)
        assertEquals("Interrupted by app restart", msgDao.getById("m-pending")?.errorReason)
    }

    @Test
    fun skewedRemoteTimestampNeverInterleavesMessageOrder() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (repo, _, transport) = createRepo(dispatcher)
        val peer = DiscoveredPeer("AA:BB:CC:DD:EE:FF", "Phone B", "AA:BB:CC:DD:EE:FF", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)
        transport.nextSendResult = { SendResult.Delivered(it.id) }

        repo.sendMessage(convId, "First (local)")
        advanceUntilIdle()

        // Remote phone clock is 10 minutes in the past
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
        val (repo, msgDao, _) = createRepo(dispatcher)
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

        val first = repo.persistIncomingImageAndConfirm(incomingImage)
        val second = repo.persistIncomingImageAndConfirm(incomingImage)

        assertEquals(IncomingPersistResult.PERSISTED, first)
        assertEquals(IncomingPersistResult.DUPLICATE_EXISTS, second)
        val stored = msgDao.getById("img-test-1")
        assertNotNull(stored)
        assertEquals("IMAGE", stored?.messageType)
        assertEquals(incomingImage.localPath, stored?.imageLocalPath)
        assertEquals(48_123L, stored?.imageSizeBytes)
        assertEquals("abc123def456", stored?.imageSha256)
    }

    @Test
    fun incomingImage_databaseFailureDoesNotAck() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (repo, msgDao, _) = createRepo(dispatcher)
        advanceUntilIdle()

        msgDao.failNextInsert = true
        val incomingImage = TransportImageMessage(
            id = "img-fail-db",
            senderId = "AA:BB:CC:DD:EE:FF",
            senderName = "Phone B",
            localPath = "/data/user/0/com.campus.charcoal/files/images/img-fail-db.jpg",
            fileName = "img-fail-db.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 20_000L,
            sha256 = "deadbeef",
            timestampMillis = 6_000L
        )

        val result = repo.persistIncomingImageAndConfirm(incomingImage)
        assertEquals(IncomingPersistResult.FAILED, result)
        assertNull(msgDao.getById("img-fail-db"))
    }

    @Test
    fun replyMessage_persistsReplyReferenceAndSendsOverTransport() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val (repo, msgDao, transport) = createRepo(dispatcher)
        val peer = DiscoveredPeer("AA:BB:CC:DD:EE:FF", "Phone B", "AA:BB:CC:DD:EE:FF", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)
        transport.nextSendResult = { SendResult.Delivered(it.id) }

        val replyTarget = ReplyPreview(
            messageId = "orig-1",
            senderName = "Phone B",
            snippet = "Original message",
            isImage = false
        )
        repo.sendMessage(convId, "Replying here", replyTarget)
        advanceUntilIdle()

        val sent = transport.sentMessages.single()
        assertEquals("orig-1", sent.replyToMessageId)
        assertEquals("Phone B", sent.replyToSenderName)
        assertEquals("Original message", sent.replyToPreviewText)

        val stored = msgDao.items.value.values.single()
        assertEquals("orig-1", stored.replyToMessageId)
    }

    @Test
    fun reactions_toggleChangeRemoveAndSyncWithoutDuplicates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val reactionDao = FakeReactionDao()
        val (repo, _, _) = createRepo(dispatcher, reactionDao = reactionDao)
        val peer = DiscoveredPeer("AA:BB:CC:DD:EE:FF", "Phone B", "AA:BB:CC:DD:EE:FF", state = PeerConnectionState.CONNECTED)
        val convId = repo.getOrCreateLiveConversationId(peer)

        repo.persistIncomingAndConfirm(
            TransportMessage("m-rx", "AA:BB:CC:DD:EE:FF", "Phone B", "React to me", 1000L)
        )

        // Add own reaction
        repo.toggleReaction(convId, "m-rx", "👍")
        advanceUntilIdle()
        var msgs = repo.observeMessages(convId).first()
        assertEquals(1, msgs.single().reactions.size)
        assertEquals("👍", msgs.single().reactions.single().emoji)
        assertTrue(msgs.single().reactions.single().isMine)

        // Remote peer adds same reaction -> count becomes 2, no duplicates
        repo.persistIncomingReaction(TransportReaction("m-rx", "AA:BB:CC:DD:EE:FF", "👍", 1001L))
        msgs = repo.observeMessages(convId).first()
        assertEquals(2, msgs.single().reactions.single().count)

        // Toggle same emoji again -> removes own reaction, peer's remains
        repo.toggleReaction(convId, "m-rx", "👍")
        advanceUntilIdle()
        msgs = repo.observeMessages(convId).first()
        assertEquals(1, msgs.single().reactions.single().count)
        assertEquals(false, msgs.single().reactions.single().isMine)
    }
}
