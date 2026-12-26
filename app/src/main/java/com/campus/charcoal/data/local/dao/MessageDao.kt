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

    /**
     * Inserts a message only if its unique ID does not already exist.
     * Returns -1L when a duplicate message ID is ignored by SQLite.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: MessageEntity): Long

    @Query("UPDATE messages SET status = :status WHERE id = :messageId")
    suspend fun updateStatus(messageId: String, status: String)

    /**
     * Marks any in-flight messages interrupted by an app crash/restart as FAILED
     * so they never hang forever in Pending or Sending state.
     */
    @Query(
        """
        UPDATE messages
        SET status = :failedStatus
        WHERE status IN (:inFlightStatuses)
        """
    )
    suspend fun reconcileInFlightMessages(
        inFlightStatuses: List<String>,
        failedStatus: String
    )

    @Query("SELECT MAX(timestampMillis) FROM messages WHERE conversationId = :conversationId")
    suspend fun getMaxTimestampForConversation(conversationId: String): Long?

    @Query("DELETE FROM messages")
    suspend fun deleteAll()
}
