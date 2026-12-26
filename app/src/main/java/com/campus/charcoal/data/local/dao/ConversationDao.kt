package com.campus.charcoal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.campus.charcoal.data.local.entity.ConversationEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query(
        """
        SELECT * FROM conversations
        ORDER BY isPinned DESC,
                 CASE WHEN isPinned = 1 THEN COALESCE(pinnedAtMillis, 0) ELSE 0 END DESC,
                 lastMessageTimestamp DESC
        """
    )
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ConversationEntity?

    @Query("UPDATE conversations SET unreadCount = 0 WHERE id = :conversationId")
    suspend fun clearUnread(conversationId: String)

    @Query("UPDATE conversations SET isPinned = :pinned, pinnedAtMillis = :pinnedAtMillis WHERE id = :conversationId")
    suspend fun updatePinState(conversationId: String, pinned: Boolean, pinnedAtMillis: Long?)

    @Query(
        """
        UPDATE conversations
        SET lastMessagePreview = :preview,
            lastMessageTimestamp = :timestamp,
            isLastMessageFromMe = :isFromMe,
            lastMessageStatus = :status,
            unreadCount = CASE WHEN :incrementUnread = 1 THEN unreadCount + 1 ELSE 0 END
        WHERE id = :conversationId
        """
    )
    suspend fun updateLatestMessage(
        conversationId: String,
        preview: String,
        timestamp: Long,
        isFromMe: Boolean,
        status: String,
        incrementUnread: Boolean
    )

    @Query(
        """
        UPDATE conversations
        SET lastMessageStatus = :status
        WHERE id = :conversationId
          AND isLastMessageFromMe = 1
          AND lastMessageTimestamp = :expectedTimestamp
        """
    )
    suspend fun updateLatestMessageStatusIfMatches(
        conversationId: String,
        expectedTimestamp: Long,
        status: String
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    suspend fun deleteById(conversationId: String)

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()
}
