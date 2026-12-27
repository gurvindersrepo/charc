package com.campus.charcoal.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.campus.charcoal.data.local.dao.ContactDao
import com.campus.charcoal.data.local.dao.ConversationDao
import com.campus.charcoal.data.local.dao.DeletedConversationDao
import com.campus.charcoal.data.local.dao.GroupDao
import com.campus.charcoal.data.local.dao.MeshRelayDao
import com.campus.charcoal.data.local.dao.MessageDao
import com.campus.charcoal.data.local.dao.OutboxDao
import com.campus.charcoal.data.local.dao.ReactionDao
import com.campus.charcoal.data.local.entity.ContactEntity
import com.campus.charcoal.data.local.entity.ConversationEntity
import com.campus.charcoal.data.local.entity.DeletedConversationEntity
import com.campus.charcoal.data.local.entity.GroupEntity
import com.campus.charcoal.data.local.entity.GroupMemberEntity
import com.campus.charcoal.data.local.entity.GroupMessageDeliveryEntity
import com.campus.charcoal.data.local.entity.MeshRelayEventEntity
import com.campus.charcoal.data.local.entity.MessageEntity
import com.campus.charcoal.data.local.entity.OutboxEventEntity
import com.campus.charcoal.data.local.entity.ReactionEntity

/**
 * Local SQLite database for Charcoal offline messaging.
 * Preserves all user history across schema versions via explicit non-destructive migrations.
 */
@Database(
    entities = [
        ContactEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        ReactionEntity::class,
        OutboxEventEntity::class,
        DeletedConversationEntity::class,
        MeshRelayEventEntity::class,
        GroupEntity::class,
        GroupMemberEntity::class,
        GroupMessageDeliveryEntity::class
    ],
    version = 8,
    exportSchema = false
)
abstract class CharcoalDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun reactionDao(): ReactionDao
    abstract fun outboxDao(): OutboxDao
    abstract fun deletedConversationDao(): DeletedConversationDao
    abstract fun meshRelayDao(): MeshRelayDao
    abstract fun groupDao(): GroupDao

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

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN pinnedAtMillis INTEGER")
                db.execSQL("ALTER TABLE reactions ADD COLUMN eventId TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS outbox_events (
                        eventId TEXT NOT NULL PRIMARY KEY,
                        conversationId TEXT NOT NULL,
                        peerId TEXT NOT NULL,
                        eventType TEXT NOT NULL,
                        payloadJson TEXT NOT NULL,
                        status TEXT NOT NULL,
                        retryCount INTEGER NOT NULL,
                        maxRetries INTEGER NOT NULL,
                        lastError TEXT,
                        createdAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_events_peerId ON outbox_events(peerId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_events_conversationId ON outbox_events(conversationId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_events_status ON outbox_events(status)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS deleted_conversations (
                        conversationId TEXT NOT NULL PRIMARY KEY,
                        peerId TEXT NOT NULL,
                        deletedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS mesh_relay_events (
                        messageId TEXT NOT NULL PRIMARY KEY,
                        originPeerId TEXT NOT NULL,
                        destinationPeerId TEXT NOT NULL,
                        payloadType TEXT NOT NULL,
                        envelopeJson TEXT NOT NULL,
                        status TEXT NOT NULL,
                        lastSenderPeerId TEXT,
                        ttl INTEGER NOT NULL,
                        hopCount INTEGER NOT NULL,
                        forwardAttempts INTEGER NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mesh_relay_events_destinationPeerId ON mesh_relay_events(destinationPeerId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mesh_relay_events_status ON mesh_relay_events(status)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_mesh_relay_events_createdAtMillis ON mesh_relay_events(createdAtMillis)")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN senderDisplayName TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS groups (
                        groupId TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        ownerPeerId TEXT NOT NULL,
                        version INTEGER NOT NULL,
                        avatarColorIndex INTEGER NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS group_members (
                        groupId TEXT NOT NULL,
                        peerId TEXT NOT NULL,
                        displayName TEXT NOT NULL,
                        role TEXT NOT NULL,
                        joinedAtMillis INTEGER NOT NULL,
                        PRIMARY KEY(groupId, peerId)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_group_members_groupId ON group_members(groupId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_group_members_peerId ON group_members(peerId)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS group_message_deliveries (
                        messageId TEXT NOT NULL,
                        groupId TEXT NOT NULL,
                        recipientPeerId TEXT NOT NULL,
                        status TEXT NOT NULL,
                        updatedAtMillis INTEGER NOT NULL,
                        PRIMARY KEY(messageId, recipientPeerId)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_group_message_deliveries_messageId ON group_message_deliveries(messageId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_group_message_deliveries_recipientPeerId ON group_message_deliveries(recipientPeerId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_group_message_deliveries_groupId ON group_message_deliveries(groupId)")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN audioDurationMs INTEGER")
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8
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
