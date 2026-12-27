package com.campus.charcoal.data.group

import com.campus.charcoal.data.mesh.MeshJson

enum class GroupRole {
    OWNER,
    MEMBER
}

data class GroupMember(
    val peerId: String,
    val displayName: String,
    val role: GroupRole = GroupRole.MEMBER,
    val joinedAtMillis: Long = 0L
)

data class GroupInfo(
    val groupId: String,
    val name: String,
    val ownerPeerId: String,
    val version: Int = 1,
    val avatarColorIndex: Int = 0,
    val members: List<GroupMember> = emptyList(),
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L
)

enum class GroupSyncAction {
    CREATE,
    UPDATE_MEMBERS,
    REMOVE_MEMBER,
    LEAVE,
    RENAME
}

enum class GroupDeliveryStatus(val label: String) {
    QUEUED("Queued"),
    SENT("Sent to relay"),
    DELIVERED("Delivered"),
    FAILED("Failed")
}

data class GroupDeliverySummary(
    val messageId: String,
    val totalRecipients: Int,
    val deliveredCount: Int,
    val sentCount: Int,
    val queuedCount: Int,
    val failedCount: Int
) {
    val allDelivered: Boolean
        get() = totalRecipients > 0 && deliveredCount >= totalRecipients
}

/**
 * Structured payload carried inside [com.campus.charcoal.data.mesh.MeshPayloadType.GROUP_SYNC].
 */
