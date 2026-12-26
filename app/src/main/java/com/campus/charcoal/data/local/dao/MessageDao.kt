package com.campus.charcoal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.campus.charcoal.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Query(
        """
        SELECT * FROM messages
        WHERE conversationId = :conversationId
        ORDER BY timestampMillis ASC, id ASC
        """
    )
    fun observeForConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE id = :messageId LIMIT 1")
    suspend fun getById(messageId: String): MessageEntity?

    /**
     * Inserts a message only if its unique ID does not already exist.
     * Returns -1L when a duplicate message ID is ignored by SQLite.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: MessageEntity): Long

    @Query("UPDATE messages SET status = :status, errorReason = :errorReason WHERE id = :messageId")
    suspend fun updateStatusAndError(messageId: String, status: String, errorReason: String?)

    @Query(
        """
        SELECT COUNT(*) FROM messages
        WHERE conversationId = :conversationId
          AND isFromMe = 1
          AND status IN (:statuses)
        """
    )
    fun observeOutgoingCountByStatus(conversationId: String, statuses: List<String>): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM messages
        WHERE conversationId = :conversationId
          AND isFromMe = 1
          AND status IN (:statuses)
        """
    )
    suspend fun countOutgoingByStatus(conversationId: String, statuses: List<String>): Int

    /**
     * Marks any in-flight messages interrupted by an app crash/restart as FAILED
     * so they never hang forever in Pending or Sending state.
     */
    @Query(
        """
        UPDATE messages
        SET status = :failedStatus,
            errorReason = :reason
        WHERE status IN (:inFlightStatuses)
        """
    )
    suspend fun reconcileInFlightMessages(
        inFlightStatuses: List<String>,
        failedStatus: String,
        reason: String
    )

    @Query("SELECT MAX(timestampMillis) FROM messages WHERE conversationId = :conversationId")
    suspend fun getMaxTimestampForConversation(conversationId: String): Long?

    @Query("DELETE FROM messages")
    suspend fun deleteAll()
}
