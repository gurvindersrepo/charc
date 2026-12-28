package com.campus.charcoal.data.transport

import com.campus.charcoal.data.mesh.MeshNetworkStatus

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
    val timestampMillis: Long,
    val replyToMessageId: String? = null,
    val replyToSenderName: String? = null,
    val replyToPreviewText: String? = null,
    val replyToIsImage: Boolean = false
)

data class TransportImageMessage(
    val id: String,
    val senderId: String,
    val senderName: String,
    val localPath: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val timestampMillis: Long,
    val replyToMessageId: String? = null,
    val replyToSenderName: String? = null,
    val replyToPreviewText: String? = null,
    val replyToIsImage: Boolean = false,
    val groupId: String? = null,
    val durationMs: Long? = null
)

data class TransportReaction(
    val messageId: String,
    val senderId: String,
    val emoji: String, // Empty string means remove reaction
    val timestampMillis: Long,
    val eventId: String = ""
)

data class TransportAvatarMeta(
    val peerId: String,
    val displayName: String,
    val sha256: String,
    val sizeBytes: Long
)

data class TransportAvatarReceived(
    val peerId: String,
    val localPath: String,
    val sha256: String
)

data class TransferProgress(
    val messageId: String,
    val bytesTransferred: Long,
    val totalBytes: Long
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

enum class IncomingPersistResult {
    PERSISTED,
    DUPLICATE_EXISTS,
    FAILED
}

sealed interface SendResult {
    data class Delivered(val messageId: String) : SendResult
    data class Failed(val messageId: String, val reason: String) : SendResult
}

data class TransportStatus(
    val state: PeerConnectionState = PeerConnectionState.DISCONNECTED,
    val connectedPeer: DiscoveredPeer? = null,
    val connectedPeers: List<DiscoveredPeer> = emptyList(),
    val connectingPeerAddresses: Set<String> = emptySet(),
    val discoveredPeers: List<DiscoveredPeer> = emptyList(),
    val isDiscovering: Boolean = false,
    val isListening: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val bluetoothSupported: Boolean = true,
    val localDeviceName: String = "This phone",
    val statusMessage: String? = null,
    val meshNetworkStatus: MeshNetworkStatus = MeshNetworkStatus()
)
