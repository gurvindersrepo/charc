package com.campus.charcoal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.campus.charcoal.data.local.entity.MeshRelayEventEntity

@Dao
interface MeshRelayDao {
    @Query("SELECT EXISTS(SELECT 1 FROM mesh_relay_events WHERE messageId = :messageId)")
    suspend fun hasSeen(messageId: String): Boolean

    @Query("SELECT * FROM mesh_relay_events WHERE messageId = :messageId LIMIT 1")
    suspend fun getById(messageId: String): MeshRelayEventEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(event: MeshRelayEventEntity)

    @Query("UPDATE mesh_relay_events SET status = :status, updatedAtMillis = :updatedAt WHERE messageId = :messageId")
    suspend fun updateStatus(messageId: String, status: String, updatedAt: Long)

    @Query("UPDATE mesh_relay_events SET status = :status, forwardAttempts = forwardAttempts + 1, updatedAtMillis = :updatedAt WHERE messageId = :messageId")
    suspend fun updateStatusAndIncrementAttempt(messageId: String, status: String, updatedAt: Long)

    @Query("SELECT * FROM mesh_relay_events WHERE status = 'QUEUED' AND forwardAttempts < :maxAttempts ORDER BY createdAtMillis ASC")
    suspend fun getQueuedForForwarding(maxAttempts: Int): List<MeshRelayEventEntity>

    @Query("SELECT COUNT(*) FROM mesh_relay_events WHERE status = 'QUEUED'")
    suspend fun countPendingRelay(): Int
}
