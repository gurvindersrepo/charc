package com.campus.charcoal

import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.PeerConnectionState
import org.junit.Assert.assertEquals
import org.junit.Test

class NearbyDiscoveryUnitTest {

    @Test
    fun discoveryDeduplication_usesMacAddressNotDisplayName() {
        val raw = listOf(
            DiscoveredPeer("AA:BB:CC:DD:EE:01", "Phone One", "AA:BB:CC:DD:EE:01", state = PeerConnectionState.AVAILABLE),
            DiscoveredPeer("aa:bb:cc:dd:ee:01", "Phone One Renamed", "aa:bb:cc:dd:ee:01", state = PeerConnectionState.AVAILABLE),
            DiscoveredPeer("AA:BB:CC:DD:EE:02", "Phone One", "AA:BB:CC:DD:EE:02", state = PeerConnectionState.AVAILABLE)
        )

        val deduped = raw.associateBy { it.address.uppercase() }.values.toList()
        assertEquals(2, deduped.size)
        assertEquals("Phone One Renamed", deduped.first { it.address.equals("AA:BB:CC:DD:EE:01", true) }.name)
    }

    @Test
    fun conversationId_isStablePerPeerIdentityRegardlessOfDisplayName() {
        val sanitize = { addr: String -> "conv-peer-${addr.replace(":", "").lowercase()}" }
        assertEquals(
            sanitize("AA:BB:CC:DD:EE:FF"),
            sanitize("aa:bb:cc:dd:ee:ff")
        )
    }

    @Test
    fun peerConnectionStates_coverRequiredLifecycle() {
        val states = PeerConnectionState.entries.map { it.name }.toSet()
        assertEquals(
            setOf("DISCONNECTED", "SEARCHING", "AVAILABLE", "CONNECTING", "CONNECTED", "ERROR"),
            states
        )
    }
}
