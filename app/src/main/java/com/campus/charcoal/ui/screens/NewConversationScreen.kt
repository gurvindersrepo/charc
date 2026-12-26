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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.campus.charcoal.model.Contact
import com.campus.charcoal.ui.components.ConnectionDot
import com.campus.charcoal.ui.components.ContactAvatar
import com.campus.charcoal.ui.components.EmptyState
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing
import com.campus.charcoal.ui.viewmodel.NewConversationUiState

@Composable
fun NewConversationScreen(
    uiState: NewConversationUiState,
    onQueryChange: (String) -> Unit,
    onContactClick: (String) -> Unit,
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
            Column {
                Text(
                    text = "New conversation",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Sample campus directory",
                    style = MaterialTheme.typography.labelSmall,
                    color = CharcoalTheme.colors.textMuted
                )
            }
        }

        // Filter bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.ScreenHorizontal, vertical = 8.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(0.75.dp, CharcoalTheme.colors.divider, RoundedCornerShape(10.dp))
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
            Box(modifier = Modifier.weight(1f)) {
                if (uiState.query.isEmpty()) {
                    Text(
                        text = "Filter by name, handle, or building…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = CharcoalTheme.colors.textMuted
                    )
                }
                BasicTextField(
                    value = uiState.query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(CharcoalTheme.colors.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (uiState.query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear search",
                        tint = CharcoalTheme.colors.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = CharcoalTheme.colors.divider)

        val totalCount = uiState.nearbyContacts.size + uiState.otherContacts.size
        if (totalCount == 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                EmptyState(
                    icon = Icons.Outlined.PersonSearch,
                    title = "No matching contacts",
                    subtitle = "Try searching with a different name, @handle, or department."
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                if (uiState.nearbyContacts.isNotEmpty()) {
                    item(key = "header-nearby") {
                        SectionLabel("NEARBY IN DEMO")
                    }
                    itemsIndexed(
                        items = uiState.nearbyContacts,
                        key = { _, c -> c.id }
                    ) { index, contact ->
                        ContactRow(
                            contact = contact,
                            showDivider = index < uiState.nearbyContacts.lastIndex,
                            onClick = { onContactClick(contact.id) }
                        )
                    }
                }

                if (uiState.otherContacts.isNotEmpty()) {
                    item(key = "header-others") {
                        SectionLabel("CAMPUS DIRECTORY")
                    }
                    itemsIndexed(
                        items = uiState.otherContacts,
                        key = { _, c -> c.id }
                    ) { index, contact ->
                        ContactRow(
                            contact = contact,
                            showDivider = index < uiState.otherContacts.lastIndex,
                            onClick = { onContactClick(contact.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = CharcoalTheme.colors.textMuted,
        modifier = Modifier.padding(
            start = Spacing.ScreenHorizontal,
            end = Spacing.ScreenHorizontal,
            top = 18.dp,
            bottom = 6.dp
        )
    )
}

@Composable
fun ContactRow(
    contact: Contact,
    onClick: () -> Unit,
    showDivider: Boolean = true
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.ScreenHorizontal, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ContactAvatar(
                initials = contact.initials,
                colorIndex = contact.avatarColorIndex,
                size = 44.dp,
                connectionState = contact.connectionState
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = contact.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        ConnectionDot(state = contact.connectionState, size = 6.dp)
                        Text(
                            text = contact.lastSeenLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = CharcoalTheme.colors.textMuted
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${contact.department} · ${contact.locationHint}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = Spacing.ScreenHorizontal + 58.dp, end = Spacing.ScreenHorizontal),
                thickness = 0.5.dp,
                color = CharcoalTheme.colors.divider.copy(alpha = 0.8f)
            )
        }
    }
}
