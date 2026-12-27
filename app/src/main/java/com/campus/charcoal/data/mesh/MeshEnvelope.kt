package com.campus.charcoal.data.mesh

/**
 * Payload categories carried inside a relay-capable [MeshEnvelope].
 * Keeps existing direct text, image metadata, and reaction payloads compatible.
 */
enum class MeshPayloadType {
    TEXT,
    IMAGE_META,
    REACTION,
    END_TO_END_ACK,
    NODE_ANNOUNCE,
    GROUP_SYNC,
    GROUP_MESSAGE
}

/**
 * Distinct delivery semantics for multi-hop offline messaging.
 * An intermediate relay accepting a frame must never be treated as final destination delivery.
 */
enum class MeshDeliveryState(val label: String) {
    ACCEPTED_LOCAL("Accepted locally"),
    FORWARDED_TO_RELAY("Forwarded to relay"),
    REACHED_DESTINATION("Reached destination"),
    ACKNOWLEDGED_BY_DESTINATION("Delivered (ACK)"),
    EXPIRED("Expired (TTL)"),
    FAILED("Failed")
}

/**
 * Structured, relay-capable transport envelope for Charcoal Stage 6 multi-hop mesh networking.
 *
 * Security note: Stage 6 envelopes validate structural integrity, TTL bounds, size limits, and
 * loop prevention, but do not yet provide end-to-end cryptographic encryption or signatures.
 */
data class MeshEnvelope(
    val protocolVersion: Int = PROTOCOL_VERSION,
    val messageId: String,
    val originPeerId: String,
    val destinationPeerId: String,
    val payloadType: MeshPayloadType,
    val payloadJson: String,
    val createdAtMillis: Long,
    val ttl: Int = DEFAULT_TTL,
    val hopCount: Int = 0,
    val relayPath: List<String> = emptyList(),
    val lastSenderPeerId: String? = null,
    val originDisplayName: String = ""
) {
    fun toJsonString(): String = buildString {
        append('{')
        append("\"v\":").append(protocolVersion)
        append(",\"id\":").append(MeshJson.quote(messageId))
        append(",\"origin\":").append(MeshJson.quote(originPeerId))
        append(",\"dest\":").append(MeshJson.quote(destinationPeerId))
        append(",\"type\":").append(MeshJson.quote(payloadType.name))
        append(",\"payload\":").append(MeshJson.quote(payloadJson))
        append(",\"ts\":").append(createdAtMillis)
        append(",\"ttl\":").append(ttl)
        append(",\"hops\":").append(hopCount)
        append(",\"path\":[")
        relayPath.forEachIndexed { idx, node ->
            if (idx > 0) append(',')
            append(MeshJson.quote(node))
        }
        append(']')
        if (!lastSenderPeerId.isNullOrBlank()) {
            append(",\"lastSender\":").append(MeshJson.quote(lastSenderPeerId))
        }
        if (originDisplayName.isNotBlank()) {
            append(",\"originName\":").append(MeshJson.quote(originDisplayName))
        }
        append('}')
    }

    /**
     * Returns a copy prepared for forwarding through [relayNodeId] received from [fromPeerNodeId].
     * Retains the original [messageId], [originPeerId], [destinationPeerId], and payload verbatim.
     */
    fun prepareForForward(relayNodeId: String, fromPeerNodeId: String): MeshEnvelope {
        return copy(
            ttl = ttl - 1,
            hopCount = hopCount + 1,
            relayPath = relayPath + relayNodeId,
            lastSenderPeerId = fromPeerNodeId
        )
    }

    companion object {
        const val PROTOCOL_VERSION = 1
        const val DEFAULT_TTL = 5
        const val MAX_TTL = 8
        const val MAX_PAYLOAD_BYTES = 64 * 1024 // 64 KB for JSON envelope payloads
        const val MAX_ID_LENGTH = 128
        const val MAX_PATH_ENTRIES = 16

        fun fromJsonString(raw: String): MeshEnvelope? {
            if (raw.isBlank() || raw.toByteArray(Charsets.UTF_8).size > MAX_PAYLOAD_BYTES * 2) {
                return null
            }
            val map = MeshJson.parseObject(raw) ?: return null
            val payloadTypeStr = map["type"] as? String ?: return null
            val payloadType = runCatching { MeshPayloadType.valueOf(payloadTypeStr) }.getOrNull()
                ?: return null
            val rawPath = map["path"] as? List<*>
            val relayPath = buildList {
                if (rawPath != null) {
                    for (i in 0 until rawPath.size.coerceAtMost(MAX_PATH_ENTRIES + 1)) {
                        val item = rawPath[i] as? String
                        if (!item.isNullOrBlank()) add(item)
                    }
                }
            }
            return MeshEnvelope(
                protocolVersion = (map["v"] as? Number)?.toInt() ?: 0,
                messageId = map["id"] as? String ?: "",
                originPeerId = map["origin"] as? String ?: "",
                destinationPeerId = map["dest"] as? String ?: "",
                payloadType = payloadType,
                payloadJson = map["payload"] as? String ?: "",
                createdAtMillis = (map["ts"] as? Number)?.toLong() ?: 0L,
                ttl = (map["ttl"] as? Number)?.toInt() ?: -1,
                hopCount = (map["hops"] as? Number)?.toInt() ?: -1,
                relayPath = relayPath,
                lastSenderPeerId = (map["lastSender"] as? String)?.takeIf { it.isNotBlank() },
                originDisplayName = map["originName"] as? String ?: ""
            )
        }
    }
}

