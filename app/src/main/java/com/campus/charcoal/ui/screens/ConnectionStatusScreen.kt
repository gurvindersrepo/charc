package com.campus.charcoal.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.campus.charcoal.model.NetworkInfo
import com.campus.charcoal.ui.components.ConnectionBadge
import com.campus.charcoal.ui.components.MeshRingGlyph
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing

@Composable
fun ConnectionStatusScreen(
    networkInfo: NetworkInfo,
    onBack: () -> Unit
) {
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
                text = "Offline network",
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
            // Clean status overview surface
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
                            text = "Mesh engine standby",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    ConnectionBadge(state = networkInfo.meshStatus)
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = networkInfo.transportSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    MetricItem(
                        label = "NEARBY PEERS",
                        value = networkInfo.nearbyPeersCount.toString()
                    )
                    MetricItem(
                        label = "ACTIVE HOPS",
                        value = networkInfo.activeHopsCount.toString()
                    )
                    MetricItem(
                        label = "MODE",
                        value = if (networkInfo.isDemoMode) "UI Preview" else "Live"
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "TRANSPORT LAYER",
                style = MaterialTheme.typography.labelSmall,
                color = CharcoalTheme.colors.textMuted,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            StatusDetailRow(
                icon = Icons.Outlined.WifiOff,
                title = "Wi-Fi Direct",
                value = if (networkInfo.wifiDirectEnabled) "Active" else "Not initialized",
                subtitle = "Planned primary channel for high-throughput local campus hops."
            )
            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            StatusDetailRow(
                icon = Icons.Outlined.BluetoothDisabled,
                title = "Bluetooth LE discovery",
                value = if (networkInfo.bluetoothEnabled) "Active" else "Not initialized",
                subtitle = "Planned low-power beacon discovery for nearby devices."
            )
            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            StatusDetailRow(
                icon = Icons.Outlined.Memory,
                title = "Local node identifier",
                value = networkInfo.localNodeId,
                subtitle = "Assigned locally. No central directory or phone number is used."
            )
            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            StatusDetailRow(
                icon = Icons.Outlined.Lock,
                title = "Message security",
                value = "Planned",
                subtitle = networkInfo.encryptionSpec
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Architecture separation note
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .border(0.75.dp, CharcoalTheme.colors.divider, RoundedCornerShape(12.dp))
                    .padding(Spacing.lg)
            ) {
                Text(
                    text = "This screen is driven by NetworkStatusRepository — decoupled from UI and messaging screens so the real peer-to-peer transport can plug in later without redesigning the app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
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
