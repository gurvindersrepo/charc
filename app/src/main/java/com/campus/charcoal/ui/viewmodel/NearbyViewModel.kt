package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.transport.BluetoothRfcommTransport
import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.Contact
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class NearbyPeerItem(
    val peer: DiscoveredPeer,
    val avatarLocalPath: String? = null,
    val lastSeenLabel: String = "",
    val isKnownPeer: Boolean = false
)

data class NearbyUiState(
    val transportStatus: TransportStatus = TransportStatus(),
    val knownPeers: List<NearbyPeerItem> = emptyList(),
    val discoveredPeers: List<NearbyPeerItem> = emptyList(),
    val connectingPeerId: String? = null
)

class NearbyViewModel(
    private val transport: BluetoothRfcommTransport,
    private val messengerRepository: HybridMessengerRepository
) : ViewModel() {

    val uiState: StateFlow<NearbyUiState> = combine(
        transport.observeConnectionState(),
        messengerRepository.contacts
    ) { status, contacts ->
        val knownContactsByAddress = contacts
            .filter { it.id.startsWith("peer-") }
            .associateBy { it.handle.uppercase() }

        val discoveredByAddress = status.discoveredPeers
            .associateBy { it.address.uppercase() }

        val knownItems = knownContactsByAddress.values.map { contact: Contact ->
            val addrKey = contact.handle.uppercase()
            val livePeer = discoveredByAddress[addrKey]
            val peerState = when {
                status.connectedPeer?.address.equals(contact.handle, ignoreCase = true) &&
                    status.state == PeerConnectionState.CONNECTED -> PeerConnectionState.CONNECTED
                livePeer != null -> livePeer.state
                else -> PeerConnectionState.DISCONNECTED
            }
            NearbyPeerItem(
                peer = DiscoveredPeer(
                    id = contact.handle,
                    name = contact.displayName,
                    address = contact.handle,
                    isBonded = livePeer?.isBonded ?: false,
                    state = peerState
                ),
                avatarLocalPath = contact.avatarLocalPath,
                lastSeenLabel = if (peerState == PeerConnectionState.CONNECTED) {
                    "Connected now"
                } else {
                    contact.lastSeenLabel
                },
                isKnownPeer = true
            )
        }.sortedWith(
            compareByDescending<NearbyPeerItem> { it.peer.state == PeerConnectionState.CONNECTED }
                .thenBy { it.peer.name.lowercase() }
        )

        val discoveredItems = discoveredByAddress.values
            .filterNot { knownContactsByAddress.containsKey(it.address.uppercase()) }
            .map { peer ->
                NearbyPeerItem(
                    peer = peer,
                    lastSeenLabel = if (peer.isBonded) "Paired nearby" else "Available nearby",
                    isKnownPeer = false
                )
            }
            .sortedWith(
                compareByDescending<NearbyPeerItem> { it.peer.state == PeerConnectionState.CONNECTED }
                    .thenByDescending { it.peer.isBonded }
                    .thenBy { it.peer.name.lowercase() }
            )

        NearbyUiState(
            transportStatus = status,
            knownPeers = knownItems,
            discoveredPeers = discoveredItems,
            connectingPeerId = if (status.state == PeerConnectionState.CONNECTING) {
                status.connectedPeer?.id
            } else null
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NearbyUiState()
    )

    fun refreshEnvironment() {
        transport.refreshEnvironment()
    }

    fun startDiscovery() {
        transport.startDiscovery()
    }

    fun stopDiscovery() {
        transport.stopDiscovery()
    }

    fun startListening() {
        transport.startListening()
    }

    fun connect(peerId: String) {
        transport.connect(peerId)
    }

    fun cancelConnection() {
        transport.cancelConnection()
    }

    fun disconnect() {
        transport.disconnect()
    }

    fun openConversationFor(peer: DiscoveredPeer, onReady: (String) -> Unit) {
        viewModelScope.launch {
            val convId = messengerRepository.getOrCreateLiveConversationId(peer)
            onReady(convId)
        }
    }

    companion object {
        fun factory(
            transport: BluetoothRfcommTransport,
            messengerRepository: HybridMessengerRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return NearbyViewModel(transport, messengerRepository) as T
            }
        }
    }
}
