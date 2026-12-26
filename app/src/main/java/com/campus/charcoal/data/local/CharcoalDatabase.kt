package com.campus.charcoal.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.campus.charcoal.data.local.dao.ContactDao
import com.campus.charcoal.data.local.dao.ConversationDao
import com.campus.charcoal.data.local.dao.MessageDao
import com.campus.charcoal.data.local.entity.ContactEntity
import com.campus.charcoal.data.local.entity.ConversationEntity
import com.campus.charcoal.data.local.entity.MessageEntity

/**
 * Room database schema prepared for the upcoming persistent storage layer.
 * Currently the UI runs on [com.campus.charcoal.data.repository.DemoMessengerRepository]
 * with realistic local sample data. When enabling on-device persistence and peer sync,
 * add the KSP Room compiler plugin and bind a Room-backed repository implementation.
 */
@Database(
    entities = [
        ContactEntity::class,
        ConversationEntity::class,
        MessageEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class CharcoalDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao

    companion object {
        const val DATABASE_NAME = "charcoal_campus.db"
    }
}
