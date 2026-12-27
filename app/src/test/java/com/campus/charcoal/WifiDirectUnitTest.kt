package com.campus.charcoal

import com.campus.charcoal.data.mesh.InMemoryMeshRelayStore
import com.campus.charcoal.data.mesh.MeshDeliveryState
import com.campus.charcoal.data.mesh.MeshEnvelope
import com.campus.charcoal.data.mesh.MeshPayloadType
import com.campus.charcoal.data.mesh.MeshRelayEngine
import com.campus.charcoal.data.mesh.PeerTopologyTracker
import com.campus.charcoal.data.transport.IncomingPersistResult
import com.campus.charcoal.data.transport.wifi.CompositeMeshSink
import com.campus.charcoal.data.transport.wifi.WifiDirectRole
import com.campus.charcoal.data.transport.wifi.WifiDirectStatus
import com.campus.charcoal.data.transport.wifi.WifiFrameCodec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

class WifiDirectUnitTest {

    @Test
    fun wifiFrameCodec_roundTripsMultipleFramesOnSingleStream() {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        val json1 = """{"type":"hello","nodeId":"node-A"}""".toByteArray(StandardCharsets.UTF_8)
        val bin = ByteArray(1024) { (it % 251).toByte() }
        val json2 = """{"type":"ack","id":"m-1"}""".toByteArray(StandardCharsets.UTF_8)

        WifiFrameCodec.writeFrame(out, WifiFrameCodec.FRAME_JSON, json1)
        WifiFrameCodec.writeFrame(out, WifiFrameCodec.FRAME_IMG_CHUNK, bin)
        WifiFrameCodec.writeFrame(out, WifiFrameCodec.FRAME_JSON, json2)

        val input = DataInputStream(ByteArrayInputStream(baos.toByteArray()))
        val f1 = WifiFrameCodec.readFrame(input)!!
        val f2 = WifiFrameCodec.readFrame(input)!!
        val f3 = WifiFrameCodec.readFrame(input)!!
        val eof = WifiFrameCodec.readFrame(input)

        assertEquals(WifiFrameCodec.FRAME_JSON, f1.frameType)
        assertArrayEquals(json1, f1.payload)
        assertEquals(WifiFrameCodec.FRAME_IMG_CHUNK, f2.frameType)
        assertArrayEquals(bin, f2.payload)
        assertEquals(WifiFrameCodec.FRAME_JSON, f3.frameType)
        assertArrayEquals(json2, f3.payload)
        assertNull(eof)
    }

    @Test
    fun wifiFrameCodec_reassemblesPartialTcpSegmentReads() {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        val payload = """{"type":"mesh_env","env":"hello-world-partial-stream"}""".toByteArray(StandardCharsets.UTF_8)
        WifiFrameCodec.writeFrame(out, WifiFrameCodec.FRAME_JSON, payload)

        // Simulate extreme TCP fragmentation: return at most 1 byte per read() call
        val raw = baos.toByteArray()
        val trickleStream = object : InputStream() {
            var idx = 0
            override fun read(): Int = if (idx < raw.size) raw[idx++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (idx >= raw.size) return -1
                b[off] = raw[idx++]
                return 1
            }
        }

        val frame = WifiFrameCodec.readFrame(DataInputStream(trickleStream))!!
        assertEquals(WifiFrameCodec.FRAME_JSON, frame.frameType)
        assertArrayEquals(payload, frame.payload)
    }

    @Test(expected = IOException::class)
    fun wifiFrameCodec_rejectsOversizedFrameHeader() {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        out.writeByte(WifiFrameCodec.FRAME_JSON)
        out.writeInt(WifiFrameCodec.MAX_FRAME_BYTES + 1)
        out.flush()
        WifiFrameCodec.readFrame(DataInputStream(ByteArrayInputStream(baos.toByteArray())))
    }

