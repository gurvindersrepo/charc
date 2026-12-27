package com.campus.charcoal.data.mesh

import com.campus.charcoal.data.transport.IncomingPersistResult
import java.util.Collections
import java.util.LinkedHashMap

enum class MeshRelayRecordStatus {
    QUEUED,
    FORWARDED,
    DELIVERED,
    EXPIRED,
    FAILED
}

data class MeshRelayRecord(
    val messageId: String,
    val originPeerId: String,
    val destinationPeerId: String,
    val payloadType: String,
    val envelopeJson: String,
    val status: MeshRelayRecordStatus,
    val lastSenderPeerId: String?,
    val ttl: Int,
    val hopCount: Int,
    val forwardAttempts: Int = 0,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)

/**
 * Persistence boundary for relay deduplication and store-and-forward queuing.
 */
interface MeshRelayStore {
    suspend fun hasSeen(messageId: String): Boolean
    suspend fun upsertRecord(record: MeshRelayRecord)
    suspend fun getRecord(messageId: String): MeshRelayRecord?
    suspend fun updateStatus(
        messageId: String,
        status: MeshRelayRecordStatus,
        updatedAtMillis: Long,
        incrementAttempt: Boolean = false
    )
    suspend fun getQueuedForForwarding(maxAttempts: Int): List<MeshRelayRecord>
    suspend fun countPendingRelay(): Int
}

/**
 * In-memory [MeshRelayStore] implementation for unit tests and lightweight previews.
 */
class InMemoryMeshRelayStore : MeshRelayStore {
    private val records = LinkedHashMap<String, MeshRelayRecord>()

    override suspend fun hasSeen(messageId: String): Boolean = synchronized(records) {
        records.containsKey(messageId)
    }

    override suspend fun upsertRecord(record: MeshRelayRecord) = synchronized(records) {
        records[record.messageId] = record
    }

    override suspend fun getRecord(messageId: String): MeshRelayRecord? = synchronized(records) {
        records[messageId]
    }

    override suspend fun updateStatus(
        messageId: String,
        status: MeshRelayRecordStatus,
        updatedAtMillis: Long,
        incrementAttempt: Boolean
    ) = synchronized(records) {
        val existing = records[messageId] ?: return@synchronized
        records[messageId] = existing.copy(
            status = status,
            forwardAttempts = if (incrementAttempt) existing.forwardAttempts + 1 else existing.forwardAttempts,
            updatedAtMillis = updatedAtMillis
        )
    }

    override suspend fun getQueuedForForwarding(maxAttempts: Int): List<MeshRelayRecord> = synchronized(records) {
        records.values
            .filter { it.status == MeshRelayRecordStatus.QUEUED && it.forwardAttempts < maxAttempts }
            .sortedBy { it.createdAtMillis }
    }

    override suspend fun countPendingRelay(): Int = synchronized(records) {
        records.values.count { it.status == MeshRelayRecordStatus.QUEUED }
    }
}

/**
 * Transport-agnostic sink used by [MeshRelayEngine] to push envelopes to directly connected peers.
 */
interface MeshForwardingSink {
    suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean
}

data class MeshReceiveOutcome(
    val messageId: String,
    val deliveryState: MeshDeliveryState,
    val forwardedToPeerIds: List<String> = emptyList(),
    val reason: String? = null
)

/**
 * Controlled multi-hop relay engine with:
 * - Structural envelope validation
 * - Duplicate suppression (in-memory LRU + persistent store)
 * - Loop prevention (`relayPath` & never returning to `lastSenderPeerId`)
 * - TTL decrement & expiration
 * - Direct-route preference with controlled relay-neighbor flooding fallback
 * - Store-and-forward persistence & flush on peer reconnect
 * - End-to-end destination ACK generation & return forwarding
 */
