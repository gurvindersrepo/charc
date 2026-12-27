package com.campus.charcoal.data.mesh

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class TopologyLinkState(val label: String) {
    CONNECTED("Direct link"),
    REACHABLE_VIA_RELAY("Via relay"),
    AVAILABLE("Discovered"),
    OFFLINE("Offline")
}

data class TopologyPeer(
    val nodeId: String,
    val displayName: String,
    val address: String? = null,
    val isDirectlyConnected: Boolean = false,
    val isRelayCapable: Boolean = false,
    val lastSeenMillis: Long = 0L,
    val linkState: TopologyLinkState = TopologyLinkState.OFFLINE,
    val hopDistance: Int = Int.MAX_VALUE,
    val viaPeerId: String? = null
)

data class MeshNetworkStatus(
    val localNodeId: String = "",
    val connectedPeers: List<TopologyPeer> = emptyList(),
    val activeLinksCount: Int = 0,
    val isActingAsRelay: Boolean = false,
    val pendingRelayCount: Int = 0,
    val knownPeers: List<TopologyPeer> = emptyList(),
    val statusSummary: String = "Offline"
)

/**
 * Tracks known peers, active direct links, relay capability, and neighbor-learned next hops.
 * Does NOT assume a discovered device can relay or that a connected peer can reach everyone.
 */
