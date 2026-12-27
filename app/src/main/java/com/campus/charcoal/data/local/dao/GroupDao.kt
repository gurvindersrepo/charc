package com.campus.charcoal.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.campus.charcoal.data.local.entity.GroupEntity
import com.campus.charcoal.data.local.entity.GroupMemberEntity
import com.campus.charcoal.data.local.entity.GroupMessageDeliveryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupDao {
    @Query("SELECT * FROM groups ORDER BY updatedAtMillis DESC")
    fun observeAllGroups(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups WHERE groupId = :groupId LIMIT 1")
    fun observeGroup(groupId: String): Flow<GroupEntity?>

    @Query("SELECT * FROM groups WHERE groupId = :groupId LIMIT 1")
    suspend fun getGroup(groupId: String): GroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: GroupEntity)

    @Query("DELETE FROM groups WHERE groupId = :groupId")
    suspend fun deleteGroup(groupId: String)

    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY role DESC, displayName ASC")
    fun observeMembers(groupId: String): Flow<List<GroupMemberEntity>>

    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY role DESC, displayName ASC")
    suspend fun getMembers(groupId: String): List<GroupMemberEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMembers(members: List<GroupMemberEntity>)

    @Query("DELETE FROM group_members WHERE groupId = :groupId AND peerId = :peerId")
    suspend fun removeMember(groupId: String, peerId: String)

    @Query("DELETE FROM group_members WHERE groupId = :groupId")
    suspend fun clearMembers(groupId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDelivery(delivery: GroupMessageDeliveryEntity)

    @Query("SELECT * FROM group_message_deliveries WHERE messageId = :messageId")
    suspend fun getDeliveriesForMessage(messageId: String): List<GroupMessageDeliveryEntity>

    @Query("SELECT * FROM group_message_deliveries WHERE groupId = :groupId")
    fun observeDeliveriesForGroup(groupId: String): Flow<List<GroupMessageDeliveryEntity>>

    @Query("UPDATE group_message_deliveries SET status = :status, updatedAtMillis = :updatedAt WHERE messageId = :messageId AND recipientPeerId = :recipientPeerId")
    suspend fun updateDeliveryStatus(
        messageId: String,
        recipientPeerId: String,
        status: String,
        updatedAt: Long
    )

    @Query("DELETE FROM group_message_deliveries WHERE groupId = :groupId")
    suspend fun clearDeliveriesForGroup(groupId: String)
}
