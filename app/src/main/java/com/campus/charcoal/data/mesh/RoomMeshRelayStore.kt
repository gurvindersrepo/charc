package com.campus.charcoal.data.mesh

import com.campus.charcoal.data.local.dao.MeshRelayDao
import com.campus.charcoal.data.local.entity.MeshRelayEventEntity

class RoomMeshRelayStore(
    private val dao: MeshRelayDao
) : MeshRelayStore {

    override suspend fun hasSeen(messageId: String): Boolean = dao.hasSeen(messageId)

    override suspend fun upsertRecord(record: MeshRelayRecord) {
        dao.upsert(record.toEntity())
    }

    override suspend fun getRecord(messageId: String): MeshRelayRecord? =
        dao.getById(messageId)?.toDomain()

    override suspend fun updateStatus(
        messageId: String,
        status: MeshRelayRecordStatus,
        updatedAtMillis: Long,
        incrementAttempt: Boolean
    ) {
        if (incrementAttempt) {
            dao.updateStatusAndIncrementAttempt(messageId, status.name, updatedAtMillis)
        } else {
            dao.updateStatus(messageId, status.name, updatedAtMillis)
        }
    }

    override suspend fun getQueuedForForwarding(maxAttempts: Int): List<MeshRelayRecord> =
        dao.getQueuedForForwarding(maxAttempts).map { it.toDomain() }

    override suspend fun countPendingRelay(): Int = dao.countPendingRelay()

    private fun MeshRelayRecord.toEntity(): MeshRelayEventEntity = MeshRelayEventEntity(
        messageId = messageId,
        originPeerId = originPeerId,
        destinationPeerId = destinationPeerId,
        payloadType = payloadType,
        envelopeJson = envelopeJson,
        status = status.name,
        lastSenderPeerId = lastSenderPeerId,
        ttl = ttl,
        hopCount = hopCount,
        forwardAttempts = forwardAttempts,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis
    )

    private fun MeshRelayEventEntity.toDomain(): MeshRelayRecord = MeshRelayRecord(
        messageId = messageId,
        originPeerId = originPeerId,
        destinationPeerId = destinationPeerId,
        payloadType = payloadType,
        envelopeJson = envelopeJson,
        status = runCatching { MeshRelayRecordStatus.valueOf(status) }.getOrDefault(MeshRelayRecordStatus.FAILED),
        lastSenderPeerId = lastSenderPeerId,
        ttl = ttl,
        hopCount = hopCount,
        forwardAttempts = forwardAttempts,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis
    )
}