class PeerTopologyTracker(
    private val localNodeId: String
) {
    private val lock = Any()
    private val peers = mutableMapOf<String, TopologyPeer>()
    private var relayEnabled: Boolean = true
    private var pendingRelayCount: Int = 0

    private val _status = MutableStateFlow(
        MeshNetworkStatus(localNodeId = localNodeId, isActingAsRelay = false)
    )
    val status: StateFlow<MeshNetworkStatus> = _status.asStateFlow()

    fun setRelayEnabled(enabled: Boolean) {
        synchronized(lock) {
            relayEnabled = enabled
            publishLocked()
        }
    }

    fun setPendingRelayCount(count: Int) {
        synchronized(lock) {
            pendingRelayCount = count.coerceAtLeast(0)
            publishLocked()
        }
    }

    /** Records a Bluetooth-discovered device without assuming it supports Charcoal relay. */
    fun onDeviceDiscovered(
        nodeId: String,
        displayName: String,
        address: String,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (nodeId == localNodeId) return
        synchronized(lock) {
            val existing = peers[nodeId]
            if (existing?.isDirectlyConnected == true) {
                return // Do not downgrade an active direct link
            }
            peers[nodeId] = (existing ?: TopologyPeer(nodeId = nodeId, displayName = displayName)).copy(
                displayName = displayName.ifBlank { existing?.displayName ?: nodeId },
                address = address,
                lastSeenMillis = nowMillis,
                linkState = existing?.linkState?.takeIf { it == TopologyLinkState.REACHABLE_VIA_RELAY }
                    ?: TopologyLinkState.AVAILABLE
            )
            publishLocked()
        }
    }

    /** Records a verified Charcoal RFCOMM connection after hello/ack handshake. */
    fun onDirectPeerConnected(
        nodeId: String,
        displayName: String,
        address: String,
        relayCapable: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (nodeId == localNodeId) return
        synchronized(lock) {
            peers[nodeId] = TopologyPeer(
                nodeId = nodeId,
                displayName = displayName.ifBlank { nodeId },
                address = address,
                isDirectlyConnected = true,
                isRelayCapable = relayCapable,
                lastSeenMillis = nowMillis,
                linkState = TopologyLinkState.CONNECTED,
                hopDistance = 1,
                viaPeerId = nodeId
            )
            publishLocked()
        }
    }

    /** Records a direct peer disconnect and invalidates routes that depended on it. */
    fun onDirectPeerDisconnected(
        nodeId: String,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            val existing = peers[nodeId]
            if (existing != null) {
                peers[nodeId] = existing.copy(
                    isDirectlyConnected = false,
                    lastSeenMillis = nowMillis,
                    linkState = TopologyLinkState.OFFLINE,
                    hopDistance = Int.MAX_VALUE,
                    viaPeerId = null
                )
            }
            // Clear multi-hop routes that went through the disconnected neighbor
            val affected = peers.values.filter { !it.isDirectlyConnected && it.viaPeerId == nodeId }
            affected.forEach { remote ->
                peers[remote.nodeId] = remote.copy(
                    linkState = TopologyLinkState.OFFLINE,
                    hopDistance = Int.MAX_VALUE,
                    viaPeerId = null
                )
            }
            publishLocked()
        }
    }

    /** Clears all direct connections (e.g., Bluetooth radio turned off). */
    fun onAllDisconnected(nowMillis: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            peers.entries.forEach { (id, peer) ->
                peers[id] = peer.copy(
                    isDirectlyConnected = false,
                    lastSeenMillis = nowMillis,
                    linkState = TopologyLinkState.OFFLINE,
                    hopDistance = Int.MAX_VALUE,
                    viaPeerId = null
                )
            }
            publishLocked()
        }
    }

    /**
     * Records that [targetNodeId] was observed reachable via directly connected neighbor [viaPeerId]
     * at [hopDistance] hops (learned from relayed envelopes or announcements).
     */
    fun recordObservedRoute(
        targetNodeId: String,
        targetDisplayName: String,
        viaPeerId: String,
        hopDistance: Int,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (targetNodeId == localNodeId || hopDistance <= 0) return
        synchronized(lock) {
            val existing = peers[targetNodeId]
            if (existing?.isDirectlyConnected == true) {
                peers[targetNodeId] = existing.copy(lastSeenMillis = nowMillis)
                publishLocked()
                return
            }
            // Only adopt route if neighbor is currently directly connected and distance is better or fresher
            val neighbor = peers[viaPeerId] ?: return
            if (!neighbor.isDirectlyConnected) return

            val shouldUpdate = existing == null ||
                existing.linkState != TopologyLinkState.REACHABLE_VIA_RELAY ||
                hopDistance <= existing.hopDistance
            if (shouldUpdate) {
                peers[targetNodeId] = (existing ?: TopologyPeer(nodeId = targetNodeId, displayName = targetDisplayName)).copy(
                    displayName = targetDisplayName.ifBlank { existing?.displayName ?: targetNodeId },
                    isDirectlyConnected = false,
                    lastSeenMillis = nowMillis,
                    linkState = TopologyLinkState.REACHABLE_VIA_RELAY,
                    hopDistance = hopDistance,
                    viaPeerId = viaPeerId
                )
                publishLocked()
            }
        }
    }

    fun getDirectRelayNeighbors(): List<String> = synchronized(lock) {
        peers.values
            .filter { it.isDirectlyConnected && it.isRelayCapable }
            .map { it.nodeId }
    }

    fun getConnectedPeerIds(): List<String> = synchronized(lock) {
        peers.values
            .filter { it.isDirectlyConnected }
            .map { it.nodeId }
    }

    fun isDirectlyConnected(nodeId: String): Boolean = synchronized(lock) {
        peers[nodeId]?.isDirectlyConnected == true
    }

    fun getNextHopFor(destinationNodeId: String): String? = synchronized(lock) {
        val peer = peers[destinationNodeId] ?: return@synchronized null
        when {
            peer.isDirectlyConnected -> peer.nodeId
            peer.linkState == TopologyLinkState.REACHABLE_VIA_RELAY && peer.viaPeerId != null -> {
                val neighbor = peers[peer.viaPeerId]
                if (neighbor?.isDirectlyConnected == true) neighbor.nodeId else null
            }
            else -> null
        }
    }

    fun snapshot(): MeshNetworkStatus = synchronized(lock) { buildStatusLocked() }

    private fun publishLocked() {
        _status.update { buildStatusLocked() }
    }

    private fun buildStatusLocked(): MeshNetworkStatus {
        val connected = peers.values
            .filter { it.isDirectlyConnected }
            .sortedBy { it.displayName.lowercase() }
        val known = peers.values
            .sortedWith(
                compareByDescending<TopologyPeer> { it.isDirectlyConnected }
                    .thenBy { it.hopDistance }
                    .thenBy { it.displayName.lowercase() }
            )
        val activeRelay = relayEnabled && connected.size >= 2
        val summary = when {
            connected.isEmpty() -> if (pendingRelayCount > 0) {
                "Offline · $pendingRelayCount relay msg(s) queued"
            } else {
                "Offline · no active mesh links"
            }
            connected.size == 1 -> if (pendingRelayCount > 0) {
                "1 direct link · $pendingRelayCount queued"
            } else {
                "1 direct link"
            }
            activeRelay -> "${connected.size} active links · relaying enabled"
            else -> "${connected.size} active links · relay paused"
        }
        return MeshNetworkStatus(
            localNodeId = localNodeId,
            connectedPeers = connected,
            activeLinksCount = connected.size,
            isActingAsRelay = activeRelay,
            pendingRelayCount = pendingRelayCount,
            knownPeers = known,
            statusSummary = summary
        )
    }
}
