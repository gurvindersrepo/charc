package com.campus.charcoal.data.transport

enum class PeerConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    SEARCHING("Searching"),
    AVAILABLE("Available"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    ERROR("Error")
}

data class DiscoveredPeer(
    val id: String,
    val name: String,
    val address: String,
    val isBonded: Boolean = false,
    val state: PeerConnectionState = PeerConnectionState.AVAILABLE
)

data class TransportMessage(
    val id: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val timestampMillis: Long
)

data class TransportStatus(
    val state: PeerConnectionState = PeerConnectionState.DISCONNECTED,
    val connectedPeer: DiscoveredPeer? = null,
    val discoveredPeers: List<DiscoveredPeer> = emptyList(),
    val isDiscovering: Boolean = false,
    val isListening: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val bluetoothSupported: Boolean = true,
    val localDeviceName: String = "This phone",
    val statusMessage: String? = null
)

sealed interface SendResult {
    data class SentToPeer(val messageId: String) : SendResult
    data class Failed(val messageId: String, val reason: String) : SendResult
}
