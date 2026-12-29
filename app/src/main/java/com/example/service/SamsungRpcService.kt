package com.example.service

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
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.SamRpcApp
import com.example.model.ConnectionState
import com.example.model.DetectedGame
import com.example.model.RpcConfig

class SamsungRpcService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = (application as SamRpcApp).rpcController
        when (intent?.action) {
            ACTION_STOP -> {
                isServiceRunning = false
                controller.disconnectGatewayInternal()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                val notification = buildNotification(
                    context = this,
                    state = controller.runtimeState.value.connectionState,
                    config = controller.config.value,
                    detectedGame = controller.runtimeState.value.detectedGame,
                )
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
                isServiceRunning = true
                if (!controller.preferences.getToken().isNullOrBlank()) {
                    controller.connectGatewayInternal()
                } else {
                    isServiceRunning = false
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        isServiceRunning = false
        (application as SamRpcApp).rpcController.handleServiceTimeout()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        isServiceRunning = false
        (application as SamRpcApp).rpcController.disconnectGatewayInternal()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.example.action.START_RPC"
        const val ACTION_STOP = "com.example.action.STOP_RPC"
        private const val CHANNEL_ID = "samrpc_status_channel"
        private const val NOTIFICATION_ID = 4101

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        fun refreshNotificationIfRunning(
            context: Context,
            state: ConnectionState,
            config: RpcConfig,
            detectedGame: DetectedGame? = null,
        ) {
            if (!isServiceRunning) return
            if (state is ConnectionState.Offline || state is ConnectionState.Error) {
                isServiceRunning = false
                val stopIntent = Intent(context, SamsungRpcService::class.java).apply {
                    action = ACTION_STOP
                }
                try {
                    context.stopService(stopIntent)
                } catch (_: Exception) {
                    // Service already stopped
                }
                return
            }
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            ensureChannel(context)
            manager.notify(NOTIFICATION_ID, buildNotification(context, state, config, detectedGame))
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(NotificationManager::class.java) ?: return
                if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.notification_channel_name),
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = context.getString(R.string.notification_channel_description)
                        setShowBadge(false)
                        enableVibration(false)
                        setSound(null, null)
                    }
                    manager.createNotificationChannel(channel)
                }
            }
        }

        private fun buildNotification(
            context: Context,
            state: ConnectionState,
            config: RpcConfig,
            detectedGame: DetectedGame?,
        ): Notification {
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPendingIntent = PendingIntent.getActivity(
                context,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val stopIntent = Intent(context, SamsungRpcService::class.java).apply {
                action = ACTION_STOP
            }
            val stopPendingIntent = PendingIntent.getService(
                context,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val title = when (state) {
                is ConnectionState.Live -> context.getString(R.string.notification_title_live)
                is ConnectionState.Reconnecting -> context.getString(R.string.notification_title_reconnecting)
                else -> context.getString(R.string.notification_title_connecting)
            }

            val activeActivity = if (config.autoDetectGames && detectedGame != null) {
                detectedGame.displayName
            } else {
                config.effectiveActivityName
            }
            val custom = config.customStatus.trim()
            val text = if (custom.isNotEmpty()) {
                "Playing $activeActivity • $custom"
            } else {
                "Playing $activeActivity"
            }

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_rpc)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openPendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(
                    R.drawable.ic_power,
                    context.getString(R.string.notification_action_stop),
                    stopPendingIntent,
                )
                .build()
        }
    }
}
