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

    @Query("SELECT imageLocalPath FROM messages WHERE conversationId = :conversationId AND imageLocalPath IS NOT NULL")
    suspend fun getImagePathsForConversation(conversationId: String): List<String>

    @Query("SELECT COUNT(*) FROM messages WHERE imageLocalPath = :path")
    suspend fun countByImageLocalPath(path: String): Int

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

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: String)

    @Query("DELETE FROM messages")
    suspend fun deleteAll()
}
