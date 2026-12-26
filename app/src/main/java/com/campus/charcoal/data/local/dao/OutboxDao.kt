package com.campus.charcoal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.campus.charcoal.data.local.entity.OutboxEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox_events WHERE peerId = :peerId AND status IN (:statuses) AND retryCount < maxRetries ORDER BY createdAtMillis ASC")
    suspend fun getRetryableForPeer(peerId: String, statuses: List<String>): List<OutboxEventEntity>

    @Query("SELECT * FROM outbox_events WHERE eventId = :eventId LIMIT 1")
    suspend fun getById(eventId: String): OutboxEventEntity?

    @Query("SELECT * FROM outbox_events WHERE conversationId = :conversationId ORDER BY createdAtMillis ASC")
    fun observeForConversation(conversationId: String): Flow<List<OutboxEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(event: OutboxEventEntity)

    @Query("UPDATE outbox_events SET status = :status, lastError = :error, updatedAtMillis = :updatedAt WHERE eventId = :eventId")
    suspend fun updateStatus(eventId: String, status: String, error: String?, updatedAt: Long)

    @Query("UPDATE outbox_events SET status = :status, retryCount = retryCount + 1, lastError = :error, updatedAtMillis = :updatedAt WHERE eventId = :eventId")
    suspend fun markRetryAttempt(eventId: String, status: String, error: String?, updatedAt: Long)

    @Query("UPDATE outbox_events SET status = 'QUEUED', updatedAtMillis = :updatedAt WHERE status = 'SENDING'")
    suspend fun resetInFlightToQueued(updatedAt: Long)

    @Query("DELETE FROM outbox_events WHERE eventId = :eventId")
    suspend fun deleteById(eventId: String)

    @Query("DELETE FROM outbox_events WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: String)

    @Query("DELETE FROM outbox_events")
    suspend fun deleteAll()
}
