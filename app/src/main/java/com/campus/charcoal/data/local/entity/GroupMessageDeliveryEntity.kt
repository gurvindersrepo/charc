package com.campus.charcoal.data.local.entity

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "group_message_deliveries",
    primaryKeys = ["messageId", "recipientPeerId"],
    indices = [Index("messageId"), Index("recipientPeerId"), Index("groupId")]
)
data class GroupMessageDeliveryEntity(
    val messageId: String,
    val groupId: String,
    val recipientPeerId: String,
    val status: String, // "QUEUED", "SENT", "DELIVERED", "FAILED"
    val updatedAtMillis: Long
)
