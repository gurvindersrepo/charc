package com.campus.charcoal.ui.screens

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
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.UserProfile
import com.campus.charcoal.ui.components.BrandMark
import com.campus.charcoal.ui.components.ConnectionBadge
import com.campus.charcoal.ui.components.ContactAvatar
import com.campus.charcoal.ui.components.ConversationRow
import com.campus.charcoal.ui.components.EmptyState
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing
import com.campus.charcoal.ui.viewmodel.ConversationsUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationsScreen(
    uiState: ConversationsUiState,
    userProfile: UserProfile,
    compactMode: Boolean,
    onConversationClick: (String) -> Unit,
    onTogglePin: (String) -> Unit = {},
    onDeleteConversation: (String) -> Unit = {},
    onDeleteConversations: (Set<String>) -> Unit = { ids -> ids.forEach(onDeleteConversation) },
    onSearchClick: () -> Unit,
    onNewConversationClick: () -> Unit,
    onProfileClick: () -> Unit,
    onNearbyClick: () -> Unit = {},
    onCreateGroupClick: () -> Unit = {},
    onSettingsClick: () -> Unit,
    onNetworkStatusClick: () -> Unit
) {
    var selectedForMenu by remember { mutableStateOf<Conversation?>(null) }
    var pendingDelete by remember { mutableStateOf<Conversation?>(null) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBulkDeleteDialog by remember { mutableStateOf(false) }
    val inSelectionMode = selectedIds.isNotEmpty()
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNewConversationClick,
                shape = RoundedCornerShape(14.dp),
                containerColor = CharcoalTheme.colors.accent,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 2.dp,
                    pressedElevation = 4.dp
                ),
                modifier = Modifier.navigationBarsPadding()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "New conversation",
                    modifier = Modifier.size(21.dp)
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            // Clean app identity top bar OR contextual multi-select toolbar
            if (inSelectionMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Spacing.TopBarHeight)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { selectedIds = emptySet() }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cancel selection",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${selectedIds.size} selected",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            val allIds = uiState.conversations.map { it.id }.toSet()
                            selectedIds = if (selectedIds.size == allIds.size) emptySet() else allIds
                        }) {
                            Icon(
                                imageVector = Icons.Rounded.SelectAll,
                                contentDescription = "Select all",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        IconButton(onClick = { showBulkDeleteDialog = true }) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Delete selected",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Spacing.TopBarHeight)
                        .padding(horizontal = Spacing.ScreenHorizontal),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandMark(size = 24.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Charcoal",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(onClick = onCreateGroupClick) {
                        Icon(
                            imageVector = Icons.Outlined.GroupAdd,
                            contentDescription = "New group",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    IconButton(onClick = onNearbyClick) {
                        Icon(
                            imageVector = Icons.Outlined.Radar,
                            contentDescription = "Nearby devices",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    IconButton(onClick = onSettingsClick) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(100.dp))
                            .clickable(onClick = onProfileClick)
                            .padding(4.dp)
                    ) {
                        ContactAvatar(
                            initials = userProfile.initials,
                            colorIndex = userProfile.avatarColorIndex,
                            size = 32.dp,
                            avatarLocalPath = userProfile.avatarLocalPath
                        )
                    }
                }
            }
            }

            // Quiet search bar entry + offline mesh status trigger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.ScreenHorizontal, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(0.75.dp, CharcoalTheme.colors.divider, RoundedCornerShape(10.dp))
                        .clickable(onClick = onSearchClick)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = CharcoalTheme.colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Search conversations…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CharcoalTheme.colors.textMuted
                    )
                }

                ConnectionBadge(
                    state = uiState.networkInfo.meshStatus,
                    customLabel = when (uiState.networkInfo.radioStateLabel) {
                        "Connected" -> "Live"
                        "Searching" -> "Scanning"
                        "Connecting" -> "Linking"
                        else -> "Offline"
                    },
                    modifier = Modifier.clickable(onClick = onNetworkStatusClick)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Section header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.ScreenHorizontal, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "RECENT",
                    style = MaterialTheme.typography.labelSmall,
                    color = CharcoalTheme.colors.textMuted
                )
                if (uiState.totalUnread > 0) {
                    Text(
                        text = "${uiState.totalUnread} unread",
                        style = MaterialTheme.typography.labelSmall,
                        color = CharcoalTheme.colors.accent
                    )
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            if (uiState.conversations.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyState(
                        icon = Icons.Outlined.ChatBubbleOutline,
                        title = "No conversations yet",
                        subtitle = "Discover nearby Charcoal phones over Bluetooth to start an offline chat or create a group.",
                        actionLabel = "Discover nearby devices",
                        onAction = onNearbyClick
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp)
                ) {
                    itemsIndexed(
                        items = uiState.conversations,
                        key = { _, item -> item.id }
                    ) { index, conversation ->
                        ConversationRow(
                            conversation = conversation,
                            compact = compactMode,
                            showDivider = index < uiState.conversations.lastIndex,
                            selectionMode = inSelectionMode,
                            isSelected = conversation.id in selectedIds,
                            onClick = {
                                if (inSelectionMode) {
                                    selectedIds = if (conversation.id in selectedIds) {
                                        selectedIds - conversation.id
                                    } else {
                                        selectedIds + conversation.id
                                    }
                                } else {
                                    onConversationClick(conversation.id)
                                }
                            },
                            onLongClick = {
                                if (inSelectionMode) {
                                    selectedIds = if (conversation.id in selectedIds) {
                                        selectedIds - conversation.id
                                    } else {
                                        selectedIds + conversation.id
                                    }
                                } else {
                                    selectedIds = setOf(conversation.id)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    val menuConv = selectedForMenu
    if (menuConv != null) {
        ModalBottomSheet(
            onDismissRequest = { selectedForMenu = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                Text(
                    text = menuConv.contact.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = Spacing.xxl, vertical = 10.dp)
                )
                HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onTogglePin(menuConv.id)
                            selectedForMenu = null
                        }
                        .padding(horizontal = Spacing.xxl, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = if (menuConv.isPinned) "Unpin chat" else "Pin chat",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            pendingDelete = menuConv
                            selectedForMenu = null
                        }
                        .padding(horizontal = Spacing.xxl, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = "Delete chat",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }

    if (showBulkDeleteDialog && selectedIds.isNotEmpty()) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showBulkDeleteDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = "Delete $count conversation${if (count == 1) "" else "s"}?",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "This removes the selected chats, messages, reactions, and unreferenced local media from this phone only.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toDelete = selectedIds.toSet()
                        selectedIds = emptySet()
                        showBulkDeleteDialog = false
                        onDeleteConversations(toDelete)
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    val deleteConv = pendingDelete
    if (deleteConv != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = "Delete chat with ${deleteConv.contact.displayName}?",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = "This removes the conversation, messages, reactions, and unreferenced local media from this phone only. The other person's copy is not deleted.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteConversation(deleteConv.id)
                        pendingDelete = null
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }
}
