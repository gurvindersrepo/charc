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
import com.campus.charcoal.data.local.dao.ReactionDao
import com.campus.charcoal.data.local.entity.ContactEntity
import com.campus.charcoal.data.local.entity.ConversationEntity
import com.campus.charcoal.data.local.entity.MessageEntity
import com.campus.charcoal.data.local.entity.ReactionEntity

/**
 * Local SQLite database for persisting offline peer contacts, cached avatar references,
 * conversations, text/image messages, reply references, and emoji reactions across restarts.
 */
@Database(
    entities = [
        ContactEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        ReactionEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class CharcoalDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun reactionDao(): ReactionDao

    companion object {
        const val DATABASE_NAME = "charcoal_campus.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN errorReason TEXT")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN messageType TEXT NOT NULL DEFAULT 'TEXT'")
                db.execSQL("ALTER TABLE messages ADD COLUMN imageLocalPath TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN imageMimeType TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN imageSizeBytes INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN imageSha256 TEXT")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN replyToMessageId TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN replyToSenderName TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN replyToPreviewText TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN replyToIsImage INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE contacts ADD COLUMN avatarLocalPath TEXT")
                db.execSQL("ALTER TABLE contacts ADD COLUMN avatarSha256 TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS reactions (
                        messageId TEXT NOT NULL,
                        senderId TEXT NOT NULL,
                        emoji TEXT NOT NULL,
                        timestampMillis INTEGER NOT NULL,
                        isMine INTEGER NOT NULL,
                        PRIMARY KEY(messageId, senderId)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_reactions_messageId ON reactions(messageId)")
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4
        )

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
