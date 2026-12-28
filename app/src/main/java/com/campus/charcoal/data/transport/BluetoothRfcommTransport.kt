package com.campus.charcoal.data.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.campus.charcoal.data.mesh.MeshEnvelope
import com.campus.charcoal.data.storage.ImageStorageHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Multi-peer offline transport manager over Bluetooth Classic RFCOMM using length-prefixed
 * typed binary framing:
 *   [1 byte frameType][4 bytes big-endian payloadLength][payload bytes]
 *
 * Stage 6 refactor:
 * - Maintains multiple simultaneous RFCOMM [PeerSession] instances keyed by peer address.
 * - Independent reader coroutine, handshake timer, and per-socket write lock per peer.
 * - Prevents duplicate connections to the same Bluetooth address or verified stable nodeId.
 * - Isolates failures so one disconnected peer does not tear down other active links.
 * - Supports relay-capable [MeshEnvelope] frames (`mesh_env`) alongside existing direct
 *   text, chunked binary image (16 KB), reaction, and cached avatar sync pipelines.
 */
class BluetoothRfcommTransport(
    context: Context,
    private val imageStorage: ImageStorageHelper = ImageStorageHelper(context)
) : OfflineTransport {

    private val appContext = context.applicationContext
    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(initialStatus())
    override fun observeConnectionState(): Flow<TransportStatus> = _status.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<TransportMessage>(extraBufferCapacity = 64)
    override fun observeIncomingMessages(): Flow<TransportMessage> = _incomingMessages.asSharedFlow()

    private val _transferProgress = MutableStateFlow<Map<String, TransferProgress>>(emptyMap())
    override fun observeTransferProgress(): Flow<Map<String, TransferProgress>> = _transferProgress.asStateFlow()

    @Volatile
    private var incomingMessageHandler: (suspend (TransportMessage) -> IncomingPersistResult)? = null

    @Volatile
    private var incomingImageHandler: (suspend (TransportImageMessage) -> IncomingPersistResult)? = null

    @Volatile
    private var incomingReactionHandler: (suspend (TransportReaction) -> IncomingPersistResult)? = null

    @Volatile
    private var incomingAvatarMetaHandler: (suspend (TransportAvatarMeta) -> Boolean)? = null

    @Volatile
    private var incomingAvatarReceivedHandler: (suspend (TransportAvatarReceived) -> Unit)? = null

    @Volatile
    private var incomingMeshEnvelopeHandler: (suspend (MeshEnvelope, String) -> Unit)? = null

    @Volatile
    private var onPeerVerifiedHandler: (suspend (String, String, String, Boolean) -> Unit)? = null

    @Volatile
    private var localAvatarProvider: (() -> TransportImageMessage?)? = null

    @Volatile
    private var localDisplayNameProvider: (() -> String)? = null

    @Volatile
    private var localNodeIdProvider: (() -> String)? = null

    @Volatile
    private var relayEnabledProvider: (() -> Boolean)? = null

    private var discoveryTimeoutJob: Job? = null

    private class PeerSession(
        val address: String,
        @Volatile var nodeId: String,
        @Volatile var peer: DiscoveredPeer,
        val socket: BluetoothSocket,
        val dataOut: DataOutputStream,
        val writeLock: Any = Any(),
        @Volatile var readerJob: Job? = null,
        @Volatile var handshakeJob: Job? = null,
        @Volatile var handshakeCompleted: Boolean = false,
        @Volatile var relayCapable: Boolean = false,
        @Volatile var lastSeenMillis: Long = System.currentTimeMillis()
    )

    private data class PendingAck(
        val peerAddress: String,
        val deferred: CompletableDeferred<Boolean>
    )

    private data class IncomingImageTransfer(
        val id: String,
        val purpose: String, // "chat" or "avatar"
        val senderId: String,
        val senderName: String,
        val fileName: String,
        val mimeType: String,
        val totalBytes: Long,
        val totalChunks: Int,
        val expectedSha256: String,
        val timestampMillis: Long,
        val tempFile: File,
        val outputStream: FileOutputStream,
        val replyToMessageId: String? = null,
        val replyToSenderName: String? = null,
        val replyToPreviewText: String? = null,
        val replyToIsImage: Boolean = false,
        val groupId: String? = null,
        val durationMs: Long? = null,
        var receivedChunks: Int = 0,
        var receivedBytes: Long = 0L,
        var lastChunkIndex: Int = -1
    )

    // Multi-peer session registries
    private val sessions = ConcurrentHashMap<String, PeerSession>()
    private val nodeToAddress = ConcurrentHashMap<String, String>()
    private val connectJobs = ConcurrentHashMap<String, Job>()
    private val connectingAddresses = ConcurrentHashMap.newKeySet<String>()

    private val pendingAcks = ConcurrentHashMap<String, PendingAck>()
    private val incomingTransfers = ConcurrentHashMap<String, IncomingImageTransfer>()
    private val cancelledOutboundTransfers = ConcurrentHashMap.newKeySet<String>()

    private var acceptJob: Job? = null
    private var serverSocket: BluetoothServerSocket? = null

    private var receiverRegistered = false
    private val discoveryReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    device ?: return
                    if (!BluetoothPermissions.hasConnectPermission(appContext)) return
                    val address = device.address ?: return
                    val name = runCatching { device.name }.getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: "Bluetooth device ($address)"
                    val bonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
                    val isAlreadyConnected = sessions[address]?.handshakeCompleted == true
                    addOrUpdatePeer(
                        DiscoveredPeer(
                            id = address,
                            name = name,
                            address = address,
                            isBonded = bonded,
                            state = if (isAlreadyConnected) PeerConnectionState.CONNECTED else PeerConnectionState.AVAILABLE
                        )
                    )
                }

                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    _status.update { current ->
                        val verifiedPeers = currentVerifiedPeers()
                        val nextState = when {
                            verifiedPeers.isNotEmpty() -> PeerConnectionState.CONNECTED
                            currentConnectingAddresses().isNotEmpty() -> PeerConnectionState.CONNECTING
                            current.discoveredPeers.isNotEmpty() -> PeerConnectionState.AVAILABLE
                            current.state == PeerConnectionState.ERROR -> PeerConnectionState.ERROR
                            else -> PeerConnectionState.DISCONNECTED
                        }
                        current.copy(
                            isDiscovering = false,
                            state = nextState,
                            statusMessage = when {
                                verifiedPeers.isNotEmpty() -> connectedSummary(verifiedPeers)
                                current.discoveredPeers.isNotEmpty() -> "Select a device to connect"
                                else -> "No nearby devices found. Make sure the other phone is discoverable."
                            }
                        )
                    }
                }

                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val enabled = state == BluetoothAdapter.STATE_ON
                    if (!enabled) {
                        closeAllSessions(
                            nextState = PeerConnectionState.DISCONNECTED,
                            message = "Bluetooth is turned off."
                        )
                        stopListening()
                    } else {
                        startListening()
                    }
                    _status.update { it.copy(bluetoothEnabled = enabled) }
                }
            }
        }
    }

    init {
        imageStorage.cleanupStaleTempFiles()
    }

    override fun setIncomingMessageHandler(handler: suspend (TransportMessage) -> IncomingPersistResult) {
        incomingMessageHandler = handler
    }

    override fun setIncomingImageHandler(handler: suspend (TransportImageMessage) -> IncomingPersistResult) {
        incomingImageHandler = handler
    }

    override fun setIncomingReactionHandler(handler: suspend (TransportReaction) -> IncomingPersistResult) {
        incomingReactionHandler = handler
    }

    override fun setIncomingAvatarMetaHandler(handler: suspend (TransportAvatarMeta) -> Boolean) {
        incomingAvatarMetaHandler = handler
    }

    override fun setIncomingAvatarReceivedHandler(handler: suspend (TransportAvatarReceived) -> Unit) {
        incomingAvatarReceivedHandler = handler
    }

    override fun setLocalAvatarProvider(provider: () -> TransportImageMessage?) {
        localAvatarProvider = provider
    }

    override fun setLocalDisplayNameProvider(provider: () -> String) {
        localDisplayNameProvider = provider
    }

    override fun setLocalNodeIdProvider(provider: () -> String) {
        localNodeIdProvider = provider
    }

    override fun setRelayEnabledProvider(provider: () -> Boolean) {
        relayEnabledProvider = provider
    }

    override fun setIncomingMeshEnvelopeHandler(handler: suspend (MeshEnvelope, String) -> Unit) {
        incomingMeshEnvelopeHandler = handler
    }

    override fun setOnPeerVerifiedHandler(handler: suspend (String, String, String, Boolean) -> Unit) {
        onPeerVerifiedHandler = handler
    }

    fun getVerifiedNodeIds(): List<String> = sessions.values
        .filter { it.handshakeCompleted }
        .map { it.nodeId }

    fun getVerifiedAddressForNode(nodeId: String): String? = nodeToAddress[nodeId]

    fun getVerifiedNodeIdForAddress(address: String): String? =
        sessions.entries.firstOrNull {
            it.key.equals(address, ignoreCase = true) && it.value.handshakeCompleted
        }?.value?.nodeId

    override fun cancelConnection() {
        connectJobs.values.forEach { it.cancel() }
        connectJobs.clear()
        connectingAddresses.clear()
        val unverified = sessions.values.filter { !it.handshakeCompleted }.map { it.address }
        unverified.forEach { address ->
            closeSession(address, nextState = null, message = "Connection canceled.")
        }
        publishSessionStatus(message = if (sessions.isEmpty()) "Connection canceled." else null)
    }

    override fun announceLocalAvatar() {
        val avatar = localAvatarProvider?.invoke() ?: return
        val verified = sessions.values.filter { it.handshakeCompleted }
        if (verified.isEmpty()) return
        val frame = JSONObject()
            .put("type", JSON_TYPE_AVATAR_META)
            .put("displayName", avatar.senderName)
            .put("sha256", avatar.sha256)
            .put("sizeBytes", avatar.sizeBytes)
            .toString()
        scope.launch {
            verified.forEach { session ->
                sendJsonFrameToSession(session, frame)
            }
        }
    }

    override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean =
        withContext(Dispatchers.IO) {
            val session = resolveSession(peerNodeId) ?: return@withContext false
            if (!session.handshakeCompleted || !session.socket.isConnected) return@withContext false
            val frame = JSONObject()
                .put("type", JSON_TYPE_MESH_ENVELOPE)
                .put("env", envelope.toJsonString())
                .toString()
            sendJsonFrameToSession(session, frame)
        }

    override suspend fun sendReaction(reaction: TransportReaction): Boolean = withContext(Dispatchers.IO) {
        val session = primaryVerifiedSession() ?: return@withContext false
        val eventId = reaction.eventId.ifBlank { "rx-${reaction.messageId}-${reaction.timestampMillis}" }

        val ackDeferred = CompletableDeferred<Boolean>()
        pendingAcks[eventId] = PendingAck(peerAddress = session.address, deferred = ackDeferred)

        val sent = sendJsonFrameToSession(
            session,
            JSONObject()
                .put("type", JSON_TYPE_REACTION)
                .put("eventId", eventId)
                .put("messageId", reaction.messageId)
                .put("senderId", reaction.senderId)
                .put("emoji", reaction.emoji)
                .put("ts", reaction.timestampMillis)
                .toString()
        )
        if (!sent) {
            pendingAcks.remove(eventId)
            return@withContext false
        }

        val acked = withTimeoutOrNull(ACK_TIMEOUT_MS) { ackDeferred.await() } == true
        pendingAcks.remove(eventId)
        acked
    }

    override fun cancelTransfer(messageId: String) {
        cancelledOutboundTransfers.add(messageId)
        val aborted = incomingTransfers[messageId]
        abortIncomingTransfer(messageId)
        val target = aborted?.let { sessions[it.senderId] } ?: primaryVerifiedSession()
        if (target != null) {
            sendJsonFrameToSession(
                target,
                JSONObject()
                    .put("type", JSON_TYPE_IMG_CANCEL)
                    .put("id", messageId)
                    .toString()
            )
        }
        clearProgress(messageId)
    }

    private fun initialStatus(): TransportStatus {
        val supported = adapter != null
        val enabled = adapter?.isEnabled == true
        val localName = if (BluetoothPermissions.hasConnectPermission(appContext)) {
            runCatching { adapter?.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "This phone"
        } else {
            "This phone"
        }
        return TransportStatus(
            state = PeerConnectionState.DISCONNECTED,
            bluetoothSupported = supported,
            bluetoothEnabled = enabled,
            localDeviceName = localName,
            statusMessage = when {
                !supported -> "Bluetooth hardware not available on this device."
                !enabled -> "Turn on Bluetooth to discover or connect."
                else -> "Ready. Listen or scan for nearby phones."
            }
        )
    }

    fun refreshEnvironment() {
        val supported = adapter != null
        val enabled = adapter?.isEnabled == true
        val localName = if (BluetoothPermissions.hasConnectPermission(appContext)) {
            runCatching { adapter?.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "This phone"
        } else {
            "This phone"
        }
        _status.update { current ->
            current.copy(
                bluetoothSupported = supported,
                bluetoothEnabled = enabled,
                localDeviceName = localName
            )
        }
        if (enabled && BluetoothPermissions.hasConnectPermission(appContext)) {
            loadBondedDevices()
        }
    }

    @SuppressLint("MissingPermission")
    private fun loadBondedDevices() {
        val btAdapter = adapter ?: return
        if (!BluetoothPermissions.hasConnectPermission(appContext)) return
        val bonded = runCatching { btAdapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        bonded.forEach { device ->
            val address = device.address ?: return@forEach
            val name = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Paired device ($address)"
            val connected = sessions[address]?.handshakeCompleted == true
            addOrUpdatePeer(
                DiscoveredPeer(
                    id = address,
                    name = name,
                    address = address,
                    isBonded = true,
                    state = if (connected) PeerConnectionState.CONNECTED else PeerConnectionState.AVAILABLE
                )
            )
        }
    }

    private fun ensureReceiverRegistered() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(discoveryReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            appContext.registerReceiver(discoveryReceiver, filter)
        }
        receiverRegistered = true
    }

    @Synchronized
    @SuppressLint("MissingPermission")
    override fun startListening() {
        val btAdapter = adapter
        if (btAdapter == null) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Bluetooth is not supported on this device.") }
            return
        }
        if (!BluetoothPermissions.hasConnectPermission(appContext)) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Bluetooth permission is required to listen.") }
            return
        }
        if (!btAdapter.isEnabled) {
            _status.update { it.copy(bluetoothEnabled = false, statusMessage = "Turn on Bluetooth before listening.") }
            return
        }

        ensureReceiverRegistered()
        loadBondedDevices()
        if (acceptJob?.isActive == true) return

        acceptJob = scope.launch {
            var localServer: BluetoothServerSocket? = null
            try {
                localServer = btAdapter.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                serverSocket = localServer
                _status.update { current ->
                    current.copy(
                        isListening = true,
                        bluetoothEnabled = true,
                        statusMessage = if (currentVerifiedPeers().isEmpty()) {
                            "Listening for incoming Charcoal connections…"
                        } else {
                            current.statusMessage
                        }
                    )
                }

                while (true) {
                    val socket = localServer.accept() ?: break
                    val remote = socket.remoteDevice
                    val peerAddress = remote.address ?: "unknown"
                    if (sessions.size >= MAX_CONCURRENT_PEERS) {
                        runCatching { socket.close() }
                        continue
                    }
                    val peerName = runCatching { remote.name }.getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: "Bluetooth peer ($peerAddress)"
                    val peer = DiscoveredPeer(
                        id = peerAddress,
                        name = peerName,
                        address = peerAddress,
                        isBonded = runCatching { remote.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false),
                        state = PeerConnectionState.CONNECTED
                    )
                    handleConnectedSocket(socket, peer)
                }
            } catch (e: IOException) {
                if (_status.value.isListening) {
                    val verified = currentVerifiedPeers()
                    _status.update {
                        it.copy(
                            isListening = false,
                            state = if (verified.isNotEmpty()) PeerConnectionState.CONNECTED else PeerConnectionState.DISCONNECTED,
                            statusMessage = if (verified.isNotEmpty()) connectedSummary(verified) else "Listener stopped."
                        )
                    }
                }
            } finally {
                runCatching { localServer?.close() }
                if (serverSocket == localServer) serverSocket = null
                _status.update { it.copy(isListening = false) }
            }
        }
    }

    override fun stopListening() {
        val currentServer = serverSocket
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        runCatching { currentServer?.close() }
        _status.update { it.copy(isListening = false) }
    }

    @SuppressLint("MissingPermission")
    override fun startDiscovery() {
        val btAdapter = adapter
        if (btAdapter == null) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Bluetooth is not supported on this device.") }
            return
        }
        if (!BluetoothPermissions.hasScanPermission(appContext) || !BluetoothPermissions.hasConnectPermission(appContext)) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Grant Bluetooth permissions to scan for nearby phones.") }
            return
        }
        if (!btAdapter.isEnabled) {
            _status.update { it.copy(bluetoothEnabled = false, statusMessage = "Turn on Bluetooth first.") }
            return
        }

        if (_transferProgress.value.isNotEmpty()) {
            _status.update {
                it.copy(statusMessage = "Finish the active image transfer before scanning.")
            }
            return
        }

        ensureReceiverRegistered()
        loadBondedDevices()

        runCatching {
            if (btAdapter.isDiscovering) {
                btAdapter.cancelDiscovery()
            }
        }

        val started = runCatching { btAdapter.startDiscovery() }.getOrDefault(false)
        if (started) {
            discoveryTimeoutJob?.cancel()
            discoveryTimeoutJob = scope.launch {
                kotlinx.coroutines.delay(DISCOVERY_TIMEOUT_MS)
                if (_status.value.isDiscovering) {
                    stopDiscovery()
                }
            }
            val hasConnections = currentVerifiedPeers().isNotEmpty()
            _status.update { current ->
                current.copy(
                    isDiscovering = true,
                    bluetoothEnabled = true,
                    state = if (hasConnections) PeerConnectionState.CONNECTED else PeerConnectionState.SEARCHING,
                    statusMessage = "Scanning for nearby Bluetooth devices…"
                )
            }
        } else {
            _status.update { current ->
                current.copy(
                    isDiscovering = false,
                    state = if (currentVerifiedPeers().isNotEmpty()) PeerConnectionState.CONNECTED else PeerConnectionState.ERROR,
                    statusMessage = "Could not start Bluetooth scan. Check Location/Bluetooth permissions."
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopDiscovery() {
        discoveryTimeoutJob?.cancel()
        discoveryTimeoutJob = null
        val btAdapter = adapter ?: return
        if (!BluetoothPermissions.hasScanPermission(appContext)) return
        runCatching {
            if (btAdapter.isDiscovering) {
                btAdapter.cancelDiscovery()
            }
        }
        val verified = currentVerifiedPeers()
        _status.update { current ->
            current.copy(
                isDiscovering = false,
                state = when {
                    verified.isNotEmpty() -> PeerConnectionState.CONNECTED
                    current.discoveredPeers.isNotEmpty() -> PeerConnectionState.AVAILABLE
                    else -> PeerConnectionState.DISCONNECTED
                }
            )
        }
    }

    @SuppressLint("MissingPermission")
    override fun connect(peerId: String) {
        val btAdapter = adapter
        if (btAdapter == null) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Bluetooth is not supported on this device.") }
            return
        }
        if (!BluetoothPermissions.hasConnectPermission(appContext)) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Bluetooth connect permission is missing.") }
            return
        }
        if (!btAdapter.isEnabled) {
            _status.update { it.copy(bluetoothEnabled = false, statusMessage = "Turn on Bluetooth first.") }
            return
        }

        val resolvedAddress = nodeToAddress[peerId] ?: peerId
        if (sessions[resolvedAddress]?.handshakeCompleted == true) {
            return // Already connected to this exact peer
        }
        if (sessions.size >= MAX_CONCURRENT_PEERS) {
            _status.update { it.copy(statusMessage = "Maximum peer links reached ($MAX_CONCURRENT_PEERS).") }
            return
        }
        if (connectJobs[resolvedAddress]?.isActive == true) {
            return // Avoid duplicate concurrent connect attempts to the same peer
        }

        val existingPeer = _status.value.discoveredPeers.firstOrNull { it.address == resolvedAddress || it.id == resolvedAddress }
        val targetDevice = runCatching { btAdapter.getRemoteDevice(resolvedAddress) }.getOrNull()
        if (targetDevice == null) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Invalid Bluetooth device address.") }
            return
        }

        // Only pause discovery while initiating a socket so existing connections remain unaffected
        if (_status.value.isDiscovering) {
            stopDiscovery()
        }

        val peerName = existingPeer?.name
            ?: runCatching { targetDevice.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "Bluetooth peer ($resolvedAddress)"

        connectingAddresses.add(resolvedAddress)
        if (currentVerifiedPeers().isEmpty()) {
            _status.update {
                it.copy(
                    state = PeerConnectionState.CONNECTING,
                    connectingPeerAddresses = currentConnectingAddresses(),
                    statusMessage = "Connecting to $peerName…"
                )
            }
        } else {
            _status.update {
                it.copy(
                    connectingPeerAddresses = currentConnectingAddresses(),
                    statusMessage = "Adding link to $peerName…"
                )
            }
        }

        val job = scope.launch {
            var socket: BluetoothSocket? = null
            try {
                socket = targetDevice.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID)
                socket.connect()
                val connectedPeer = DiscoveredPeer(
                    id = resolvedAddress,
                    name = peerName,
                    address = resolvedAddress,
                    isBonded = runCatching { targetDevice.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false),
                    state = PeerConnectionState.CONNECTED
                )
                handleConnectedSocket(socket, connectedPeer)
            } catch (e: IOException) {
                runCatching { socket?.close() }
                connectingAddresses.remove(resolvedAddress)
                connectJobs.remove(resolvedAddress)
                publishSessionStatus(
                    fallbackState = PeerConnectionState.ERROR,
                    message = "Could not connect to $peerName. Make sure Charcoal is listening on that phone."
                )
            } catch (e: SecurityException) {
                runCatching { socket?.close() }
                connectingAddresses.remove(resolvedAddress)
                connectJobs.remove(resolvedAddress)
                publishSessionStatus(
                    fallbackState = PeerConnectionState.ERROR,
                    message = "Bluetooth permission denied while connecting."
                )
            } finally {
                connectingAddresses.remove(resolvedAddress)
                connectJobs.remove(resolvedAddress)
            }
        }
        connectJobs[resolvedAddress] = job
    }

    private fun handleConnectedSocket(socket: BluetoothSocket, peer: DiscoveredPeer) {
        // Prevent duplicate connections to the same Bluetooth address without dropping active sessions
        val existing = sessions[peer.address]
        if (existing != null && existing.socket.isConnected) {
            runCatching { socket.close() }
            return
        }

        val session = PeerSession(
            address = peer.address,
            nodeId = peer.address,
            peer = peer,
            socket = socket,
            dataOut = DataOutputStream(socket.outputStream)
        )
        sessions[peer.address] = session

        publishSessionStatus(
            fallbackState = PeerConnectionState.CONNECTING,
            message = if (currentVerifiedPeers().isEmpty()) {
                "Verifying Charcoal peer (${peer.name})…"
            } else {
                "Verifying additional peer (${peer.name})…"
            }
        )

        // Send application-level CHARC handshake with stable nodeId & relay capability
        val myName = localDisplayNameProvider?.invoke()?.takeIf { it.isNotBlank() }
            ?: _status.value.localDeviceName
        val myNodeId = localNodeIdProvider?.invoke()?.takeIf { it.isNotBlank() } ?: "node-unknown"
        val myRelay = relayEnabledProvider?.invoke() ?: true
        sendJsonFrameToSession(
            session,
            JSONObject()
                .put("type", JSON_TYPE_HELLO)
                .put("protocol", PROTOCOL_VERSION)
                .put("name", myName)
                .put("nodeId", myNodeId)
                .put("relayEnabled", myRelay)
                .toString()
        )

        session.handshakeJob = scope.launch {
            kotlinx.coroutines.delay(HANDSHAKE_TIMEOUT_MS)
            if (!session.handshakeCompleted && sessions[peer.address] === session) {
                closeSession(
                    address = peer.address,
                    nextState = PeerConnectionState.ERROR,
                    message = "${peer.name} did not complete Charcoal handshake. Make sure Charcoal is open on that phone."
                )
            }
        }

        session.readerJob = scope.launch {
            try {
                val dataIn = DataInputStream(socket.inputStream)
                while (true) {
                    val frameType = dataIn.readUnsignedByte()
                    val length = dataIn.readInt()
                    if (length < 0 || length > MAX_FRAME_BYTES) {
                        throw IOException("Invalid frame length: $length")
                    }
                    val payload = ByteArray(length)
                    dataIn.readFully(payload)
                    session.lastSeenMillis = System.currentTimeMillis()

                    when (frameType) {
                        FRAME_JSON -> {
                            val rawJson = String(payload, StandardCharsets.UTF_8)
                            handleJsonFrame(rawJson, session)
                        }

                        FRAME_IMG_CHUNK -> {
                            handleBinaryImageChunk(payload)
                        }
                    }
                }
            } catch (e: EOFException) {
                closeSession(
                    address = peer.address,
                    nextState = PeerConnectionState.DISCONNECTED,
                    message = "${session.peer.name} disconnected."
                )
            } catch (e: IOException) {
                closeSession(
                    address = peer.address,
                    nextState = PeerConnectionState.DISCONNECTED,
                    message = "Connection lost with ${session.peer.name}."
                )
            }
        }
    }

    private suspend fun handleJsonFrame(rawLine: String, session: PeerSession) {
        val json = runCatching { JSONObject(rawLine) }.getOrNull() ?: return
        val peer = session.peer
        when (json.optString("type")) {
            JSON_TYPE_HELLO, JSON_TYPE_HELLO_ACK -> {
                val remoteVersion = json.optInt("protocol", 0)
                if (remoteVersion != PROTOCOL_VERSION) {
                    closeSession(
                        address = session.address,
                        nextState = PeerConnectionState.ERROR,
                        message = "Incompatible Charcoal protocol version on ${peer.name}."
                    )
                    return
                }
                val remoteName = json.optString("name").takeIf { it.isNotBlank() } ?: peer.name
                val remoteNodeId = json.optString("nodeId").takeIf { it.isNotBlank() } ?: session.address
                val remoteRelay = json.optBoolean("relayEnabled", false)

                // Deduplicate by stable nodeId if another active session already owns this identity
                val existingAddrForNode = nodeToAddress[remoteNodeId]
                if (existingAddrForNode != null && existingAddrForNode != session.address &&
                    sessions[existingAddrForNode]?.handshakeCompleted == true
                ) {
                    closeSession(
                        address = session.address,
                        nextState = null,
                        message = null
                    )
                    return
                }

                val verifiedPeer = peer.copy(name = remoteName, state = PeerConnectionState.CONNECTED)
                session.peer = verifiedPeer
                session.nodeId = remoteNodeId
                session.relayCapable = remoteRelay
                nodeToAddress[remoteNodeId] = session.address

                if (json.optString("type") == JSON_TYPE_HELLO) {
                    val myName = localDisplayNameProvider?.invoke()?.takeIf { it.isNotBlank() }
                        ?: _status.value.localDeviceName
                    val myNodeId = localNodeIdProvider?.invoke()?.takeIf { it.isNotBlank() } ?: "node-unknown"
                    val myRelay = relayEnabledProvider?.invoke() ?: true
                    sendJsonFrameToSession(
                        session,
                        JSONObject()
                            .put("type", JSON_TYPE_HELLO_ACK)
                            .put("protocol", PROTOCOL_VERSION)
                            .put("name", myName)
                            .put("nodeId", myNodeId)
                            .put("relayEnabled", myRelay)
                            .toString()
                    )
                }

                if (!session.handshakeCompleted) {
                    session.handshakeCompleted = true
                    session.handshakeJob?.cancel()
                    addOrUpdatePeer(verifiedPeer)
                    publishSessionStatus()
                    scope.launch {
                        onPeerVerifiedHandler?.invoke(remoteNodeId, session.address, remoteName, remoteRelay)
                    }
                    announceLocalAvatarToSession(session)
                }
            }

            JSON_TYPE_MESH_ENVELOPE -> {
                if (!session.handshakeCompleted) return
                val rawEnv = json.optString("env")
                val envelope = MeshEnvelope.fromJsonString(rawEnv) ?: return
                incomingMeshEnvelopeHandler?.invoke(envelope, session.nodeId)
            }

            JSON_TYPE_ACK -> {
                val ackedId = json.optString("id")
                if (ackedId.isEmpty()) return
                val pending = pendingAcks[ackedId] ?: return
                if (pending.peerAddress == session.address) {
                    pendingAcks.remove(ackedId)?.deferred?.complete(true)
                }
            }

            JSON_TYPE_MESSAGE -> {
                if (!session.handshakeCompleted) return
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                val text = json.optString("text")
                if (text.isBlank()) return

                val msg = TransportMessage(
                    id = id,
                    senderId = peer.address,
                    senderName = json.optString("senderName").ifBlank { peer.name },
                    text = text,
                    timestampMillis = json.optLong("ts", System.currentTimeMillis()),
                    replyToMessageId = json.optString("replyToId").takeIf { it.isNotBlank() },
                    replyToSenderName = json.optString("replyToSender").takeIf { it.isNotBlank() },
                    replyToPreviewText = json.optString("replyToPreview").takeIf { it.isNotBlank() },
                    replyToIsImage = json.optBoolean("replyToIsImage", false)
                )

                val handler = incomingMessageHandler
                val persistResult = if (handler != null) {
                    runCatching { handler(msg) }.getOrDefault(IncomingPersistResult.FAILED)
                } else {
                    IncomingPersistResult.FAILED
                }

                when (persistResult) {
                    IncomingPersistResult.PERSISTED -> {
                        sendAck(session, id)
                        _incomingMessages.emit(msg)
                    }

                    IncomingPersistResult.DUPLICATE_EXISTS -> {
                        sendAck(session, id)
                    }

                    IncomingPersistResult.FAILED -> Unit
                }
            }

            JSON_TYPE_REACTION -> {
                if (!session.handshakeCompleted) return
                val messageId = json.optString("messageId").takeIf { it.isNotBlank() } ?: return
                val emoji = json.optString("emoji")
                val eventId = json.optString("eventId")
                val reaction = TransportReaction(
                    messageId = messageId,
                    senderId = peer.address,
                    emoji = emoji,
                    timestampMillis = json.optLong("ts", System.currentTimeMillis()),
                    eventId = eventId
                )
                val handler = incomingReactionHandler
                val persistResult = if (handler != null) {
                    runCatching { handler(reaction) }.getOrDefault(IncomingPersistResult.FAILED)
                } else {
                    IncomingPersistResult.FAILED
                }
                if (eventId.isNotBlank() &&
                    (persistResult == IncomingPersistResult.PERSISTED ||
                        persistResult == IncomingPersistResult.DUPLICATE_EXISTS)
                ) {
                    sendAck(session, eventId)
                }
            }

            JSON_TYPE_AVATAR_META -> {
                if (!session.handshakeCompleted) return
                val sha256 = json.optString("sha256").takeIf { it.isNotBlank() } ?: return
                val meta = TransportAvatarMeta(
                    peerId = peer.address,
                    displayName = json.optString("displayName").ifBlank { peer.name },
                    sha256 = sha256,
                    sizeBytes = json.optLong("sizeBytes", 0L)
                )
                val needsDownload = incomingAvatarMetaHandler?.invoke(meta) ?: false
                if (needsDownload) {
                    sendJsonFrameToSession(session, JSONObject().put("type", JSON_TYPE_AVATAR_REQUEST).toString())
                }
            }

            JSON_TYPE_AVATAR_REQUEST -> {
                if (!session.handshakeCompleted) return
                val localAvatar = localAvatarProvider?.invoke() ?: return
                scope.launch {
                    streamBinaryImageToSession(
                        session = session,
                        image = localAvatar,
                        purpose = PURPOSE_AVATAR,
                        awaitAck = false,
                        onProgress = {},
                        onLocalSent = {}
                    )
                }
            }

            JSON_TYPE_IMG_START -> {
                if (!session.handshakeCompleted) return
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                val purpose = json.optString("purpose").ifBlank { PURPOSE_CHAT }
                val totalBytes = json.optLong("totalBytes", -1L)
                val totalChunks = json.optInt("totalChunks", -1)
                val sha256 = json.optString("sha256").takeIf { it.isNotBlank() } ?: return
                if (totalBytes <= 0L || totalBytes > MAX_IMAGE_BYTES || totalChunks <= 0) return

                abortIncomingTransfer(id)

                val tempFile = imageStorage.tempFileFor(id)
                val stream = runCatching { FileOutputStream(tempFile, false) }.getOrNull() ?: return
                incomingTransfers[id] = IncomingImageTransfer(
                    id = id,
                    purpose = purpose,
                    senderId = peer.address,
                    senderName = json.optString("senderName").ifBlank { peer.name },
                    fileName = json.optString("fileName").ifBlank { "$id.jpg" },
                    mimeType = json.optString("mimeType").ifBlank { "image/jpeg" },
                    totalBytes = totalBytes,
                    totalChunks = totalChunks,
                    expectedSha256 = sha256,
                    timestampMillis = json.optLong("ts", System.currentTimeMillis()),
                    tempFile = tempFile,
                    outputStream = stream,
                    replyToMessageId = json.optString("replyToId").takeIf { it.isNotBlank() },
                    replyToSenderName = json.optString("replyToSender").takeIf { it.isNotBlank() },
                    replyToPreviewText = json.optString("replyToPreview").takeIf { it.isNotBlank() },
                    replyToIsImage = json.optBoolean("replyToIsImage", false),
                    groupId = json.optString("groupId").takeIf { it.isNotBlank() },
                    durationMs = if (json.has("durationMs")) json.optLong("durationMs") else null
                )
                if (purpose == PURPOSE_CHAT) {
                    updateProgress(id, 0L, totalBytes)
                }
            }

            JSON_TYPE_IMG_COMPLETE -> {
                if (!session.handshakeCompleted) return
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                val transfer = incomingTransfers.remove(id) ?: return
                runCatching {
                    transfer.outputStream.flush()
                    transfer.outputStream.close()
                }
                clearProgress(id)

                if (transfer.receivedChunks != transfer.totalChunks || transfer.receivedBytes != transfer.totalBytes) {
                    imageStorage.deleteTempFile(id)
                    return
                }

                if (transfer.purpose == PURPOSE_AVATAR) {
                    val verifiedAvatar = imageStorage.verifyAndCommitAvatarTempFile(
                        transferId = id,
                        peerAddress = transfer.senderId,
                        expectedSha256 = transfer.expectedSha256
                    ) ?: return

                    incomingAvatarReceivedHandler?.invoke(
                        TransportAvatarReceived(
                            peerId = transfer.senderId,
                            localPath = verifiedAvatar.localPath,
                            sha256 = verifiedAvatar.sha256
                        )
                    )
                    return
                }

                val verified = imageStorage.verifyAndCommitTempFile(
                    transferId = id,
                    expectedSha256 = transfer.expectedSha256,
                    mimeType = transfer.mimeType
                ) ?: return

                val imageMsg = TransportImageMessage(
                    id = transfer.id,
                    senderId = transfer.senderId,
                    senderName = transfer.senderName,
                    localPath = verified.localPath,
                    fileName = verified.fileName,
                    mimeType = verified.mimeType,
                    sizeBytes = verified.sizeBytes,
                    sha256 = verified.sha256,
                    timestampMillis = transfer.timestampMillis,
                    replyToMessageId = transfer.replyToMessageId,
                    replyToSenderName = transfer.replyToSenderName,
                    replyToPreviewText = transfer.replyToPreviewText,
                    replyToIsImage = transfer.replyToIsImage,
                    groupId = transfer.groupId,
                    durationMs = transfer.durationMs
                )

                val handler = incomingImageHandler
                val persistResult = if (handler != null) {
                    runCatching { handler(imageMsg) }.getOrDefault(IncomingPersistResult.FAILED)
                } else {
                    IncomingPersistResult.FAILED
                }

                if (persistResult == IncomingPersistResult.PERSISTED ||
                    persistResult == IncomingPersistResult.DUPLICATE_EXISTS
                ) {
                    sendAck(session, id)
                }
            }

            JSON_TYPE_IMG_CANCEL -> {
                if (!session.handshakeCompleted) return
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                abortIncomingTransfer(id)
                clearProgress(id)
            }
        }
    }

    private fun handleBinaryImageChunk(payload: ByteArray) {
        val input = DataInputStream(ByteArrayInputStream(payload))
        val id = runCatching { input.readUTF() }.getOrNull() ?: return
        val chunkIndex = runCatching { input.readInt() }.getOrNull() ?: return
        val totalChunks = runCatching { input.readInt() }.getOrNull() ?: return
        val chunkSize = runCatching { input.readInt() }.getOrNull() ?: return

        val transfer = incomingTransfers[id] ?: return
        if (totalChunks != transfer.totalChunks || chunkSize <= 0 || chunkSize > CHUNK_SIZE_BYTES * 2) {
            abortIncomingTransfer(id)
            return
        }
        if (chunkIndex != transfer.lastChunkIndex + 1) {
            if (chunkIndex <= transfer.lastChunkIndex) return
            abortIncomingTransfer(id)
            return
        }

        val chunkBytes = ByteArray(chunkSize)
        try {
            input.readFully(chunkBytes)
            transfer.outputStream.write(chunkBytes)
            transfer.lastChunkIndex = chunkIndex
            transfer.receivedChunks += 1
            transfer.receivedBytes += chunkSize.toLong()
            if (transfer.purpose == PURPOSE_CHAT) {
                updateProgress(id, transfer.receivedBytes, transfer.totalBytes)
            }
        } catch (e: IOException) {
            abortIncomingTransfer(id)
            clearProgress(id)
        }
    }

    override suspend fun sendMessage(
        message: TransportMessage,
        onLocalSent: suspend (String) -> Unit
    ): SendResult = withContext(Dispatchers.IO) {
        val session = primaryVerifiedSession()
            ?: return@withContext SendResult.Failed(message.id, "Not connected to peer")
        sendMessageToSession(session, message, onLocalSent)
    }

    private suspend fun sendMessageToSession(
        session: PeerSession,
        message: TransportMessage,
        onLocalSent: suspend (String) -> Unit
    ): SendResult {
        if (!session.socket.isConnected || !session.handshakeCompleted) {
            return SendResult.Failed(message.id, "Not connected to peer")
        }
        if (message.text.isBlank()) {
            return SendResult.Failed(message.id, "Empty message")
        }

        val ackDeferred = CompletableDeferred<Boolean>()
        pendingAcks[message.id] = PendingAck(peerAddress = session.address, deferred = ackDeferred)

        val frame = JSONObject()
            .put("type", JSON_TYPE_MESSAGE)
            .put("id", message.id)
            .put("senderId", message.senderId)
            .put("senderName", message.senderName)
            .put("text", message.text)
            .put("ts", message.timestampMillis)
            .apply {
                if (!message.replyToMessageId.isNullOrBlank()) {
                    put("replyToId", message.replyToMessageId)
                    put("replyToSender", message.replyToSenderName.orEmpty())
                    put("replyToPreview", message.replyToPreviewText.orEmpty())
                    put("replyToIsImage", message.replyToIsImage)
                }
            }
            .toString()

        if (!sendJsonFrameToSession(session, frame)) {
            pendingAcks.remove(message.id)
            return SendResult.Failed(message.id, "Write failed (connection lost)")
        }

        onLocalSent(message.id)

        val ackReceived = withTimeoutOrNull(ACK_TIMEOUT_MS) {
            ackDeferred.await()
        } == true

        pendingAcks.remove(message.id)
        return if (ackReceived) {
            SendResult.Delivered(message.id)
        } else {
            val reason = if (sessions[session.address] == null) {
                "Disconnected before acknowledgement"
            } else {
                "Timed out waiting for acknowledgement"
            }
            SendResult.Failed(message.id, reason)
        }
    }

    override suspend fun sendImage(
        image: TransportImageMessage,
        onProgress: (TransferProgress) -> Unit,
        onLocalSent: suspend (String) -> Unit
    ): SendResult {
        val session = primaryVerifiedSession()
            ?: return SendResult.Failed(image.id, "Not connected to peer")
        return streamBinaryImageToSession(
            session = session,
            image = image,
            purpose = PURPOSE_CHAT,
            awaitAck = true,
            onProgress = onProgress,
            onLocalSent = onLocalSent
        )
    }

    override suspend fun sendMediaToPeer(
        peerNodeIdOrAddress: String,
        image: TransportImageMessage,
        onProgress: (TransferProgress) -> Unit,
        onLocalSent: suspend (String) -> Unit
    ): SendResult {
        val session = resolveSession(peerNodeIdOrAddress)
            ?: return SendResult.Failed(image.id, "Peer not directly connected (media requires direct link)")
        return streamBinaryImageToSession(
            session = session,
            image = image,
            purpose = PURPOSE_CHAT,
            awaitAck = true,
            onProgress = onProgress,
            onLocalSent = onLocalSent
        )
    }

    private suspend fun streamBinaryImageToSession(
        session: PeerSession,
        image: TransportImageMessage,
        purpose: String,
        awaitAck: Boolean,
        onProgress: (TransferProgress) -> Unit,
        onLocalSent: suspend (String) -> Unit
    ): SendResult = withContext(Dispatchers.IO) {
        if (!session.socket.isConnected || !session.handshakeCompleted) {
            return@withContext SendResult.Failed(image.id, "Not connected to peer")
        }

        val file = File(image.localPath)
        if (!file.exists() || file.length() <= 0L) {
            return@withContext SendResult.Failed(image.id, "Local image file missing")
        }
        val totalBytes = file.length()
        if (totalBytes > MAX_IMAGE_BYTES) {
            return@withContext SendResult.Failed(image.id, "Image exceeds 10 MB offline limit")
        }
        val totalChunks = ((totalBytes + CHUNK_SIZE_BYTES - 1) / CHUNK_SIZE_BYTES).toInt()

        cancelledOutboundTransfers.remove(image.id)
        val ackDeferred = if (awaitAck) {
            CompletableDeferred<Boolean>().also {
                pendingAcks[image.id] = PendingAck(peerAddress = session.address, deferred = it)
            }
        } else {
            null
        }

        val startFrame = JSONObject()
            .put("type", JSON_TYPE_IMG_START)
            .put("purpose", purpose)
            .put("id", image.id)
            .put("senderId", image.senderId)
            .put("senderName", image.senderName)
            .put("fileName", image.fileName)
            .put("mimeType", image.mimeType)
            .put("totalBytes", totalBytes)
            .put("totalChunks", totalChunks)
            .put("sha256", image.sha256)
            .put("ts", image.timestampMillis)
            .apply {
                if (!image.replyToMessageId.isNullOrBlank()) {
                    put("replyToId", image.replyToMessageId)
                    put("replyToSender", image.replyToSenderName.orEmpty())
                    put("replyToPreview", image.replyToPreviewText.orEmpty())
                    put("replyToIsImage", image.replyToIsImage)
                }
                if (!image.groupId.isNullOrBlank()) {
                    put("groupId", image.groupId)
                }
                if (image.durationMs != null && image.durationMs > 0L) {
                    put("durationMs", image.durationMs)
                }
            }
            .toString()

        if (!sendJsonFrameToSession(session, startFrame)) {
            pendingAcks.remove(image.id)
            return@withContext SendResult.Failed(image.id, "Failed to start image transfer")
        }

        try {
            var bytesSent = 0L
            var chunkIndex = 0
            val buffer = ByteArray(CHUNK_SIZE_BYTES)
            if (purpose == PURPOSE_CHAT) {
                updateProgress(image.id, 0L, totalBytes)
                onProgress(TransferProgress(image.id, 0L, totalBytes))
            }

            FileInputStream(file).use { input ->
                var read = input.read(buffer)
                while (read != -1) {
                    if (cancelledOutboundTransfers.remove(image.id)) {
                        pendingAcks.remove(image.id)
                        clearProgress(image.id)
                        return@withContext SendResult.Failed(image.id, "Transfer canceled")
                    }

                    val chunkPacket = buildChunkPacket(image.id, chunkIndex, totalChunks, buffer, read)
                    if (!sendTypedFrameToSession(session, FRAME_IMG_CHUNK, chunkPacket)) {
                        pendingAcks.remove(image.id)
                        clearProgress(image.id)
                        return@withContext SendResult.Failed(image.id, "Connection lost during transfer")
                    }

                    bytesSent += read.toLong()
                    chunkIndex += 1
                    if (purpose == PURPOSE_CHAT) {
                        val progress = TransferProgress(image.id, bytesSent, totalBytes)
                        updateProgress(image.id, bytesSent, totalBytes)
                        onProgress(progress)
                    }

                    read = input.read(buffer)
                }
            }

            val completeFrame = JSONObject()
                .put("type", JSON_TYPE_IMG_COMPLETE)
                .put("id", image.id)
                .toString()

            if (!sendJsonFrameToSession(session, completeFrame)) {
                pendingAcks.remove(image.id)
                clearProgress(image.id)
                return@withContext SendResult.Failed(image.id, "Connection lost finalizing transfer")
            }

            clearProgress(image.id)
            onLocalSent(image.id)

            if (ackDeferred == null) {
                return@withContext SendResult.Delivered(image.id)
            }

            val ackReceived = withTimeoutOrNull(IMAGE_ACK_TIMEOUT_MS) {
                ackDeferred.await()
            } == true

            pendingAcks.remove(image.id)
            if (ackReceived) {
                SendResult.Delivered(image.id)
            } else {
                val reason = if (sessions[session.address] == null) {
                    "Disconnected before verification"
                } else {
                    "Peer did not verify image receipt"
                }
                SendResult.Failed(image.id, reason)
            }
        } catch (e: IOException) {
            pendingAcks.remove(image.id)
            clearProgress(image.id)
            SendResult.Failed(image.id, "Error reading or sending image")
        }
    }

    private fun announceLocalAvatarToSession(session: PeerSession) {
        val avatar = localAvatarProvider?.invoke() ?: return
        scope.launch {
            sendJsonFrameToSession(
                session,
                JSONObject()
                    .put("type", JSON_TYPE_AVATAR_META)
                    .put("displayName", avatar.senderName)
                    .put("sha256", avatar.sha256)
                    .put("sizeBytes", avatar.sizeBytes)
                    .toString()
            )
        }
    }

    private fun buildChunkPacket(
        transferId: String,
        chunkIndex: Int,
        totalChunks: Int,
        buffer: ByteArray,
        size: Int
    ): ByteArray {
        val baos = ByteArrayOutputStream(transferId.length + 16 + size)
        val out = DataOutputStream(baos)
        out.writeUTF(transferId)
        out.writeInt(chunkIndex)
        out.writeInt(totalChunks)
        out.writeInt(size)
        out.write(buffer, 0, size)
        out.flush()
        return baos.toByteArray()
    }

    private fun sendAck(session: PeerSession, messageId: String) {
        sendJsonFrameToSession(
            session,
            JSONObject()
                .put("type", JSON_TYPE_ACK)
                .put("id", messageId)
                .toString()
        )
    }

    private fun sendJsonFrameToSession(session: PeerSession, json: String): Boolean {
        return sendTypedFrameToSession(session, FRAME_JSON, json.toByteArray(StandardCharsets.UTF_8))
    }

    private fun sendTypedFrameToSession(session: PeerSession, frameType: Int, payload: ByteArray): Boolean {
        return synchronized(session.writeLock) {
            try {
                session.dataOut.writeByte(frameType)
                session.dataOut.writeInt(payload.size)
                session.dataOut.write(payload)
                session.dataOut.flush()
                true
            } catch (e: IOException) {
                false
            }
        }
    }

    private fun abortIncomingTransfer(id: String) {
        val transfer = incomingTransfers.remove(id) ?: return
        runCatching { transfer.outputStream.close() }
        imageStorage.deleteTempFile(id)
    }

    private fun updateProgress(messageId: String, transferred: Long, total: Long) {
        _transferProgress.update { current ->
            current + (messageId to TransferProgress(messageId, transferred, total))
        }
    }

    private fun clearProgress(messageId: String) {
        _transferProgress.update { current ->
            if (current.containsKey(messageId)) current - messageId else current
        }
    }

    override fun disconnect() {
        connectJobs.values.forEach { it.cancel() }
        connectJobs.clear()
        connectingAddresses.clear()
        closeAllSessions(
            nextState = PeerConnectionState.DISCONNECTED,
            message = "Disconnected."
        )
    }

    override fun disconnectPeer(peerId: String) {
        val address = nodeToAddress[peerId] ?: peerId
        connectJobs.remove(address)?.cancel()
        connectingAddresses.remove(address)
        closeSession(
            address = address,
            nextState = PeerConnectionState.DISCONNECTED,
            message = null
        )
    }

    private fun closeAllSessions(nextState: PeerConnectionState, message: String?) {
        val addresses = sessions.keys.toList()
        addresses.forEach { addr ->
            closeSession(addr, nextState = nextState, message = null)
        }
        _transferProgress.value = emptyMap()
        publishSessionStatus(fallbackState = nextState, message = message)
    }

    private fun closeSession(
        address: String,
        nextState: PeerConnectionState?,
        message: String?
    ) {
        val session = sessions.remove(address) ?: return
        if (nodeToAddress[session.nodeId] == address) {
            nodeToAddress.remove(session.nodeId)
        }
        session.handshakeJob?.cancel()
        session.handshakeJob = null
        session.handshakeCompleted = false
        session.readerJob?.cancel()
        session.readerJob = null
        runCatching { session.socket.close() }

        // Only abort incoming transfers originating from this peer
        val peerTransferIds = incomingTransfers.values
            .filter { it.senderId == address }
            .map { it.id }
        peerTransferIds.forEach {
            abortIncomingTransfer(it)
            clearProgress(it)
        }

        // Only fail pending ACKs belonging to this peer
        val iterator = pendingAcks.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.peerAddress == address) {
                entry.value.deferred.complete(false)
                iterator.remove()
            }
        }

        publishSessionStatus(
            fallbackState = nextState ?: PeerConnectionState.DISCONNECTED,
            message = message ?: "${session.peer.name} disconnected."
        )
    }

    private fun resolveSession(peerIdOrAddress: String): PeerSession? {
        sessions[peerIdOrAddress]?.let { return it }
        val mappedAddr = nodeToAddress[peerIdOrAddress]
        if (mappedAddr != null) {
            sessions[mappedAddr]?.let { return it }
        }
        return null
    }

    private fun primaryVerifiedSession(): PeerSession? =
        sessions.values.firstOrNull { it.handshakeCompleted && it.socket.isConnected }

    private fun currentVerifiedPeers(): List<DiscoveredPeer> =
        sessions.values
            .filter { it.handshakeCompleted }
            .map { it.peer.copy(state = PeerConnectionState.CONNECTED) }
            .sortedBy { it.name.lowercase() }

    private fun currentConnectingAddresses(): Set<String> =
        (connectingAddresses + sessions.values.filter { !it.handshakeCompleted }.map { it.address }).toSet()

    private fun connectedSummary(peers: List<DiscoveredPeer>): String = when (peers.size) {
        0 -> "Ready. Listen or scan for nearby phones."
        1 -> "Connected directly to ${peers.first().name}"
        else -> "Connected to ${peers.size} peers"
    }

    private fun publishSessionStatus(
        fallbackState: PeerConnectionState = PeerConnectionState.DISCONNECTED,
        message: String? = null
    ) {
        val verified = currentVerifiedPeers()
        val connecting = currentConnectingAddresses()
        val connectedAddrs = verified.map { it.address }.toSet()
        _status.update { current ->
            val updatedPeers = current.discoveredPeers.map { peer ->
                if (peer.address in connectedAddrs) {
                    peer.copy(state = PeerConnectionState.CONNECTED)
                } else if (peer.state == PeerConnectionState.CONNECTED) {
                    peer.copy(state = PeerConnectionState.AVAILABLE)
                } else {
                    peer
                }
            }
            val nextState = when {
                verified.isNotEmpty() -> PeerConnectionState.CONNECTED
                connecting.isNotEmpty() -> PeerConnectionState.CONNECTING
                fallbackState == PeerConnectionState.DISCONNECTED && updatedPeers.isNotEmpty() ->
                    PeerConnectionState.AVAILABLE
                else -> fallbackState
            }
            current.copy(
                state = nextState,
                connectedPeer = verified.firstOrNull(),
                connectedPeers = verified,
                connectingPeerAddresses = connecting,
                discoveredPeers = updatedPeers,
                statusMessage = message ?: connectedSummary(verified)
            )
        }
    }

    private fun addOrUpdatePeer(peer: DiscoveredPeer) {
        _status.update { current ->
            val existingIndex = current.discoveredPeers.indexOfFirst { it.address == peer.address }
            val updatedList = if (existingIndex >= 0) {
                current.discoveredPeers.toMutableList().apply { set(existingIndex, peer) }
            } else {
                current.discoveredPeers + peer
            }
            current.copy(
                discoveredPeers = updatedList.sortedWith(
                    compareByDescending<DiscoveredPeer> { it.state == PeerConnectionState.CONNECTED }
                        .thenByDescending { it.isBonded }
                        .thenBy { it.name.lowercase() }
                )
            )
        }
    }

    companion object {
        private const val SERVICE_NAME = "CharcoalOfflineChat"
        private val SERVICE_UUID: UUID = UUID.fromString("7b6f2a30-4c91-4d2e-9a1f-8f4d9c2b10a1")
        private const val MAX_CONCURRENT_PEERS = 7

        private const val FRAME_JSON = 0x01
        private const val FRAME_IMG_CHUNK = 0x02

        private const val PURPOSE_CHAT = "chat"
        private const val PURPOSE_AVATAR = "avatar"

        private const val JSON_TYPE_HELLO = "hello"
        private const val JSON_TYPE_HELLO_ACK = "hello_ack"
        private const val PROTOCOL_VERSION = 1
        private const val HANDSHAKE_TIMEOUT_MS = 5_000L
        private const val DISCOVERY_TIMEOUT_MS = 20_000L

        private const val JSON_TYPE_MESH_ENVELOPE = "mesh_env"
        private const val JSON_TYPE_MESSAGE = "msg"
        private const val JSON_TYPE_ACK = "ack"
        private const val JSON_TYPE_REACTION = "reaction"
        private const val JSON_TYPE_AVATAR_META = "avatar_meta"
        private const val JSON_TYPE_AVATAR_REQUEST = "avatar_request"
        private const val JSON_TYPE_IMG_START = "img_start"
        private const val JSON_TYPE_IMG_COMPLETE = "img_complete"
        private const val JSON_TYPE_IMG_CANCEL = "img_cancel"

        private const val CHUNK_SIZE_BYTES = 16 * 1024
        private const val MAX_IMAGE_BYTES = 10L * 1024L * 1024L
        private const val MAX_FRAME_BYTES = 2 * 1024 * 1024
        private const val ACK_TIMEOUT_MS = 8_000L
        private const val IMAGE_ACK_TIMEOUT_MS = 25_000L
    }
}
