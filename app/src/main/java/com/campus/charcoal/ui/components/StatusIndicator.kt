package com.campus.charcoal.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.MessageStatus
import com.campus.charcoal.ui.theme.CharcoalTheme

@Composable
fun connectionStateColor(state: ConnectionState): Color {
    val extended = CharcoalTheme.colors
    return when (state) {
        ConnectionState.DIRECT -> extended.statusConnected
        ConnectionState.RELAYED -> extended.statusRelayed
        ConnectionState.SEARCHING -> extended.statusSearching
        ConnectionState.OFFLINE -> extended.statusOffline
    }
}

@Composable
fun ConnectionDot(
    state: ConnectionState,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(connectionStateColor(state))
    )
}

@Composable
fun ConnectionBadge(
    state: ConnectionState,
    modifier: Modifier = Modifier,
    customLabel: String? = null
) {
    val dotColor = connectionStateColor(state)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(100.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
            .border(1.dp, CharcoalTheme.colors.divider, RoundedCornerShape(100.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ConnectionDot(state = state, size = 7.dp)
        Text(
            text = customLabel ?: state.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
fun MessageStatusIcon(
    status: MessageStatus,
    modifier: Modifier = Modifier,
    size: Dp = 14.dp
) {
    val icon = when (status) {
        MessageStatus.PENDING -> Icons.Rounded.Schedule
        MessageStatus.SENDING -> Icons.Rounded.Schedule
        MessageStatus.SENT -> Icons.Rounded.Done
        MessageStatus.DELIVERED -> Icons.Rounded.DoneAll
        MessageStatus.READ -> Icons.Rounded.DoneAll
        MessageStatus.FAILED -> Icons.Rounded.ErrorOutline
    }
    val tint = when (status) {
        MessageStatus.READ -> CharcoalTheme.colors.accent
        MessageStatus.DELIVERED -> MaterialTheme.colorScheme.onSurfaceVariant
        MessageStatus.SENT -> CharcoalTheme.colors.textMuted
        MessageStatus.SENDING -> CharcoalTheme.colors.textMuted
        MessageStatus.PENDING -> CharcoalTheme.colors.textMuted
        MessageStatus.FAILED -> MaterialTheme.colorScheme.error
    }
    val description = when (status) {
        MessageStatus.PENDING -> "Pending"
        MessageStatus.SENDING -> "Sending"
        MessageStatus.SENT -> "Sent"
        MessageStatus.DELIVERED -> "Delivered"
        MessageStatus.READ -> "Read"
        MessageStatus.FAILED -> "Failed"
    }
    Icon(
        imageVector = icon,
        contentDescription = description,
        tint = tint,
        modifier = modifier.size(size)
    )
}
