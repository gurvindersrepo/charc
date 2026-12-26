package com.campus.charcoal.model

enum class MessageStatus {
    PENDING,   // Saved locally in Room before transmission begins
    SENDING,   // Currently transmitting over local Bluetooth socket
    SENT,      // Local socket write succeeded; waiting for receiver ACK
    DELIVERED, // Receiver explicitly acknowledged receipt via ACK packet
    READ,      // Legacy sample conversation state
    FAILED     // Write error, disconnected, timeout, or interrupted by restart
}