    @Test
    fun compositeMeshSink_prefersWifiDirectAndFallsBackToBluetooth() = runTest {
        val sentOrder = mutableListOf<String>()
        var wifiConnected = true
        var wifiSucceeds = true

        val sink = CompositeMeshSink(
            isWifiConnected = { wifiConnected },
            sendOverWifi = { peerId, _ ->
                sentOrder.add("wifi:$peerId")
                wifiSucceeds
            },
            sendOverBluetooth = { peerId, _ ->
                sentOrder.add("bt:$peerId")
                true
            }
        )

        val env = MeshEnvelope(
            messageId = "m-hybrid-1",
            originPeerId = "node-A",
            destinationPeerId = "node-B",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"hi"}""",
            createdAtMillis = 1_000L
        )

        // Wi-Fi connected and succeeds -> uses Wi-Fi only
        assertTrue(sink.sendEnvelopeToPeer("node-B", env))
        assertEquals(listOf("wifi:node-B"), sentOrder)

        // Wi-Fi write fails -> automatically falls back to Bluetooth
        sentOrder.clear()
        wifiSucceeds = false
        assertTrue(sink.sendEnvelopeToPeer("node-B", env))
        assertEquals(listOf("wifi:node-B", "bt:node-B"), sentOrder)

        // Wi-Fi not connected -> goes straight to Bluetooth
        sentOrder.clear()
        wifiConnected = false
        assertTrue(sink.sendEnvelopeToPeer("node-B", env))
        assertEquals(listOf("bt:node-B"), sentOrder)
    }

    @Test
    fun mixedWifiAndBluetoothMesh_forwardsA_to_B_to_C_withEndToEndAck() = runTest {
        // A <--Wi-Fi Direct--> B <--Bluetooth--> C
        val deliveredC = mutableListOf<MeshEnvelope>()
        val ackedA = mutableListOf<String>()

        lateinit var engineA: MeshRelayEngine
        lateinit var engineB: MeshRelayEngine
        lateinit var engineC: MeshRelayEngine

        val topoA = PeerTopologyTracker("node-A")
        val topoB = PeerTopologyTracker("node-B")
        val topoC = PeerTopologyTracker("node-C")

        val usedTransports = mutableListOf<String>()

        engineA = MeshRelayEngine(
            localNodeId = "node-A",
            topology = topoA,
            store = InMemoryMeshRelayStore(),
            sink = CompositeMeshSink(
                isWifiConnected = { it == "node-B" },
                sendOverWifi = { _, env ->
                    usedTransports.add("A->B:wifi")
                    engineB.handleIncomingEnvelope(env, "node-A")
                    true
                },
                sendOverBluetooth = { _, _ -> false }
            ),
            onDestinationAckReceived = { id, _ -> ackedA.add(id) }
        )
        engineB = MeshRelayEngine(
            localNodeId = "node-B",
            topology = topoB,
            store = InMemoryMeshRelayStore(),
            sink = CompositeMeshSink(
                isWifiConnected = { it == "node-A" },
                sendOverWifi = { _, env ->
                    usedTransports.add("B->A:wifi")
                    engineA.handleIncomingEnvelope(env, "node-B")
                    true
                },
                sendOverBluetooth = { _, env ->
                    usedTransports.add("B->C:bt")
                    engineC.handleIncomingEnvelope(env, "node-B")
                    true
                }
            )
        )
        engineC = MeshRelayEngine(
            localNodeId = "node-C",
            topology = topoC,
            store = InMemoryMeshRelayStore(),
            sink = CompositeMeshSink(
                isWifiConnected = { false },
                sendOverWifi = { _, _ -> false },
                sendOverBluetooth = { _, env ->
                    usedTransports.add("C->B:bt")
                    engineB.handleIncomingEnvelope(env, "node-C")
                    true
                }
            ),
            onDeliverLocal = { env ->
                deliveredC.add(env)
                IncomingPersistResult.PERSISTED
            }
        )

        topoA.onDirectPeerConnected("node-B", "Phone B", "wifi:node-B", relayCapable = true)
        topoB.onDirectPeerConnected("node-A", "Phone A", "wifi:node-A", relayCapable = true)
        topoB.onDirectPeerConnected("node-C", "Phone C", "bt:node-C", relayCapable = true)
        topoC.onDirectPeerConnected("node-B", "Phone B", "bt:node-B", relayCapable = true)

        val outcome = engineA.originateEnvelope(
            messageId = "msg-mixed-1",
            destinationPeerId = "node-C",
            payloadType = MeshPayloadType.TEXT,
            payloadJson = """{"text":"Cross-radio mesh!"}"""
        )

        assertEquals(MeshDeliveryState.FORWARDED_TO_RELAY, outcome.deliveryState)
        assertEquals(1, deliveredC.size)
        assertEquals("msg-mixed-1", deliveredC.single().messageId)
        assertEquals(listOf("msg-mixed-1"), ackedA)
        assertTrue("A->B:wifi" in usedTransports)
        assertTrue("B->C:bt" in usedTransports)
        assertTrue("C->B:bt" in usedTransports)
        assertTrue("B->A:wifi" in usedTransports)
    }

    @Test
    fun wifiDirectStatusDefaults_areClean() {
        val status = WifiDirectStatus()
        assertEquals(WifiDirectRole.NONE, status.role)
        assertTrue(status.peers.isEmpty())
    }
}
