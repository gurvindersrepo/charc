package com.campus.charcoal.data.transport.wifi

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import com.campus.charcoal.data.mesh.MeshEnvelope
import com.campus.charcoal.data.storage.ImageStorageHelper
import com.campus.charcoal.data.transport.IncomingPersistResult
import com.campus.charcoal.data.transport.PeerConnectionState
import com.campus.charcoal.data.transport.SendResult
import com.campus.charcoal.data.transport.TransferProgress
import com.campus.charcoal.data.transport.TransportImageMessage
import com.campus.charcoal.data.transport.TransportMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Offline Wi-Fi Direct (Wi-Fi P2P) transport using local TCP sockets and Charcoal's shared
 * length-prefixed binary framing ([WifiFrameCodec]) and `hello`/`hello_ack` handshake.
 *
 * Design notes:
 * - Never trusts Wi-Fi device name or IP address as permanent peer identity; always verifies
 *   stable `nodeId` via handshake.
 * - Reuses the exact same JSON (`mesh_env`, `msg`, `ack`, `img_start`, `img_complete`, `img_cancel`)
 *   and 16 KB binary chunk format as Bluetooth RFCOMM.
 * - Supports reliable communication within a single Wi-Fi P2P group (Group Owner <-> Client(s)).
 *   Multi-group routing requires bridging through a node that also holds a Bluetooth RFCOMM link
 *   (or alternating P2P groups), since Android limits a radio to one active P2P group at a time.
 */
