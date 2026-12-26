package com.campus.charcoal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.campus.charcoal.data.local.entity.DeletedConversationEntity

@Dao
interface DeletedConversationDao {
    @Query("SELECT EXISTS(SELECT 1 FROM deleted_conversations WHERE conversationId = :conversationId)")
    suspend fun isDeleted(conversationId: String): Boolean

    @Query("SELECT * FROM deleted_conversations WHERE conversationId = :conversationId LIMIT 1")
    suspend fun getById(conversationId: String): DeletedConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tombstone: DeletedConversationEntity)

    @Query("DELETE FROM deleted_conversations WHERE conversationId = :conversationId")
    suspend fun delete(conversationId: String)
}
