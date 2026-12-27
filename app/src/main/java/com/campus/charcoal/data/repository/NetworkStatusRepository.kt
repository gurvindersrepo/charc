package com.campus.charcoal.data.repository

import com.campus.charcoal.data.transport.OfflineTransport
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.NetworkInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Isolated boundary exposing live offline transport status to the UI.
 */
class NetworkStatusRepository(
    transport: OfflineTransport? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _networkInfo = MutableStateFlow(NetworkInfo())
    val networkInfo: StateFlow<NetworkInfo> = _networkInfo.asStateFlow()

    init {
        if (transport != null) {
            scope.launch {
                transport.observeConnectionState().collect { status ->
                    _networkInfo.value = status.toNetworkInfo()
                }
            }
        }
    }

    private fun TransportStatus.toNetworkInfo(): NetworkInfo {
        val activeLinks = connectedPeers.size.coerceAtLeast(if (connectedPeer != null) 1 else 0)
        val mapped = when (state) {
            PeerConnectionState.CONNECTED -> ConnectionState.DIRECT
            PeerConnectionState.SEARCHING, PeerConnectionState.CONNECTING -> ConnectionState.SEARCHING
            PeerConnectionState.AVAILABLE, PeerConnectionState.DISCONNECTED, PeerConnectionState.ERROR -> ConnectionState.OFFLINE
        }
        return NetworkInfo(
            isDemoMode = activeLinks == 0,
            meshStatus = mapped,
            radioStateLabel = state.label,
            nearbyPeersCount = discoveredPeers.size,
            activeHopsCount = activeLinks,
            bluetoothEnabled = bluetoothEnabled,
            wifiDirectEnabled = false,
            transportSummary = statusMessage ?: "Bluetooth Classic RFCOMM multi-peer offline transport.",
            localNodeId = meshNetworkStatus.localNodeId.ifBlank { localDeviceName },
            encryptionSpec = "Unencrypted JSON/binary over RFCOMM (E2E encryption planned)"
        )
    }
}
