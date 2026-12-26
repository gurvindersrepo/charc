package com.campus.charcoal.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.campus.charcoal.data.local.dao.ContactDao
import com.campus.charcoal.data.local.dao.ConversationDao
import com.campus.charcoal.data.local.dao.MessageDao
import com.campus.charcoal.data.local.entity.ContactEntity
import com.campus.charcoal.data.local.entity.ConversationEntity
import com.campus.charcoal.data.local.entity.MessageEntity

/**
 * Local SQLite database for persisting offline peer contacts, conversations,
 * and messages across app restarts.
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

        /**
         * Placeholder for future explicit schema migrations (e.g. version 1 -> 2).
         * Add new [Migration] objects here instead of using destructive fallback
         * so user chat history is preserved across upgrades.
         */
        val ALL_MIGRATIONS: Array<Migration> = emptyArray()

        @Volatile
        private var instance: CharcoalDatabase? = null

        fun getInstance(context: Context): CharcoalDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CharcoalDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
