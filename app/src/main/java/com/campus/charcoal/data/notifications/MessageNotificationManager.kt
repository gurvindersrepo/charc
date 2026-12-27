package com.campus.charcoal.data.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.campus.charcoal.MainActivity
import java.util.Collections
import java.util.LinkedHashMap

/**
 * Pure-Kotlin gate enforcing notification rules:
 * - Never notifies for own messages.
 * - Never notifies for the conversation currently open on screen.
 * - Deduplicates message IDs across relays and transports (Bluetooth + Wi-Fi Direct).
 */
class NotificationGate(private val maxRememberedIds: Int = 500) {
    private val notifiedIds: MutableSet<String> = Collections.newSetFromMap(
        object : LinkedHashMap<String, Boolean>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
                size > maxRememberedIds
        }
    )

    @Synchronized
    fun shouldNotify(
        messageId: String,
        isFromMe: Boolean,
        isActiveConversation: Boolean
    ): Boolean {
        if (messageId.isBlank() || isFromMe || isActiveConversation) return false
        return notifiedIds.add(messageId)
    }

    @Synchronized
    fun hasNotified(messageId: String): Boolean = messageId in notifiedIds
}

/**
 * Manages grouped, sound-enabled Android notifications for persisted incoming Charcoal messages
 * arriving over either Bluetooth RFCOMM or Wi-Fi Direct.
 */
class MessageNotificationManager(context: Context) {
    private val appContext = context.applicationContext
    private val gate = NotificationGate()
    private val recentLinesByConv = mutableMapOf<String, ArrayDeque<String>>()

    init {
        ensureChannel()
    }

    fun notifyIncomingMessage(
        conversationId: String,
        messageId: String,
        senderName: String,
        previewText: String,
        groupName: String? = null,
        isFromMe: Boolean = false,
        isActiveConversation: Boolean = false
    ) {
        if (!gate.shouldNotify(messageId, isFromMe, isActiveConversation)) return
        if (!hasPostPermission()) return

        ensureChannel()

        val title = if (!groupName.isNullOrBlank()) groupName else senderName
        val line = if (!groupName.isNullOrBlank()) "$senderName: $previewText" else previewText

        val lines = synchronized(recentLinesByConv) {
            val deque = recentLinesByConv.getOrPut(conversationId) { ArrayDeque() }
            deque.addLast(line)
            while (deque.size > MAX_INBOX_LINES) deque.removeFirst()
            deque.toList()
        }

        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
        }
        val notifId = notificationIdFor(conversationId)
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val style = NotificationCompat.InboxStyle()
            .setBigContentTitle(title)
        lines.forEach { style.addLine(it) }

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(line)
            .setStyle(style)
            .setNumber(lines.size)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup(GROUP_KEY)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(appContext).notify(notifId, notification)
        }
    }

    fun clearConversation(conversationId: String) {
        synchronized(recentLinesByConv) {
            recentLinesByConv.remove(conversationId)
        }
        runCatching {
            NotificationManagerCompat.from(appContext).cancel(notificationIdFor(conversationId))
        }
    }

    private fun hasPostPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun ensureChannel() {
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Messages",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming offline Bluetooth and Wi-Fi Direct messages."
            enableVibration(true)
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun notificationIdFor(conversationId: String): Int =
        BASE_NOTIFICATION_ID + (kotlin.math.abs(conversationId.hashCode()) % 10_000)

    companion object {
        const val CHANNEL_ID = "charcoal_messages"
        const val GROUP_KEY = "com.campus.charcoal.MESSAGES"
        const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
        private const val BASE_NOTIFICATION_ID = 5000
        private const val MAX_INBOX_LINES = 5
    }
}
