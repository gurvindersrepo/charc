package com.campus.charcoal

import com.campus.charcoal.data.mesh.EnvelopeValidationResult
import com.campus.charcoal.data.mesh.InMemoryMeshRelayStore
import com.campus.charcoal.data.mesh.MeshDeliveryState
import com.campus.charcoal.data.mesh.MeshEnvelope
import com.campus.charcoal.data.mesh.MeshEnvelopeValidator
import com.campus.charcoal.data.mesh.MeshForwardingSink
import com.campus.charcoal.data.mesh.MeshPayloadType
import com.campus.charcoal.data.mesh.MeshRelayEngine
import com.campus.charcoal.data.mesh.MeshRelayRecord
import com.campus.charcoal.data.mesh.MeshRelayRecordStatus
import com.campus.charcoal.data.mesh.PeerTopologyTracker
import com.campus.charcoal.data.mesh.TopologyLinkState
import com.campus.charcoal.data.transport.IncomingPersistResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshNetworkingUnitTest {

    private class FakeMeshNode(
        val nodeId: String,
        val relayEnabled: Boolean = true,
        val store: InMemoryMeshRelayStore = InMemoryMeshRelayStore()
    ) {
        val topology = PeerTopologyTracker(nodeId)
        val deliveredMessages = mutableListOf<MeshEnvelope>()
        val ackedMessageIds = mutableListOf<Pair<String, String>>()
        val sentLog = mutableListOf<Pair<String, MeshEnvelope>>()
        val neighbors = mutableMapOf<String, FakeMeshNode>()

        private val sink = object : MeshForwardingSink {
            override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                val target = neighbors[peerNodeId] ?: return false
                sentLog.add(peerNodeId to envelope)
                target.engine.handleIncomingEnvelope(envelope, fromPeerNodeId = nodeId)
                return true
            }
        }

        val engine: MeshRelayEngine = MeshRelayEngine(
            localNodeId = nodeId,
            topology = topology,
            store = store,
            sink = sink,
            isRelayEnabled = { relayEnabled },
            localDisplayName = { "Phone $nodeId" },
            onDeliverLocal = { env ->
                deliveredMessages.add(env)
                IncomingPersistResult.PERSISTED
            },
            onDestinationAckReceived = { originalId, originPeerId ->
                ackedMessageIds.add(originalId to originPeerId)
            }
        )

        init {
            topology.setRelayEnabled(relayEnabled)
        }

        fun connectTo(other: FakeMeshNode) {
            neighbors[other.nodeId] = other
            other.neighbors[nodeId] = this
            topology.onDirectPeerConnected(other.nodeId, "Phone ${other.nodeId}", "addr-${other.nodeId}", other.relayEnabled)
            other.topology.onDirectPeerConnected(nodeId, "Phone $nodeId", "addr-$nodeId", relayEnabled)
        }

        fun disconnectFrom(other: FakeMeshNode) {
            neighbors.remove(other.nodeId)
            other.neighbors.remove(nodeId)
            topology.onDirectPeerDisconnected(other.nodeId)
            other.topology.onDirectPeerDisconnected(nodeId)
        }
    }

    @Test
    fun multiHopForwarding_A_to_B_to_C_deliversAndReturnsEndToEndAck() = runTest {
        val nodeA = FakeMeshNode("node-A")
        val nodeB = FakeMeshNode("node-B")
        val nodeC = FakeMeshNode("node-C")
        nodeA.connectTo(nodeB)
        nodeB.connectTo(nodeC)

        val outcome = nodeA.engine.originateEnvelope(
            messageId = "msg-abc-1",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Hello C via B"}"""
        )

        assertEquals(MeshDeliveryState.FORWARDED_TO_RELAY, outcome.deliveryState)
        assertTrue("Intermediate relay B must not deliver message as local chat", nodeB.deliveredMessages.isEmpty())
        assertEquals(1, nodeC.deliveredMessages.size)
        assertEquals("msg-abc-1", nodeC.deliveredMessages.single().messageId)
        assertEquals("node-A", nodeC.deliveredMessages.single().originPeerId)
        assertEquals(1, nodeC.deliveredMessages.single().hopCount)

        // End-to-end destination ACK must return from C -> B -> A preserving original messageId
        assertEquals(1, nodeA.ackedMessageIds.size)
        assertEquals("msg-abc-1" to "node-C", nodeA.ackedMessageIds.single())
        assertEquals(MeshRelayRecordStatus.DELIVERED, nodeA.store.getRecord("msg-abc-1")?.status)
    }

    @Test
    fun ttlExpiration_dropsMessageWithoutForwarding() = runTest {
        val nodeB = FakeMeshNode("node-B")
        val nodeC = FakeMeshNode("node-C")
        nodeB.connectTo(nodeC)

        val expired = MeshEnvelope(
            messageId = "msg-ttl-0",
            originPeerId = "node-A",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Should expire"}""",
            createdAtMillis = 1_000L,
            ttl = 0,
            hopCount = 3,
            relayPath = listOf("node-A"),
            lastSenderPeerId = "node-A"
        )

        val outcome = nodeB.engine.handleIncomingEnvelope(expired, fromPeerNodeId = "node-A")
        assertEquals(MeshDeliveryState.EXPIRED, outcome.deliveryState)
        assertTrue(nodeC.deliveredMessages.isEmpty())
        assertTrue(nodeB.sentLog.isEmpty())
    }

    @Test
    fun duplicateMessage_isSuppressedAndForwardedOnlyOnce() = runTest {
        val nodeB = FakeMeshNode("node-B")
        val nodeC = FakeMeshNode("node-C")
        nodeB.connectTo(nodeC)

        val env = MeshEnvelope(
            messageId = "msg-dup-1",
            originPeerId = "node-A",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Once"}""",
            createdAtMillis = 2_000L,
            ttl = 4,
            hopCount = 1,
            relayPath = listOf("node-A"),
            lastSenderPeerId = "node-A"
        )

        val first = nodeB.engine.handleIncomingEnvelope(env, fromPeerNodeId = "node-A")
        val second = nodeB.engine.handleIncomingEnvelope(env, fromPeerNodeId = "node-A")

        assertEquals(MeshDeliveryState.FORWARDED_TO_RELAY, first.deliveryState)
        assertEquals(MeshDeliveryState.FAILED, second.deliveryState)
        assertEquals(1, nodeC.deliveredMessages.size)
    }

    @Test
    fun relayLoopPrevention_rejectsPathCycleAndNeverReturnsToSender() = runTest {
        val nodeB = FakeMeshNode("node-B")
        val nodeC = FakeMeshNode("node-C")
        nodeB.connectTo(nodeC)

        val looped = MeshEnvelope(
            messageId = "msg-loop-1",
            originPeerId = "node-A",
            destinationPeerId = "node-D",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Loop"}""",
            createdAtMillis = 3_000L,
            ttl = 4,
            hopCount = 2,
            relayPath = listOf("node-A", "node-B", "node-C"),
            lastSenderPeerId = "node-C"
        )

        val outcome = nodeB.engine.handleIncomingEnvelope(looped, fromPeerNodeId = "node-C")
        assertEquals(MeshDeliveryState.FAILED, outcome.deliveryState)
        assertTrue(nodeB.sentLog.isEmpty())
    }

    @Test
    fun storeAndForward_queuesWhenDestinationDisconnectedAndFlushesOnReconnect() = runTest {
        val nodeA = FakeMeshNode("node-A")
        val nodeB = FakeMeshNode("node-B")
        val nodeC = FakeMeshNode("node-C")
        nodeA.connectTo(nodeB)
        // C is NOT connected yet!

        val initial = nodeA.engine.originateEnvelope(
            messageId = "msg-saf-1",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Delayed delivery"}"""
        )

        assertEquals(MeshDeliveryState.FORWARDED_TO_RELAY, initial.deliveryState)
        assertEquals(MeshRelayRecordStatus.QUEUED, nodeB.store.getRecord("msg-saf-1")?.status)
        assertEquals(1, nodeB.topology.snapshot().pendingRelayCount)

        // Now C connects to B -> B flushes queued envelope preserving messageId
        nodeB.connectTo(nodeC)
        val flushed = nodeB.engine.onPeerConnected("node-C")

        assertEquals(1, flushed)
        assertEquals(1, nodeC.deliveredMessages.size)
        assertEquals("msg-saf-1", nodeC.deliveredMessages.single().messageId)
        assertEquals(0, nodeB.topology.snapshot().pendingRelayCount)
    }

    @Test
    fun appRestartRecovery_rebuildsPendingCountWithoutInfiniteLoop() = runTest {
        val sharedStore = InMemoryMeshRelayStore()
        val env = MeshEnvelope(
            messageId = "msg-restart-1",
            originPeerId = "node-A",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Survives restart"}""",
            createdAtMillis = 4_000L,
            ttl = 3,
            hopCount = 1,
            relayPath = listOf("node-A"),
            lastSenderPeerId = "node-A"
        )
        sharedStore.upsertRecord(
            MeshRelayRecord(
                messageId = env.messageId,
                originPeerId = env.originPeerId,
                destinationPeerId = env.destinationPeerId,
                payloadType = env.payloadType.name,
                envelopeJson = env.toJsonString(),
                status = MeshRelayRecordStatus.QUEUED,
                lastSenderPeerId = "node-A",
                ttl = env.ttl,
                hopCount = env.hopCount,
                forwardAttempts = 0,
                createdAtMillis = env.createdAtMillis,
                updatedAtMillis = env.createdAtMillis
            )
        )

        val restartedNodeB = FakeMeshNode("node-B", store = sharedStore)
        restartedNodeB.engine.reconcileOnStartup()
        assertEquals(1, restartedNodeB.topology.snapshot().pendingRelayCount)

        // Re-receiving same messageId must be suppressed after restart
        val dupOutcome = restartedNodeB.engine.handleIncomingEnvelope(env, fromPeerNodeId = "node-A")
        assertEquals(MeshDeliveryState.FAILED, dupOutcome.deliveryState)
    }

    @Test
    fun imageAndReactionEnvelopes_relayThroughIntermediateNode() = runTest {
        val nodeA = FakeMeshNode("node-A")
        val nodeB = FakeMeshNode("node-B")
        val nodeC = FakeMeshNode("node-C")
        nodeA.connectTo(nodeB)
        nodeB.connectTo(nodeC)

        nodeA.engine.originateEnvelope(
            messageId = "img-mesh-1",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.IMAGE_META,
            payloadJson = """{"fileName":"photo.jpg","sha256":"abc123","sizeBytes":2048}"""
        )
        nodeA.engine.originateEnvelope(
            messageId = "rx-mesh-1",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.REACTION,
            payloadJson = """{"messageId":"img-mesh-1","emoji":"🔥"}"""
        )

        assertEquals(2, nodeC.deliveredMessages.size)
        assertEquals(MeshPayloadType.IMAGE_META, nodeC.deliveredMessages[0].payloadType)
        assertEquals(MeshPayloadType.REACTION, nodeC.deliveredMessages[1].payloadType)
    }

    @Test
    fun topologyTracker_managesMultipleSimultaneousLinksAndInvalidatesOnDisconnect() {
        val tracker = PeerTopologyTracker("node-B")
        tracker.setRelayEnabled(true)
        tracker.onDeviceDiscovered("node-X", "Unverified BT", "00:11:22:33:44:55")

        val afterDiscovery = tracker.snapshot()
        assertEquals(0, afterDiscovery.activeLinksCount)
        assertFalse(afterDiscovery.isActingAsRelay)
        assertEquals(TopologyLinkState.AVAILABLE, afterDiscovery.knownPeers.single().linkState)

        tracker.onDirectPeerConnected("node-A", "Phone A", "AA:AA", relayCapable = true)
        tracker.onDirectPeerConnected("node-C", "Phone C", "CC:CC", relayCapable = true)
        tracker.recordObservedRoute("node-D", "Phone D", viaPeerId = "node-C", hopDistance = 2)

        val active = tracker.snapshot()
        assertEquals(2, active.activeLinksCount)
        assertTrue(active.isActingAsRelay)
        assertEquals("node-C", tracker.getNextHopFor("node-D"))

        // Disconnecting C must NOT drop A, and must invalidate route to D through C
        tracker.onDirectPeerDisconnected("node-C")
        val afterDrop = tracker.snapshot()
        assertEquals(1, afterDrop.activeLinksCount)
        assertTrue(tracker.isDirectlyConnected("node-A"))
        assertFalse(afterDrop.isActingAsRelay)
        assertEquals(null, tracker.getNextHopFor("node-D"))
    }

    @Test
    fun envelopeValidator_rejectsBadVersionExcessiveTtlOversizedPayloadAndDirectMismatch() {
        val base = MeshEnvelope(
            messageId = "valid-1",
            originPeerId = "node-A",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"hi"}""",
            createdAtMillis = 10_000L,
            ttl = 5,
            hopCount = 0
        )
        assertEquals(EnvelopeValidationResult.Valid, MeshEnvelopeValidator.validate(base, "node-A"))

        assertTrue(MeshEnvelopeValidator.validate(base.copy(protocolVersion = 99)) is EnvelopeValidationResult.Invalid)
        assertTrue(MeshEnvelopeValidator.validate(base.copy(ttl = 99)) is EnvelopeValidationResult.Invalid)
        assertTrue(
            MeshEnvelopeValidator.validate(base.copy(payloadJson = "x".repeat(MeshEnvelope.MAX_PAYLOAD_BYTES + 1)))
                is EnvelopeValidationResult.Invalid
        )
        assertTrue(
            MeshEnvelopeValidator.validate(base, immediateSenderNodeId = "node-IMPOSTER")
                is EnvelopeValidationResult.Invalid
        )
        assertEquals(null, MeshEnvelope.fromJsonString("{not valid json"))
        assertEquals(base, MeshEnvelope.fromJsonString(base.toJsonString()))
    }

    @Test
    fun broadcastTopologyAnnouncement_enablesA_toDiscoverC_viaB() = runTest {
        val nodeA = FakeMeshNode("node-A")
        val nodeB = FakeMeshNode("node-B")
        val nodeC = FakeMeshNode("node-C")
        nodeA.connectTo(nodeB)
        nodeB.connectTo(nodeC)

        nodeB.engine.broadcastTopologyAnnouncement()

        // Node A should now know Node C is reachable via Node B at 2 hops
        val cFromA = nodeA.topology.snapshot().knownPeers.firstOrNull { it.nodeId == "node-C" }
        assertTrue("Node A must discover Node C via relay announcement", cFromA != null)
        assertEquals(TopologyLinkState.REACHABLE_VIA_RELAY, cFromA?.linkState)
        assertEquals("node-B", nodeA.topology.getNextHopFor("node-C"))
        assertTrue("Announcement must not appear as a chat message", nodeA.deliveredMessages.isEmpty())

        // Node C should likewise discover Node A via Node B
        val aFromC = nodeC.topology.snapshot().knownPeers.firstOrNull { it.nodeId == "node-A" }
        assertTrue("Node C must discover Node A via relay announcement", aFromC != null)
        assertEquals("node-B", nodeC.topology.getNextHopFor("node-A"))
    }
}
