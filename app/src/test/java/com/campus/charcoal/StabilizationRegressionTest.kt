package com.campus.charcoal

import com.campus.charcoal.data.mesh.InMemoryMeshRelayStore
import com.campus.charcoal.data.mesh.MeshDeliveryState
import com.campus.charcoal.data.mesh.MeshEnvelope
import com.campus.charcoal.data.mesh.MeshForwardingSink
import com.campus.charcoal.data.mesh.MeshPayloadType
import com.campus.charcoal.data.mesh.MeshRelayEngine
import com.campus.charcoal.data.mesh.MeshRelayRecordStatus
import com.campus.charcoal.data.mesh.PeerTopologyTracker
import com.campus.charcoal.data.transport.IncomingPersistResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for confirmed bugs fixed during the CHARC stabilization phase.
 */
class StabilizationRegressionTest {

    @Test
    fun bug001_failedLocalPersist_doesNotMarkSeenOrSendFalseAck_andRetrySucceeds() = runTest {
        val topology = PeerTopologyTracker("node-C")
        val store = InMemoryMeshRelayStore()
        val sentEnvelopes = mutableListOf<MeshEnvelope>()
        var failNextPersist = true
        val persisted = mutableListOf<MeshEnvelope>()

        topology.onDirectPeerConnected("node-B", "Relay B", "addr-B", relayCapable = true)

        val engine = MeshRelayEngine(
            localNodeId = "node-C",
            topology = topology,
            store = store,
            sink = object : MeshForwardingSink {
                override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                    sentEnvelopes.add(envelope)
                    return true
                }
            },
            onDeliverLocal = { env ->
                if (failNextPersist) {
                    IncomingPersistResult.FAILED
                } else {
                    persisted.add(env)
                    IncomingPersistResult.PERSISTED
                }
            }
        )

        val envelope = MeshEnvelope(
            protocolVersion = MeshEnvelope.PROTOCOL_VERSION,
            messageId = "msg-persist-fail-1",
            originPeerId = "node-A",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Important message"}""",
            createdAtMillis = 1_000L,
            ttl = 4,
            hopCount = 1,
            relayPath = listOf("node-A", "node-B"),
            lastSenderPeerId = "node-B",
            originDisplayName = "Alice"
        )

        // First attempt: local persistence fails
        val firstOutcome = engine.handleIncomingEnvelope(envelope, fromPeerNodeId = "node-B")
        assertEquals(MeshDeliveryState.FAILED, firstOutcome.deliveryState)
        assertTrue("No E2E ACK must be sent when persistence fails", sentEnvelopes.isEmpty())
        assertTrue(persisted.isEmpty())
        assertNull(store.getRecord("msg-persist-fail-1"))

        // Second attempt (retry): succeeds and sends E2E ACK
        failNextPersist = false
        val retryOutcome = engine.handleIncomingEnvelope(envelope, fromPeerNodeId = "node-B")
        assertEquals(MeshDeliveryState.REACHED_DESTINATION, retryOutcome.deliveryState)
        assertEquals(1, persisted.size)
        assertEquals(1, sentEnvelopes.size)
        assertEquals(MeshPayloadType.END_TO_END_ACK, sentEnvelopes.single().payloadType)
        assertEquals(MeshRelayRecordStatus.DELIVERED, store.getRecord("msg-persist-fail-1")?.status)
    }

    @Test
    fun bug007_nodeAnnounceBroadcast_isNotPersistedAsQueuedRelayRecord() = runTest {
        val topology = PeerTopologyTracker("node-B")
        val store = InMemoryMeshRelayStore()
        val forwardedTo = mutableListOf<String>()

        topology.onDirectPeerConnected("node-A", "Alice", "addr-A", relayCapable = true)
        topology.onDirectPeerConnected("node-C", "Carol", "addr-C", relayCapable = true)

        val engine = MeshRelayEngine(
            localNodeId = "node-B",
            topology = topology,
            store = store,
            sink = object : MeshForwardingSink {
                override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                    forwardedTo.add(peerNodeId)
                    return true
                }
            }
        )

        val announce = MeshEnvelope(
            protocolVersion = MeshEnvelope.PROTOCOL_VERSION,
            messageId = "ann-node-A-1000",
            originPeerId = "node-A",
            destinationPeerId = MeshRelayEngine.BROADCAST_DESTINATION,
            payloadType = MeshPayloadType.NODE_ANNOUNCE,
            payloadJson = """{"peers":[{"id":"node-X","name":"Xavier","hops":1}]}""",
            createdAtMillis = 1_000L,
            ttl = 3,
            hopCount = 0,
            relayPath = listOf("node-A"),
            lastSenderPeerId = "node-A",
            originDisplayName = "Alice"
        )

        val outcome = engine.handleIncomingEnvelope(announce, fromPeerNodeId = "node-A")
        assertEquals(MeshDeliveryState.FORWARDED_TO_RELAY, outcome.deliveryState)
        assertEquals(listOf("node-C"), forwardedTo)
        assertEquals(0, store.countPendingRelay())
        assertNull("NODE_ANNOUNCE must not be saved in relay store", store.getRecord("ann-node-A-1000"))
    }

    @Test
    fun bug008_onPeerConnected_keepsMessageQueuedUntilSentToActualDestination() = runTest {
        val topology = PeerTopologyTracker("node-A")
        val store = InMemoryMeshRelayStore()
        val sentLog = mutableListOf<String>()

        val engine = MeshRelayEngine(
            localNodeId = "node-A",
            topology = topology,
            store = store,
            sink = object : MeshForwardingSink {
                override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                    sentLog.add(peerNodeId)
                    return true
                }
            }
        )

        // Originate message while completely offline -> QUEUED
        val orig = engine.originateEnvelope(
            messageId = "msg-store-fwd-1",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Waiting for C"}"""
        )
        assertEquals(MeshDeliveryState.ACCEPTED_LOCAL, orig.deliveryState)
        assertEquals(MeshRelayRecordStatus.QUEUED, store.getRecord("msg-store-fwd-1")?.status)

        // Intermediate relay B connects -> forwarded to B, but must STAY QUEUED for C
        topology.onDirectPeerConnected("node-B", "Relay B", "addr-B", relayCapable = true)
        val forwardedToB = engine.onPeerConnected("node-B")
        assertEquals(1, forwardedToB)
        assertEquals(listOf("node-B"), sentLog)
        assertEquals(
            "Message must remain QUEUED after forwarding only to intermediate relay",
            MeshRelayRecordStatus.QUEUED,
            store.getRecord("msg-store-fwd-1")?.status
        )

        // Actual destination C later connects directly -> delivered to C and marked FORWARDED
        topology.onDirectPeerConnected("node-C", "Carol", "addr-C", relayCapable = true)
        val forwardedToC = engine.onPeerConnected("node-C")
        assertEquals(1, forwardedToC)
        assertEquals(listOf("node-B", "node-C"), sentLog)
        assertEquals(MeshRelayRecordStatus.FORWARDED, store.getRecord("msg-store-fwd-1")?.status)
    }
}
