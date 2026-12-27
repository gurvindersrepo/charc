package com.campus.charcoal.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.campus.charcoal.data.storage.AudioRecorderHelper
import com.campus.charcoal.data.transport.BluetoothPermissions
import kotlinx.coroutines.delay
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.Message
import com.campus.charcoal.ui.components.ChatComposer
import com.campus.charcoal.ui.components.ConnectionBadge
import com.campus.charcoal.ui.components.ConnectionDot
import com.campus.charcoal.ui.components.ContactAvatar
import com.campus.charcoal.ui.components.DateSeparator
import com.campus.charcoal.ui.components.EmptyState
import com.campus.charcoal.ui.components.MessageBubble
import com.campus.charcoal.ui.theme.CharcoalTheme
import com.campus.charcoal.ui.theme.Spacing
import com.campus.charcoal.ui.viewmodel.ChatUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    uiState: ChatUiState,
    onBack: () -> Unit,
    onComposerTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onSendImage: (Uri) -> Unit = {},
    onSendAudio: (String, Long) -> Unit = { _, _ -> },
    onStartReply: (Message) -> Unit = {},
    onClearReply: () -> Unit = {},
    onToggleReaction: (String, String) -> Unit = { _, _ -> },
    onCancelTransfer: (String) -> Unit = {},
    onRetryMessage: (String) -> Unit = {},
    onReconnectPeer: () -> Unit = {},
    onDisconnectPeer: () -> Unit = {},
    onToggleEmojiBar: () -> Unit,
    onNetworkStatusClick: () -> Unit,
    onOpenGroupDetails: (String) -> Unit = {},
    isConnectedViaWifiDirect: Boolean = false
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val contact = uiState.conversation?.contact

    var viewingImagePath by remember { mutableStateOf<String?>(null) }
    var showPeerSheet by remember { mutableStateOf(false) }

    // Camera capture state & preview dialog
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var capturedPreviewUri by remember { mutableStateOf<Uri?>(null) }

    // Hold-to-record audio state
    val audioRecorder = remember(context) { AudioRecorderHelper(context) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingElapsedMs by remember { mutableStateOf(0L) }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar("Microphone permission is required for voice messages.")
            }
        }
    }
    LaunchedEffect(isRecording) {
        if (isRecording) {
            recordingElapsedMs = 0L
            while (isRecording) {
                delay(200L)
                recordingElapsedMs += 200L
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onSendImage(uri)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            capturedPreviewUri = uri
        } else {
            pendingCameraFile?.delete()
        }
        pendingCameraUri = null
    }

    fun startCameraCapture() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "chat_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingCameraFile = file
        pendingCameraUri = uri
        cameraLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCameraCapture()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("Camera permission is required to capture photos.")
            }
        }
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            onReconnectPeer()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar("Bluetooth permission is required to reconnect.")
            }
        }
    }

    // Smooth scroll behavior: only auto-scroll on initial load, when user is already near bottom,
    // or when the newest message is sent by me. Never yank users away while reading older messages.
    var hasPerformedInitialScroll by remember(uiState.conversation?.id) { mutableStateOf(false) }
    LaunchedEffect(uiState.messages.size) {
        val count = uiState.messages.size
        if (count == 0) return@LaunchedEffect
        val lastIdx = count - 1
        val latestIsMine = uiState.messages.lastOrNull()?.isFromMe == true
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        val isNearBottom = lastVisible >= (lastIdx - 3).coerceAtLeast(0)

        when {
            !hasPerformedInitialScroll -> {
                listState.scrollToItem(lastIdx)
                hasPerformedInitialScroll = true
            }
            latestIsMine || isNearBottom -> {
                listState.animateScrollToItem(lastIdx)
            }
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
            // Top conversation bar — peer name/header clickable to reconnect directly!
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
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                val groupId = uiState.conversation.groupId
                                if (uiState.conversation.isGroup && groupId != null) {
                                    onOpenGroupDetails(groupId)
                                } else if (uiState.isLiveConversation) {
                                    showPeerSheet = true
                                } else {
                                    onNetworkStatusClick()
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ContactAvatar(
                            initials = contact.initials,
                            colorIndex = contact.avatarColorIndex,
                            size = Spacing.AvatarSmall,
                            connectionState = contact.connectionState,
                            avatarLocalPath = contact.avatarLocalPath
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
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
                                    text = if (uiState.conversation.isGroup) {
                                        "${uiState.conversation.memberCount} members · Tap for group details"
                                    } else if (isConnectedViaWifiDirect) {
                                        "Connected via Wi-Fi Direct"
                                    } else if (uiState.isLiveConversation) {
                                        val isThisPeerConnected = uiState.transportStatus.connectedPeer?.address == contact.handle &&
                                            uiState.transportStatus.state == PeerConnectionState.CONNECTED
                                        val isConnecting = uiState.transportStatus.state == PeerConnectionState.CONNECTING
                                        when {
                                            isThisPeerConnected -> "Connected · Tap for details"
                                            isConnecting -> "Connecting…"
                                            else -> "Disconnected · Tap to reconnect"
                                        }
                                    } else {
                                        "${contact.connectionState.label} · local demo"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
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
                            "Say hello to ${contact.displayName} or share a photo directly over Bluetooth."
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
                                    isGroupedWithPrevious = isGrouped,
                                    transferProgress = uiState.transferProgress[message.id],
                                    onRetry = { onRetryMessage(message.id) },
                                    onCancelTransfer = { onCancelTransfer(message.id) },
                                    onImageClick = { path -> viewingImagePath = path },
                                    onSwipeReply = { onStartReply(message) },
                                    onQuotedReplyClick = { targetId ->
                                        val targetIdx = uiState.messages.indexOfFirst { it.id == targetId }
                                        if (targetIdx >= 0) {
                                            scope.launch { listState.animateScrollToItem(targetIdx) }
                                        }
                                    },
                                    onReact = if (uiState.isLiveConversation) {
                                        { emoji -> onToggleReaction(message.id, emoji) }
                                    } else {
                                        null
                                    }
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

            // Reply composer with Camera & Attachment buttons + Reply preview
            ChatComposer(
                text = uiState.composerText,
                onTextChange = onComposerTextChange,
                onSend = onSend,
                onAttachmentClick = {
                    if (uiState.isLiveConversation) {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar("Open a live Bluetooth peer chat to send offline images.")
                        }
                    }
                },
                onCameraClick = {
                    if (!uiState.isLiveConversation) {
                        scope.launch {
                            snackbarHostState.showSnackbar("Open a live Bluetooth peer chat to send camera photos.")
                        }
                        return@ChatComposer
                    }
                    val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    if (hasPerm) {
                        startCameraCapture()
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                replyTarget = uiState.replyTarget,
                onClearReply = onClearReply,
                emojiBarVisible = uiState.emojiBarVisible,
                onToggleEmojiBar = onToggleEmojiBar,
                isRecording = isRecording,
                recordingElapsedMs = recordingElapsedMs,
                showMicButton = uiState.isLiveConversation,
                onStartRecording = {
                    val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (!hasMic) {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        return@ChatComposer
                    }
                    if (audioRecorder.startRecording()) {
                        isRecording = true
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar("Could not start audio recording.")
                        }
                    }
                },
                onStopRecordingAndSend = {
                    if (!isRecording) return@ChatComposer
                    isRecording = false
                    val recorded = audioRecorder.stopRecording()
                    if (recorded != null) {
                        onSendAudio(recorded.localPath, recorded.durationMs)
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar("Hold longer to record a voice message.")
                        }
                    }
                },
                onCancelRecording = {
                    isRecording = false
                    recordingElapsedMs = 0L
                    audioRecorder.cancelRecording()
                }
            )
        }
    }

    // Reconnect / Peer Details Bottom Sheet
    if (showPeerSheet && contact != null && uiState.isLiveConversation) {
        val isThisPeerConnected = uiState.transportStatus.connectedPeer?.address == contact.handle &&
            uiState.transportStatus.state == PeerConnectionState.CONNECTED
        val isConnecting = uiState.transportStatus.state == PeerConnectionState.CONNECTING
        val displayState = when {
            isThisPeerConnected -> PeerConnectionState.CONNECTED
            isConnecting -> PeerConnectionState.CONNECTING
            else -> PeerConnectionState.DISCONNECTED
        }
        val dotState = when (displayState) {
            PeerConnectionState.CONNECTED -> ConnectionState.DIRECT
            PeerConnectionState.CONNECTING -> ConnectionState.SEARCHING
            else -> ConnectionState.OFFLINE
        }

        ModalBottomSheet(
            onDismissRequest = { showPeerSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = Spacing.xxl, vertical = Spacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ContactAvatar(
                    initials = contact.initials,
                    colorIndex = contact.avatarColorIndex,
                    size = 64.dp,
                    connectionState = dotState,
                    avatarLocalPath = contact.avatarLocalPath
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = contact.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = contact.handle,
                    style = MaterialTheme.typography.bodySmall,
                    color = CharcoalTheme.colors.textMuted
                )
                Spacer(modifier = Modifier.height(10.dp))
                ConnectionBadge(state = dotState, customLabel = displayState.label)

                uiState.transportStatus.statusMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                if (isThisPeerConnected) {
                    OutlinedButton(
                        onClick = {
                            onDisconnectPeer()
                            showPeerSheet = false
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                            brush = SolidColor(CharcoalTheme.colors.divider)
                        )
                    ) {
                        Text("Disconnect", color = MaterialTheme.colorScheme.onBackground)
                    }
                } else {
                    Button(
                        enabled = !isConnecting,
                        onClick = {
                            if (BluetoothPermissions.hasAllPermissions(context)) {
                                onReconnectPeer()
                            } else {
                                btPermissionLauncher.launch(BluetoothPermissions.requiredPermissions())
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CharcoalTheme.colors.accent,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text(if (isConnecting) "Connecting…" else "Reconnect")
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    // Camera capture preview dialog (Discard / Send)
    val previewUri = capturedPreviewUri
    if (previewUri != null) {
        CameraPreviewDialog(
            uri = previewUri,
            onDiscard = {
                pendingCameraFile?.delete()
                pendingCameraFile = null
                capturedPreviewUri = null
            },
            onSend = {
                onSendImage(previewUri)
                pendingCameraFile = null
                capturedPreviewUri = null
            }
        )
    }

    val activeImagePath = viewingImagePath
    if (activeImagePath != null) {
        FullScreenImageDialog(
            imagePath = activeImagePath,
            onDismiss = { viewingImagePath = null }
        )
    }
}

@Composable
private fun CameraPreviewDialog(
    uri: Uri,
    onDiscard: () -> Unit,
    onSend: () -> Unit
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    Dialog(
        onDismissRequest = onDiscard,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                bitmap?.let { img ->
                    Image(
                        bitmap = img,
                        contentDescription = "Captured photo preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.85f))
                    .padding(horizontal = Spacing.xxl, vertical = Spacing.lg),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDiscard,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                        brush = SolidColor(Color.White.copy(alpha = 0.35f))
                    )
                ) {
                    Text("Discard", color = Color.White)
                }
                Button(
                    onClick = onSend,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CharcoalTheme.colors.accent,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text("Send photo")
                }
            }
        }
    }
}

@Composable
private fun FullScreenImageDialog(
    imagePath: String,
    onDismiss: () -> Unit
) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = imagePath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(imagePath)
                if (!file.exists()) return@runCatching null
                BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
            }.getOrNull()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            bitmap?.let { img ->
                Image(
                    bitmap = img,
                    contentDescription = "Full screen photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(16.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close viewer",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
