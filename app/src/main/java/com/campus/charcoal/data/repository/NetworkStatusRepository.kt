package com.campus.charcoal.data.repository

import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.NetworkInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Isolated boundary for future offline transport status (e.g. Wi-Fi Direct / BLE mesh).
 * Currently surfaces honest local-only UI preview information with no fake radio activity.
 */
class NetworkStatusRepository {
    private val _networkInfo = MutableStateFlow(
        NetworkInfo(
            isDemoMode = true,
            meshStatus = ConnectionState.OFFLINE,
            radioStateLabel = "Not connected · UI preview",
            nearbyPeersCount = 0,
            activeHopsCount = 0,
            bluetoothEnabled = false,
            wifiDirectEnabled = false,
            transportSummary = "Demo mode uses local in-memory conversations. No messages leave this device until the peer-to-peer engine is integrated.",
            localNodeId = "CHR-LOCAL-01",
            encryptionSpec = "Planned: end-to-end encrypted payloads"
        )
    )
    val networkInfo: StateFlow<NetworkInfo> = _networkInfo.asStateFlow()
}
