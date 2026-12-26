package com.campus.charcoal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.campus.charcoal.data.local.entity.ReactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReactionDao {
    @Query("SELECT * FROM reactions ORDER BY timestampMillis ASC")
    fun observeAll(): Flow<List<ReactionEntity>>

    @Query("SELECT * FROM reactions WHERE messageId = :messageId ORDER BY timestampMillis ASC")
    fun observeForMessage(messageId: String): Flow<List<ReactionEntity>>

    @Query("SELECT * FROM reactions WHERE messageId = :messageId AND senderId = :senderId LIMIT 1")
    suspend fun getForUser(messageId: String, senderId: String): ReactionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(reaction: ReactionEntity)

    @Query("DELETE FROM reactions WHERE messageId = :messageId AND senderId = :senderId")
    suspend fun deleteForUser(messageId: String, senderId: String)

    @Query("DELETE FROM reactions WHERE messageId IN (SELECT id FROM messages WHERE conversationId = :conversationId)")
    suspend fun deleteForConversation(conversationId: String)

    @Query("DELETE FROM reactions")
    suspend fun deleteAll()
}