class MeshRelayEngine(
    val localNodeId: String,
    val topology: PeerTopologyTracker,
    private val store: MeshRelayStore,
    private val sink: MeshForwardingSink,
    private val isRelayEnabled: () -> Boolean = { true },
    private val localDisplayName: () -> String = { "Charcoal peer" },
    private val onDeliverLocal: suspend (MeshEnvelope) -> IncomingPersistResult = { IncomingPersistResult.PERSISTED },
    private val onDestinationAckReceived: suspend (originalMessageId: String, fromOriginPeerId: String) -> Unit = { _, _ -> },
    private val maxForwardAttempts: Int = DEFAULT_MAX_FORWARD_ATTEMPTS,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val seenCache: MutableSet<String> = Collections.newSetFromMap(
        object : LinkedHashMap<String, Boolean>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                return size > MAX_SEEN_CACHE_SIZE
            }
        }
    )

    // Tracks which intermediate relay peers have already received a given queued messageId
    // so re-flushing does not duplicate-send to the same relay or burn the destination retry budget.
    private val relayedToPeersByMessage = object : LinkedHashMap<String, MutableSet<String>>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableSet<String>>?): Boolean {
            return size > MAX_SEEN_CACHE_SIZE
        }
    }

    suspend fun handleIncomingEnvelope(
        envelope: MeshEnvelope,
        fromPeerNodeId: String
    ): MeshReceiveOutcome {
        // 1. Validate envelope structure, bounds, and direct-hop sender consistency
        when (val validation = MeshEnvelopeValidator.validate(envelope, immediateSenderNodeId = fromPeerNodeId)) {
            is EnvelopeValidationResult.Invalid -> {
                return MeshReceiveOutcome(
                    messageId = envelope.messageId,
                    deliveryState = MeshDeliveryState.FAILED,
                    reason = validation.reason
                )
            }
            EnvelopeValidationResult.Valid -> Unit
        }

        // Learn reverse route toward the origin peer via the immediate neighbor we heard it from
        topology.recordObservedRoute(
            targetNodeId = envelope.originPeerId,
            targetDisplayName = envelope.originDisplayName,
            viaPeerId = fromPeerNodeId,
            hopDistance = (envelope.hopCount + 1).coerceAtLeast(1),
            nowMillis = clock()
        )

        // 2. Reject self-originated loops & relay path cycles
        if (envelope.originPeerId == localNodeId) {
            return MeshReceiveOutcome(envelope.messageId, MeshDeliveryState.FAILED, reason = "Origin loop suppressed")
        }
        if (localNodeId in envelope.relayPath) {
            return MeshReceiveOutcome(envelope.messageId, MeshDeliveryState.FAILED, reason = "Relay cycle suppressed")
        }

        // 3. Duplicate suppression across memory + Room store
        if (isAlreadySeen(envelope.messageId)) {
            // If this is a duplicate destined for us and not an ACK, re-send end-to-end ACK in case it was lost
            if (envelope.destinationPeerId == localNodeId && envelope.payloadType != MeshPayloadType.END_TO_END_ACK) {
                sendEndToEndAck(envelope, preferredNextHop = fromPeerNodeId)
            }
            return MeshReceiveOutcome(envelope.messageId, MeshDeliveryState.FAILED, reason = "Duplicate suppressed")
        }

        val now = clock()

        // 4. Broadcast node announcement (topology gossip — TTL-bounded, never stored as chat)
        if (envelope.payloadType == MeshPayloadType.NODE_ANNOUNCE &&
            envelope.destinationPeerId == BROADCAST_DESTINATION
        ) {
            markSeen(envelope.messageId)
            processNodeAnnouncement(envelope, fromPeerNodeId, now)
            return forwardEnvelope(envelope, fromPeerNodeId, now, persistRecord = false)
        }

        // 5. Local destination delivery (markSeen only after confirmed persistence — BUG-001)
        if (envelope.destinationPeerId == localNodeId) {
            return handleLocalDelivery(envelope, fromPeerNodeId, now)
        }

        // 6. Relay forwarding for another destination
        markSeen(envelope.messageId)
        return forwardEnvelope(envelope, fromPeerNodeId, now)
    }

    /**
     * Broadcasts this device's directly connected neighbors so adjacent nodes (e.g. A and C
     * connected through B) automatically discover multi-hop reachable peers without manual IDs.
     */
    suspend fun broadcastTopologyAnnouncement(ttl: Int = 3) {
        val connected = topology.snapshot().connectedPeers
        val peersJson = buildString {
            append('[')
            connected.forEachIndexed { idx, p ->
                if (idx > 0) append(',')
                append("{\"id\":")
                append(MeshJson.quote(p.nodeId))
                append(",\"name\":")
                append(MeshJson.quote(p.displayName))
                append(",\"hops\":1}")
            }
            append(']')
        }
        val payload = "{\"peers\":$peersJson}"
        val msgId = "ann-$localNodeId-${clock()}"
        val now = clock()
        val envelope = MeshEnvelope(
            protocolVersion = MeshEnvelope.PROTOCOL_VERSION,
            messageId = msgId,
            originPeerId = localNodeId,
            destinationPeerId = BROADCAST_DESTINATION,
            payloadType = MeshPayloadType.NODE_ANNOUNCE,
            payloadJson = payload,
            createdAtMillis = now,
            ttl = ttl.coerceIn(1, MeshEnvelope.MAX_TTL),
            hopCount = 0,
            relayPath = listOf(localNodeId),
            lastSenderPeerId = localNodeId,
            originDisplayName = localDisplayName()
        )
        markSeen(msgId)
        topology.getConnectedPeerIds().forEach { peerId ->
            sink.sendEnvelopeToPeer(peerId, envelope)
        }
    }

    private fun processNodeAnnouncement(
        envelope: MeshEnvelope,
        fromPeerNodeId: String,
        now: Long
    ) {
        val parsed = MeshJson.parseObject(envelope.payloadJson) ?: return
        val peersList = parsed["peers"] as? List<*> ?: return
        for (entry in peersList) {
            val peerMap = entry as? Map<*, *> ?: continue
            val nodeId = (peerMap["id"] as? String)?.takeIf { it.isNotBlank() } ?: continue
            if (nodeId == localNodeId) continue
            val name = (peerMap["name"] as? String)?.takeIf { it.isNotBlank() } ?: nodeId
            val reportedHops = (peerMap["hops"] as? Number)?.toInt() ?: 1
            val totalHops = (envelope.hopCount + 1 + reportedHops).coerceIn(2, MeshEnvelope.MAX_TTL)
            topology.recordObservedRoute(
                targetNodeId = nodeId,
                targetDisplayName = name,
                viaPeerId = fromPeerNodeId,
                hopDistance = totalHops,
                nowMillis = now
            )
        }
    }

    /**
     * Originate and send a new mesh envelope from this device to [destinationPeerId].
     * Queues in the persistent store-and-forward table if no eligible peer is currently available.
     */
    suspend fun originateEnvelope(
        messageId: String,
        destinationPeerId: String,
        payloadType: MeshPayloadType,
        payloadJson: String,
        ttl: Int = MeshEnvelope.DEFAULT_TTL
    ): MeshReceiveOutcome {
        val now = clock()
        val clampedTtl = ttl.coerceIn(1, MeshEnvelope.MAX_TTL)
        val envelope = MeshEnvelope(
            protocolVersion = MeshEnvelope.PROTOCOL_VERSION,
            messageId = messageId,
            originPeerId = localNodeId,
            destinationPeerId = destinationPeerId,
            payloadType = payloadType,
            payloadJson = payloadJson,
            createdAtMillis = now,
            ttl = clampedTtl,
            hopCount = 0,
            relayPath = listOf(localNodeId),
            lastSenderPeerId = localNodeId,
            originDisplayName = localDisplayName()
        )
        markSeen(messageId)
        store.upsertRecord(
            MeshRelayRecord(
                messageId = envelope.messageId,
                originPeerId = envelope.originPeerId,
                destinationPeerId = envelope.destinationPeerId,
                payloadType = envelope.payloadType.name,
                envelopeJson = envelope.toJsonString(),
                status = MeshRelayRecordStatus.QUEUED,
                lastSenderPeerId = localNodeId,
                ttl = envelope.ttl,
                hopCount = 0,
                forwardAttempts = 0,
                createdAtMillis = now,
                updatedAtMillis = now
            )
        )

        val candidates = selectNextHops(
            destinationPeerId = destinationPeerId,
            originPeerId = localNodeId,
            excludePeerId = localNodeId,
            relayPath = envelope.relayPath
        )
        val deliveredTo = mutableListOf<String>()
        for (peerId in candidates) {
            if (sink.sendEnvelopeToPeer(peerId, envelope)) {
                deliveredTo.add(peerId)
                if (peerId != destinationPeerId) {
                    recordRelayHandoff(messageId, peerId)
                }
                // If destination is directly connected, stop after direct send
                if (peerId == destinationPeerId) break
            }
        }

        val outcome = if (deliveredTo.isNotEmpty()) {
            // Never downgrade DELIVERED back to FORWARDED if the end-to-end ACK arrived synchronously
            val currentStatus = store.getRecord(messageId)?.status
            val reachedDestDirectly = destinationPeerId in deliveredTo
            if (currentStatus != MeshRelayRecordStatus.DELIVERED) {
                store.updateStatus(
                    messageId,
                    if (reachedDestDirectly) MeshRelayRecordStatus.FORWARDED else MeshRelayRecordStatus.QUEUED,
                    clock(),
                    // Only count direct destination handoffs against the delivery retry budget
                    incrementAttempt = reachedDestDirectly
                )
            }
            // Note: FORWARDED_TO_RELAY is intentionally distinct from ACKNOWLEDGED_BY_DESTINATION
            MeshReceiveOutcome(messageId, MeshDeliveryState.FORWARDED_TO_RELAY, deliveredTo)
        } else {
            // Queuing offline is not a failed send attempt — preserve full delivery retry budget
            store.updateStatus(messageId, MeshRelayRecordStatus.QUEUED, clock(), incrementAttempt = false)
            MeshReceiveOutcome(messageId, MeshDeliveryState.ACCEPTED_LOCAL, reason = "Queued for store-and-forward")
        }
        refreshPendingCount()
        return outcome
    }

    /**
     * Flushes queued store-and-forward relay messages when [connectedPeerNodeId] becomes available.
     * Respects TTL, max forward attempts, loop prevention, and never sends back to lastSender or origin.
     */
    suspend fun onPeerConnected(connectedPeerNodeId: String): Int {
        val queued = store.getQueuedForForwarding(maxForwardAttempts)
        var forwardedCount = 0
        val now = clock()
        for (record in queued) {
            val envelope = MeshEnvelope.fromJsonString(record.envelopeJson) ?: run {
                store.updateStatus(record.messageId, MeshRelayRecordStatus.FAILED, now)
                continue
            }
            if (envelope.ttl <= 0 && envelope.originPeerId != localNodeId) {
                store.updateStatus(record.messageId, MeshRelayRecordStatus.EXPIRED, now)
                continue
            }
            if (connectedPeerNodeId == envelope.originPeerId ||
                connectedPeerNodeId == record.lastSenderPeerId ||
                connectedPeerNodeId in envelope.relayPath
            ) {
                continue
            }
            // Only forward if this peer is the destination OR is relay-capable and not already bypassed
            val isDirectDest = connectedPeerNodeId == envelope.destinationPeerId
            val isRelayNeighbor = topology.getDirectRelayNeighbors().contains(connectedPeerNodeId)
            if (!isDirectDest && !isRelayNeighbor) continue

            // Avoid duplicate intermediate relay handoffs to the same peer or unbounded relay fanout
            if (!isDirectDest && hasRelayedTo(record.messageId, connectedPeerNodeId)) continue
            if (!isDirectDest && relayHandoffCount(record.messageId) >= MAX_RELAY_HANDOFFS_PER_MESSAGE) continue

            val sent = sink.sendEnvelopeToPeer(connectedPeerNodeId, envelope)
            if (sent) {
                if (isDirectDest) {
                    // Direct destination delivery consumes the destination attempt budget and completes handoff
                    store.updateStatus(record.messageId, MeshRelayRecordStatus.FORWARDED, clock(), incrementAttempt = true)
                } else {
                    // Intermediate relay handoff must NOT exhaust the destination delivery retry budget
                    recordRelayHandoff(record.messageId, connectedPeerNodeId)
                    store.updateStatus(record.messageId, MeshRelayRecordStatus.QUEUED, clock(), incrementAttempt = false)
                }
                forwardedCount += 1
            } else {
                // Failed send attempt consumes retry budget so broken links cannot loop infinitely
                store.updateStatus(record.messageId, MeshRelayRecordStatus.QUEUED, clock(), incrementAttempt = true)
            }
        }
        refreshPendingCount()
        return forwardedCount
    }

    /** Rebuilds pending relay count after app restart without causing resend loops. */
    suspend fun reconcileOnStartup() {
        val queued = store.getQueuedForForwarding(maxForwardAttempts)
        val now = clock()
        queued.forEach { record ->
            val env = MeshEnvelope.fromJsonString(record.envelopeJson)
            if (env == null) {
                store.updateStatus(record.messageId, MeshRelayRecordStatus.FAILED, now)
            } else if (env.ttl <= 0 && env.originPeerId != localNodeId) {
                store.updateStatus(record.messageId, MeshRelayRecordStatus.EXPIRED, now)
            } else {
                markSeen(record.messageId)
            }
        }
        refreshPendingCount()
    }

    suspend fun refreshPendingCount() {
        topology.setPendingRelayCount(store.countPendingRelay())
    }

    private suspend fun handleLocalDelivery(
        envelope: MeshEnvelope,
        fromPeerNodeId: String,
        now: Long
    ): MeshReceiveOutcome {
        if (envelope.payloadType == MeshPayloadType.END_TO_END_ACK) {
            markSeen(envelope.messageId)
            val originalId = MeshJson.parseObject(envelope.payloadJson)?.get("ackId") as? String ?: ""
            if (originalId.isNotBlank()) {
                store.updateStatus(originalId, MeshRelayRecordStatus.DELIVERED, now)
                onDestinationAckReceived(originalId, envelope.originPeerId)
            }
            store.upsertRecord(
                MeshRelayRecord(
                    messageId = envelope.messageId,
                    originPeerId = envelope.originPeerId,
                    destinationPeerId = envelope.destinationPeerId,
                    payloadType = envelope.payloadType.name,
                    envelopeJson = envelope.toJsonString(),
                    status = MeshRelayRecordStatus.DELIVERED,
                    lastSenderPeerId = fromPeerNodeId,
                    ttl = envelope.ttl,
                    hopCount = envelope.hopCount,
                    createdAtMillis = envelope.createdAtMillis,
                    updatedAtMillis = now
                )
            )
            refreshPendingCount()
            return MeshReceiveOutcome(envelope.messageId, MeshDeliveryState.ACKNOWLEDGED_BY_DESTINATION)
        }

        val persistResult = runCatching { onDeliverLocal(envelope) }.getOrDefault(IncomingPersistResult.FAILED)
        return when (persistResult) {
            IncomingPersistResult.PERSISTED, IncomingPersistResult.DUPLICATE_EXISTS -> {
                markSeen(envelope.messageId)
                store.upsertRecord(
                    MeshRelayRecord(
                        messageId = envelope.messageId,
                        originPeerId = envelope.originPeerId,
                        destinationPeerId = envelope.destinationPeerId,
                        payloadType = envelope.payloadType.name,
                        envelopeJson = envelope.toJsonString(),
                        status = MeshRelayRecordStatus.DELIVERED,
                        lastSenderPeerId = fromPeerNodeId,
                        ttl = envelope.ttl,
                        hopCount = envelope.hopCount,
                        createdAtMillis = envelope.createdAtMillis,
                        updatedAtMillis = now
                    )
                )
                sendEndToEndAck(envelope, preferredNextHop = fromPeerNodeId)
                refreshPendingCount()
                MeshReceiveOutcome(envelope.messageId, MeshDeliveryState.REACHED_DESTINATION)
            }
            IncomingPersistResult.FAILED -> {
                MeshReceiveOutcome(envelope.messageId, MeshDeliveryState.FAILED, reason = "Local persistence failed")
            }
        }
    }

    private suspend fun sendEndToEndAck(
        originalEnvelope: MeshEnvelope,
        preferredNextHop: String
    ) {
        val ackId = "e2e-ack-${originalEnvelope.messageId}"
        val ackPayload = "{\"ackId\":${MeshJson.quote(originalEnvelope.messageId)}}"
        val now = clock()
        val ackEnvelope = MeshEnvelope(
            protocolVersion = MeshEnvelope.PROTOCOL_VERSION,
            messageId = ackId,
            originPeerId = localNodeId,
            destinationPeerId = originalEnvelope.originPeerId,
            payloadType = MeshPayloadType.END_TO_END_ACK,
            payloadJson = ackPayload,
            createdAtMillis = now,
            ttl = MeshEnvelope.DEFAULT_TTL,
            hopCount = 0,
            relayPath = listOf(localNodeId),
            lastSenderPeerId = localNodeId,
            originDisplayName = localDisplayName()
        )
        markSeen(ackId)

        // Prefer sending the ACK back along the neighbor that delivered the message
        val sentPreferred = if (topology.isDirectlyConnected(preferredNextHop)) {
            sink.sendEnvelopeToPeer(preferredNextHop, ackEnvelope)
        } else {
            false
        }
        if (sentPreferred) return

        val nextHops = selectNextHops(
            destinationPeerId = originalEnvelope.originPeerId,
            originPeerId = localNodeId,
            excludePeerId = localNodeId,
            relayPath = ackEnvelope.relayPath
        )
        val delivered = nextHops.any { sink.sendEnvelopeToPeer(it, ackEnvelope) }
        if (!delivered) {
            store.upsertRecord(
                MeshRelayRecord(
                    messageId = ackId,
                    originPeerId = localNodeId,
                    destinationPeerId = originalEnvelope.originPeerId,
                    payloadType = MeshPayloadType.END_TO_END_ACK.name,
                    envelopeJson = ackEnvelope.toJsonString(),
                    status = MeshRelayRecordStatus.QUEUED,
                    lastSenderPeerId = localNodeId,
                    ttl = ackEnvelope.ttl,
                    hopCount = 0,
                    createdAtMillis = now,
                    updatedAtMillis = now
                )
            )
            refreshPendingCount()
        }
    }

    private suspend fun forwardEnvelope(
        envelope: MeshEnvelope,
        fromPeerNodeId: String,
        now: Long,
        persistRecord: Boolean = true
    ): MeshReceiveOutcome {
        if (!isRelayEnabled()) {
            return MeshReceiveOutcome(envelope.messageId, MeshDeliveryState.FAILED, reason = "Relay disabled on this node")
        }

        val nextEnvelope = envelope.prepareForForward(relayNodeId = localNodeId, fromPeerNodeId = fromPeerNodeId)
        if (nextEnvelope.ttl < 0) {
            if (persistRecord) {
                store.upsertRecord(
                    MeshRelayRecord(
                        messageId = nextEnvelope.messageId,
                        originPeerId = nextEnvelope.originPeerId,
                        destinationPeerId = nextEnvelope.destinationPeerId,
                        payloadType = nextEnvelope.payloadType.name,
                        envelopeJson = nextEnvelope.toJsonString(),
                        status = MeshRelayRecordStatus.EXPIRED,
                        lastSenderPeerId = fromPeerNodeId,
                        ttl = 0,
                        hopCount = nextEnvelope.hopCount,
                        createdAtMillis = nextEnvelope.createdAtMillis,
                        updatedAtMillis = now
                    )
                )
                refreshPendingCount()
            }
            return MeshReceiveOutcome(nextEnvelope.messageId, MeshDeliveryState.EXPIRED, reason = "TTL expired")
        }

        val candidates = selectNextHops(
            destinationPeerId = nextEnvelope.destinationPeerId,
            originPeerId = nextEnvelope.originPeerId,
            excludePeerId = fromPeerNodeId,
            relayPath = nextEnvelope.relayPath
        )

        val forwardedTo = mutableListOf<String>()
        for (peerId in candidates) {
            if (sink.sendEnvelopeToPeer(peerId, nextEnvelope)) {
                forwardedTo.add(peerId)
                if (peerId != nextEnvelope.destinationPeerId) {
                    recordRelayHandoff(nextEnvelope.messageId, peerId)
                }
                if (peerId == nextEnvelope.destinationPeerId) break
            }
        }

        if (persistRecord) {
            // Keep QUEUED when we only flooded to intermediate relays (destination itself not yet reached),
            // so store-and-forward still flushes to the destination if it connects to this relay later.
            val reachedDestDirectly = nextEnvelope.destinationPeerId in forwardedTo
            val status = if (reachedDestDirectly) {
                MeshRelayRecordStatus.FORWARDED
            } else {
                MeshRelayRecordStatus.QUEUED
            }
            store.upsertRecord(
                MeshRelayRecord(
                    messageId = nextEnvelope.messageId,
                    originPeerId = nextEnvelope.originPeerId,
                    destinationPeerId = nextEnvelope.destinationPeerId,
                    payloadType = nextEnvelope.payloadType.name,
                    envelopeJson = nextEnvelope.toJsonString(),
                    status = status,
                    lastSenderPeerId = fromPeerNodeId,
                    ttl = nextEnvelope.ttl,
                    hopCount = nextEnvelope.hopCount,
                    // Intermediate relay handoffs must not consume the destination delivery retry budget
                    forwardAttempts = if (reachedDestDirectly) 1 else 0,
                    createdAtMillis = nextEnvelope.createdAtMillis,
                    updatedAtMillis = now
                )
            )
            refreshPendingCount()
        }

        return if (forwardedTo.isNotEmpty()) {
            MeshReceiveOutcome(nextEnvelope.messageId, MeshDeliveryState.FORWARDED_TO_RELAY, forwardedTo)
        } else {
            MeshReceiveOutcome(
                nextEnvelope.messageId,
                MeshDeliveryState.ACCEPTED_LOCAL,
                reason = "No eligible next hop connected; queued for store-and-forward"
            )
        }
    }

    private fun selectNextHops(
        destinationPeerId: String,
        originPeerId: String,
        excludePeerId: String,
        relayPath: List<String>
    ): List<String> {
        val excluded = relayPath.toSet() + excludePeerId + originPeerId + localNodeId

        // 1. Direct connection to destination takes top priority
        if (topology.isDirectlyConnected(destinationPeerId) && destinationPeerId !in excluded) {
            return listOf(destinationPeerId)
        }

        // 2. Known relay neighbor route from topology
        val nextHop = topology.getNextHopFor(destinationPeerId)
        if (nextHop != null && nextHop !in excluded) {
            return listOf(nextHop)
        }

        // 3. Controlled flooding to connected relay-capable neighbors (never back to sender/origin/path)
        return topology.getDirectRelayNeighbors().filter { it !in excluded }
    }

    private suspend fun isAlreadySeen(messageId: String): Boolean {
        val inMemory = synchronized(seenCache) { messageId in seenCache }
        if (inMemory) return true
        val inStore = store.hasSeen(messageId)
        if (inStore) markSeen(messageId)
        return inStore
    }

    private fun markSeen(messageId: String) {
        synchronized(seenCache) {
            seenCache.add(messageId)
        }
    }

    private fun recordRelayHandoff(messageId: String, peerNodeId: String) {
        synchronized(relayedToPeersByMessage) {
            val peers = relayedToPeersByMessage.getOrPut(messageId) { mutableSetOf() }
            peers.add(peerNodeId)
        }
    }

    private fun hasRelayedTo(messageId: String, peerNodeId: String): Boolean =
        synchronized(relayedToPeersByMessage) {
            relayedToPeersByMessage[messageId]?.contains(peerNodeId) == true
        }

    private fun relayHandoffCount(messageId: String): Int =
        synchronized(relayedToPeersByMessage) {
            relayedToPeersByMessage[messageId]?.size ?: 0
        }

    companion object {
        const val BROADCAST_DESTINATION = "*"
        const val MAX_SEEN_CACHE_SIZE = 2_000
        const val DEFAULT_MAX_FORWARD_ATTEMPTS = 5
        const val MAX_RELAY_HANDOFFS_PER_MESSAGE = 16
    }
}
