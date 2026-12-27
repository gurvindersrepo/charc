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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ExitToApp
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campus.charcoal.data.group.GroupInfo
import com.campus.charcoal.data.group.GroupMember
import com.campus.charcoal.data.group.GroupRole
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing

@Composable
fun GroupDetailsScreen(
    group: GroupInfo?,
    localNodeId: String,
    availablePeersToAdd: List<GroupMember>,
    onAddMembers: (List<GroupMember>) -> Unit,
    onRemoveMember: (String) -> Unit,
    onRenameGroup: (String) -> Unit = {},
    onLeaveGroup: () -> Unit,
    onDeleteGroup: () -> Unit,
    onBack: () -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf("") }
    var selectedToAdd by remember { mutableStateOf<Set<String>>(emptySet()) }

    val isOwner = group?.ownerPeerId == localNodeId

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
                text = "Group details",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        if (group == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Spacing.ScreenHorizontal),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Group not found locally.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.ScreenHorizontal, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Group,
                    contentDescription = null,
                    tint = CharcoalTheme.colors.accent,
                    modifier = Modifier.size(36.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${group.members.size} members · v${group.version} · ${group.groupId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = CharcoalTheme.colors.textMuted
                    )
                }
                if (isOwner) {
                    IconButton(
                        onClick = {
                            renameInput = group.name
                            showRenameDialog = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Rename group",
                            tint = CharcoalTheme.colors.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (isOwner) {
                Button(
                    onClick = {
                        selectedToAdd = emptySet()
                        showAddDialog = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CharcoalTheme.colors.accent,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Add members", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "MEMBERS (${group.members.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = CharcoalTheme.colors.textMuted
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

            group.members.forEachIndexed { index, member ->
                val isSelf = member.peerId == localNodeId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isSelf) "${member.displayName} (You)" else member.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${if (member.role == GroupRole.OWNER) "Owner" else "Member"} · ${member.peerId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = CharcoalTheme.colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isOwner && !isSelf) {
                        IconButton(onClick = { onRemoveMember(member.peerId) }) {
                            Icon(
                                imageVector = Icons.Outlined.PersonRemove,
                                contentDescription = "Remove member",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                if (index < group.members.lastIndex) {
                    HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            OutlinedButton(
                onClick = onLeaveGroup,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ExitToApp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Leave group", style = MaterialTheme.typography.labelLarge)
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = { showDeleteDialog = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "Delete group locally",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Group membership is synced peer-to-peer with version ordering and owner checks. Cryptographic signatures and E2E group encryption are not yet implemented.",
                style = MaterialTheme.typography.bodySmall,
                color = CharcoalTheme.colors.textMuted
            )
        }
    }

    if (showAddDialog && group != null) {
        val existingIds = group.members.map { it.peerId }.toSet()
        val dedupedCandidates = availablePeersToAdd
            .filter { it.peerId !in existingIds }
            .distinctBy { it.peerId }

        AlertDialog(
            onDismissRequest = {
                selectedToAdd = emptySet()
                showAddDialog = false
            },
            title = {
                Text(
                    if (selectedToAdd.isEmpty()) "Add members"
                    else "Add members (${selectedToAdd.size} selected)"
                )
            },
            text = {
                if (dedupedCandidates.isEmpty()) {
                    Text(
                        text = "No new Charcoal mesh peers are currently discovered. Connect to another phone in Nearby / Offline connection first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column {
                        dedupedCandidates.forEach { candidate ->
                            val isChecked = candidate.peerId in selectedToAdd
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedToAdd = if (isChecked) {
                                            selectedToAdd - candidate.peerId
                                        } else {
                                            selectedToAdd + candidate.peerId
                                        }
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = {
                                        selectedToAdd = if (isChecked) {
                                            selectedToAdd - candidate.peerId
                                        } else {
                                            selectedToAdd + candidate.peerId
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = CharcoalTheme.colors.accent)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(candidate.displayName, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        candidate.peerId,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CharcoalTheme.colors.textMuted
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = selectedToAdd.isNotEmpty(),
                    onClick = {
                        val chosen = dedupedCandidates.filter { it.peerId in selectedToAdd }
                        selectedToAdd = emptySet()
                        showAddDialog = false
                        if (chosen.isNotEmpty()) onAddMembers(chosen)
                    }
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        selectedToAdd = emptySet()
                        showAddDialog = false
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showRenameDialog && group != null) {
        val trimmed = renameInput.trim()
        val isValid = trimmed.isNotEmpty() && trimmed.length <= 48
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename group") },
            text = {
                Column {
                    OutlinedTextField(
                        value = renameInput,
                        onValueChange = { if (it.length <= 48) renameInput = it },
                        singleLine = true,
                        label = { Text("Group name") },
                        isError = renameInput.isNotEmpty() && !isValid,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "${renameInput.length}/48 · Synced to group members over mesh",
                        style = MaterialTheme.typography.bodySmall,
                        color = CharcoalTheme.colors.textMuted
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = isValid,
                    onClick = {
                        showRenameDialog = false
                        onRenameGroup(trimmed)
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete group locally?") },
            text = {
                Text("This removes the group history from this phone only.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDeleteGroup()
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Cancel") }
            }
        )
    }
}
