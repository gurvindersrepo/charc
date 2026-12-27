package com.campus.charcoal.data.transport

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.campus.charcoal.CharcoalApplication
import com.campus.charcoal.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Lightweight foreground service (`connectedDevice`) that keeps Bluetooth RFCOMM listening
 * alive while the app is backgrounded or the screen locks — subject to Android OS and OEM
 * battery optimization policies (uninterrupted background execution is never guaranteed).
 */
class CharcoalConnectionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification("Offline link ready · listening")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
            // Android 12+ may throw ForegroundServiceStartNotAllowedException if started from background
            stopSelf()
            return START_NOT_STICKY
        }

        val transport = (application as CharcoalApplication).container.offlineTransport
        transport.refreshEnvironment()
        if (BluetoothPermissions.hasConnectPermission(this)) {
            transport.startListening()
        }

        if (observerJob?.isActive != true) {
            observerJob = serviceScope.launch {
                transport.observeConnectionState().collectLatest { status ->
                    val text = when {
                        status.connectedPeers.size > 1 ->
                            "Connected to ${status.connectedPeers.size} peers · Mesh relay active"
                        status.state == PeerConnectionState.CONNECTED ->
                            "Connected to ${status.connectedPeer?.name ?: "peer"}"
                        status.state == PeerConnectionState.CONNECTING -> "Connecting to peer…"
                        status.state == PeerConnectionState.SEARCHING -> "Scanning for nearby devices…"
                        else -> if (status.isListening) {
                            "Listening for nearby Charcoal peers"
                        } else if (!status.bluetoothEnabled) {
                            "Bluetooth turned off"
                        } else {
                            "Offline link standby"
                        }
                    }
                    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    manager?.notify(NOTIFICATION_ID, buildNotification(text))
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Charcoal Offline Link",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps direct Bluetooth listening active while Charcoal is in the background."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Charcoal")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "charcoal_bt_link"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_STOP = "com.campus.charcoal.action.STOP_CONNECTION_SERVICE"

        fun startIfPermitted(context: Context) {
            if (!BluetoothPermissions.hasConnectPermission(context)) return
            val intent = Intent(context, CharcoalConnectionService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CharcoalConnectionService::class.java))
            }
        }
    }
}
