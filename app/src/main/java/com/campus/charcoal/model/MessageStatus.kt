package com.campus.charcoal.model

enum class MessageStatus {
    SENDING,   // Pending locally (not yet acknowledged by peer)
    SENT,      // Acknowledged by peer (sent to peer)
    DELIVERED, // Legacy demo state for sample conversations
    READ,      // Legacy demo state for sample conversations
    FAILED     // Delivery failed (disconnected, timeout, or write error)
}
