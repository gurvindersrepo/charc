package com.campus.charcoal.ui.screens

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.campus.charcoal.model.UserProfile
import com.campus.charcoal.ui.components.ContactAvatar
import com.campus.charcoal.ui.theme.AvatarPalette
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing

@Composable
fun ProfileSetupScreen(
    existingProfile: UserProfile,
    isEditing: Boolean,
    onBack: (() -> Unit)?,
    onSave: (displayName: String, handle: String, department: String, statusNote: String, avatarColorIndex: Int) -> Unit
) {
    var displayName by rememberSaveable { mutableStateOf(existingProfile.displayName) }
    var handle by rememberSaveable { mutableStateOf(existingProfile.handle.removePrefix("@")) }
    var department by rememberSaveable { mutableStateOf(existingProfile.department) }
    var statusNote by rememberSaveable { mutableStateOf(existingProfile.statusNote) }
    var selectedColorIndex by rememberSaveable { mutableIntStateOf(existingProfile.avatarColorIndex) }

    val previewInitials = displayName
        .trim()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { it.first().uppercaseChar().toString() }
        .ifEmpty { "ME" }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = CharcoalTheme.colors.accent,
        unfocusedBorderColor = CharcoalTheme.colors.divider,
        focusedContainerColor = MaterialTheme.colorScheme.surface,
        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
        cursorColor = CharcoalTheme.colors.accent,
        focusedLabelColor = CharcoalTheme.colors.accent,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        if (onBack != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Spacing.TopBarHeight)
                    .padding(horizontal = 8.dp),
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
                    text = if (isEditing) "Local Profile" else "Create Identity",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        } else {
            Spacer(modifier = Modifier.height(20.dp))
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.xxl)
        ) {
            if (!isEditing) {
                Text(
                    text = "Set up your local profile",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "This identity stays on your device. No phone number or email required.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(28.dp))
            } else {
                Spacer(modifier = Modifier.height(12.dp))
            }

            // Live avatar preview
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                ContactAvatar(
                    initials = previewInitials,
                    colorIndex = selectedColorIndex,
                    size = Spacing.AvatarLarge
                )
                Column {
                    Text(
                        text = displayName.trim().ifEmpty { "Your name" },
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = handle.trim().let { if (it.isEmpty()) "@handle.local" else "@$it" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = CharcoalTheme.colors.accent
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Subtle avatar tone selector
            Text(
                text = "AVATAR TONE",
                style = MaterialTheme.typography.labelSmall,
                color = CharcoalTheme.colors.textMuted
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AvatarPalette.forEachIndexed { index, color ->
                    val selected = index == selectedColorIndex
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) CharcoalTheme.colors.accent else CharcoalTheme.colors.divider,
                                shape = CircleShape
                            )
                            .clickable { selectedColorIndex = index },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected tone",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Display name") },
                placeholder = { Text("e.g. Aarav Mehta") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = handle,
                onValueChange = { handle = it.replace(" ", "").lowercase() },
                label = { Text("Campus handle") },
                prefix = { Text("@", color = CharcoalTheme.colors.textMuted) },
                placeholder = { Text("aarav.m") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = department,
                onValueChange = { department = it },
                label = { Text("Department / group") },
                placeholder = { Text("e.g. Computer Science · 3rd yr") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = statusNote,
                onValueChange = { statusNote = it },
                label = { Text("Status note") },
                placeholder = { Text("On campus · offline mesh ready") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(28.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.xxl, vertical = Spacing.lg)
        ) {
            Button(
                onClick = {
                    onSave(displayName, handle, department, statusNote, selectedColorIndex)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CharcoalTheme.colors.accent,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(
                    text = if (isEditing) "Save changes" else "Enter Charcoal",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
