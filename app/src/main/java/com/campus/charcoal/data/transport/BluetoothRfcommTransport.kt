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
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct 1-to-1 offline transport over Bluetooth Classic RFCOMM.
 *
 * Requires NO internet, NO SIM, NO router, NO cloud servers, and NO Google Play Services.
 * Uses newline-delimited JSON framing with explicit application-level ACK receipts so
 * outbound messages are only marked Sent to Peer when the receiver actually acknowledges them.
 */
class BluetoothRfcommTransport(
    context: Context
) : OfflineTransport {

    private val appContext = context.applicationContext
    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(initialStatus())
    override fun observeConnectionState(): Flow<TransportStatus> = _status.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<TransportMessage>(extraBufferCapacity = 32)
    override fun observeIncomingMessages(): Flow<TransportMessage> = _incomingMessages.asSharedFlow()

    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val seenMessageIds = LinkedHashSet<String>()
    private val seenLock = Any()
    private val writeLock = Any()

    private var acceptJob: Job? = null
    private var connectJob: Job? = null
    private var readerJob: Job? = null

    private var serverSocket: BluetoothServerSocket? = null
    private var activeSocket: BluetoothSocket? = null
    private var writer: BufferedWriter? = null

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
                    addOrUpdatePeer(
                        DiscoveredPeer(
                            id = address,
                            name = name,
                            address = address,
                            isBonded = bonded,
                            state = PeerConnectionState.AVAILABLE
                        )
                    )
                }

                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    _status.update { current ->
                        val nextState = when {
                            current.connectedPeer != null -> PeerConnectionState.CONNECTED
                            current.state == PeerConnectionState.CONNECTING -> PeerConnectionState.CONNECTING
                            current.discoveredPeers.isNotEmpty() -> PeerConnectionState.AVAILABLE
                            current.state == PeerConnectionState.ERROR -> PeerConnectionState.ERROR
                            else -> PeerConnectionState.DISCONNECTED
                        }
                        current.copy(
                            isDiscovering = false,
                            state = nextState,
                            statusMessage = when {
                                current.connectedPeer != null -> current.statusMessage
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
                        closeActiveConnection(
                            nextState = PeerConnectionState.DISCONNECTED,
                            message = "Bluetooth is turned off."
                        )
                        stopListening()
                    }
                    _status.update { it.copy(bluetoothEnabled = enabled) }
                }
            }
        }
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
                else -> "Ready. Listen or scan for a nearby phone."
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
            addOrUpdatePeer(
                DiscoveredPeer(
                    id = address,
                    name = name,
                    address = address,
                    isBonded = true,
                    state = if (_status.value.connectedPeer?.address == address) {
                        PeerConnectionState.CONNECTED
                    } else {
                        PeerConnectionState.AVAILABLE
                    }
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
                        statusMessage = if (current.connectedPeer == null) {
                            "Listening for an incoming Charcoal connection…"
                        } else {
                            current.statusMessage
                        }
                    )
                }

                while (true) {
                    val socket = localServer.accept() ?: break
                    val remote = socket.remoteDevice
                    val peerAddress = remote.address ?: "unknown"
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
                    _status.update {
                        it.copy(
                            isListening = false,
                            state = if (it.connectedPeer != null) PeerConnectionState.CONNECTED else PeerConnectionState.DISCONNECTED,
                            statusMessage = if (it.connectedPeer != null) it.statusMessage else "Listener stopped."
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

        ensureReceiverRegistered()
        loadBondedDevices()

        runCatching {
            if (btAdapter.isDiscovering) {
                btAdapter.cancelDiscovery()
            }
        }

        val started = runCatching { btAdapter.startDiscovery() }.getOrDefault(false)
        if (started) {
            _status.update { current ->
                current.copy(
                    isDiscovering = true,
                    bluetoothEnabled = true,
                    state = if (current.connectedPeer != null) PeerConnectionState.CONNECTED else PeerConnectionState.SEARCHING,
                    statusMessage = "Scanning for nearby Bluetooth devices…"
                )
            }
        } else {
            _status.update { current ->
                current.copy(
                    isDiscovering = false,
                    state = PeerConnectionState.ERROR,
                    statusMessage = "Could not start Bluetooth scan. Check Location/Bluetooth permissions."
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopDiscovery() {
        val btAdapter = adapter ?: return
        if (!BluetoothPermissions.hasScanPermission(appContext)) return
        runCatching {
            if (btAdapter.isDiscovering) {
                btAdapter.cancelDiscovery()
            }
        }
        _status.update { current ->
            current.copy(
                isDiscovering = false,
                state = when {
                    current.connectedPeer != null -> PeerConnectionState.CONNECTED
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

        val existingPeer = _status.value.discoveredPeers.firstOrNull { it.id == peerId }
        val targetDevice = runCatching { btAdapter.getRemoteDevice(peerId) }.getOrNull()
        if (targetDevice == null) {
            _status.update { it.copy(state = PeerConnectionState.ERROR, statusMessage = "Invalid Bluetooth device address.") }
            return
        }

        stopDiscovery()
        connectJob?.cancel()

        val peerName = existingPeer?.name
            ?: runCatching { targetDevice.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "Bluetooth peer ($peerId)"

        _status.update { current ->
            current.copy(
                state = PeerConnectionState.CONNECTING,
                statusMessage = "Connecting to $peerName…"
            )
        }

        connectJob = scope.launch {
            var socket: BluetoothSocket? = null
            try {
                socket = targetDevice.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID)
                socket.connect()
                val connectedPeer = DiscoveredPeer(
                    id = peerId,
                    name = peerName,
                    address = peerId,
                    isBonded = runCatching { targetDevice.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false),
                    state = PeerConnectionState.CONNECTED
                )
                handleConnectedSocket(socket, connectedPeer)
            } catch (e: IOException) {
                runCatching { socket?.close() }
                _status.update { current ->
                    current.copy(
                        state = PeerConnectionState.ERROR,
                        connectedPeer = null,
                        statusMessage = "Could not connect to $peerName. Make sure Charcoal is listening on that phone."
                    )
                }
            } catch (e: SecurityException) {
                runCatching { socket?.close() }
                _status.update { current ->
                    current.copy(
                        state = PeerConnectionState.ERROR,
                        connectedPeer = null,
                        statusMessage = "Bluetooth permission denied while connecting."
                    )
                }
            }
        }
    }

    private fun handleConnectedSocket(socket: BluetoothSocket, peer: DiscoveredPeer) {
        // Close any previous socket before promoting the new 1-to-1 connection
        closeActiveConnection(nextState = PeerConnectionState.CONNECTING, message = null)

        activeSocket = socket
        writer = BufferedWriter(OutputStreamWriter(socket.outputStream, StandardCharsets.UTF_8))
        addOrUpdatePeer(peer)

        _status.update { current ->
            current.copy(
                state = PeerConnectionState.CONNECTED,
                connectedPeer = peer,
                isDiscovering = false,
                statusMessage = "Connected directly to ${peer.name}"
            )
        }

        readerJob = scope.launch {
            try {
                val reader = BufferedReader(InputStreamReader(socket.inputStream, StandardCharsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    handleIncomingFrame(line, peer)
                }
                closeActiveConnection(
                    nextState = PeerConnectionState.DISCONNECTED,
                    message = "${peer.name} disconnected."
                )
            } catch (e: IOException) {
                closeActiveConnection(
                    nextState = PeerConnectionState.DISCONNECTED,
                    message = "Connection lost with ${peer.name}."
                )
            }
        }
    }

    private suspend fun handleIncomingFrame(rawLine: String, peer: DiscoveredPeer) {
        val json = runCatching { JSONObject(rawLine) }.getOrNull() ?: return
        when (json.optString("type")) {
            FRAME_TYPE_ACK -> {
                val ackedId = json.optString("id")
                if (ackedId.isNotEmpty()) {
                    pendingAcks.remove(ackedId)?.complete(true)
                }
            }

            FRAME_TYPE_MESSAGE -> {
                val id = json.optString("id").takeIf { it.isNotBlank() } ?: return
                val text = json.optString("text")
                if (text.isBlank()) return

                // Always ACK receipt back to the sender (even on duplicate re-send)
                sendRawFrame(
                    JSONObject()
                        .put("type", FRAME_TYPE_ACK)
                        .put("id", id)
                        .toString()
                )

                val isNew = synchronized(seenLock) {
                    if (seenMessageIds.contains(id)) {
                        false
                    } else {
                        seenMessageIds.add(id)
                        if (seenMessageIds.size > MAX_SEEN_IDS) {
                            val oldest = seenMessageIds.iterator().next()
                            seenMessageIds.remove(oldest)
                        }
                        true
                    }
                }
                if (!isNew) return

                val msg = TransportMessage(
                    id = id,
                    senderId = peer.id,
                    senderName = json.optString("senderName").ifBlank { peer.name },
                    text = text,
                    timestampMillis = json.optLong("ts", System.currentTimeMillis())
                )
                _incomingMessages.emit(msg)
            }
        }
    }

    override suspend fun sendMessage(
        message: TransportMessage,
        onLocalSent: (String) -> Unit
    ): SendResult = withContext(Dispatchers.IO) {
        val currentSocket = activeSocket
        if (currentSocket == null || !currentSocket.isConnected || writer == null) {
            return@withContext SendResult.Failed(message.id, "No peer connected")
        }
        if (message.text.isBlank()) {
            return@withContext SendResult.Failed(message.id, "Empty message")
        }

        val ackDeferred = CompletableDeferred<Boolean>()
        pendingAcks[message.id] = ackDeferred

        val frame = JSONObject()
            .put("type", FRAME_TYPE_MESSAGE)
            .put("id", message.id)
            .put("senderId", message.senderId)
            .put("senderName", message.senderName)
            .put("text", message.text)
            .put("ts", message.timestampMillis)
            .toString()

        val wrote = sendRawFrame(frame)
        if (!wrote) {
            pendingAcks.remove(message.id)
            return@withContext SendResult.Failed(message.id, "Write failed (disconnected)")
        }

        // Local socket transmission succeeded; receiver has NOT acknowledged yet.
        onLocalSent(message.id)

        val ackReceived = withTimeoutOrNull(ACK_TIMEOUT_MS) {
            ackDeferred.await()
        } == true

        pendingAcks.remove(message.id)
        if (ackReceived) {
            SendResult.Delivered(message.id)
        } else {
            SendResult.Failed(message.id, "No acknowledgement from peer")
        }
    }

    private fun sendRawFrame(jsonLine: String): Boolean {
        val out = writer ?: return false
        return synchronized(writeLock) {
            try {
                out.write(jsonLine)
                out.newLine()
                out.flush()
                true
            } catch (e: IOException) {
                false
            }
        }
    }

    override fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        closeActiveConnection(
            nextState = PeerConnectionState.DISCONNECTED,
            message = "Disconnected."
        )
    }

    private fun closeActiveConnection(
        nextState: PeerConnectionState,
        message: String?
    ) {
        readerJob?.cancel()
        readerJob = null

        val currentSocket = activeSocket
        activeSocket = null
        writer = null
        runCatching { currentSocket?.close() }

        // Fail any pending ACKs immediately so bubbles turn Failed instead of hanging
        val iterator = pendingAcks.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            entry.value.complete(false)
            iterator.remove()
        }

        _status.update { current ->
            val updatedPeers = current.discoveredPeers.map { peer ->
                if (peer.state == PeerConnectionState.CONNECTED) {
                    peer.copy(state = PeerConnectionState.AVAILABLE)
                } else {
                    peer
                }
            }
            current.copy(
                state = if (nextState == PeerConnectionState.DISCONNECTED && updatedPeers.isNotEmpty()) {
                    PeerConnectionState.AVAILABLE
                } else {
                    nextState
                },
                connectedPeer = null,
                discoveredPeers = updatedPeers,
                statusMessage = message ?: current.statusMessage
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
        private const val FRAME_TYPE_MESSAGE = "msg"
        private const val FRAME_TYPE_ACK = "ack"
        private const val ACK_TIMEOUT_MS = 8_000L
        private const val MAX_SEEN_IDS = 500
    }
}
