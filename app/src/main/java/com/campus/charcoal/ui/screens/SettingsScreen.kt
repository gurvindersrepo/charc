package com.campus.charcoal.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.campus.charcoal.model.AppSettings
import com.campus.charcoal.model.UserProfile
import com.campus.charcoal.ui.components.ContactAvatar
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing

@Composable
fun SettingsScreen(
    userProfile: UserProfile,
    settings: AppSettings,
    onBack: () -> Unit,
    onEditProfile: () -> Unit,
    onNetworkStatusClick: () -> Unit,
    onToggleDarkTheme: () -> Unit,
    onToggleCompactConversations: () -> Unit,
    onToggleReadReceipts: () -> Unit,
    onToggleRelayMessages: () -> Unit,
    onToggleDiscovery: () -> Unit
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
                text = "Settings",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp)
        ) {
            // Local profile row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onEditProfile)
                    .padding(horizontal = Spacing.ScreenHorizontal, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ContactAvatar(
                    initials = userProfile.initials,
                    colorIndex = userProfile.avatarColorIndex,
                    size = 54.dp,
                    avatarLocalPath = userProfile.avatarLocalPath
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = userProfile.displayName.ifEmpty { "Campus Member" },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${userProfile.handle.ifEmpty { "@campus.local" }} · ${userProfile.department.ifEmpty { "General" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "Edit profile",
                    tint = CharcoalTheme.colors.textMuted
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            SettingsSectionHeader("APPEARANCE")

            SettingsToggleRow(
                icon = Icons.Outlined.DarkMode,
                title = "Dark theme",
                subtitle = "Charcoal and graphite surfaces",
                checked = settings.darkTheme,
                onCheckedChange = { onToggleDarkTheme() }
            )

            SettingsToggleRow(
                icon = Icons.Outlined.ViewAgenda,
                title = "Compact chat list",
                subtitle = "Fit more conversations on screen",
                checked = settings.compactConversations,
                onCheckedChange = { onToggleCompactConversations() }
            )

            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            SettingsSectionHeader("OFFLINE MESH (PREFERENCES)")

            SettingsNavRow(
                icon = Icons.Outlined.Hub,
                title = "Connection & offline status",
                subtitle = "Local node details and preview status",
                onClick = onNetworkStatusClick
            )

            SettingsToggleRow(
                icon = Icons.Outlined.Radar,
                title = "Nearby discovery",
                subtitle = "Preference stored for future P2P engine",
                checked = settings.discoveryEnabled,
                onCheckedChange = { onToggleDiscovery() }
            )

            SettingsToggleRow(
                icon = Icons.Outlined.SwapHoriz,
                title = "Allow multi-hop relay",
                subtitle = "Forward encrypted packets for peers when enabled",
                checked = settings.relayMessagesEnabled,
                onCheckedChange = { onToggleRelayMessages() }
            )

            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            SettingsSectionHeader("PRIVACY")

            SettingsToggleRow(
                icon = Icons.Outlined.DoneAll,
                title = "Read receipts",
                subtitle = "Share read state when peers connect",
                checked = settings.readReceiptsEnabled,
                onCheckedChange = { onToggleReadReceipts() }
            )

            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            SettingsSectionHeader("ABOUT")

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.ScreenHorizontal, vertical = 14.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = CharcoalTheme.colors.textMuted,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(20.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Charcoal · v0.1.0-ui",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "UI foundation for an offline campus messenger. Sample contacts and conversations are local demo data; peer-to-peer networking and Room persistence hooks are prepared separately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        color = CharcoalTheme.colors.accent,
        modifier = Modifier.padding(
            start = Spacing.ScreenHorizontal,
            end = Spacing.ScreenHorizontal,
            top = 20.dp,
            bottom = 6.dp
        )
    )
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = Spacing.ScreenHorizontal, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(21.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = CharcoalTheme.colors.accent,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedBorderColor = CharcoalTheme.colors.divider
            )
        )
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.ScreenHorizontal, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(21.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = CharcoalTheme.colors.textMuted
        )
    }
}
