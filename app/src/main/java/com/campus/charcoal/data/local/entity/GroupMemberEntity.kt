package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "group_members",
    primaryKeys = ["groupId", "peerId"],
    indices = [Index("groupId"), Index("peerId")]
)
data class GroupMemberEntity(
    val groupId: String,
    val peerId: String,
    val displayName: String,
    val role: String, // "OWNER" or "MEMBER"
    val joinedAtMillis: Long
)
