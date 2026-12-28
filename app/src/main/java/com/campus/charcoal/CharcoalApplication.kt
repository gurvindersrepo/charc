package com.campus.charcoal

import android.app.Application
import com.campus.charcoal.data.group.GroupMessagePayload
import com.campus.charcoal.data.group.GroupSyncPayload
import com.campus.charcoal.data.local.CharcoalDatabase
import com.campus.charcoal.data.mesh.MeshForwardingSink
import com.campus.charcoal.data.mesh.MeshPayloadType
import com.campus.charcoal.data.mesh.MeshRelayEngine
import com.campus.charcoal.data.mesh.PeerTopologyTracker
import com.campus.charcoal.data.mesh.RoomMeshRelayStore
import com.campus.charcoal.data.notifications.MessageNotificationManager
import com.campus.charcoal.data.repository.DemoMessengerRepository
import com.campus.charcoal.data.repository.HybridMessengerRepository
import com.campus.charcoal.data.repository.MessengerRepository
import com.campus.charcoal.data.repository.NetworkStatusRepository
import com.campus.charcoal.data.repository.PreferencesRepository
import com.campus.charcoal.data.storage.ImageStorageHelper
import com.campus.charcoal.data.transport.BluetoothRfcommTransport
import com.campus.charcoal.data.transport.IncomingPersistResult
import com.campus.charcoal.data.transport.TransportMessage
import com.campus.charcoal.data.transport.TransportReaction
import com.campus.charcoal.data.transport.wifi.CompositeMeshSink
import com.campus.charcoal.data.transport.wifi.WifiDirectTransport
import com.campus.charcoal.model.ConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

