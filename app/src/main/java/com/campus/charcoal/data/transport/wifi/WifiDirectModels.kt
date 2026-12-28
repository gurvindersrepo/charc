package com.campus.charcoal.data.transport.wifi

import com.campus.charcoal.data.transport.PeerConnectionState

enum class WifiDirectRole(val label: String) {
    NONE("Standby"),
    GROUP_OWNER("Group Owner"),
    GROUP_CLIENT("Group Client")
}

data class WifiDirectPeer(
    val deviceAddress: String,
    val deviceName: String,
    val status: PeerConnectionState = PeerConnectionState.AVAILABLE,
    val verifiedNodeId: String? = null
)

data class WifiDirectStatus(
    val isSupported: Boolean = true,
    val isEnabled: Boolean = false,
    val isDiscovering: Boolean = false,
    val state: PeerConnectionState = PeerConnectionState.DISCONNECTED,
    val role: WifiDirectRole = WifiDirectRole.NONE,
    val groupOwnerAddress: String? = null,
    val connectedPeer: WifiDirectPeer? = null,
    val connectedNodeId: String? = null,
    val connectedNodeIds: Set<String> = emptySet(),
    val peers: List<WifiDirectPeer> = emptyList(),
    val statusMessage: String = "Wi-Fi Direct standby",
    val activeTransportLabel: String = "Wi-Fi Direct (TCP)"
)
