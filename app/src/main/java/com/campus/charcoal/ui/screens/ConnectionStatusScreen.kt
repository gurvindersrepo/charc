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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.automirrored.outlined.BluetoothSearching
import androidx.compose.material.icons.outlined.Memory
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campus.charcoal.data.mesh.MeshNetworkStatus
import com.campus.charcoal.data.mesh.TopologyLinkState
import com.campus.charcoal.data.mesh.TopologyPeer
import com.campus.charcoal.data.transport.BluetoothPermissions
import com.campus.charcoal.data.transport.DiscoveredPeer
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.TransportStatus
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.NetworkInfo
import com.campus.charcoal.ui.components.ConnectionBadge
import com.campus.charcoal.ui.components.MeshRingGlyph
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing

@Composable
fun ConnectionStatusScreen(
    networkInfo: NetworkInfo,
    transportStatus: TransportStatus,
    meshNetworkStatus: MeshNetworkStatus = MeshNetworkStatus(),
    reconnectedFailedCount: Int = 0,
    onRefresh: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onStartListening: () -> Unit,
    onStopListening: () -> Unit,
    onConnectPeer: (String) -> Unit,
    onDisconnect: () -> Unit,
    onDisconnectPeer: (String) -> Unit = { onDisconnect() },
    onOpenPeerChat: (DiscoveredPeer) -> Unit,
    onOpenRelayedChat: (TopologyPeer) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        onRefresh()
        if (results.values.all { it }) {
            pendingAction?.invoke()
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
    }

    fun runWithPermissions(action: () -> Unit) {
        if (BluetoothPermissions.hasAllPermissions(context)) {
            onRefresh()
            action()
        } else {
            pendingAction = action
            permissionLauncher.launch(BluetoothPermissions.requiredPermissions())
        }
    }

    val badgeConnectionState = when (transportStatus.state) {
        PeerConnectionState.CONNECTED -> ConnectionState.DIRECT
        PeerConnectionState.SEARCHING, PeerConnectionState.CONNECTING -> ConnectionState.SEARCHING
        PeerConnectionState.AVAILABLE, PeerConnectionState.DISCONNECTED, PeerConnectionState.ERROR -> ConnectionState.OFFLINE
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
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
                text = "Offline connection",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.ScreenHorizontal, vertical = 12.dp)
        ) {
            // Live status overview surface
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.75.dp, CharcoalTheme.colors.divider, RoundedCornerShape(14.dp))
                    .padding(Spacing.xl)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MeshRingGlyph(size = 20.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Bluetooth RFCOMM",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    ConnectionBadge(
                        state = badgeConnectionState,
                        customLabel = transportStatus.state.label
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = transportStatus.statusMessage ?: networkInfo.transportSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (transportStatus.state == PeerConnectionState.ERROR) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    MetricItem(
                        label = "ACTIVE LINKS",
                        value = meshNetworkStatus.activeLinksCount.coerceAtLeast(transportStatus.connectedPeers.size).toString()
                    )
                    MetricItem(
                        label = "RELAY",
                        value = if (meshNetworkStatus.isActingAsRelay) "Active" else "Standby"
                    )
                    MetricItem(
                        label = "QUEUED",
                        value = meshNetworkStatus.pendingRelayCount.toString()
                    )
                    MetricItem(
                        label = "BT",
                        value = if (transportStatus.bluetoothEnabled) "On" else "Off"
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = meshNetworkStatus.statusSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = CharcoalTheme.colors.textMuted
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Primary actions
                if (transportStatus.connectedPeer != null) {
                    val peer = transportStatus.connectedPeer
                    if (reconnectedFailedCount > 0) {
                        Text(
                            text = "$reconnectedFailedCount failed/pending message(s) preserved in chat. Open chat and tap a failed message to retry.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CharcoalTheme.colors.statusRelayed,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onOpenPeerChat(peer) },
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
                            Text(
                                "Disconnect",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                if (transportStatus.isDiscovering) {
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
                            if (transportStatus.isDiscovering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Stop scan", style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text("Scan devices", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (transportStatus.isListening) {
                                    onStopListening()
                                } else {
                                    runWithPermissions {
                                        onStartListening()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                                brush = SolidColor(CharcoalTheme.colors.divider)
                            )
                        ) {
                            Text(
                                text = if (transportStatus.isListening) "Stop listen" else "Listen",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = {
                            runWithPermissions {
                                val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                                    putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
                                }
                                discoverableLauncher.launch(intent)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                            brush = SolidColor(CharcoalTheme.colors.divider)
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Make phone discoverable (5 min)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Active connected peers (multi-peer links)
            if (transportStatus.connectedPeers.isNotEmpty()) {
                Text(
                    text = "CONNECTED PEERS (${transportStatus.connectedPeers.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = CharcoalTheme.colors.textMuted,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

                transportStatus.connectedPeers.forEachIndexed { index, peer ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BluetoothConnected,
                            contentDescription = null,
                            tint = CharcoalTheme.colors.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = peer.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = peer.address,
                                style = MaterialTheme.typography.bodySmall,
                                color = CharcoalTheme.colors.textMuted
                            )
                        }
                        Text(
                            text = "Chat",
                            style = MaterialTheme.typography.labelLarge,
                            color = CharcoalTheme.colors.accent,
                            modifier = Modifier
                                .clickable { onOpenPeerChat(peer) }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                        Text(
                            text = "Drop",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clickable { onDisconnectPeer(peer.address) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    if (index < transportStatus.connectedPeers.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }

            // Remote mesh peers reachable through an intermediate relay
            val relayedPeers = meshNetworkStatus.knownPeers.filter {
                !it.isDirectlyConnected && it.linkState == TopologyLinkState.REACHABLE_VIA_RELAY
            }
            if (relayedPeers.isNotEmpty()) {
                Text(
                    text = "REACHABLE VIA RELAY (${relayedPeers.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = CharcoalTheme.colors.textMuted,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

                relayedPeers.forEachIndexed { index, remotePeer ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenRelayedChat(remotePeer) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MeshRingGlyph(size = 18.dp)
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = remotePeer.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${remotePeer.hopDistance} hops via relay · ${remotePeer.nodeId}",
                                style = MaterialTheme.typography.bodySmall,
                                color = CharcoalTheme.colors.textMuted
                            )
                        }
                        Text(
                            text = "Chat",
                            style = MaterialTheme.typography.labelLarge,
                            color = CharcoalTheme.colors.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    if (index < relayedPeers.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }

            // Discovered & Paired devices
            Text(
                text = "NEARBY & PAIRED DEVICES",
                style = MaterialTheme.typography.labelSmall,
                color = CharcoalTheme.colors.textMuted,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            if (transportStatus.discoveredPeers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 22.dp)
                ) {
                    Text(
                        text = "No Bluetooth devices listed yet. Tap \"Scan devices\" on one phone and \"Make phone discoverable\" on the other.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                transportStatus.discoveredPeers.forEachIndexed { index, peer ->
                    PeerRow(
                        peer = peer,
                        isConnecting = transportStatus.state == PeerConnectionState.CONNECTING &&
                            transportStatus.connectedPeer == null,
                        onClick = {
                            if (peer.state == PeerConnectionState.CONNECTED) {
                                onOpenPeerChat(peer)
                            } else {
                                runWithPermissions { onConnectPeer(peer.id) }
                            }
                        }
                    )
                    if (index < transportStatus.discoveredPeers.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "TRANSPORT DETAILS",
                style = MaterialTheme.typography.labelSmall,
                color = CharcoalTheme.colors.textMuted,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            StatusDetailRow(
                icon = when {
                    !transportStatus.bluetoothEnabled -> Icons.Outlined.BluetoothDisabled
                    transportStatus.connectedPeer != null -> Icons.Outlined.BluetoothConnected
                    transportStatus.isDiscovering -> Icons.AutoMirrored.Outlined.BluetoothSearching
                    else -> Icons.Outlined.Bluetooth
                },
                title = "Direct transport",
                value = "Bluetooth RFCOMM",
                subtitle = "Native Android 1-to-1 link. Works without internet, SIM, router, or Google Play Services."
            )
            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            StatusDetailRow(
                icon = Icons.Outlined.Memory,
                title = "This device",
                value = meshNetworkStatus.localNodeId.ifBlank { transportStatus.localDeviceName },
                subtitle = "Mesh foundation uses stable node IDs with TTL limits and duplicate suppression. Payloads are not yet end-to-end encrypted or cryptographically signed."
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PeerRow(
    peer: DiscoveredPeer,
    isConnecting: Boolean,
    onClick: () -> Unit
) {
    val isConnected = peer.state == PeerConnectionState.CONNECTED
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isConnecting, onClick = onClick)
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isConnected) Icons.Outlined.BluetoothConnected else Icons.Outlined.Bluetooth,
            contentDescription = null,
            tint = if (isConnected) CharcoalTheme.colors.accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = peer.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${peer.address}${if (peer.isBonded) " · Paired" else ""}",
                style = MaterialTheme.typography.bodySmall,
                color = CharcoalTheme.colors.textMuted
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = if (isConnected) "Chat" else "Connect",
            style = MaterialTheme.typography.labelLarge,
            color = if (isConnected) CharcoalTheme.colors.accent else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MetricItem(
    label: String,
    value: String
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = CharcoalTheme.colors.textMuted
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun StatusDetailRow(
    icon: ImageVector,
    title: String,
    value: String,
    subtitle: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = CharcoalTheme.colors.textMuted
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
