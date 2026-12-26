package com.campus.charcoal.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.campus.charcoal.model.Message
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing

@Composable
fun MessageBubble(
    message: Message,
    isGroupedWithPrevious: Boolean,
    modifier: Modifier = Modifier
) {
    val extended = CharcoalTheme.colors
    val isMine = message.isFromMe

    val shape = if (isMine) {
        RoundedCornerShape(
            topStart = 16.dp,
            topEnd = if (isGroupedWithPrevious) 6.dp else 16.dp,
            bottomStart = 16.dp,
            bottomEnd = 4.dp
        )
    } else {
        RoundedCornerShape(
            topStart = if (isGroupedWithPrevious) 6.dp else 16.dp,
            topEnd = 16.dp,
            bottomStart = 4.dp,
            bottomEnd = 16.dp
        )
    }

    val backgroundColor = if (isMine) extended.outgoingBubble else extended.incomingBubble
    val borderColor = if (isMine) extended.outgoingBubbleBorder else extended.incomingBubbleBorder

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = Spacing.ScreenHorizontal,
                vertical = if (isGroupedWithPrevious) 2.dp else 5.dp
            ),
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 72.dp, max = 304.dp)
                .clip(shape)
                .background(backgroundColor)
                .border(width = 0.75.dp, color = borderColor, shape = shape)
                .padding(horizontal = 13.dp, vertical = 9.dp)
        ) {
            Column {
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when (message.status) {
                            com.campus.charcoal.model.MessageStatus.PENDING -> "${message.timeLabel} · Pending"
                            com.campus.charcoal.model.MessageStatus.FAILED -> "${message.timeLabel} · Failed"
                            else -> message.timeLabel
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (message.status == com.campus.charcoal.model.MessageStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            extended.textMuted
                        }
                    )
                    if (isMine) {
                        Spacer(modifier = Modifier.width(4.dp))
                        MessageStatusIcon(
                            status = message.status,
                            size = 13.dp
                        )
                    }
                }
            }
        }
    }
}
