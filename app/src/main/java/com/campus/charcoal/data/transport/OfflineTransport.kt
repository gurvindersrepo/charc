package com.campus.charcoal.data.transport

import com.campus.charcoal.data.mesh.MeshEnvelope
import kotlinx.coroutines.flow.Flow

/**
 * Abstraction for direct one-to-one offline messaging transports
 * (e.g., Bluetooth Classic RFCOMM, Nearby Connections, Wi-Fi Direct).
 */
interface OfflineTransport {
    fun startListening()
    fun stopListening()
    fun startDiscovery()
    fun stopDiscovery()
    fun connect(peerId: String)
    fun cancelConnection() {}
    fun setLocalDisplayNameProvider(provider: () -> String) {}

    fun setIncomingMessageHandler(handler: suspend (TransportMessage) -> IncomingPersistResult)
    fun setIncomingImageHandler(handler: suspend (TransportImageMessage) -> IncomingPersistResult) {}
    fun setIncomingReactionHandler(handler: suspend (TransportReaction) -> IncomingPersistResult) {}
    fun setIncomingAvatarMetaHandler(handler: suspend (TransportAvatarMeta) -> Boolean) {}
    fun setIncomingAvatarReceivedHandler(handler: suspend (TransportAvatarReceived) -> Unit) {}
    fun setLocalAvatarProvider(provider: () -> TransportImageMessage?) {}

    suspend fun sendMessage(
        message: TransportMessage,
        onLocalSent: suspend (String) -> Unit = {}
    ): SendResult

    suspend fun sendImage(
        image: TransportImageMessage,
        onProgress: (TransferProgress) -> Unit = {},
        onLocalSent: suspend (String) -> Unit = {}
    ): SendResult = SendResult.Failed(image.id, "Image transfer not supported by this transport")

    suspend fun sendMediaToPeer(
        peerNodeIdOrAddress: String,
        image: TransportImageMessage,
        onProgress: (TransferProgress) -> Unit = {},
        onLocalSent: suspend (String) -> Unit = {}
    ): SendResult = sendImage(image, onProgress, onLocalSent)

    suspend fun sendReaction(reaction: TransportReaction): Boolean = false
    fun announceLocalAvatar() {}
    fun cancelTransfer(messageId: String) {}
    fun disconnect()
    fun disconnectPeer(peerId: String) { disconnect() }
    fun setLocalNodeIdProvider(provider: () -> String) {}
    fun setRelayEnabledProvider(provider: () -> Boolean) {}
    fun setIncomingMeshEnvelopeHandler(handler: suspend (envelope: MeshEnvelope, fromPeerNodeId: String) -> Unit) {}
    fun setOnPeerVerifiedHandler(handler: suspend (nodeId: String, address: String, displayName: String, relayCapable: Boolean) -> Unit) {}
    suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean = false
    fun observeConnectionState(): Flow<TransportStatus>
    fun observeIncomingMessages(): Flow<TransportMessage>
    fun observeTransferProgress(): Flow<Map<String, TransferProgress>>
}
