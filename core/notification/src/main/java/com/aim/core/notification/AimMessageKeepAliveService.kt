package com.aim.core.notification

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

/**
 * 后台消息保活前台服务。
 *
 * HyperOS 实测：退后台约 10 秒后普通进程/普通已启动服务都会被打成 LAST，UID 失去 network
 * capability，WebSocket 无法继续接收消息；只有前台服务能让进程保持 FGS 状态并保留网络能力。
 * 因此使用一个静默、最低重要性的常驻通知承载前台服务，用户主动登出或切换账号时停止。
 */
class AimMessageKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannel()
        val notification = buildNotification()
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFY_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFY_ID, notification)
            }
            true
        }.getOrElse {
            android.util.Log.e("AimKeepAlive", "startForeground failed: ${it.javaClass.simpleName}: ${it.message}")
            false
        }
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        isRunning = true
        android.util.Log.i("AimKeepAlive", "foreground service started")
        return START_STICKY
    }

    private fun appLabel(): String = runCatching {
        packageManager.getApplicationLabel(applicationInfo).toString()
    }.getOrNull().orEmpty().ifBlank { "快聊" }

    private fun smallIcon(): Int {
        val res = resources.getIdentifier("ic_aim_logo", "drawable", packageName)
        return if (res != 0) res else applicationInfo.icon
    }

    private fun buildNotification(): Notification {
        val launch = (packageManager.getLaunchIntentForPackage(packageName) ?: Intent()).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pi = PendingIntent.getActivity(
            this,
            2003,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(smallIcon())
            .setContentTitle(appLabel())
            .setContentText("后台保持消息连接")
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(pi)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        fun build(importance: Int) = NotificationChannel(CHANNEL_ID, "后台消息连接", importance).apply {
            description = "保持消息连接所需的后台运行通知（静默、不响铃不振动）"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }

        // 优先尝试最低可见级别；部分系统允许创建 NONE 渠道，FGS 仍可运行且通知栏不显示。
        val created = runCatching {
            manager.createNotificationChannel(build(NotificationManager.IMPORTANCE_NONE))
            manager.getNotificationChannel(CHANNEL_ID)
        }.getOrNull()
        if (created == null || created.importance != NotificationManager.IMPORTANCE_NONE) {
            runCatching {
                manager.deleteNotificationChannel(CHANNEL_ID)
                manager.createNotificationChannel(build(NotificationManager.IMPORTANCE_MIN))
            }
            android.util.Log.i("AimKeepAlive", "channel importance=${manager.getNotificationChannel(CHANNEL_ID)?.importance}")
        } else {
            android.util.Log.i("AimKeepAlive", "channel importance=NONE")
        }
    }

    override fun onDestroy() {
        isRunning = false
        android.util.Log.i("AimKeepAlive", "foreground service stopped")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.aim.core.notification.action.START_KEEP_ALIVE"
        const val ACTION_STOP = "com.aim.core.notification.action.STOP_KEEP_ALIVE"
        private const val CHANNEL_ID = "aim_message_keepalive_v2"
        private const val NOTIFY_ID = 2003

        @Volatile
        private var isRunning = false

        fun start(context: Context) {
            if (isRunning) return
            val app = context.applicationContext
            val intent = Intent(app, AimMessageKeepAliveService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(app, intent)
                } else {
                    app.startService(intent)
                }
            }.onFailure {
                android.util.Log.e("AimKeepAlive", "start failed: ${it.javaClass.simpleName}: ${it.message}")
            }
        }

        fun stop(context: Context) {
            isRunning = false
            val app = context.applicationContext
            runCatching { app.stopService(Intent(app, AimMessageKeepAliveService::class.java)) }
        }
    }
}