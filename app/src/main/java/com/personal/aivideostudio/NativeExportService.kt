package com.personal.aivideostudio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

class NativeExportService : Service() {
    companion object {
        const val ACTION_START = "com.personal.aivideostudio.export.START"
        const val ACTION_PROGRESS = "com.personal.aivideostudio.export.PROGRESS"
        const val ACTION_STOP = "com.personal.aivideostudio.export.STOP"
        const val ACTION_TIMEOUT = "com.personal.aivideostudio.export.TIMEOUT"
        const val EXTRA_PROGRESS = "progress"
        private const val CHANNEL_ID = "native_video_export"
        private const val NOTIFICATION_ID = 7314
    }

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Video export",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress while Vision Craft Studio renders a video."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_PROGRESS -> {
                val progress = intent.getIntExtra(EXTRA_PROGRESS, 0).coerceIn(0, 100)
                startAsForeground(buildNotification(progress))
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, buildNotification(progress))
            }
            else -> startAsForeground(buildNotification(0))
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Notify the Activity so it can cancel the Media3 Transformer.
        sendBroadcast(Intent(ACTION_TIMEOUT).setPackage(packageName))
        // Android 15 requires mediaProcessing foreground services to stop promptly
        // after its time budget expires.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf(startId)
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 35) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(progress: Int): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Exporting video")
            .setContentText(if (progress > 0) "Rendering video: $progress%" else "Preparing video export")
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