class WifiDirectTransport(
    context: Context,
    private val imageStorage: ImageStorageHelper
) {
    private val appContext = context.applicationContext
    private val manager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(
        WifiDirectStatus(
            isSupported = manager != null,
            statusMessage = if (manager != null) "Wi-Fi Direct ready" else "Wi-Fi Direct not supported on this device"
        )
    )
    val status: StateFlow<WifiDirectStatus> = _status.asStateFlow()

    @Volatile private var localNodeIdProvider: () -> String = { "node-unknown" }
    @Volatile private var localDisplayNameProvider: () -> String = { "Charcoal peer" }
    @Volatile private var relayEnabledProvider: () -> Boolean = { true }
    @Volatile private var incomingMeshEnvelopeHandler: (suspend (MeshEnvelope, String) -> Unit)? = null
    @Volatile private var incomingMessageHandler: (suspend (TransportMessage) -> IncomingPersistResult)? = null
    @Volatile private var incomingImageHandler: (suspend (TransportImageMessage) -> IncomingPersistResult)? = null
    @Volatile private var onPeerVerifiedHandler: (suspend (String, String, String, Boolean) -> Unit)? = null
    @Volatile private var onPeerDisconnectedHandler: ((String) -> Unit)? = null

    private class TcpSession(
        val socket: Socket,
        val out: DataOutputStream,
        val writeLock: Any = Any(),
        @Volatile var nodeId: String = "",
        @Volatile var displayName: String = "Wi-Fi peer",
        @Volatile var relayCapable: Boolean = false,
        @Volatile var handshakeCompleted: Boolean = false,
        @Volatile var readerJob: Job? = null,
        @Volatile var handshakeJob: Job? = null
    )

    private val sessionsByNodeId = ConcurrentHashMap<String, TcpSession>()
    private val allSessions = ConcurrentHashMap.newKeySet<TcpSession>()
    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val incomingTransfers = ConcurrentHashMap<String, IncomingMediaTransfer>()

    private data class IncomingMediaTransfer(
        val id: String,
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
        val groupId: String? = null,
        val durationMs: Long? = null,
        var receivedChunks: Int = 0,
        var receivedBytes: Long = 0L,
        var lastChunkIndex: Int = -1
    )

    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var clientJob: Job? = null
    private var discoveryTimeoutJob: Job? = null
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            val mgr = manager ?: return
            val ch = channel ?: return
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val enabled = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    _status.update {
                        it.copy(
                            isEnabled = enabled,
                            statusMessage = if (enabled) it.statusMessage else "Turn on Wi-Fi to use Wi-Fi Direct"
                        )
                    }
                    if (!enabled) {
                        closeTcpLayer("Wi-Fi turned off")
                    }
                }

                WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION -> {
                    val discoveryState = intent.getIntExtra(WifiP2pManager.EXTRA_DISCOVERY_STATE, -1)
                    val activelyDiscovering = discoveryState == WifiP2pManager.WIFI_P2P_DISCOVERY_STARTED
                    if (!activelyDiscovering) {
                        discoveryTimeoutJob?.cancel()
                        discoveryTimeoutJob = null
                    }
                    _status.update { current ->
                        val nextState = when {
                            sessionsByNodeId.isNotEmpty() -> PeerConnectionState.CONNECTED
                            current.state == PeerConnectionState.CONNECTING -> PeerConnectionState.CONNECTING
                            activelyDiscovering -> PeerConnectionState.SEARCHING
                            current.peers.isNotEmpty() -> PeerConnectionState.AVAILABLE
                            else -> PeerConnectionState.DISCONNECTED
                        }
                        current.copy(
                            isDiscovering = activelyDiscovering,
                            state = nextState,
                            statusMessage = when {
                                sessionsByNodeId.isNotEmpty() -> current.statusMessage
                                activelyDiscovering -> "Scanning for nearby Wi-Fi Direct devices…"
                                current.peers.isNotEmpty() -> "Tap a device to connect via Wi-Fi Direct"
                                else -> "Scan finished — no Wi-Fi Direct devices found yet"
                            }
                        )
                    }
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (!WifiDirectPermissions.hasAllPermissions(appContext)) return
                    mgr.requestPeers(ch) { peerList ->
                        val mapped = peerList.deviceList.map { device ->
                            WifiDirectPeer(
                                deviceAddress = device.deviceAddress.orEmpty(),
                                deviceName = device.deviceName.orEmpty().ifBlank { "Wi-Fi peer" },
                                status = when (device.status) {
                                    WifiP2pDevice.CONNECTED -> PeerConnectionState.CONNECTED
                                    WifiP2pDevice.INVITED -> PeerConnectionState.CONNECTING
                                    WifiP2pDevice.FAILED -> PeerConnectionState.ERROR
                                    else -> PeerConnectionState.AVAILABLE
                                }
                            )
                        }.sortedBy { it.deviceName.lowercase() }
                        _status.update { it.copy(peers = mapped) }
                    }
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val p2pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_INFO, WifiP2pInfo::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    }
                    when {
                        p2pInfo != null && p2pInfo.groupFormed -> {
                            mgr.requestConnectionInfo(ch) { info ->
                                if (info != null && info.groupFormed) {
                                    handleConnectionInfo(info)
                                } else {
                                    handleConnectionInfo(p2pInfo)
                                }
                            }
                        }
                        p2pInfo != null && !p2pInfo.groupFormed -> {
                            closeTcpLayer("Wi-Fi Direct disconnected")
                        }
                        else -> {
                            mgr.requestConnectionInfo(ch) { info ->
                                if (info != null && info.groupFormed) {
                                    handleConnectionInfo(info)
                                } else {
                                    closeTcpLayer("Wi-Fi Direct disconnected")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun setLocalNodeIdProvider(provider: () -> String) { localNodeIdProvider = provider }
    fun setLocalDisplayNameProvider(provider: () -> String) { localDisplayNameProvider = provider }
    fun setRelayEnabledProvider(provider: () -> Boolean) { relayEnabledProvider = provider }
    fun setIncomingMeshEnvelopeHandler(handler: suspend (MeshEnvelope, String) -> Unit) { incomingMeshEnvelopeHandler = handler }
    fun setIncomingMessageHandler(handler: suspend (TransportMessage) -> IncomingPersistResult) { incomingMessageHandler = handler }
    fun setIncomingImageHandler(handler: suspend (TransportImageMessage) -> IncomingPersistResult) { incomingImageHandler = handler }
    fun setOnPeerVerifiedHandler(handler: suspend (String, String, String, Boolean) -> Unit) { onPeerVerifiedHandler = handler }
    fun setOnPeerDisconnectedHandler(handler: (String) -> Unit) { onPeerDisconnectedHandler = handler }

    fun initialize() {
        val mgr = manager ?: return
        if (channel == null) {
            channel = mgr.initialize(appContext, appContext.mainLooper) {
                _status.update { it.copy(statusMessage = "Wi-Fi Direct channel disconnected") }
            }
        }
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_DISCOVERY_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
            receiverRegistered = true
        }
    }

    @SuppressLint("MissingPermission")
    fun startDiscovery() {
        val mgr = manager ?: run {
            _status.update { it.copy(isSupported = false, statusMessage = "Wi-Fi Direct not supported") }
            return
        }
        if (!WifiDirectPermissions.hasAllPermissions(appContext)) {
            _status.update {
                it.copy(
                    state = PeerConnectionState.ERROR,
                    statusMessage = "Grant Nearby Wi-Fi / Location permission to scan"
                )
            }
            return
        }
        initialize()
        val ch = channel ?: return
        _status.update {
            it.copy(
                isDiscovering = true,
                state = if (sessionsByNodeId.isNotEmpty()) PeerConnectionState.CONNECTED else PeerConnectionState.SEARCHING,
                statusMessage = "Scanning for Wi-Fi Direct peers…"
            )
        }
        mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                discoveryTimeoutJob?.cancel()
                discoveryTimeoutJob = scope.launch {
                    delay(DISCOVERY_TIMEOUT_MS)
                    if (_status.value.isDiscovering) {
                        stopDiscovery()
                    }
                }
                _status.update {
                    it.copy(
                        isDiscovering = true,
                        state = if (sessionsByNodeId.isNotEmpty()) PeerConnectionState.CONNECTED else PeerConnectionState.SEARCHING,
                        statusMessage = "Scanning for nearby Wi-Fi Direct devices…"
                    )
                }
            }

            override fun onFailure(reason: Int) {
                discoveryTimeoutJob?.cancel()
                discoveryTimeoutJob = null
                val msg = when (reason) {
                    WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct unsupported on this device"
                    WifiP2pManager.BUSY -> "Wi-Fi Direct busy — wait 2 seconds and retry"
                    else -> "Wi-Fi Direct scan failed (code $reason)"
                }
                _status.update {
                    it.copy(
                        isDiscovering = false,
                        state = if (sessionsByNodeId.isNotEmpty()) PeerConnectionState.CONNECTED else PeerConnectionState.ERROR,
                        statusMessage = msg
                    )
                }
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun stopDiscovery() {
        discoveryTimeoutJob?.cancel()
        discoveryTimeoutJob = null
        val mgr = manager ?: return
        val ch = channel ?: return
        mgr.stopPeerDiscovery(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _status.update { current ->
                    current.copy(
                        isDiscovering = false,
                        state = when {
                            sessionsByNodeId.isNotEmpty() -> PeerConnectionState.CONNECTED
                            current.peers.isNotEmpty() -> PeerConnectionState.AVAILABLE
                            else -> PeerConnectionState.DISCONNECTED
                        },
                        statusMessage = if (sessionsByNodeId.isNotEmpty()) current.statusMessage else "Wi-Fi Direct scan stopped"
                    )
                }
            }

            override fun onFailure(reason: Int) {
                _status.update { it.copy(isDiscovering = false) }
            }
        })
    }

    @SuppressLint("MissingPermission")
    fun connect(deviceAddress: String) {
        val mgr = manager ?: return
        if (!WifiDirectPermissions.hasAllPermissions(appContext)) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Missing Wi-Fi Direct permission") }
            return
        }
        initialize()
        val ch = channel ?: return
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            wps.setup = WpsInfo.PBC
        }
        _status.update {
            it.copy(
                state = PeerConnectionState.CONNECTING,
                statusMessage = "Requesting Wi-Fi Direct connection…"
            )
        }
        mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                _status.update { it.copy(statusMessage = "Invitation sent — accept on other phone") }
            }

            override fun onFailure(reason: Int) {
                _status.update {
                    it.copy(
                        state = PeerConnectionState.ERROR,
                        statusMessage = "Wi-Fi Direct connect failed (code $reason)"
                    )
                }
            }
        })
    }

    fun disconnect() {
        val mgr = manager
        val ch = channel
        if (mgr != null && ch != null) {
            runCatching { mgr.cancelConnect(ch, null) }
            runCatching { mgr.removeGroup(ch, null) }
        }
        closeTcpLayer("Wi-Fi Direct disconnected")
    }

    fun isConnectedToNode(nodeId: String): Boolean =
        sessionsByNodeId[nodeId]?.handshakeCompleted == true

    suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean =
        withContext(Dispatchers.IO) {
            val session = sessionsByNodeId[peerNodeId] ?: return@withContext false
            if (!session.handshakeCompleted || session.socket.isClosed) return@withContext false
            val frame = JSONObject()
                .put("type", JSON_TYPE_MESH_ENVELOPE)
                .put("env", envelope.toJsonString())
                .toString()
            sendJson(session, frame)
        }

    suspend fun sendMediaToPeer(
        peerNodeId: String,
        image: TransportImageMessage,
        onProgress: (TransferProgress) -> Unit = {},
        onLocalSent: suspend (String) -> Unit = {}
    ): SendResult = withContext(Dispatchers.IO) {
        val session = sessionsByNodeId[peerNodeId]
            ?: return@withContext SendResult.Failed(image.id, "Peer not connected over Wi-Fi Direct")
        val file = File(image.localPath)
        if (!file.exists() || file.length() <= 0L) {
            return@withContext SendResult.Failed(image.id, "Local media file missing")
        }
        val totalBytes = file.length()
        val totalChunks = ((totalBytes + CHUNK_SIZE_BYTES - 1) / CHUNK_SIZE_BYTES).toInt()
        val ackDeferred = CompletableDeferred<Boolean>()
        pendingAcks[image.id] = ackDeferred

        val startFrame = JSONObject()
            .put("type", JSON_TYPE_IMG_START)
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
                if (!image.groupId.isNullOrBlank()) put("groupId", image.groupId)
                if (image.durationMs != null && image.durationMs > 0L) put("durationMs", image.durationMs)
            }
            .toString()

        if (!sendJson(session, startFrame)) {
            pendingAcks.remove(image.id)
            return@withContext SendResult.Failed(image.id, "Wi-Fi Direct write failed")
        }

        try {
            var bytesSent = 0L
            var chunkIndex = 0
            val buffer = ByteArray(CHUNK_SIZE_BYTES)
            FileInputStream(file).use { input ->
                var read = input.read(buffer)
                while (read != -1) {
                    val packet = ByteArrayOutputStream(image.id.length + 16 + read).apply {
                        val dos = DataOutputStream(this)
                        dos.writeUTF(image.id)
                        dos.writeInt(chunkIndex)
                        dos.writeInt(totalChunks)
                        dos.writeInt(read)
                        dos.write(buffer, 0, read)
                        dos.flush()
                    }.toByteArray()
                    if (!sendTypedFrame(session, WifiFrameCodec.FRAME_IMG_CHUNK, packet)) {
                        pendingAcks.remove(image.id)
                        return@withContext SendResult.Failed(image.id, "Wi-Fi Direct stream interrupted")
                    }
                    bytesSent += read.toLong()
                    chunkIndex += 1
                    onProgress(TransferProgress(image.id, bytesSent, totalBytes))
                    read = input.read(buffer)
                }
            }
            val completeSent = sendJson(
                session,
                JSONObject().put("type", JSON_TYPE_IMG_COMPLETE).put("id", image.id).toString()
            )
            if (!completeSent) {
                pendingAcks.remove(image.id)
                return@withContext SendResult.Failed(image.id, "Wi-Fi Direct write failed finalizing transfer")
            }
            onLocalSent(image.id)
            val acked = withTimeoutOrNull(MEDIA_ACK_TIMEOUT_MS) { ackDeferred.await() } == true
            pendingAcks.remove(image.id)
            if (acked) SendResult.Delivered(image.id)
            else SendResult.Failed(image.id, "Timed out waiting for Wi-Fi Direct ACK")
        } catch (_: IOException) {
            pendingAcks.remove(image.id)
            SendResult.Failed(image.id, "Wi-Fi Direct I/O error")
        }
    }

    private fun handleConnectionInfo(info: WifiP2pInfo) {
        if (!info.groupFormed) return
        val goAddr = info.groupOwnerAddress?.hostAddress
        if (info.isGroupOwner) {
            _status.update {
                it.copy(
                    role = WifiDirectRole.GROUP_OWNER,
                    groupOwnerAddress = goAddr,
                    state = PeerConnectionState.CONNECTING,
                    statusMessage = "Group Owner ready · waiting for TCP handshake"
                )
            }
            startTcpServer()
        } else if (!goAddr.isNullOrBlank()) {
            _status.update {
                it.copy(
                    role = WifiDirectRole.GROUP_CLIENT,
                    groupOwnerAddress = goAddr,
                    state = PeerConnectionState.CONNECTING,
                    statusMessage = "Connecting TCP to Group Owner…"
                )
            }
            startTcpClient(goAddr)
        }
    }

    private fun startTcpServer() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch {
            var localServer: ServerSocket? = null
            try {
                localServer = ServerSocket(TCP_PORT)
                serverSocket = localServer
                while (true) {
                    val socket = localServer.accept() ?: break
                    attachSocket(socket)
                }
            } catch (_: IOException) {
                // Server closed
            } finally {
                runCatching { localServer?.close() }
                if (serverSocket === localServer) serverSocket = null
            }
        }
    }

    private fun startTcpClient(host: String) {
        clientJob?.cancel()
        clientJob = scope.launch {
            repeat(MAX_CONNECT_RETRIES) { attempt ->
                var socket: Socket? = null
                try {
                    socket = Socket()
                    socket.connect(InetSocketAddress(host, TCP_PORT), CONNECT_TIMEOUT_MS)
                    attachSocket(socket)
                    return@launch
                } catch (_: IOException) {
                    runCatching { socket?.close() }
                    if (attempt < MAX_CONNECT_RETRIES - 1) {
                        delay(RETRY_DELAY_MS)
                    }
                }
            }
            _status.update {
                it.copy(
                    state = PeerConnectionState.ERROR,
                    statusMessage = "Could not open TCP link to Group Owner"
                )
            }
        }
    }

    private fun attachSocket(socket: Socket) {
        val session = TcpSession(
            socket = socket,
            out = DataOutputStream(socket.getOutputStream())
        )
        allSessions.add(session)

        sendJson(
            session,
            JSONObject()
                .put("type", JSON_TYPE_HELLO)
                .put("protocol", PROTOCOL_VERSION)
                .put("name", localDisplayNameProvider())
                .put("nodeId", localNodeIdProvider())
                .put("relayEnabled", relayEnabledProvider())
                .toString()
        )

        session.handshakeJob = scope.launch {
            delay(HANDSHAKE_TIMEOUT_MS)
            if (!session.handshakeCompleted) {
                closeSession(session, "Wi-Fi Direct handshake timed out")
            }
        }

        session.readerJob = scope.launch {
            try {
                val input = DataInputStream(socket.getInputStream())
                while (true) {
                    val frame = WifiFrameCodec.readFrame(input) ?: break
                    when (frame.frameType) {
                        WifiFrameCodec.FRAME_JSON -> {
                            handleJsonFrame(String(frame.payload, StandardCharsets.UTF_8), session)
                        }
                        WifiFrameCodec.FRAME_IMG_CHUNK -> {
                            handleBinaryChunk(frame.payload)
                        }
                    }
                }
            } catch (_: IOException) {
                // Socket lost
            } finally {
                closeSession(session, "Wi-Fi Direct peer disconnected")
            }
        }
    }

    private suspend fun handleJsonFrame(raw: String, session: TcpSession) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (json.optString("type")) {
            JSON_TYPE_HELLO, JSON_TYPE_HELLO_ACK -> {
                if (json.optInt("protocol", 0) != PROTOCOL_VERSION) {
                    closeSession(session, "Incompatible Charcoal protocol version")
                    return
                }
                val remoteNodeId = json.optString("nodeId").takeIf { it.isNotBlank() } ?: return
                val remoteName = json.optString("name").ifBlank { "Wi-Fi peer" }
                val remoteRelay = json.optBoolean("relayEnabled", false)

                // Deduplicate by stable nodeId (never trust IP or Wi-Fi device name alone)
                val existing = sessionsByNodeId[remoteNodeId]
                if (existing != null && existing !== session && existing.handshakeCompleted) {
                    closeSession(session, null)
                    return
                }

                session.nodeId = remoteNodeId
                session.displayName = remoteName
                session.relayCapable = remoteRelay
                sessionsByNodeId[remoteNodeId] = session

                if (json.optString("type") == JSON_TYPE_HELLO) {
                    sendJson(
                        session,
                        JSONObject()
                            .put("type", JSON_TYPE_HELLO_ACK)
                            .put("protocol", PROTOCOL_VERSION)
                            .put("name", localDisplayNameProvider())
                            .put("nodeId", localNodeIdProvider())
                            .put("relayEnabled", relayEnabledProvider())
                            .toString()
                    )
                }

                if (!session.handshakeCompleted) {
                    session.handshakeCompleted = true
                    session.handshakeJob?.cancel()
                    val peer = WifiDirectPeer(
                        deviceAddress = session.socket.inetAddress?.hostAddress.orEmpty(),
                        deviceName = remoteName,
                        status = PeerConnectionState.CONNECTED,
                        verifiedNodeId = remoteNodeId
                    )
                    _status.update {
                        it.copy(
                            state = PeerConnectionState.CONNECTED,
                            connectedPeer = peer,
                            connectedNodeId = remoteNodeId,
                            connectedNodeIds = currentConnectedNodeIds(),
                            statusMessage = "Connected via Wi-Fi Direct to $remoteName"
                        )
                    }
                    scope.launch {
                        onPeerVerifiedHandler?.invoke(remoteNodeId, "wifi:$remoteNodeId", remoteName, remoteRelay)
                    }
                }
            }

            JSON_TYPE_MESH_ENVELOPE -> {
                if (!session.handshakeCompleted) return
                val env = MeshEnvelope.fromJsonString(json.optString("env")) ?: return
                incomingMeshEnvelopeHandler?.invoke(env, session.nodeId)
            }

            JSON_TYPE_ACK -> {
                val id = json.optString("id")
                if (id.isNotBlank()) pendingAcks.remove(id)?.complete(true)
            }

            JSON_TYPE_MESSAGE -> {
                if (!session.handshakeCompleted) return
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                val text = json.optString("text").takeIf { it.isNotBlank() } ?: return
                val msg = TransportMessage(
                    id = id,
                    senderId = session.nodeId,
                    senderName = json.optString("senderName").ifBlank { session.displayName },
                    text = text,
                    timestampMillis = json.optLong("ts", System.currentTimeMillis())
                )
                val res = incomingMessageHandler?.invoke(msg) ?: IncomingPersistResult.FAILED
                if (res == IncomingPersistResult.PERSISTED || res == IncomingPersistResult.DUPLICATE_EXISTS) {
                    sendJson(session, JSONObject().put("type", JSON_TYPE_ACK).put("id", id).toString())
                }
            }

            JSON_TYPE_IMG_START -> {
                if (!session.handshakeCompleted) return
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                val totalBytes = json.optLong("totalBytes", -1L)
                val totalChunks = json.optInt("totalChunks", -1)
                val sha256 = json.optString("sha256").takeIf { it.isNotBlank() } ?: return
                if (totalBytes <= 0L || totalBytes > MAX_MEDIA_BYTES || totalChunks <= 0) return
                abortIncomingTransfer(id)
                val temp = imageStorage.tempFileFor(id)
                val stream = runCatching { FileOutputStream(temp, false) }.getOrNull() ?: return
                incomingTransfers[id] = IncomingMediaTransfer(
                    id = id,
                    senderId = session.nodeId,
                    senderName = json.optString("senderName").ifBlank { session.displayName },
                    fileName = json.optString("fileName").ifBlank { "$id.bin" },
                    mimeType = json.optString("mimeType").ifBlank { "application/octet-stream" },
                    totalBytes = totalBytes,
                    totalChunks = totalChunks,
                    expectedSha256 = sha256,
                    timestampMillis = json.optLong("ts", System.currentTimeMillis()),
                    tempFile = temp,
                    outputStream = stream,
                    groupId = json.optString("groupId").takeIf { it.isNotBlank() },
                    durationMs = if (json.has("durationMs")) json.optLong("durationMs") else null
                )
            }

            JSON_TYPE_IMG_COMPLETE -> {
                if (!session.handshakeCompleted) return
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                val transfer = incomingTransfers.remove(id) ?: return
                runCatching {
                    transfer.outputStream.flush()
                    transfer.outputStream.close()
                }
                if (transfer.receivedChunks != transfer.totalChunks || transfer.receivedBytes != transfer.totalBytes) {
                    imageStorage.deleteTempFile(id)
                    return
                }
                val verified = imageStorage.verifyAndCommitTempFile(
                    transferId = id,
                    expectedSha256 = transfer.expectedSha256,
                    mimeType = transfer.mimeType
                ) ?: return
                val imgMsg = TransportImageMessage(
                    id = transfer.id,
                    senderId = transfer.senderId,
                    senderName = transfer.senderName,
                    localPath = verified.localPath,
                    fileName = verified.fileName,
                    mimeType = verified.mimeType,
                    sizeBytes = verified.sizeBytes,
                    sha256 = verified.sha256,
                    timestampMillis = transfer.timestampMillis,
                    groupId = transfer.groupId,
                    durationMs = transfer.durationMs
                )
                val res = incomingImageHandler?.invoke(imgMsg) ?: IncomingPersistResult.FAILED
                if (res == IncomingPersistResult.PERSISTED || res == IncomingPersistResult.DUPLICATE_EXISTS) {
                    sendJson(session, JSONObject().put("type", JSON_TYPE_ACK).put("id", id).toString())
                }
            }

            JSON_TYPE_IMG_CANCEL -> {
                if (!session.handshakeCompleted) return
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                abortIncomingTransfer(id)
            }
        }
    }

    private fun handleBinaryChunk(payload: ByteArray) {
        val input = DataInputStream(ByteArrayInputStream(payload))
        val id = runCatching { input.readUTF() }.getOrNull() ?: return
        val chunkIndex = runCatching { input.readInt() }.getOrNull() ?: return
        val totalChunks = runCatching { input.readInt() }.getOrNull() ?: return
        val chunkSize = runCatching { input.readInt() }.getOrNull() ?: return
        val transfer = incomingTransfers[id] ?: return
        if (totalChunks != transfer.totalChunks || chunkSize <= 0 || chunkSize > CHUNK_SIZE_BYTES * 2) return
        if (chunkIndex != transfer.lastChunkIndex + 1) return
        val bytes = ByteArray(chunkSize)
        runCatching {
            input.readFully(bytes)
            transfer.outputStream.write(bytes)
            transfer.lastChunkIndex = chunkIndex
            transfer.receivedChunks += 1
            transfer.receivedBytes += chunkSize.toLong()
        }
    }

    private fun sendJson(session: TcpSession, json: String): Boolean =
        sendTypedFrame(session, WifiFrameCodec.FRAME_JSON, json.toByteArray(StandardCharsets.UTF_8))

    private fun sendTypedFrame(session: TcpSession, frameType: Int, payload: ByteArray): Boolean =
        synchronized(session.writeLock) {
            try {
                WifiFrameCodec.writeFrame(session.out, frameType, payload)
                true
            } catch (_: IOException) {
                false
            }
        }

    private fun abortIncomingTransfer(id: String) {
        val transfer = incomingTransfers.remove(id) ?: return
        runCatching { transfer.outputStream.close() }
        imageStorage.deleteTempFile(id)
    }

    private fun closeSession(session: TcpSession, message: String?) {
        allSessions.remove(session)
        if (session.nodeId.isNotBlank() && sessionsByNodeId[session.nodeId] === session) {
            sessionsByNodeId.remove(session.nodeId)
            val peerTransferIds = incomingTransfers.values
                .filter { it.senderId == session.nodeId }
                .map { it.id }
            peerTransferIds.forEach { abortIncomingTransfer(it) }
            onPeerDisconnectedHandler?.invoke(session.nodeId)
        }
        session.handshakeJob?.cancel()
        session.readerJob?.cancel()
        runCatching { session.socket.close() }
        val remaining = sessionsByNodeId.values.firstOrNull { it.handshakeCompleted }
        val connectedIds = currentConnectedNodeIds()
        if (remaining == null && message != null) {
            _status.update {
                it.copy(
                    state = PeerConnectionState.DISCONNECTED,
                    connectedPeer = null,
                    connectedNodeId = null,
                    connectedNodeIds = emptySet(),
                    statusMessage = message
                )
            }
        } else if (remaining != null) {
            val remainingPeer = WifiDirectPeer(
                deviceAddress = remaining.socket.inetAddress?.hostAddress.orEmpty(),
                deviceName = remaining.displayName,
                status = PeerConnectionState.CONNECTED,
                verifiedNodeId = remaining.nodeId
            )
            _status.update {
                it.copy(
                    state = PeerConnectionState.CONNECTED,
                    connectedPeer = remainingPeer,
                    connectedNodeId = remaining.nodeId,
                    connectedNodeIds = connectedIds,
                    statusMessage = "Connected via Wi-Fi Direct to ${remaining.displayName}"
                )
            }
        }
    }

    private fun currentConnectedNodeIds(): Set<String> =
        sessionsByNodeId.entries
            .filter { it.value.handshakeCompleted }
            .map { it.key }
            .toSet()

    private fun closeTcpLayer(message: String) {
        serverJob?.cancel()
        clientJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        allSessions.toList().forEach { closeSession(it, null) }
        pendingAcks.values.forEach { it.complete(false) }
        pendingAcks.clear()
        incomingTransfers.values.forEach {
            runCatching { it.outputStream.close() }
            imageStorage.deleteTempFile(it.id)
        }
        incomingTransfers.clear()
        _status.update {
            it.copy(
                state = PeerConnectionState.DISCONNECTED,
                role = WifiDirectRole.NONE,
                groupOwnerAddress = null,
                connectedPeer = null,
                connectedNodeId = null,
                connectedNodeIds = emptySet(),
                statusMessage = message
            )
        }
    }

    companion object {
        const val TCP_PORT = 45454
        private const val PROTOCOL_VERSION = 1
        private const val CHUNK_SIZE_BYTES = 16 * 1024
        private const val MAX_MEDIA_BYTES = 10L * 1024L * 1024L
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val DISCOVERY_TIMEOUT_MS = 15_000L
        private const val HANDSHAKE_TIMEOUT_MS = 6_000L
        private const val MEDIA_ACK_TIMEOUT_MS = 25_000L
        private const val RETRY_DELAY_MS = 1_000L
        private const val MAX_CONNECT_RETRIES = 4

        private const val JSON_TYPE_HELLO = "hello"
        private const val JSON_TYPE_HELLO_ACK = "hello_ack"
        private const val JSON_TYPE_MESH_ENVELOPE = "mesh_env"
        private const val JSON_TYPE_MESSAGE = "msg"
        private const val JSON_TYPE_ACK = "ack"
        private const val JSON_TYPE_IMG_START = "img_start"
        private const val JSON_TYPE_IMG_COMPLETE = "img_complete"
        private const val JSON_TYPE_IMG_CANCEL = "img_cancel"
    }
}
