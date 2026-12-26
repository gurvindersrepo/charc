package com.campus.charcoal.data.transport

import kotlinx.coroutines.flow.Flow

/**
 * Abstraction for direct one-to-one offline messaging transports
 * (e.g., Bluetooth Classic RFCOMM, Nearby Connections, Wi-Fi Direct).
 *
 * Keeps all radio, socket, and permission-sensitive logic completely decoupled
 * from ViewModels and Jetpack Compose UI.
 */
interface OfflineTransport {
    fun startListening()
    fun stopListening()
    fun startDiscovery()
    fun stopDiscovery()
    fun connect(peerId: String)
    suspend fun sendMessage(
        message: TransportMessage,
        onLocalSent: (String) -> Unit = {}
    ): SendResult
    fun disconnect()
    fun observeConnectionState(): Flow<TransportStatus>
    fun observeIncomingMessages(): Flow<TransportMessage>
}
