package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey val groupId: String,
    val name: String,
    val ownerPeerId: String,
    val version: Int = 1,
    val avatarColorIndex: Int = 0,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)