data class GroupSyncPayload(
    val groupId: String,
    val name: String,
    val ownerPeerId: String,
    val version: Int,
    val action: GroupSyncAction,
    val avatarColorIndex: Int,
    val members: List<GroupMember>,
    val targetPeerId: String? = null,
    val timestampMillis: Long
) {
    fun toJsonString(): String = buildString {
        append('{')
        append("\"groupId\":").append(MeshJson.quote(groupId))
        append(",\"name\":").append(MeshJson.quote(name))
        append(",\"owner\":").append(MeshJson.quote(ownerPeerId))
        append(",\"version\":").append(version)
        append(",\"action\":").append(MeshJson.quote(action.name))
        append(",\"color\":").append(avatarColorIndex)
        append(",\"ts\":").append(timestampMillis)
        if (!targetPeerId.isNullOrBlank()) {
            append(",\"target\":").append(MeshJson.quote(targetPeerId))
        }
        append(",\"members\":[")
        members.forEachIndexed { idx, m ->
            if (idx > 0) append(',')
            append("{\"id\":").append(MeshJson.quote(m.peerId))
            append(",\"name\":").append(MeshJson.quote(m.displayName))
            append(",\"role\":").append(MeshJson.quote(m.role.name))
            append(",\"joined\":").append(m.joinedAtMillis)
            append('}')
        }
        append("]}")
    }

    companion object {
        fun fromJsonString(raw: String): GroupSyncPayload? {
            val map = MeshJson.parseObject(raw) ?: return null
            val groupId = (map["groupId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val name = (map["name"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val owner = (map["owner"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val version = (map["version"] as? Number)?.toInt() ?: return null
            val actionStr = map["action"] as? String ?: return null
            val action = runCatching { GroupSyncAction.valueOf(actionStr) }.getOrNull() ?: return null
            val color = (map["color"] as? Number)?.toInt() ?: 0
            val ts = (map["ts"] as? Number)?.toLong() ?: 0L
            val target = (map["target"] as? String)?.takeIf { it.isNotBlank() }
            val rawMembers = map["members"] as? List<*> ?: return null
            val members = rawMembers.mapNotNull { entry ->
                val m = entry as? Map<*, *> ?: return@mapNotNull null
                val peerId = (m["id"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val displayName = (m["name"] as? String)?.takeIf { it.isNotBlank() } ?: peerId
                val role = runCatching { GroupRole.valueOf(m["role"] as? String ?: "MEMBER") }
                    .getOrDefault(GroupRole.MEMBER)
                val joined = (m["joined"] as? Number)?.toLong() ?: ts
                GroupMember(peerId = peerId, displayName = displayName, role = role, joinedAtMillis = joined)
            }
            if (members.isEmpty()) return null
            return GroupSyncPayload(
                groupId = groupId,
                name = name,
                ownerPeerId = owner,
                version = version,
                action = action,
                avatarColorIndex = color,
                members = members,
                targetPeerId = target,
                timestampMillis = ts
            )
        }
    }
}

/**
 * Structured payload carried inside [com.campus.charcoal.data.mesh.MeshPayloadType.GROUP_MESSAGE].
 * Carries the logical [messageId] (shared across all per-recipient deliveries for deduplication).
 */
data class GroupMessagePayload(
    val groupId: String,
    val messageId: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val timestampMillis: Long,
    val replyToMessageId: String? = null,
    val replyToSenderName: String? = null,
    val replyToPreviewText: String? = null,
    val replyToIsImage: Boolean = false
) {
    fun toJsonString(): String = buildString {
        append('{')
        append("\"groupId\":").append(MeshJson.quote(groupId))
        append(",\"messageId\":").append(MeshJson.quote(messageId))
        append(",\"senderId\":").append(MeshJson.quote(senderId))
        append(",\"senderName\":").append(MeshJson.quote(senderName))
        append(",\"text\":").append(MeshJson.quote(text))
        append(",\"ts\":").append(timestampMillis)
        if (!replyToMessageId.isNullOrBlank()) {
            append(",\"replyToId\":").append(MeshJson.quote(replyToMessageId))
            append(",\"replyToSender\":").append(MeshJson.quote(replyToSenderName.orEmpty()))
            append(",\"replyToPreview\":").append(MeshJson.quote(replyToPreviewText.orEmpty()))
            append(",\"replyToIsImage\":").append(replyToIsImage)
        }
        append('}')
    }

    companion object {
        fun fromJsonString(raw: String): GroupMessagePayload? {
            val map = MeshJson.parseObject(raw) ?: return null
            val groupId = (map["groupId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val messageId = (map["messageId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val senderId = (map["senderId"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val senderName = (map["senderName"] as? String)?.takeIf { it.isNotBlank() } ?: senderId
            val text = (map["text"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val ts = (map["ts"] as? Number)?.toLong() ?: return null
            return GroupMessagePayload(
                groupId = groupId,
                messageId = messageId,
                senderId = senderId,
                senderName = senderName,
                text = text,
                timestampMillis = ts,
                replyToMessageId = (map["replyToId"] as? String)?.takeIf { it.isNotBlank() },
                replyToSenderName = (map["replyToSender"] as? String)?.takeIf { it.isNotBlank() },
                replyToPreviewText = (map["replyToPreview"] as? String)?.takeIf { it.isNotBlank() },
                replyToIsImage = (map["replyToIsImage"] as? Boolean) ?: false
            )
        }
    }
}

/**
 * Pure validation & ID helpers for Stage 7 offline group messaging.
 *
 * Security note: Membership validation enforces owner permissions and monotonic versioning
 * structurally on top of the current Stage 6 node identity model. Cryptographic signatures
 * and E2E group encryption are not yet implemented.
 */
object GroupProtocol {
    const val GROUP_CONV_PREFIX = "conv-group-"
    const val GROUP_CONTACT_PREFIX = "group-"
    const val GROUP_ID_PREFIX = "grp-"
    const val GROUP_ENV_PREFIX = "gm|"

    fun conversationIdFor(groupId: String): String = "$GROUP_CONV_PREFIX$groupId"
    fun contactIdFor(groupId: String): String = "$GROUP_CONTACT_PREFIX$groupId"
    fun isGroupConversation(conversationId: String): Boolean = conversationId.startsWith(GROUP_CONV_PREFIX)
    fun groupIdFromConversation(conversationId: String): String? =
        if (isGroupConversation(conversationId)) conversationId.removePrefix(GROUP_CONV_PREFIX) else null

    /**
     * Generates a recipient-unique mesh envelope ID so intermediate relays forward every
     * intended member's copy instead of suppressing the 2nd+ member as a duplicate.
     */
    fun envelopeIdForRecipient(messageId: String, recipientPeerId: String): String =
        "$GROUP_ENV_PREFIX$messageId|$recipientPeerId"

    /**
     * Parses a recipient-unique envelope ID back into `(logicalMessageId, recipientPeerId)`.
     */
    fun parseEnvelopeId(envelopeMessageId: String): Pair<String, String>? {
        if (!envelopeMessageId.startsWith(GROUP_ENV_PREFIX)) return null
        val rest = envelopeMessageId.removePrefix(GROUP_ENV_PREFIX)
        val sep = rest.lastIndexOf('|')
        if (sep <= 0 || sep >= rest.lastIndex) return null
        return rest.substring(0, sep) to rest.substring(sep + 1)
    }

    /**
     * Validates an incoming [GroupSyncPayload] against the local group snapshot (if any).
     * Rejects stale versions, owner hijacking, and unauthorized non-owner edits.
     */
    fun validateIncomingSync(
        existing: GroupInfo?,
        incoming: GroupSyncPayload,
        originPeerId: String
    ): Boolean {
        if (incoming.version <= 0 || incoming.groupId.isBlank() || incoming.name.isBlank()) return false
        if (existing != null) {
            if (incoming.version <= existing.version) return false
            if (incoming.ownerPeerId != existing.ownerPeerId) return false // Cannot transfer/hijack owner
        }
        return when (incoming.action) {
            GroupSyncAction.CREATE,
            GroupSyncAction.UPDATE_MEMBERS,
            GroupSyncAction.REMOVE_MEMBER,
            GroupSyncAction.RENAME -> originPeerId == incoming.ownerPeerId
            GroupSyncAction.LEAVE -> incoming.targetPeerId == originPeerId
        }
    }
}