class AppContainer(application: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: CharcoalDatabase = CharcoalDatabase.getInstance(application)
    val imageStorage: ImageStorageHelper = ImageStorageHelper(application)
    val preferencesRepository: PreferencesRepository = PreferencesRepository(application)
    val offlineTransport: BluetoothRfcommTransport = BluetoothRfcommTransport(application, imageStorage)
    val wifiDirectTransport: WifiDirectTransport = WifiDirectTransport(application, imageStorage)
    val notificationManager: MessageNotificationManager = MessageNotificationManager(application)
    val networkStatusRepository: NetworkStatusRepository = NetworkStatusRepository(offlineTransport)
    private val demoMessengerRepository: DemoMessengerRepository = DemoMessengerRepository()
    val hybridMessengerRepository: HybridMessengerRepository = HybridMessengerRepository(
        database = database,
        demoRepository = demoMessengerRepository,
        transport = offlineTransport,
        preferencesRepository = preferencesRepository,
        imageStorage = imageStorage
    )
    val messengerRepository: MessengerRepository = hybridMessengerRepository

    val peerTopologyTracker: PeerTopologyTracker = PeerTopologyTracker(
        localNodeId = preferencesRepository.localNodeId.value
    )
    val meshRelayStore: RoomMeshRelayStore = RoomMeshRelayStore(database.meshRelayDao())
    val meshRelayEngine: MeshRelayEngine = MeshRelayEngine(
        localNodeId = preferencesRepository.localNodeId.value,
        topology = peerTopologyTracker,
        store = meshRelayStore,
        sink = CompositeMeshSink(
            isWifiConnected = { peerNodeId -> wifiDirectTransport.isConnectedToNode(peerNodeId) },
            sendOverWifi = { peerNodeId, envelope -> wifiDirectTransport.sendEnvelopeToPeer(peerNodeId, envelope) },
            sendOverBluetooth = { peerNodeId, envelope -> offlineTransport.sendEnvelopeToPeer(peerNodeId, envelope) }
        ),
        isRelayEnabled = { preferencesRepository.settings.value.relayMessagesEnabled },
        localDisplayName = {
            preferencesRepository.userProfile.value.displayName.ifBlank { "Charcoal peer" }
        },
        onDeliverLocal = { envelope ->
            when (envelope.payloadType) {
                MeshPayloadType.TEXT -> {
                    val json = runCatching { JSONObject(envelope.payloadJson) }.getOrNull()
                        ?: return@MeshRelayEngine IncomingPersistResult.FAILED
                    val text = json.optString("text").takeIf { it.isNotBlank() }
                        ?: return@MeshRelayEngine IncomingPersistResult.FAILED
                    hybridMessengerRepository.persistIncomingAndConfirm(
                        TransportMessage(
                            id = envelope.messageId,
                            senderId = envelope.originPeerId,
                            senderName = envelope.originDisplayName.ifBlank { envelope.originPeerId },
                            text = text,
                            timestampMillis = envelope.createdAtMillis,
                            replyToMessageId = json.optString("replyToId").takeIf { it.isNotBlank() },
                            replyToSenderName = json.optString("replyToSender").takeIf { it.isNotBlank() },
                            replyToPreviewText = json.optString("replyToPreview").takeIf { it.isNotBlank() },
                            replyToIsImage = json.optBoolean("replyToIsImage", false)
                        )
                    )
                }
                MeshPayloadType.REACTION -> {
                    val json = runCatching { JSONObject(envelope.payloadJson) }.getOrNull()
                        ?: return@MeshRelayEngine IncomingPersistResult.FAILED
                    val targetMessageId = json.optString("messageId").takeIf { it.isNotBlank() }
                        ?: return@MeshRelayEngine IncomingPersistResult.FAILED
                    hybridMessengerRepository.persistIncomingReaction(
                        TransportReaction(
                            messageId = targetMessageId,
                            senderId = envelope.originPeerId,
                            emoji = json.optString("emoji"),
                            timestampMillis = envelope.createdAtMillis,
                            eventId = envelope.messageId
                        )
                    )
                }
                MeshPayloadType.GROUP_SYNC -> {
                    val sync = GroupSyncPayload.fromJsonString(envelope.payloadJson)
                        ?: return@MeshRelayEngine IncomingPersistResult.FAILED
                    hybridMessengerRepository.applyIncomingGroupSync(sync, envelope.originPeerId)
                }
                MeshPayloadType.GROUP_MESSAGE -> {
                    val msg = GroupMessagePayload.fromJsonString(envelope.payloadJson)
                        ?: return@MeshRelayEngine IncomingPersistResult.FAILED
                    hybridMessengerRepository.applyIncomingGroupMessage(msg)
                }
                else -> IncomingPersistResult.PERSISTED
            }
        },
        onDestinationAckReceived = { originalMessageId, _ ->
            hybridMessengerRepository.markMeshMessageDelivered(originalMessageId)
        }
    )

    init {
        hybridMessengerRepository.attachMeshRelayEngine(meshRelayEngine)
        hybridMessengerRepository.attachNotificationManager(notificationManager)
        hybridMessengerRepository.attachPeerRoutingHooks(
            resolveNodeId = { handle ->
                if (handle.startsWith("node-")) {
                    handle
                } else {
                    offlineTransport.getVerifiedNodeIdForAddress(handle)
                        ?: peerTopologyTracker.snapshot().connectedPeers
                            .firstOrNull { it.address.equals(handle, ignoreCase = true) }
                            ?.nodeId
                        ?: preferencesRepository.getNodeIdForBtAddress(handle)
                }
            },
            isWifiConnected = { nodeId -> wifiDirectTransport.isConnectedToNode(nodeId) },
            resolveBtAddress = { nodeId ->
                offlineTransport.getVerifiedAddressForNode(nodeId)
                    ?: preferencesRepository.getBtAddressForNode(nodeId)
            }
        )
        hybridMessengerRepository.attachMediaSender { peerIdOrAddr, media, onProgress, onLocalSent ->
            if (wifiDirectTransport.isConnectedToNode(peerIdOrAddr)) {
                wifiDirectTransport.sendMediaToPeer(peerIdOrAddr, media, onProgress, onLocalSent)
            } else {
                // Always target the specific peer (nodeId or BT address); never fall back to an arbitrary session
                offlineTransport.sendMediaToPeer(peerIdOrAddr, media, onProgress, onLocalSent)
            }
        }
        offlineTransport.setLocalNodeIdProvider { preferencesRepository.localNodeId.value }
        offlineTransport.setRelayEnabledProvider { preferencesRepository.settings.value.relayMessagesEnabled }
        offlineTransport.setIncomingMeshEnvelopeHandler { envelope, fromPeerNodeId ->
            meshRelayEngine.handleIncomingEnvelope(envelope, fromPeerNodeId)
        }
        offlineTransport.setOnPeerVerifiedHandler { nodeId, address, displayName, relayCapable ->
            preferencesRepository.recordPeerMapping(nodeId, address)
            peerTopologyTracker.onDirectPeerConnected(
                nodeId = nodeId,
                displayName = displayName,
                address = address,
                relayCapable = relayCapable
            )
            hybridMessengerRepository.updatePeerConnectionState(nodeId, ConnectionState.DIRECT)
            meshRelayEngine.onPeerConnected(nodeId)
            meshRelayEngine.broadcastTopologyAnnouncement()
        }

        // Wire Wi-Fi Direct (Stage 8) into the exact same identity, handler, and mesh relay pipeline
        wifiDirectTransport.setLocalNodeIdProvider { preferencesRepository.localNodeId.value }
        wifiDirectTransport.setLocalDisplayNameProvider {
            preferencesRepository.userProfile.value.displayName.ifBlank { "Charcoal peer" }
        }
        wifiDirectTransport.setRelayEnabledProvider { preferencesRepository.settings.value.relayMessagesEnabled }
        wifiDirectTransport.setIncomingMeshEnvelopeHandler { envelope, fromPeerNodeId ->
            meshRelayEngine.handleIncomingEnvelope(envelope, fromPeerNodeId)
        }
        wifiDirectTransport.setIncomingMessageHandler { msg ->
            hybridMessengerRepository.persistIncomingAndConfirm(msg)
        }
        wifiDirectTransport.setIncomingImageHandler { img ->
            hybridMessengerRepository.persistIncomingImageAndConfirm(img)
        }
        wifiDirectTransport.setOnPeerVerifiedHandler { nodeId, address, displayName, relayCapable ->
            peerTopologyTracker.onDirectPeerConnected(
                nodeId = nodeId,
                displayName = displayName,
                address = address,
                relayCapable = relayCapable
            )
            hybridMessengerRepository.updatePeerConnectionState(nodeId, ConnectionState.DIRECT)
            meshRelayEngine.onPeerConnected(nodeId)
            meshRelayEngine.broadcastTopologyAnnouncement()
            hybridMessengerRepository.flushPendingOutboxForPeer(nodeId)
        }
        wifiDirectTransport.setOnPeerDisconnectedHandler { nodeId ->
            val btAddress = offlineTransport.getVerifiedAddressForNode(nodeId)
            if (btAddress != null) {
                // Restore the active Bluetooth address so later BT disconnects do not get stuck on "wifi:..."
                val existing = peerTopologyTracker.snapshot().connectedPeers.firstOrNull { it.nodeId == nodeId }
                peerTopologyTracker.onDirectPeerConnected(
                    nodeId = nodeId,
                    displayName = existing?.displayName ?: nodeId,
                    address = btAddress,
                    relayCapable = existing?.isRelayCapable ?: true
                )
            } else {
                peerTopologyTracker.onDirectPeerDisconnected(nodeId)
                appScope.launch {
                    if (!wifiDirectTransport.isConnectedToNode(nodeId) &&
                        offlineTransport.getVerifiedAddressForNode(nodeId) == null
                    ) {
                        hybridMessengerRepository.updatePeerConnectionState(nodeId, ConnectionState.OFFLINE)
                    }
                }
            }
        }

        appScope.launch {
            meshRelayEngine.reconcileOnStartup()
        }
        appScope.launch {
            preferencesRepository.settings.collect { settings ->
                peerTopologyTracker.setRelayEnabled(settings.relayMessagesEnabled)
            }
        }
        appScope.launch {
            offlineTransport.observeConnectionState().collect { status ->
                val connectedAddresses = status.connectedPeers.map { it.address.uppercase() }.toSet()
                val snapshot = peerTopologyTracker.snapshot()
                snapshot.connectedPeers.forEach { peer ->
                    val isWifi = wifiDirectTransport.isConnectedToNode(peer.nodeId)
                    val addr = peer.address
                    val isBt = offlineTransport.getVerifiedAddressForNode(peer.nodeId) != null ||
                        (addr != null && !addr.startsWith("wifi:") && addr.uppercase() in connectedAddresses)
                    if (!isWifi && !isBt) {
                        peerTopologyTracker.onDirectPeerDisconnected(peer.nodeId)
                    } else if (isWifi && !isBt && addr != "wifi:${peer.nodeId}") {
                        peerTopologyTracker.onDirectPeerConnected(
                            nodeId = peer.nodeId,
                            displayName = peer.displayName,
                            address = "wifi:${peer.nodeId}",
                            relayCapable = peer.isRelayCapable
                        )
                    }
                }
                status.discoveredPeers.forEach { discovered ->
                    if (discovered.address.uppercase() !in connectedAddresses) {
                        peerTopologyTracker.onDeviceDiscovered(
                            nodeId = discovered.id,
                            displayName = discovered.name,
                            address = discovered.address
                        )
                    }
                }
            }
        }
    }
}

class CharcoalApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
