package com.campus.charcoal.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import com.campus.charcoal.ui.components.ConversationRow
import com.campus.charcoal.ui.components.EmptyState
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing
import com.campus.charcoal.ui.viewmodel.SearchUiState

@Composable
fun SearchConversationsScreen(
    uiState: SearchUiState,
    onQueryChange: (String) -> Unit,
    onConversationClick: (String) -> Unit,
    onContactClick: (String) -> Unit,
    onBack: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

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
                .background(MaterialTheme.colorScheme.surface)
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
            Box(modifier = Modifier.weight(1f)) {
                if (uiState.query.isEmpty()) {
                    Text(
                        text = "Search chats, people, or messages…",
                        style = MaterialTheme.typography.bodyLarge,
                        color = CharcoalTheme.colors.textMuted
                    )
                }
                BasicTextField(
                    value = uiState.query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onBackground
                    ),
                    cursorBrush = SolidColor(CharcoalTheme.colors.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            }
            if (uiState.query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(8.dp))
            }
        }

        HorizontalDivider(thickness = 0.75.dp, color = CharcoalTheme.colors.divider)

        val hasNoResults = uiState.matchingConversations.isEmpty() && uiState.matchingContacts.isEmpty()

        if (hasNoResults) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                EmptyState(
                    icon = Icons.Outlined.SearchOff,
                    title = "No results for \"${uiState.query}\"",
                    subtitle = "Search runs locally across your conversations and sample campus directory."
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                if (uiState.matchingConversations.isNotEmpty()) {
                    item(key = "sec-convs") {
                        Text(
                            text = if (uiState.query.isBlank()) "ALL CONVERSATIONS" else "CONVERSATIONS",
                            style = MaterialTheme.typography.labelSmall,
                            color = CharcoalTheme.colors.textMuted,
                            modifier = Modifier.padding(
                                start = Spacing.ScreenHorizontal,
                                end = Spacing.ScreenHorizontal,
                                top = 16.dp,
                                bottom = 6.dp
                            )
                        )
                    }
                    itemsIndexed(
                        items = uiState.matchingConversations,
                        key = { _, conv -> conv.id }
                    ) { index, conv ->
                        ConversationRow(
                            conversation = conv,
                            showDivider = index < uiState.matchingConversations.lastIndex,
                            onClick = { onConversationClick(conv.id) }
                        )
                    }
                }

                if (uiState.matchingContacts.isNotEmpty()) {
                    item(key = "sec-contacts") {
                        Text(
                            text = "CONTACTS",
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
                    itemsIndexed(
                        items = uiState.matchingContacts,
                        key = { _, contact -> contact.id }
                    ) { index, contact ->
                        ContactRow(
                            contact = contact,
                            showDivider = index < uiState.matchingContacts.lastIndex,
                            onClick = { onContactClick(contact.id) }
                        )
                    }
                }
            }
        }
    }
}
