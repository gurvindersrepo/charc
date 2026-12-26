package com.campus.charcoal.model

data class NetworkInfo(
    val isDemoMode: Boolean = true,
    val meshStatus: ConnectionState = ConnectionState.OFFLINE,
    val radioStateLabel: String = "Standby (UI Preview)",
    val nearbyPeersCount: Int = 0,
    val activeHopsCount: Int = 0,
    val bluetoothEnabled: Boolean = false,
    val wifiDirectEnabled: Boolean = false,
    val transportSummary: String = "Local demo data only. Peer-to-peer radio engine is not attached yet.",
    val localNodeId: String = "CHR-LOCAL-01",
    val encryptionSpec: String = "Planned: end-to-end encrypted payloads"
)

data class AppSettings(
    val darkTheme: Boolean = true,
    val compactConversations: Boolean = false,
    val readReceiptsEnabled: Boolean = true,
    val relayMessagesEnabled: Boolean = true,
    val discoveryEnabled: Boolean = true
)
