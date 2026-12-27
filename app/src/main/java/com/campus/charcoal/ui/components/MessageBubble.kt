package com.campus.charcoal.ui.components

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import com.campus.charcoal.data.storage.AudioFormatUtils
import com.campus.charcoal.data.storage.AudioPlayerManager
import kotlinx.coroutines.delay
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.campus.charcoal.data.transport.TransferProgress
import com.campus.charcoal.model.Message
import com.campus.charcoal.model.MessageStatus
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private val ReactionChoices = listOf("👍", "❤️", "😂", "😮", "😢", "🙏", "🔥", "✅")
private const val SWIPE_REPLY_THRESHOLD_PX = 140f

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MessageBubble(
    message: Message,
    isGroupedWithPrevious: Boolean,
    modifier: Modifier = Modifier,
    transferProgress: TransferProgress? = null,
    onRetry: (() -> Unit)? = null,
    onCancelTransfer: (() -> Unit)? = null,
    onImageClick: ((String) -> Unit)? = null,
    onSwipeReply: (() -> Unit)? = null,
    onQuotedReplyClick: ((String) -> Unit)? = null,
    onReact: ((String) -> Unit)? = null
) {
    val extended = CharcoalTheme.colors
    val isMine = message.isFromMe

    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var showReactionPicker by remember { mutableStateOf(false) }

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
    val isRetryable = isMine && message.status == MessageStatus.FAILED && onRetry != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = Spacing.ScreenHorizontal,
                vertical = if (isGroupedWithPrevious) 2.dp else 5.dp
            ),
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
    ) {
        // Long-press compact emoji reaction picker
        AnimatedVisibility(
            visible = showReactionPicker && onReact != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .clip(RoundedCornerShape(100.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.75.dp, extended.divider, RoundedCornerShape(100.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ReactionChoices.forEach { emoji ->
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable {
                                onReact?.invoke(emoji)
                                showReactionPicker = false
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = emoji, fontSize = 18.sp)
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(message.id, onSwipeReply) {
                    if (onSwipeReply == null) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (abs(dragOffsetX) >= SWIPE_REPLY_THRESHOLD_PX) {
                                onSwipeReply()
                            }
                            dragOffsetX = 0f
                        },
                        onDragCancel = { dragOffsetX = 0f },
                        onHorizontalDrag = { _, dragAmount ->
                            val next = (dragOffsetX + dragAmount).coerceIn(-180f, 180f)
                            dragOffsetX = next
                        }
                    )
                }
        ) {
            if (abs(dragOffsetX) > 20f) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Reply,
                    contentDescription = "Reply",
                    tint = extended.accent,
                    modifier = Modifier
                        .align(if (isMine) Alignment.CenterEnd else Alignment.CenterStart)
                        .padding(horizontal = 6.dp)
                        .size(20.dp)
                        .alpha((abs(dragOffsetX) / SWIPE_REPLY_THRESHOLD_PX).coerceIn(0f, 1f))
                )
            }

            Box(
                modifier = Modifier
                    .align(if (isMine) Alignment.CenterEnd else Alignment.CenterStart)
                    .offset { IntOffset(dragOffsetX.roundToInt(), 0) }
                    .widthIn(min = 72.dp, max = 304.dp)
                    .clip(shape)
                    .background(backgroundColor)
                    .border(width = 0.75.dp, color = borderColor, shape = shape)
                    .combinedClickable(
                        onClick = {
                            if (isRetryable) {
                                onRetry?.invoke()
                            } else if (showReactionPicker) {
                                showReactionPicker = false
                            }
                        },
                        onLongClick = {
                            if (onReact != null) {
                                showReactionPicker = !showReactionPicker
                            }
                        }
                    )
                    .padding(
                        horizontal = if (message.isImage) 6.dp else 13.dp,
                        vertical = if (message.isImage) 6.dp else 9.dp
                    )
            ) {
                Column {
                    // Sender display name for incoming group messages
                    if (!isMine && !message.senderDisplayName.isNullOrBlank()) {
                        Text(
                            text = message.senderDisplayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = extended.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }
                    // Quoted reply preview
                    if (message.hasReply) {
                        val targetId = message.replyToMessageId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.38f))
                                .clickable(enabled = !targetId.isNullOrBlank() && onQuotedReplyClick != null) {
                                    if (!targetId.isNullOrBlank()) {
                                        onQuotedReplyClick?.invoke(targetId)
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(28.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(extended.accent)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = message.replyToSenderName ?: "Message",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extended.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (message.replyToIsImage) "Photo" else (message.replyToPreviewText ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (message.isImage) {
                        ImageThumbnailContent(
                            message = message,
                            transferProgress = transferProgress,
                            onCancelTransfer = onCancelTransfer,
                            onImageClick = onImageClick
                        )
                        Spacer(modifier = Modifier.height(5.dp))
                    } else if (message.isAudio) {
                        AudioMessageContent(
                            message = message,
                            transferProgress = transferProgress
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    } else {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                    }

                    Row(
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(horizontal = if (message.isImage) 6.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when (message.status) {
                                MessageStatus.PENDING -> "${message.timeLabel} · Pending"
                                MessageStatus.SENDING -> if (transferProgress != null) {
                                    "${message.timeLabel} · ${(transferProgress.fraction * 100).toInt()}%"
                                } else {
                                    message.timeLabel
                                }
                                MessageStatus.FAILED -> if (isRetryable) {
                                    "${message.timeLabel} · Failed · Tap to retry"
                                } else {
                                    "${message.timeLabel} · Failed"
                                }
                                else -> message.timeLabel
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (message.status == MessageStatus.FAILED) {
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

        // Reaction pills below message bubble
        if (message.reactions.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(top = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                message.reactions.forEach { reaction ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .background(
                                if (reaction.isMine) extended.accent.copy(alpha = 0.16f)
                                else MaterialTheme.colorScheme.surfaceVariant
                            )
                            .border(
                                width = 0.75.dp,
                                color = if (reaction.isMine) extended.accent.copy(alpha = 0.55f) else extended.divider,
                                shape = RoundedCornerShape(100.dp)
                            )
                            .clickable(enabled = onReact != null) {
                                onReact?.invoke(reaction.emoji)
                            }
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(text = reaction.emoji, fontSize = 12.sp)
                        if (reaction.count > 1) {
                            Text(
                                text = reaction.count.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (reaction.isMine) extended.accent else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioMessageContent(
    message: Message,
    transferProgress: TransferProgress? = null
) {
    val playbackState by AudioPlayerManager.state.collectAsState()
    val isThisActive = playbackState.activeMessageId == message.id
    val isPlaying = isThisActive && playbackState.isPlaying
    val durationMs = if (isThisActive && playbackState.durationMs > 0L) {
        playbackState.durationMs
    } else {
        message.audioDurationMs ?: 0L
    }
    val progress = if (isThisActive) playbackState.progress else 0f
    val localPath = message.imageLocalPath

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            AudioPlayerManager.pollProgress()
            delay(150L)
        }
    }

    Row(
        modifier = Modifier
            .widthIn(min = 190.dp, max = 250.dp)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(CharcoalTheme.colors.accent)
                .clickable(enabled = !localPath.isNullOrBlank()) {
                    if (!localPath.isNullOrBlank()) {
                        AudioPlayerManager.togglePlayPause(message.id, localPath, durationMs)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            LinearProgressIndicator(
                progress = { transferProgress?.fraction ?: progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = CharcoalTheme.colors.accent,
                trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (transferProgress != null) {
                    "Sending ${(transferProgress.fraction * 100).toInt()}%"
                } else if (isThisActive && (isPlaying || playbackState.positionMs > 0L)) {
                    "${AudioFormatUtils.formatDuration(playbackState.positionMs)} / ${AudioFormatUtils.formatDuration(durationMs)}"
                } else if (durationMs > 0L) {
                    AudioFormatUtils.formatDuration(durationMs)
                } else {
                    "Voice message"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ImageThumbnailContent(
    message: Message,
    transferProgress: TransferProgress?,
    onCancelTransfer: (() -> Unit)?,
    onImageClick: ((String) -> Unit)?
) {
    val path = message.imageLocalPath
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = if (path.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(path)
                    if (!file.exists()) return@runCatching null
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                    var sample = 1
                    while (opts.outWidth / sample > 640 || opts.outHeight / sample > 640) {
                        sample *= 2
                    }
                    BitmapFactory.decodeFile(
                        file.absolutePath,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    val isTransferring = transferProgress != null &&
        (message.status == MessageStatus.SENDING || message.status == MessageStatus.PENDING)

    Box(
        modifier = Modifier
            .width(232.dp)
            .heightIn(min = 140.dp, max = 260.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .let { base ->
                if (!path.isNullOrBlank() && bitmap != null && onImageClick != null && !isTransferring) {
                    base.clickable { onImageClick(path) }
                } else {
                    base
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = "Shared photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp, max = 260.dp)
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.BrokenImage,
                    contentDescription = "Image unavailable",
                    tint = CharcoalTheme.colors.textMuted,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = "Image unavailable",
                    style = MaterialTheme.typography.bodySmall,
                    color = CharcoalTheme.colors.textMuted
                )
            }
        }

        if (isTransferring) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 20.dp)
                ) {
                    if (onCancelTransfer != null) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.65f))
                                .clickable(onClick = onCancelTransfer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cancel transfer",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    LinearProgressIndicator(
                        progress = { transferProgress.fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = CharcoalTheme.colors.accent,
                        trackColor = Color.White.copy(alpha = 0.25f)
                    )
                    Text(
                        text = "${(transferProgress.fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }
        }
    }
}
