package com.campus.charcoal

import com.campus.charcoal.data.group.GroupInfo
import com.campus.charcoal.data.group.GroupMember
import com.campus.charcoal.data.group.GroupMessagePayload
import com.campus.charcoal.data.group.GroupProtocol
import com.campus.charcoal.data.group.GroupRole
import com.campus.charcoal.data.group.GroupSyncAction
import com.campus.charcoal.data.group.GroupSyncPayload
import com.campus.charcoal.data.mesh.InMemoryMeshRelayStore
import com.campus.charcoal.data.mesh.MeshDeliveryState
import com.campus.charcoal.data.mesh.MeshEnvelope
import com.campus.charcoal.data.mesh.MeshForwardingSink
import com.campus.charcoal.data.mesh.MeshPayloadType
import com.campus.charcoal.data.mesh.MeshRelayEngine
import com.campus.charcoal.data.mesh.PeerTopologyTracker
import com.campus.charcoal.data.transport.IncomingPersistResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupMessagingUnitTest {

    private class FakeGroupNode(
        val nodeId: String,
        val relayEnabled: Boolean = true
    ) {
        val topology = PeerTopologyTracker(nodeId)
        val store = InMemoryMeshRelayStore()
        val neighbors = mutableMapOf<String, FakeGroupNode>()
        val deliveredGroupMessages = mutableListOf<GroupMessagePayload>()
        val seenLogicalIds = mutableSetOf<String>()
        val ackedEnvelopes = mutableListOf<Pair<String, String>>()
        val appliedSyncs = mutableListOf<GroupSyncPayload>()

        private val sink = object : MeshForwardingSink {
            override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
                val target = neighbors[peerNodeId] ?: return false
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
                when (env.payloadType) {
                    MeshPayloadType.GROUP_MESSAGE -> {
                        val payload = GroupMessagePayload.fromJsonString(env.payloadJson)
                            ?: return@MeshRelayEngine IncomingPersistResult.FAILED
                        if (seenLogicalIds.add(payload.messageId)) {
                            deliveredGroupMessages.add(payload)
                            IncomingPersistResult.PERSISTED
                        } else {
                            IncomingPersistResult.DUPLICATE_EXISTS
                        }
                    }
                    MeshPayloadType.GROUP_SYNC -> {
                        val sync = GroupSyncPayload.fromJsonString(env.payloadJson)
                            ?: return@MeshRelayEngine IncomingPersistResult.FAILED
                        appliedSyncs.add(sync)
                        IncomingPersistResult.PERSISTED
                    }
                    else -> IncomingPersistResult.PERSISTED
                }
            },
            onDestinationAckReceived = { originalEnvelopeId, fromPeerId ->
                ackedEnvelopes.add(originalEnvelopeId to fromPeerId)
            }
        )

        init {
            topology.setRelayEnabled(relayEnabled)
        }

        fun connectTo(other: FakeGroupNode) {
            neighbors[other.nodeId] = other
            other.neighbors[nodeId] = this
            topology.onDirectPeerConnected(other.nodeId, "Phone ${other.nodeId}", "addr-${other.nodeId}", other.relayEnabled)
            other.topology.onDirectPeerConnected(nodeId, "Phone $nodeId", "addr-$nodeId", relayEnabled)
        }
    }

    @Test
    fun groupSyncSerialization_andValidationEnforceOwnerAndMonotonicVersion() {
        val existing = GroupInfo(
            groupId = "grp-abc123",
            name = "Lab Team",
            ownerPeerId = "node-A",
            version = 2,
            members = listOf(
                GroupMember("node-A", "Alice", GroupRole.OWNER),
                GroupMember("node-B", "Bob", GroupRole.MEMBER)
            )
        )

        val validUpdate = GroupSyncPayload(
            groupId = "grp-abc123",
            name = "Lab Team",
            ownerPeerId = "node-A",
            version = 3,
            action = GroupSyncAction.UPDATE_MEMBERS,
            avatarColorIndex = 2,
            members = existing.members + GroupMember("node-C", "Carol", GroupRole.MEMBER),
            timestampMillis = 10_000L
        )
        val roundTripped = GroupSyncPayload.fromJsonString(validUpdate.toJsonString())
        assertEquals(validUpdate, roundTripped)
        assertTrue(GroupProtocol.validateIncomingSync(existing, validUpdate, originPeerId = "node-A"))

        // Stale version rejected
        assertFalse(GroupProtocol.validateIncomingSync(existing, validUpdate.copy(version = 2), originPeerId = "node-A"))
        // Owner hijack rejected
        assertFalse(GroupProtocol.validateIncomingSync(existing, validUpdate.copy(ownerPeerId = "node-B"), originPeerId = "node-B"))
        // Non-owner member removal rejected
        assertFalse(
            GroupProtocol.validateIncomingSync(
                existing,
                validUpdate.copy(action = GroupSyncAction.REMOVE_MEMBER, targetPeerId = "node-A"),
                originPeerId = "node-B"
            )
        )
        // Non-owner self-LEAVE allowed
        assertTrue(
            GroupProtocol.validateIncomingSync(
                existing,
                validUpdate.copy(action = GroupSyncAction.LEAVE, targetPeerId = "node-B"),
                originPeerId = "node-B"
            )
        )
    }

    @Test
    fun groupEnvelopeId_roundTripsLogicalMessageIdAndRecipient() {
        val envId = GroupProtocol.envelopeIdForRecipient("bt-12345", "node-C")
        val parsed = GroupProtocol.parseEnvelopeId(envId)
        assertNotNull(parsed)
        assertEquals("bt-12345", parsed?.first)
        assertEquals("node-C", parsed?.second)
        assertEquals(null, GroupProtocol.parseEnvelopeId("bt-12345"))
    }

    @Test
    fun multiHopGroupDelivery_reachesMultipleMembersThroughSameRelayWithPerRecipientAcks() = runTest {
        val nodeA = FakeGroupNode("node-A")
        val nodeB = FakeGroupNode("node-B") // Intermediate relay (NOT a group member!)
        val nodeC = FakeGroupNode("node-C")
        val nodeD = FakeGroupNode("node-D")

        nodeA.connectTo(nodeB)
        nodeB.connectTo(nodeC)
        nodeB.connectTo(nodeD)

        val msg = GroupMessagePayload(
            groupId = "grp-campus1",
            messageId = "msg-group-1",
            senderId = "node-A",
            senderName = "Alice",
            text = "Meet at library at 5pm",
            timestampMillis = 20_000L
        )
        val payloadJson = msg.toJsonString()
        val roundTripped = GroupMessagePayload.fromJsonString(payloadJson)
        assertEquals(msg, roundTripped)

        // Recipient-based delivery: distinct envelope ID per recipient so relay B forwards BOTH
        val envC = GroupProtocol.envelopeIdForRecipient(msg.messageId, "node-C")
        val envD = GroupProtocol.envelopeIdForRecipient(msg.messageId, "node-D")
        val outC = nodeA.engine.originateEnvelope(envC, "node-C", MeshPayloadType.GROUP_MESSAGE, payloadJson)
        val outD = nodeA.engine.originateEnvelope(envD, "node-D", MeshPayloadType.GROUP_MESSAGE, payloadJson)

        assertEquals(MeshDeliveryState.FORWARDED_TO_RELAY, outC.deliveryState)
        assertEquals(MeshDeliveryState.FORWARDED_TO_RELAY, outD.deliveryState)

        // Intermediate relay B must NOT deliver group message locally
        assertTrue(nodeB.deliveredGroupMessages.isEmpty())

        // Both intended recipients C and D receive exactly 1 copy with original sender identity
        assertEquals(1, nodeC.deliveredGroupMessages.size)
        assertEquals("Alice", nodeC.deliveredGroupMessages.single().senderName)
        assertEquals("msg-group-1", nodeC.deliveredGroupMessages.single().messageId)

        assertEquals(1, nodeD.deliveredGroupMessages.size)
        assertEquals("Alice", nodeD.deliveredGroupMessages.single().senderName)
        assertEquals("msg-group-1", nodeD.deliveredGroupMessages.single().messageId)

        // Distinct per-recipient ACKs returned to A
        val ackedRecipients = nodeA.ackedEnvelopes.mapNotNull { GroupProtocol.parseEnvelopeId(it.first)?.second }.toSet()
        assertEquals(setOf("node-C", "node-D"), ackedRecipients)
    }

    @Test
    fun offlineGroupRecipient_storeAndForwardsAndDeduplicatesOnReconnect() = runTest {
        val nodeA = FakeGroupNode("node-A")
        val nodeB = FakeGroupNode("node-B")
        val nodeC = FakeGroupNode("node-C")
        val nodeD = FakeGroupNode("node-D") // Offline initially

        nodeA.connectTo(nodeB)
        nodeB.connectTo(nodeC)

        val msg = GroupMessagePayload(
            groupId = "grp-campus2",
            messageId = "msg-group-saf",
            senderId = "node-A",
            senderName = "Alice",
            text = "Slides uploaded locally",
            timestampMillis = 30_000L
        )
        val payloadJson = msg.toJsonString()
        val envD = GroupProtocol.envelopeIdForRecipient(msg.messageId, "node-D")

        // Send to D while D is offline -> queued on B for store-and-forward
        nodeA.engine.originateEnvelope(envD, "node-D", MeshPayloadType.GROUP_MESSAGE, payloadJson)
        assertTrue(nodeD.deliveredGroupMessages.isEmpty())

        // D connects later -> B flushes queued copy to D
        nodeB.connectTo(nodeD)
        nodeB.engine.onPeerConnected("node-D")
        assertEquals(1, nodeD.deliveredGroupMessages.size)
        assertEquals("msg-group-saf", nodeD.deliveredGroupMessages.single().messageId)

        // Re-delivering the exact same logical messageId is deduplicated on D
        nodeD.engine.handleIncomingEnvelope(
            MeshEnvelope(
                messageId = "gm|msg-group-saf|node-D-retry",
                originPeerId = "node-A",
                destinationPeerId = "node-D",
                payloadType = MeshPayloadType.GROUP_MESSAGE,
                payloadJson = payloadJson,
                createdAtMillis = 30_000L,
                ttl = 4,
                hopCount = 1,
                relayPath = listOf("node-A", "node-B")
            ),
            fromPeerNodeId = "node-B"
        )
        assertEquals(1, nodeD.deliveredGroupMessages.size)
    }

    @Test
    fun groupSyncPropagation_reachesRemoteMemberViaRelay() = runTest {
        val nodeA = FakeGroupNode("node-A")
        val nodeB = FakeGroupNode("node-B")
        val nodeC = FakeGroupNode("node-C")
        nodeA.connectTo(nodeB)
        nodeB.connectTo(nodeC)

        val sync = GroupSyncPayload(
            groupId = "grp-sync-1",
            name = "Robotics Club",
            ownerPeerId = "node-A",
            version = 1,
            action = GroupSyncAction.CREATE,
            avatarColorIndex = 4,
            members = listOf(
                GroupMember("node-A", "Alice", GroupRole.OWNER),
                GroupMember("node-C", "Carol", GroupRole.MEMBER)
            ),
            timestampMillis = 40_000L
        )

        nodeA.engine.originateEnvelope(
            messageId = "gsync|grp-sync-1|v1|node-C",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.GROUP_SYNC,
            payloadJson = sync.toJsonString()
        )

        assertTrue(nodeB.appliedSyncs.isEmpty())
        assertEquals(1, nodeC.appliedSyncs.size)
        assertEquals("Robotics Club", nodeC.appliedSyncs.single().name)
    }
}
