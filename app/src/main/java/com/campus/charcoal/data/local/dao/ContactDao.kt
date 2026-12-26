package com.campus.charcoal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.campus.charcoal.data.local.entity.ContactEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY displayName ASC")
    fun observeAll(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(contact: ContactEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(contacts: List<ContactEntity>)

    @Query("UPDATE contacts SET connectionState = :state, lastSeenLabel = :lastSeen, hopCount = 0")
    suspend fun markAllConnectionState(state: String, lastSeen: String)

    @Query("UPDATE contacts SET avatarLocalPath = :localPath, avatarSha256 = :sha256 WHERE id = :id")
    suspend fun updateAvatar(id: String, localPath: String, sha256: String)
}
