package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Persists seen, queued (store-and-forward), forwarded, delivered, and expired mesh relay envelopes.
 */
@Entity(
    tableName = "mesh_relay_events",
    indices = [Index("destinationPeerId"), Index("status"), Index("createdAtMillis")]
)
data class MeshRelayEventEntity(
    @PrimaryKey val messageId: String,
    val originPeerId: String,
    val destinationPeerId: String,
    val payloadType: String,
    val envelopeJson: String,
    val status: String, // "QUEUED", "FORWARDED", "DELIVERED", "EXPIRED", "FAILED"
    val lastSenderPeerId: String?,
    val ttl: Int,
    val hopCount: Int,
    val forwardAttempts: Int = 0,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)
