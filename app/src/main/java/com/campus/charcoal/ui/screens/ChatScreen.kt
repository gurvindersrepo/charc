package com.campus.charcoal.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campus.charcoal.ui.components.ChatComposer
import com.campus.charcoal.ui.components.ConnectionDot
import com.campus.charcoal.ui.components.ContactAvatar
import com.campus.charcoal.ui.components.DateSeparator
import com.campus.charcoal.ui.components.EmptyState
import com.campus.charcoal.ui.components.MessageBubble
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing
import com.campus.charcoal.ui.viewmodel.ChatUiState
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    uiState: ChatUiState,
    onBack: () -> Unit,
    onComposerTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onToggleEmojiBar: () -> Unit,
    onNetworkStatusClick: () -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val contact = uiState.conversation?.contact

    // Scroll to latest whenever a new message arrives
    LaunchedEffect(uiState.messages.size) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    val showScrollToLatest by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            if (total == 0) return@derivedStateOf false
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible < total - 2
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top conversation bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Spacing.TopBarHeight)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to conversations",
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }

                if (contact != null) {
                    ContactAvatar(
                        initials = contact.initials,
                        colorIndex = contact.avatarColorIndex,
                        size = Spacing.AvatarSmall,
                        connectionState = contact.connectionState
                    )

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onNetworkStatusClick)
                    ) {
                        Text(
                            text = contact.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            ConnectionDot(state = contact.connectionState, size = 6.dp)
                            Text(
                                text = "${contact.connectionState.label} · local demo",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                IconButton(onClick = onNetworkStatusClick) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = "Connection status",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            HorizontalDivider(thickness = 0.75.dp, color = CharcoalTheme.colors.divider)

            // Message history OR Empty Chat State
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (uiState.messages.isEmpty()) {
                    EmptyState(
                        icon = Icons.Outlined.Forum,
                        title = "Start the conversation",
                        subtitle = if (contact != null) {
                            "Say hello to ${contact.displayName}. Messages typed here are stored locally while the offline radio engine is in preview."
                        } else {
                            "No messages in this thread yet. Write a message below to begin."
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 14.dp)
                    ) {
                        itemsIndexed(
                            items = uiState.messages,
                            key = { _, message -> message.id }
                        ) { index, message ->
                            val previous = uiState.messages.getOrNull(index - 1)
                            val showDateSeparator = previous == null || previous.dateGroupLabel != message.dateGroupLabel
                            val isGrouped = !showDateSeparator && previous.isFromMe == message.isFromMe

                            Column {
                                if (showDateSeparator) {
                                    DateSeparator(label = message.dateGroupLabel)
                                }
                                MessageBubble(
                                    message = message,
                                    isGroupedWithPrevious = isGrouped
                                )
                            }
                        }
                    }
                }

                // Scroll-to-latest button
                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToLatest,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .border(1.dp, CharcoalTheme.colors.divider, CircleShape)
                            .clickable {
                                scope.launch {
                                    if (uiState.messages.isNotEmpty()) {
                                        listState.animateScrollToItem(uiState.messages.lastIndex)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Scroll to latest",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Reply composer
            ChatComposer(
                text = uiState.composerText,
                onTextChange = onComposerTextChange,
                onSend = onSend,
                onAttachmentClick = {
                    scope.launch {
                        snackbarHostState.showSnackbar("File & photo sharing will connect to the P2P layer later.")
                    }
                },
                emojiBarVisible = uiState.emojiBarVisible,
                onToggleEmojiBar = onToggleEmojiBar
            )
        }
    }
}