sealed interface EnvelopeValidationResult {
    data object Valid : EnvelopeValidationResult
    data class Invalid(val reason: String) : EnvelopeValidationResult
}

object MeshEnvelopeValidator {
    fun validate(
        envelope: MeshEnvelope,
        immediateSenderNodeId: String? = null
    ): EnvelopeValidationResult {
        if (envelope.protocolVersion != MeshEnvelope.PROTOCOL_VERSION) {
            return EnvelopeValidationResult.Invalid("Unsupported protocol version: ${envelope.protocolVersion}")
        }
        if (envelope.messageId.isBlank() || envelope.messageId.length > MeshEnvelope.MAX_ID_LENGTH) {
            return EnvelopeValidationResult.Invalid("Invalid messageId")
        }
        if (envelope.originPeerId.isBlank() || envelope.originPeerId.length > MeshEnvelope.MAX_ID_LENGTH) {
            return EnvelopeValidationResult.Invalid("Invalid originPeerId")
        }
        if (envelope.destinationPeerId.isBlank() || envelope.destinationPeerId.length > MeshEnvelope.MAX_ID_LENGTH) {
            return EnvelopeValidationResult.Invalid("Invalid destinationPeerId")
        }
        if (envelope.ttl < 0 || envelope.ttl > MeshEnvelope.MAX_TTL) {
            return EnvelopeValidationResult.Invalid("TTL out of bounds: ${envelope.ttl}")
        }
        if (envelope.hopCount < 0 || envelope.hopCount > MeshEnvelope.MAX_TTL) {
            return EnvelopeValidationResult.Invalid("Hop count out of bounds: ${envelope.hopCount}")
        }
        if (envelope.createdAtMillis <= 0L) {
            return EnvelopeValidationResult.Invalid("Invalid creation timestamp")
        }
        if (envelope.relayPath.size > MeshEnvelope.MAX_PATH_ENTRIES) {
            return EnvelopeValidationResult.Invalid("Relay path exceeded max entries")
        }
        val payloadBytes = envelope.payloadJson.toByteArray(Charsets.UTF_8).size
        if (payloadBytes > MeshEnvelope.MAX_PAYLOAD_BYTES) {
            return EnvelopeValidationResult.Invalid("Envelope payload too large: $payloadBytes bytes")
        }
        // Prevent a direct peer from spoofing itself as origin with a forged relay path of length 0
        if (envelope.hopCount == 0 && immediateSenderNodeId != null &&
            envelope.originPeerId != immediateSenderNodeId &&
            envelope.relayPath.isEmpty()
        ) {
            return EnvelopeValidationResult.Invalid("Direct hop origin mismatch")
        }
        return EnvelopeValidationResult.Valid
    }
}
