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

    @Test
    fun bug014_repeatedRelayHandoffs_doNotExhaustDestinationDeliveryBudget() = runTest {
        val topology = PeerTopologyTracker("node-A")
        val store = InMemoryMeshRelayStore()
        val sentTo = mutableListOf<String>()

        val engine = MeshRelayEngine(
            localNodeId = "node-A",
            topology = topology,
            store = store,
            sink = object : MeshForwardingSink {
                override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                    sentTo.add(peerNodeId)
                    return true
                }
            },
            maxForwardAttempts = 5
        )

        // Originate offline -> forwardAttempts stays 0
        engine.originateEnvelope(
            messageId = "msg-budget-1",
            destinationPeerId = "node-Z",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Distant peer message"}"""
        )
        assertEquals(0, store.getRecord("msg-budget-1")?.forwardAttempts)

        // Hand off to 6 distinct intermediate relays (more than maxForwardAttempts = 5)
        for (i in 1..6) {
            val relayId = "node-R$i"
            topology.onDirectPeerConnected(relayId, "Relay $i", "addr-$i", relayCapable = true)
            assertEquals(1, engine.onPeerConnected(relayId))
        }
        assertEquals(MeshRelayRecordStatus.QUEUED, store.getRecord("msg-budget-1")?.status)
        assertEquals(
            "Intermediate relay handoffs must not consume destination retry budget",
            0,
            store.getRecord("msg-budget-1")?.forwardAttempts
        )

        // Reconnecting an already-relayed peer must NOT duplicate-forward
        assertEquals(0, engine.onPeerConnected("node-R1"))
        assertEquals(6, sentTo.size)

        // Destination finally connects -> STILL delivered cleanly!
        topology.onDirectPeerConnected("node-Z", "Zoe", "addr-Z", relayCapable = true)
        assertEquals(1, engine.onPeerConnected("node-Z"))
        assertEquals("node-Z", sentTo.last())
        assertEquals(MeshRelayRecordStatus.FORWARDED, store.getRecord("msg-budget-1")?.status)
        assertEquals(1, store.getRecord("msg-budget-1")?.forwardAttempts)
    }

    @Test
    fun bug014_queuedMessagePersistsAcrossRestart_andDeliversOnReconnect() = runTest {
        val sharedStore = InMemoryMeshRelayStore()

        // Session 1: originate while offline
        val engine1 = MeshRelayEngine(
            localNodeId = "node-A",
            topology = PeerTopologyTracker("node-A"),
            store = sharedStore,
            sink = object : MeshForwardingSink {
                override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope) = false
            }
        )
        engine1.originateEnvelope(
            messageId = "msg-restart-1",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Survives restart"}"""
        )
        assertEquals(1, sharedStore.countPendingRelay())

        // Session 2: fresh engine backed by the same persistent store
        val topology2 = PeerTopologyTracker("node-A")
        val delivered = mutableListOf<String>()
        val engine2 = MeshRelayEngine(
            localNodeId = "node-A",
            topology = topology2,
            store = sharedStore,
            sink = object : MeshForwardingSink {
                override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                    delivered.add("$peerNodeId:${envelope.messageId}")
                    return true
                }
            }
        )
        engine2.reconcileOnStartup()
        assertEquals(1, topology2.snapshot().pendingRelayCount)

        topology2.onDirectPeerConnected("node-C", "Carol", "addr-C", relayCapable = true)
        assertEquals(1, engine2.onPeerConnected("node-C"))
        assertEquals(listOf("node-C:msg-restart-1"), delivered)
        assertEquals(MeshRelayRecordStatus.FORWARDED, sharedStore.getRecord("msg-restart-1")?.status)
    }

    @Test
    fun bug015_compositeReactionRouting_prefersWifiWithoutDuplicate_andFallsBackToBt() = runTest {
        var wifiConnected = false
        val wifiSent = mutableListOf<MeshEnvelope>()
        val btSent = mutableListOf<MeshEnvelope>()

        val topology = PeerTopologyTracker("node-A")
        topology.onDirectPeerConnected("node-B", "Bob", "wifi:node-B", relayCapable = true)

        val sink = com.campus.charcoal.data.transport.wifi.CompositeMeshSink(
            isWifiConnected = { wifiConnected && it == "node-B" },
            sendOverWifi = { _, env ->
                wifiSent.add(env)
                true
            },
            sendOverBluetooth = { _, env ->
                btSent.add(env)
                true
            }
        )

        val engine = MeshRelayEngine(
            localNodeId = "node-A",
            topology = topology,
            store = InMemoryMeshRelayStore(),
            sink = sink
        )

        // 1. Bluetooth only
        wifiConnected = false
        engine.originateEnvelope(
            messageId = "rx-bt-1",
            destinationPeerId = "node-B",
            payloadType = MeshPayloadType.REACTION,
            payloadJson = """{"messageId":"m1","emoji":"👍"}"""
        )
        assertEquals(0, wifiSent.size)
        assertEquals(1, btSent.size)

        // 2. Both Wi-Fi Direct and Bluetooth available -> Wi-Fi Direct ONLY (no duplicate)
        wifiConnected = true
        engine.originateEnvelope(
            messageId = "rx-both-1",
            destinationPeerId = "node-B",
            payloadType = MeshPayloadType.REACTION,
            payloadJson = """{"messageId":"m1","emoji":"🔥"}"""
        )
        assertEquals(1, wifiSent.size)
        assertEquals(1, btSent.size) // Unchanged — no duplicate on BT
    }

    @Test
    fun bug015_reactionDuplicateSuppression_andReconnectFlush() = runTest {
        val topologySender = PeerTopologyTracker("node-A")
        val storeSender = InMemoryMeshRelayStore()
        val deliveredReactions = mutableListOf<MeshEnvelope>()
        val acksSent = mutableListOf<MeshEnvelope>()

        val receiver = MeshRelayEngine(
            localNodeId = "node-B",
            topology = PeerTopologyTracker("node-B").apply {
                onDirectPeerConnected("node-A", "Alice", "wifi:node-A", relayCapable = true)
            },
            store = InMemoryMeshRelayStore(),
            sink = object : MeshForwardingSink {
                override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                    acksSent.add(envelope)
                    return true
                }
            },
            onDeliverLocal = { env ->
                deliveredReactions.add(env)
                IncomingPersistResult.PERSISTED
            }
        )

        val sender = MeshRelayEngine(
            localNodeId = "node-A",
            topology = topologySender,
            store = storeSender,
            sink = object : MeshForwardingSink {
                override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                    receiver.handleIncomingEnvelope(envelope, fromPeerNodeId = "node-A")
                    return true
                }
            }
        )

        // Queue offline
        val offlineOutcome = sender.originateEnvelope(
            messageId = "rx-offline-1",
            destinationPeerId = "node-B",
            payloadType = MeshPayloadType.REACTION,
            payloadJson = """{"messageId":"m42","emoji":"❤️"}"""
        )
        assertEquals(MeshDeliveryState.ACCEPTED_LOCAL, offlineOutcome.deliveryState)
        assertTrue(deliveredReactions.isEmpty())

        // Reconnect -> flushed and delivered once
        topologySender.onDirectPeerConnected("node-B", "Bob", "wifi:node-B", relayCapable = true)
        assertEquals(1, sender.onPeerConnected("node-B"))
        assertEquals(1, deliveredReactions.size)
        assertEquals(MeshPayloadType.REACTION, deliveredReactions.single().payloadType)

        // Re-deliver same envelope -> suppressed as duplicate, still re-ACKs
        val dupOutcome = receiver.handleIncomingEnvelope(
            deliveredReactions.single(),
            fromPeerNodeId = "node-A"
        )
        assertEquals(MeshDeliveryState.FAILED, dupOutcome.deliveryState)
        assertEquals(1, deliveredReactions.size)
        assertEquals(2, acksSent.size)
    }
}
