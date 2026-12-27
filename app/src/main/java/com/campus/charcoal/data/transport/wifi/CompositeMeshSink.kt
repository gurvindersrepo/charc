package com.campus.charcoal.data.transport.wifi

import com.campus.charcoal.data.mesh.MeshEnvelope
import com.campus.charcoal.data.mesh.MeshForwardingSink

/**
 * Multi-transport forwarding sink that routes mesh envelopes over Wi-Fi Direct when a peer
 * is connected there (higher bandwidth, lower latency), falling back to Bluetooth RFCOMM.
 */
class CompositeMeshSink(
    private val isWifiConnected: (peerNodeId: String) -> Boolean,
    private val sendOverWifi: suspend (peerNodeId: String, envelope: MeshEnvelope) -> Boolean,
    private val sendOverBluetooth: suspend (peerNodeId: String, envelope: MeshEnvelope) -> Boolean
) : MeshForwardingSink {

    override suspend fun sendEnvelopeToPeer(peerNodeId: String, envelope: MeshEnvelope): Boolean {
        if (isWifiConnected(peerNodeId)) {
            if (sendOverWifi(peerNodeId, envelope)) {
                return true
            }
        }
        return sendOverBluetooth(peerNodeId, envelope)
    }
}
