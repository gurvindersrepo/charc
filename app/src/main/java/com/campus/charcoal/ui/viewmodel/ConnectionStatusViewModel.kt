package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.mesh.MeshNetworkStatus
import com.campus.charcoal.data.mesh.PeerTopologyTracker
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.repository.NetworkStatusRepository
import com.campus.charcoal.data.transport.BluetoothRfcommTransport
import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.NetworkInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ConnectionStatusViewModel(
    networkStatusRepository: NetworkStatusRepository,
    private val transport: BluetoothRfcommTransport,
    private val messengerRepository: HybridMessengerRepository,
    topologyTracker: PeerTopologyTracker? = null
) : ViewModel() {

    val networkInfo: StateFlow<NetworkInfo> = networkStatusRepository.networkInfo

    val meshNetworkStatus: StateFlow<MeshNetworkStatus> =
        topologyTracker?.status ?: MutableStateFlow(MeshNetworkStatus())

    val reconnectedFailedCount: StateFlow<Int> = messengerRepository.reconnectedFailedCount

    val transportStatus: StateFlow<TransportStatus> = transport.observeConnectionState()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = TransportStatus()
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

    fun stopListening() {
        transport.stopListening()
    }

    fun connect(peerId: String) {
        transport.connect(peerId)
    }

    fun disconnect() {
        transport.disconnect()
    }

    fun disconnectPeer(peerId: String) {
        transport.disconnectPeer(peerId)
    }

    fun openConversationIdFor(peer: DiscoveredPeer, onReady: (String) -> Unit) {
        viewModelScope.launch {
            val convId = messengerRepository.getOrCreateLiveConversationId(peer)
            onReady(convId)
        }
    }

    fun openRelayedConversationIdFor(
        nodeId: String,
        displayName: String,
        hopDistance: Int,
        onReady: (String) -> Unit
    ) {
        viewModelScope.launch {
            val convId = messengerRepository.getOrCreateRelayedConversationId(nodeId, displayName, hopDistance)
            onReady(convId)
        }
    }

    companion object {
        fun factory(
            networkStatusRepository: NetworkStatusRepository,
            transport: BluetoothRfcommTransport,
            messengerRepository: HybridMessengerRepository,
            topologyTracker: PeerTopologyTracker? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ConnectionStatusViewModel(
                    networkStatusRepository = networkStatusRepository,
                    transport = transport,
                    messengerRepository = messengerRepository,
                    topologyTracker = topologyTracker
                ) as T
            }
        }
    }
}
