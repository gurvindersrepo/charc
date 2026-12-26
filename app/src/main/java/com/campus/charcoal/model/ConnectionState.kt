package com.campus.charcoal.model

enum class ConnectionState(val label: String) {
    DIRECT("Direct nearby"),
    RELAYED("Via campus hop"),
    SEARCHING("Searching"),
    OFFLINE("Offline")
}
