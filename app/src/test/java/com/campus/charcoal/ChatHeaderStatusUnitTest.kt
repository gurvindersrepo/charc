package com.campus.charcoal

import com.campus.charcoal.data.mesh.MeshNetworkStatus
import com.campus.charcoal.data.mesh.PeerTopologyTracker
import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.ui.viewmodel.resolveChatPeerStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHeaderStatusUnitTest {

    @Test
    fun bluetoothPeerKeyedByNodeId_showsGreenDotAndConnected() {
        val status = resolveChatPeerStatus(
            contactHandle = "node-alice",
            resolvedBtAddress = "AA:BB:CC:DD:EE:01",
            transportStatus = TransportStatus(
                state = PeerConnectionState.CONNECTED,
                connectedPeer = DiscoveredPeer("AA:BB:CC:DD:EE:01", "Alice", "AA:BB:CC:DD:EE:01", state = PeerConnectionState.CONNECTED),
                connectedPeers = listOf(
                    DiscoveredPeer("AA:BB:CC:DD:EE:01", "Alice", "AA:BB:CC:DD:EE:01", state = PeerConnectionState.CONNECTED)
                )
            ),
            connectedBtNodeIds = setOf("node-alice")
        )

        assertEquals(ConnectionState.DIRECT, status.dotState)
        assertEquals("Connected · Tap for details", status.statusLabel)
        assertEquals("Connected", status.sheetBadgeLabel)
        assertTrue(status.isConnected)
        assertTrue(status.isConnectedViaBluetooth)
        assertFalse(status.isConnectedViaWifiDirect)
    }

    @Test
    fun multiPeerBluetooth_secondPeerStillShowsConnected() {
        val alice = DiscoveredPeer("AA:BB:CC:DD:EE:01", "Alice", "AA:BB:CC:DD:EE:01", state = PeerConnectionState.CONNECTED)
        val bob = DiscoveredPeer("AA:BB:CC:DD:EE:02", "Bob", "AA:BB:CC:DD:EE:02", state = PeerConnectionState.CONNECTED)
        val transport = TransportStatus(
            state = PeerConnectionState.CONNECTED,
            connectedPeer = alice, // primary only points to Alice
            connectedPeers = listOf(alice, bob)
        )

        val bobStatus = resolveChatPeerStatus(
            contactHandle = "AA:BB:CC:DD:EE:02",
            transportStatus = transport
        )

        assertEquals(ConnectionState.DIRECT, bobStatus.dotState)
        assertEquals("Connected · Tap for details", bobStatus.statusLabel)
        assertTrue(bobStatus.isConnectedViaBluetooth)
    }

    @Test
    fun wifiDirectPeerWithLegacyBtHandle_showsConnectedViaWifiDirect() {
        val status = resolveChatPeerStatus(
            contactHandle = "AA:BB:CC:DD:EE:01",
            resolvedNodeId = "node-alice",
            transportStatus = TransportStatus(state = PeerConnectionState.DISCONNECTED),
            wifiConnectedNodeIds = setOf("node-alice")
        )

        assertEquals(ConnectionState.DIRECT, status.dotState)
        assertEquals("Connected via Wi-Fi Direct", status.statusLabel)
        assertEquals("Connected via Wi-Fi Direct", status.sheetBadgeLabel)
        assertTrue(status.isConnected)
        assertTrue(status.isConnectedViaWifiDirect)
        assertFalse(status.isConnectedViaBluetooth)
    }

    @Test
    fun wifiDirectAndBluetoothBothConnected_prefersWifiDirectLabel() {
        val alice = DiscoveredPeer("AA:BB:CC:DD:EE:01", "Alice", "AA:BB:CC:DD:EE:01", state = PeerConnectionState.CONNECTED)
        val status = resolveChatPeerStatus(
            contactHandle = "node-alice",
            resolvedBtAddress = "AA:BB:CC:DD:EE:01",
            transportStatus = TransportStatus(
                state = PeerConnectionState.CONNECTED,
                connectedPeer = alice,
                connectedPeers = listOf(alice)
            ),
            wifiConnectedNodeIds = setOf("node-alice"),
            connectedBtNodeIds = setOf("node-alice")
        )

        assertEquals(ConnectionState.DIRECT, status.dotState)
        assertEquals("Connected via Wi-Fi Direct", status.statusLabel)
        assertTrue(status.isConnectedViaWifiDirect)
        assertTrue(status.isConnectedViaBluetooth)
    }

    @Test
    fun wifiDirectDisconnectWhileBtStillActive_fallsBackToBluetoothConnected() {
        val alice = DiscoveredPeer("AA:BB:CC:DD:EE:01", "Alice", "AA:BB:CC:DD:EE:01", state = PeerConnectionState.CONNECTED)
        val status = resolveChatPeerStatus(
            contactHandle = "node-alice",
            resolvedBtAddress = "AA:BB:CC:DD:EE:01",
            transportStatus = TransportStatus(
                state = PeerConnectionState.CONNECTED,
                connectedPeer = alice,
                connectedPeers = listOf(alice)
            ),
            wifiConnectedNodeIds = emptySet(),
            connectedBtNodeIds = setOf("node-alice")
        )

        assertEquals(ConnectionState.DIRECT, status.dotState)
        assertEquals("Connected · Tap for details", status.statusLabel)
        assertFalse(status.isConnectedViaWifiDirect)
        assertTrue(status.isConnectedViaBluetooth)
    }

    @Test
    fun connectingToDifferentPeer_doesNotShowConnectingOnUnrelatedChat() {
        val transport = TransportStatus(
            state = PeerConnectionState.CONNECTING,
            connectingPeerAddresses = setOf("AA:BB:CC:DD:EE:01")
        )

        val aliceStatus = resolveChatPeerStatus(
            contactHandle = "node-alice",
            resolvedBtAddress = "AA:BB:CC:DD:EE:01",
            transportStatus = transport
        )
        val bobStatus = resolveChatPeerStatus(
            contactHandle = "node-bob",
            resolvedBtAddress = "AA:BB:CC:DD:EE:02",
            transportStatus = transport
        )

        assertEquals(ConnectionState.SEARCHING, aliceStatus.dotState)
        assertEquals("Connecting…", aliceStatus.statusLabel)
        assertTrue(aliceStatus.isConnecting)

        assertEquals(ConnectionState.OFFLINE, bobStatus.dotState)
        assertEquals("Disconnected · Tap to reconnect", bobStatus.statusLabel)
        assertFalse(bobStatus.isConnecting)
    }

    @Test
    fun peerReachableViaMeshRelay_showsRelayedDotAndHopCount() {
        val tracker = PeerTopologyTracker("node-me")
        tracker.onDirectPeerConnected("node-relay", "Relay", "AA:BB:CC:DD:EE:09", relayCapable = true)
        tracker.recordObservedRoute("node-carol", "Carol", "node-relay", hopDistance = 2)

        val status = resolveChatPeerStatus(
            contactHandle = "node-carol",
            transportStatus = TransportStatus(),
            topologyStatus = tracker.snapshot()
        )

        assertEquals(ConnectionState.RELAYED, status.dotState)
        assertEquals("Via relay (2 hops)", status.statusLabel)
        assertEquals("Via relay", status.sheetBadgeLabel)
        assertTrue(status.isRelayed)
        assertEquals(2, status.hopDistance)
        assertFalse(status.isConnected)
    }

    @Test
    fun disconnectedPeer_showsOfflineAndNoGreenDot() {
        val status = resolveChatPeerStatus(
            contactHandle = "node-alice",
            resolvedBtAddress = "AA:BB:CC:DD:EE:01",
            transportStatus = TransportStatus(state = PeerConnectionState.DISCONNECTED),
            wifiConnectedNodeIds = emptySet(),
            topologyStatus = MeshNetworkStatus(),
            connectedBtNodeIds = emptySet()
        )

        assertEquals(ConnectionState.OFFLINE, status.dotState)
        assertEquals("Disconnected · Tap to reconnect", status.statusLabel)
        assertEquals("Disconnected", status.sheetBadgeLabel)
        assertFalse(status.isConnected)
    }

    @Test
    fun peerConnectedOverBtWithOtherPeerDisconnected_onlyConnectedPeerIsGreen() {
        val bob = DiscoveredPeer("AA:BB:CC:DD:EE:02", "Bob", "AA:BB:CC:DD:EE:02", state = PeerConnectionState.CONNECTED)
        val transport = TransportStatus(
            state = PeerConnectionState.CONNECTED,
            connectedPeer = bob,
            connectedPeers = listOf(bob)
        )

        val aliceStatus = resolveChatPeerStatus(
            contactHandle = "node-alice",
            resolvedBtAddress = "AA:BB:CC:DD:EE:01",
            transportStatus = transport,
            connectedBtNodeIds = setOf("node-bob")
        )
        val bobStatus = resolveChatPeerStatus(
            contactHandle = "node-bob",
            resolvedBtAddress = "AA:BB:CC:DD:EE:02",
            transportStatus = transport,
            connectedBtNodeIds = setOf("node-bob")
        )

        assertEquals(ConnectionState.OFFLINE, aliceStatus.dotState)
        assertFalse(aliceStatus.isConnected)
        assertEquals(ConnectionState.DIRECT, bobStatus.dotState)
        assertTrue(bobStatus.isConnected)
    }

    @Test
    fun btAddressMatchingIsCaseInsensitive() {
        val alice = DiscoveredPeer("aa:bb:cc:dd:ee:01", "Alice", "aa:bb:cc:dd:ee:01", state = PeerConnectionState.CONNECTED)
        val status = resolveChatPeerStatus(
            contactHandle = "AA:BB:CC:DD:EE:01",
            transportStatus = TransportStatus(
                state = PeerConnectionState.CONNECTED,
                connectedPeer = alice,
                connectedPeers = listOf(alice)
            )
        )

        assertEquals(ConnectionState.DIRECT, status.dotState)
        assertTrue(status.isConnectedViaBluetooth)
    }
}
