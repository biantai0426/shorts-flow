package com.shortsflow.app.camera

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
import com.shortsflow.app.MainActivity
import com.shortsflow.app.ShortsFlowApp

/**
 * Transparent Android Foreground Service required while camera/microphone monitoring is active.
 * Always displays a clear, persistent notification showing active/recording status with a Stop button.
 */
class CameraMonitorService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                (application as? ShortsFlowApp)?.cameraController?.stopActiveMode()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START_OR_UPDATE, null -> {
                val isRecording = intent?.getBooleanExtra(EXTRA_IS_RECORDING, false) ?: false
                val isBroadcast = intent?.getBooleanExtra(EXTRA_IS_BROADCAST, false) ?: false
                val includeAudio = intent?.getBooleanExtra(EXTRA_INCLUDE_AUDIO, false) ?: false
                val elapsedSec = intent?.getLongExtra(EXTRA_ELAPSED_SEC, 0L) ?: 0L

                val notification = buildNotification(isRecording, isBroadcast, elapsedSec)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val fgsType = if (includeAudio) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    } else {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                    }
                    startForeground(NOTIFICATION_ID, notification, fgsType)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(
        isRecording: Boolean,
        isBroadcast: Boolean,
        elapsedSec: Long
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, CameraMonitorService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = when {
            isRecording -> "見守りカメラ 録画中 (${formatElapsed(elapsedSec)})"
            isBroadcast -> "見守りカメラ 配信中"
            else -> "見守りカメラ 稼働中"
        }
        val content = when {
            isRecording -> "録画データは暗号化してアプリ専用領域に保存されます"
            isBroadcast -> "ローカルネットワーク経由で映像を配信しています"
            else -> "単体カメラモードが稼働しています"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "カメラを終了", stopPending)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "見守りカメラ稼働通知",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "見守りカメラの稼働中・録画中を常に通知します"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun formatElapsed(sec: Long): String {
        val m = sec / 60
        val s = sec % 60
        return "%02d:%02d".format(m, s)
    }

    companion object {
        private const val CHANNEL_ID = "shortsflow_camera_monitor"
        private const val LIGHT_CHANNEL_ID = "shortsflow_camera_light_events"
        private const val CLIENT_NOTIFY_CHANNEL_ID = "shortsflow_camera_client_notify"
        private const val NOTIFICATION_ID = 4102
        private const val FRONT_LIGHT_NOTIFICATION_ID = 4103
        private const val CLIENT_NOTIFY_NOTIFICATION_ID = 4104

        const val ACTION_START_OR_UPDATE = "com.shortsflow.app.camera.ACTION_START_OR_UPDATE"
        const val ACTION_STOP = "com.shortsflow.app.camera.ACTION_STOP"

        private const val EXTRA_IS_RECORDING = "is_recording"
        private const val EXTRA_IS_BROADCAST = "is_broadcast"
        private const val EXTRA_INCLUDE_AUDIO = "include_audio"
        private const val EXTRA_ELAPSED_SEC = "elapsed_sec"

        fun startOrUpdate(
            context: Context,
            isRecording: Boolean,
            isBroadcast: Boolean,
            includeAudio: Boolean,
            elapsedSec: Long
        ) {
            val intent = Intent(context, CameraMonitorService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_IS_RECORDING, isRecording)
                putExtra(EXTRA_IS_BROADCAST, isBroadcast)
                putExtra(EXTRA_INCLUDE_AUDIO, includeAudio)
                putExtra(EXTRA_ELAPSED_SEC, elapsedSec)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            cancelFrontScreenLightNotification(context)
            val intent = Intent(context, CameraMonitorService::class.java)
            runCatching { context.stopService(intent) }
        }

        /**
         * Posts a standard, transparent ShortsFlow status notification when the front-camera
         * white screen light is turned ON while monitoring camera mode is active.
         */
        fun notifyFrontScreenLightOn(context: Context, isRecording: Boolean) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val channel = NotificationChannel(
                        LIGHT_CHANNEL_ID,
                        "見守りカメラ ライト状態通知",
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = "内カメの画面ライトが点灯したときに稼働・録画状態を通知します"
                    }
                    manager.createNotificationChannel(channel)
                }

                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val openPending = PendingIntent.getActivity(
                    context,
                    2,
                    openIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )

                val body = if (isRecording) {
                    "見守りカメラ録画中：内カメの画面ライトを点灯しました"
                } else {
                    "見守りカメラ稼働中：内カメの画面ライトを点灯しました"
                }

                val notification = NotificationCompat.Builder(context, LIGHT_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_camera)
                    .setContentTitle("見守りカメラ：画面ライト点灯中")
                    .setContentText(body)
                    .setAutoCancel(true)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setContentIntent(openPending)
                    .build()

                manager.notify(FRONT_LIGHT_NOTIFICATION_ID, notification)
            }
        }

        fun cancelFrontScreenLightNotification(context: Context) {
            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.cancel(FRONT_LIGHT_NOTIFICATION_ID)
            }
        }

        /**
         * Posts a notification on THIS (camera) device when a connected client requests it
         * via the hardware volume-down control.
         */
        fun notifyFromClient(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                return
            }

            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val channel = NotificationChannel(
                        CLIENT_NOTIFY_CHANNEL_ID,
                        "見守りカメラ クライアント通知",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "接続中のクライアントから送られた通知を表示します"
                    }
                    manager.createNotificationChannel(channel)
                }

                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val openPending = PendingIntent.getActivity(
                    context,
                    3,
                    openIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )

                val notification = NotificationCompat.Builder(context, CLIENT_NOTIFY_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("見守りカメラ")
                    .setContentText("クライアントから通知があります")
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setContentIntent(openPending)
                    .build()

                // Unique id per request so each press re-alerts instead of silently updating.
                val id = CLIENT_NOTIFY_NOTIFICATION_ID + (System.currentTimeMillis() % 1000).toInt()
                manager.notify(id, notification)
            }
        }
    }
}
