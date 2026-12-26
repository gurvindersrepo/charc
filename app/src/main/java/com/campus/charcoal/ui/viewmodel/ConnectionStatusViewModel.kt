package com.campus.charcoal.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.repository.NetworkStatusRepository
import com.campus.charcoal.data.transport.BluetoothRfcommTransport
import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.NetworkInfo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ConnectionStatusViewModel(
    networkStatusRepository: NetworkStatusRepository,
    private val transport: BluetoothRfcommTransport,
    private val messengerRepository: HybridMessengerRepository
) : ViewModel() {

    val networkInfo: StateFlow<NetworkInfo> = networkStatusRepository.networkInfo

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

    fun openConversationIdFor(peer: DiscoveredPeer, onReady: (String) -> Unit) {
        viewModelScope.launch {
            val convId = messengerRepository.getOrCreateLiveConversationId(peer)
            onReady(convId)
        }
    }

    companion object {
        fun factory(
            networkStatusRepository: NetworkStatusRepository,
            transport: BluetoothRfcommTransport,
            messengerRepository: HybridMessengerRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ConnectionStatusViewModel(
                    networkStatusRepository = networkStatusRepository,
                    transport = transport,
                    messengerRepository = messengerRepository
                ) as T
            }
        }
    }
}
