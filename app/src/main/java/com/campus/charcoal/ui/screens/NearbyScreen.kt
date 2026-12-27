package com.campus.charcoal.ui.screens

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campus.charcoal.data.transport.BluetoothPermissions
import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.wifi.WifiDirectPermissions
import com.campus.charcoal.data.transport.wifi.WifiDirectStatus
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.ui.components.ConnectionBadge
import com.campus.charcoal.ui.components.ContactAvatar
import com.campus.charcoal.ui.components.EmptyState
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing
import com.campus.charcoal.ui.viewmodel.NearbyPeerItem
import com.campus.charcoal.ui.viewmodel.NearbyUiState
import kotlin.math.abs

@Composable
fun NearbyScreen(
    uiState: NearbyUiState,
    onRefresh: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onStartListening: () -> Unit,
    onConnectPeer: (String) -> Unit,
    onCancelConnection: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenPeerChat: (DiscoveredPeer) -> Unit,
    wifiDirectStatus: WifiDirectStatus = WifiDirectStatus(),
    onStartWifiDiscovery: () -> Unit = {},
    onStopWifiDiscovery: () -> Unit = {},
    onConnectWifiPeer: (String) -> Unit = {},
    onDisconnectWifi: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val status = uiState.transportStatus
    var permissionDenied by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val wifiPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            onStartWifiDiscovery()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        onRefresh()
        if (results.values.all { it }) {
            permissionDenied = false
            onStartListening()
            pendingAction?.invoke()
        } else {
            permissionDenied = true
        }
        pendingAction = null
    }

    val discoverableLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefresh()
        onStartListening()
    }

    LaunchedEffect(Unit) {
        onRefresh()
        if (BluetoothPermissions.hasAllPermissions(context)) {
            permissionDenied = false
            onStartListening()
        }
    }

    fun runWithPermissions(action: () -> Unit) {
        if (BluetoothPermissions.hasAllPermissions(context)) {
            permissionDenied = false
            onRefresh()
            action()
        } else {
            pendingAction = action
            permissionLauncher.launch(BluetoothPermissions.requiredPermissions())
        }
    }

    val badgeState = when (status.state) {
        PeerConnectionState.CONNECTED -> ConnectionState.DIRECT
        PeerConnectionState.SEARCHING, PeerConnectionState.CONNECTING -> ConnectionState.SEARCHING
        else -> ConnectionState.OFFLINE
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Spacing.TopBarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Text(
                text = "Nearby",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            ConnectionBadge(
                state = badgeState,
                customLabel = status.state.label,
                modifier = Modifier.padding(end = 12.dp)
            )
        }

        // Control strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.ScreenHorizontal, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(0.75.dp, CharcoalTheme.colors.divider, RoundedCornerShape(14.dp))
                .padding(Spacing.lg)
        ) {
            val statusText = when {
                permissionDenied -> "Bluetooth permissions are required to discover and connect to nearby Charcoal peers."
                !status.bluetoothSupported -> "This device does not support Bluetooth."
                !status.bluetoothEnabled -> "Turn on Bluetooth to discover and connect offline."
                else -> status.statusMessage ?: "Ready to discover nearby Charcoal devices."
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (permissionDenied || !status.bluetoothEnabled || status.state == PeerConnectionState.ERROR) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )

            Spacer(modifier = Modifier.height(14.dp))

            when {
                status.state == PeerConnectionState.CONNECTING -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = CharcoalTheme.colors.accent
                        )
                        Text(
                            text = "Verifying peer…",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onCancelConnection,
                            shape = RoundedCornerShape(10.dp),
                            border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                                brush = SolidColor(CharcoalTheme.colors.divider)
                            )
                        ) {
                            Text("Cancel", color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                }

                status.connectedPeer != null && status.state == PeerConnectionState.CONNECTED -> {
                    val connectedPeer = status.connectedPeer
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onOpenPeerChat(connectedPeer) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CharcoalTheme.colors.accent,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Text("Open chat", style = MaterialTheme.typography.labelLarge)
                        }
                        OutlinedButton(
                            onClick = onDisconnect,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                                brush = SolidColor(CharcoalTheme.colors.divider)
                            )
                        ) {
                            Text("Disconnect", color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                if (status.isDiscovering) {
                                    onStopDiscovery()
                                } else {
                                    runWithPermissions(onStartDiscovery)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CharcoalTheme.colors.accent,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            if (status.isDiscovering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Stop scan", style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text("Scan nearby", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                runWithPermissions {
                                    val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                                        putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                                    }
                                    discoverableLauncher.launch(intent)
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                                brush = SolidColor(CharcoalTheme.colors.divider)
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Visibility,
                                contentDescription = "Make discoverable",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Visible", color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (uiState.knownPeers.isEmpty() && uiState.discoveredPeers.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                EmptyState(
                    icon = Icons.Outlined.Radar,
                    title = "No nearby peers yet",
                    subtitle = "Tap \"Scan nearby\" while the other phone has Charcoal open and Bluetooth turned on."
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                if (uiState.knownPeers.isNotEmpty()) {
                    item(key = "header-known") {
                        NearbySectionHeader("KNOWN PEERS")
                    }
                    itemsIndexed(
                        items = uiState.knownPeers,
                        key = { _, item -> "known_${item.peer.address}" }
                    ) { index, item ->
                        NearbyPeerRow(
                            item = item,
                            isConnecting = status.state == PeerConnectionState.CONNECTING,
                            onAction = {
                                if (item.peer.state == PeerConnectionState.CONNECTED) {
                                    onOpenPeerChat(item.peer)
                                } else {
                                    runWithPermissions { onConnectPeer(item.peer.id) }
                                }
                            }
                        )
                        if (index < uiState.knownPeers.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = Spacing.ScreenHorizontal + 58.dp, end = Spacing.ScreenHorizontal),
                                thickness = 0.5.dp,
                                color = CharcoalTheme.colors.divider
                            )
                        }
                    }
                }

                if (uiState.discoveredPeers.isNotEmpty()) {
                    item(key = "header-discovered") {
                        NearbySectionHeader("DISCOVERED DEVICES")
                    }
                    itemsIndexed(
                        items = uiState.discoveredPeers,
                        key = { _, item -> "disc_${item.peer.address}" }
                    ) { index, item ->
                        NearbyPeerRow(
                            item = item,
                            isConnecting = status.state == PeerConnectionState.CONNECTING,
                            onAction = {
                                if (item.peer.state == PeerConnectionState.CONNECTED) {
                                    onOpenPeerChat(item.peer)
                                } else {
                                    runWithPermissions { onConnectPeer(item.peer.id) }
                                }
                            }
                        )
                        if (index < uiState.discoveredPeers.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = Spacing.ScreenHorizontal + 58.dp, end = Spacing.ScreenHorizontal),
                                thickness = 0.5.dp,
                                color = CharcoalTheme.colors.divider
                            )
                        }
                    }
                }

                // Stage 8: Wi-Fi Direct (P2P) second offline transport section
                item(key = "header-wifi-direct") {
                    NearbySectionHeader("WI-FI DIRECT (P2P)")
                }
                item(key = "wifi-direct-card") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.ScreenHorizontal, vertical = 6.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(0.75.dp, CharcoalTheme.colors.divider, RoundedCornerShape(12.dp))
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${wifiDirectStatus.activeTransportLabel} · ${wifiDirectStatus.role.label}",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = wifiDirectStatus.state.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (wifiDirectStatus.state == PeerConnectionState.CONNECTED) {
                                    CharcoalTheme.colors.accent
                                } else {
                                    CharcoalTheme.colors.textMuted
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = wifiDirectStatus.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (wifiDirectStatus.state == PeerConnectionState.CONNECTED &&
                                !wifiDirectStatus.connectedNodeId.isNullOrBlank()
                            ) {
                                val connectedPeer = wifiDirectStatus.connectedPeer
                                Button(
                                    onClick = {
                                        val nodeId = wifiDirectStatus.connectedNodeId
                                        onOpenPeerChat(
                                            DiscoveredPeer(
                                                id = nodeId,
                                                name = connectedPeer?.deviceName ?: "Wi-Fi peer",
                                                address = nodeId,
                                                state = PeerConnectionState.CONNECTED
                                            )
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CharcoalTheme.colors.accent,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                ) {
                                    Text("Open chat", style = MaterialTheme.typography.labelLarge)
                                }
                                OutlinedButton(
                                    onClick = onDisconnectWifi,
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Drop", style = MaterialTheme.typography.labelLarge)
                                }
                            } else {
                                Button(
                                    onClick = {
                                        if (wifiDirectStatus.isDiscovering) {
                                            onStopWifiDiscovery()
                                        } else if (WifiDirectPermissions.hasAllPermissions(context)) {
                                            onStartWifiDiscovery()
                                        } else {
                                            wifiPermissionLauncher.launch(WifiDirectPermissions.requiredPermissions())
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CharcoalTheme.colors.accent,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                ) {
                                    if (wifiDirectStatus.isDiscovering) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Stop scan", style = MaterialTheme.typography.labelLarge)
                                    } else {
                                        Text(
                                            text = if (wifiDirectStatus.state == PeerConnectionState.ERROR) {
                                                "Retry scan"
                                            } else {
                                                "Scan Wi-Fi Direct"
                                            },
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                                if (wifiDirectStatus.state == PeerConnectionState.CONNECTING) {
                                    OutlinedButton(
                                        onClick = onDisconnectWifi,
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Cancel", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                        if (wifiDirectStatus.peers.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)
                            wifiDirectStatus.peers.forEach { wPeer ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onConnectWifiPeer(wPeer.deviceAddress) }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = wPeer.deviceName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onBackground,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${wPeer.deviceAddress} · ${wPeer.status.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CharcoalTheme.colors.textMuted
                                        )
                                    }
                                    Text(
                                        text = if (wPeer.status == PeerConnectionState.CONNECTED) "Connected" else "Connect",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = CharcoalTheme.colors.accent
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NearbySectionHeader(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = CharcoalTheme.colors.textMuted,
        modifier = Modifier.padding(
            start = Spacing.ScreenHorizontal,
            end = Spacing.ScreenHorizontal,
            top = 18.dp,
            bottom = 6.dp
        )
    )
}

@Composable
private fun NearbyPeerRow(
    item: NearbyPeerItem,
    isConnecting: Boolean,
    onAction: () -> Unit
) {
    val isConnected = item.peer.state == PeerConnectionState.CONNECTED
    val dotState = when (item.peer.state) {
        PeerConnectionState.CONNECTED -> ConnectionState.DIRECT
        PeerConnectionState.CONNECTING, PeerConnectionState.SEARCHING -> ConnectionState.SEARCHING
        else -> ConnectionState.OFFLINE
    }
    val initials = item.peer.name
        .trim()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { it.first().uppercaseChar().toString() }
        .ifEmpty { "P" }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isConnecting, onClick = onAction)
            .padding(horizontal = Spacing.ScreenHorizontal, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ContactAvatar(
            initials = initials,
            colorIndex = abs(item.peer.address.hashCode()) % 8,
            size = 44.dp,
            connectionState = dotState,
            avatarLocalPath = item.avatarLocalPath
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.peer.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${item.lastSeenLabel} · ${item.peer.address}",
                style = MaterialTheme.typography.bodySmall,
                color = CharcoalTheme.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = when {
                isConnected -> "Chat"
                item.isKnownPeer -> "Reconnect"
                else -> "Connect"
            },
            style = MaterialTheme.typography.labelLarge,
            color = if (isConnected) CharcoalTheme.colors.accent else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
