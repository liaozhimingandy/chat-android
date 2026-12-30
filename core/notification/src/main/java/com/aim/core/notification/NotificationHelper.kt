package com.aim.core.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.content.LocusIdCompat
import com.aim.core.common.CallActionReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private data class MessageLine(val sender: String, val body: String, val time: Long)

    /** Per account+conversation recent lines for MessagingStyle aggregation while the process is alive. */
    private val linesByConversation = ConcurrentHashMap<String, ArrayDeque<MessageLine>>()

    init {
        ensureChannels()
    }

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val appContext = context.applicationContext

        // 旧版前台保活服务已移除：删除遗留的「后台消息连接」渠道及常驻通知，避免升级后残留。
        runCatching {
            manager.cancel(LEGACY_CONNECTION_NOTIFY_ID)
            if (manager.getNotificationChannel(LEGACY_CHANNEL_CONNECTION) != null) {
                manager.deleteNotificationChannel(LEGACY_CHANNEL_CONNECTION)
            }
        }

        // 旧消息渠道依赖系统渠道播放提示音，升级后容易因渠道缓存/资源 URI 失效而没有声音；
        // 统一迁移为单个静音展示渠道，提示音与振动改由 App 按设置主动触发，并清理旧渠道。
        LEGACY_MESSAGE_CHANNELS.forEach { legacyId ->
            runCatching {
                if (manager.getNotificationChannel(legacyId) != null) {
                    manager.deleteNotificationChannel(legacyId)
                }
            }
        }
        createMessageChannel(
            manager,
            id = CHANNEL_MESSAGES,
            name = "消息通知（提示音和振动）",
            description = "新消息与群聊通知（含提示音和振动）",
            sound = true,
            vibrate = true,
        )
        createMessageChannel(
            manager,
            id = CHANNEL_MESSAGES_SOUND_ONLY,
            name = "消息通知（仅提示音）",
            description = "新消息与群聊通知（仅提示音，不振动）",
            sound = true,
            vibrate = false,
        )
        createMessageChannel(
            manager,
            id = CHANNEL_MESSAGES_VIBRATE_ONLY,
            name = "消息通知（仅振动）",
            description = "新消息与群聊通知（仅振动，不响铃）",
            sound = false,
            vibrate = true,
        )
        createMessageChannel(
            manager,
            id = CHANNEL_MESSAGES_SILENT,
            name = "消息通知（静音）",
            description = "关闭提示音与振动后的新消息通知",
            sound = false,
            vibrate = false,
        )
        if (manager.getNotificationChannel(CHANNEL_CALLS) == null) {
            val channel = NotificationChannel(CHANNEL_CALLS, "来电通知", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "AIM 语音/视频来电通知（铃声由 live.wav 统一播放）"
                setSound(null, null)
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 600, 600)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
            }
            manager.createNotificationChannel(channel)
        }
        if (manager.getNotificationChannel(CHANNEL_ACTIVE_CALL) == null) {
            val channel = NotificationChannel(CHANNEL_ACTIVE_CALL, "通话中", NotificationManager.IMPORTANCE_LOW).apply {
                description = "正在进行的语音/视频通话"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun createMessageChannel(
        manager: NotificationManager,
        id: String,
        name: String,
        description: String,
        sound: Boolean,
        vibrate: Boolean,
    ) {
        if (manager.getNotificationChannel(id) != null) return
        val appContext = context.applicationContext
        val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
            this.description = description
            enableVibration(vibrate)
            if (vibrate) vibrationPattern = longArrayOf(0L, 220L, 120L, 220L)
            setShowBadge(true)
            if (sound) {
                val messageRes = appContext.resources.getIdentifier("message", "raw", appContext.packageName)
                if (messageRes != 0) {
                    val uri = Uri.parse("android.resource://${appContext.packageName}/$messageRes")
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    runCatching { setSound(uri, attrs) }
                }
            } else {
                setSound(null, null)
            }
        }
        manager.createNotificationChannel(channel)
    }

    fun startKeepAlive() {
        AimMessageKeepAliveService.start(context)
    }

    fun stopKeepAlive() {
        AimMessageKeepAliveService.stop(context)
    }

    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun smallIcon(): Int {
        val res = context.resources.getIdentifier("ic_aim_logo", "drawable", context.packageName)
        return if (res != 0) res else context.applicationInfo.icon
    }

    private fun appLabel(): String = runCatching {
        context.packageManager.getApplicationLabel(context.applicationInfo).toString()
    }.getOrNull().orEmpty().ifBlank { "快聊" }

    /**
     * 微信风格系统通知：左侧展示发送者头像并叠加应用小角标，中间为标题与消息正文，右侧显示时间/未读数。
     *
     * HyperOS / MIUI 只有在「MessagingStyle + 对话快捷方式(setShortcutId，且快捷方式有效)」时，
     * 才会用会话头像替换左侧应用图标；普通通知 / 仅 setLargeIcon / 自定义 RemoteViews
     * （Android 12+ 系统强制套标准模板）都会出现应用图标与头像并排或头像跑到右侧的问题。
     * 快捷方式头像与 Person 头像统一使用裁圆后的 Bitmap，原 Bitmap 由 Coil 缓存持有，不在这里 recycle。
     */
    private fun avatarLargeIcon(source: Bitmap?): Bitmap? {
        if (source == null || source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val size = 128
        val scale = maxOf(size.toFloat() / source.width, size.toFloat() / source.height)
        val scaledW = (source.width * scale).toInt().coerceAtLeast(size)
        val scaledH = (source.height * scale).toInt().coerceAtLeast(size)
        val scaled = Bitmap.createScaledBitmap(source, scaledW, scaledH, true)
        val cropped = Bitmap.createBitmap(
            scaled,
            ((scaled.width - size) / 2).coerceAtLeast(0),
            ((scaled.height - size) / 2).coerceAtLeast(0),
            size,
            size,
        )
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(cropped, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        canvas.drawOval(0f, 0f, size.toFloat(), size.toFloat(), paint)
        if (cropped !== scaled) cropped.recycle()
        if (scaled !== source) scaled.recycle()
        return output
    }

    /** 关闭预览/无头像时左侧回退应用图标（圆角方形，避免系统再额外绘制一个小图标）。 */
    private fun appIconBitmap(): Bitmap? = runCatching {
        val drawable = ContextCompat.getDrawable(context, smallIcon()) ?: return@runCatching null
        val size = 128
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val clip = Path().apply {
            addRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), 28f, 28f, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clip)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        canvas.restore()
        output
    }.getOrNull()

    private fun shortcutIdFor(accountID: String, conversationID: String): String =
        "aim_conv_${accountID.hashCode()}_${conversationID.hashCode()}"

    private fun removeConversationShortcut(accountID: String, conversationID: String) {
        val id = shortcutIdFor(accountID, conversationID)
        runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(context, listOf(id)) }
        runCatching { ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(id)) }
    }

    private fun publishConversationShortcut(
        accountID: String,
        conversationID: String,
        title: String,
        avatar: Bitmap?,
    ): String? {
        val iconBitmap = avatar ?: appIconBitmap() ?: return null
        val shortcutId = shortcutIdFor(accountID, conversationID)
        val icon = IconCompat.createWithBitmap(iconBitmap)
        val person = Person.Builder()
            .setName(title)
            .setKey(conversationID)
            .setIcon(icon)
            .setImportant(true)
            .build()
        return runCatching {
            val shortcut = ShortcutInfoCompat.Builder(context, shortcutId)
                .setShortLabel(title.take(12))
                .setLongLabel(title)
                .setIcon(icon)
                .setIntent(launchIntentForApp(accountID, conversationID = conversationID))
                .setLongLived(true)
                .setPerson(person)
                .setLocusId(LocusIdCompat(conversationID))
                .build()
            ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
            shortcutId
        }.getOrNull()
    }

    private fun launchIntentForApp(accountID: String, conversationID: String = "", openCall: Boolean = false, callID: String = ""): Intent {
        val launch = (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_ACCOUNT_ID, accountID)
            if (conversationID.isNotBlank()) putExtra(EXTRA_CONVERSATION_ID, conversationID)
            if (openCall) putExtra("openCall", true)
            if (callID.isNotBlank()) putExtra("callID", callID)
        }
        return launch
    }

    fun postMessage(
        accountID: String,
        conversationID: String,
        conversationTitle: String,
        sender: String,
        body: String,
        time: Long,
        unreadCount: Int,
        previewVisible: Boolean,
        sound: Boolean = true,
        vibrate: Boolean = true,
        avatar: Bitmap? = null,
    ): Boolean {
        if (!canPost() || accountID.isBlank() || conversationID.isBlank()) {
            android.util.Log.d(
                "AimNotif",
                "postMessage skipped: canPost=${canPost()} account=${accountID.isNotBlank()} conversation=${conversationID.isNotBlank()}",
            )
            return false
        }
        val key = "$accountID|$conversationID"
        val displayBody = if (previewVisible) body.ifBlank { "你收到一条新消息" } else "你收到一条新消息"
        val displaySender = if (previewVisible) sender.ifBlank { conversationTitle } else appLabel()
        val deque = linesByConversation.computeIfAbsent(key) { ArrayDeque() }
        val lines = synchronized(deque) {
            deque.addLast(MessageLine(displaySender, displayBody, time))
            while (deque.size > 5) deque.removeFirst()
            deque.toList()
        }
        val title = if (previewVisible) {
            conversationTitle.ifBlank { displaySender.ifBlank { "${appLabel()} 新消息" } }
        } else "${appLabel()} 新消息"
        val latestLine = if (previewVisible) {
            if (sender.isNotBlank() && sender != conversationTitle) "$sender：$displayBody" else displayBody
        } else "你收到一条新消息"

        val requestCode = "$accountID|$conversationID".hashCode()
        val contentIntent = PendingIntent.getActivity(
            context,
            requestCode,
            launchIntentForApp(accountID, conversationID = conversationID),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notifyTime = time.takeIf { it > 0 } ?: System.currentTimeMillis()
        // 关闭通知预览时隐藏头像和消息内容，避免锁屏直接暴露联系人身份。
        val notificationAvatar = avatarLargeIcon(if (previewVisible) avatar else null)
        // 后台通知由所选渠道播放 message.wav / 振动；前台会话不推通知，改由 App 主动播放。
        val channel = messageChannel(sound, vibrate)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(smallIcon())
            .setContentTitle(title)
            .setContentText(latestLine)
            .setWhen(notifyTime)
            .setShowWhen(true)
            .setNumber(unreadCount.coerceAtLeast(1))
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(contentIntent)
        val isGroup = previewVisible && sender.isNotBlank() && conversationTitle.isNotBlank() && sender != conversationTitle
        val me = Person.Builder().setName("我").setKey("me").build()
        val style = NotificationCompat.MessagingStyle(me)
        if (previewVisible) {
            if (isGroup) style.conversationTitle = title
            val visibleLines = lines.takeLast(4)
            visibleLines.forEach { line ->
                val personBuilder = Person.Builder().setName(line.sender.ifBlank { title })
                if (notificationAvatar != null && line.sender == sender) {
                    personBuilder.setIcon(IconCompat.createWithBitmap(notificationAvatar))
                }
                style.addMessage(line.body, line.time, personBuilder.build())
            }
        } else {
            style.addMessage("你收到一条新消息", notifyTime, Person.Builder().setName(title).build())
        }
        builder.setStyle(style)
        notificationAvatar?.let { builder.setLargeIcon(it) }
        if (previewVisible) {
            val shortcutId = publishConversationShortcut(
                accountID = accountID,
                conversationID = conversationID,
                title = title,
                avatar = notificationAvatar,
            )
            if (shortcutId != null) builder.setShortcutId(shortcutId)
        }
        val notification = builder.build()
        return runCatching {
            NotificationManagerCompat.from(context).notify(accountID, requestCode, notification)
            true
        }.getOrDefault(false)
    }

    fun clearMessage(accountID: String, conversationID: String) {
        if (accountID.isBlank() || conversationID.isBlank()) return
        linesByConversation.remove("$accountID|$conversationID")
        removeConversationShortcut(accountID, conversationID)
        val id = "$accountID|$conversationID".hashCode()
        runCatching { NotificationManagerCompat.from(context).cancel(accountID, id) }
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(accountID, id) }
    }

    fun postIncomingCall(
        accountID: String,
        callID: String,
        title: String,
        video: Boolean,
        groupCall: Boolean,
        avatar: Bitmap? = null,
    ): Boolean {
        if (!canPost() || accountID.isBlank() || callID.isBlank()) return false
        val openIntent = launchIntentForApp(accountID, openCall = true, callID = callID)
        val contentPi = PendingIntent.getActivity(
            context,
            "open-call:$accountID:$callID".hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val acceptIntent = launchIntentForApp(accountID, openCall = true, callID = callID).apply {
            action = CallActionReceiver.ACTION_ACCEPT_CALL
            putExtra(CallActionReceiver.EXTRA_ACCOUNT_ID, accountID)
            putExtra(CallActionReceiver.EXTRA_CALL_ID, callID)
            putExtra(CallActionReceiver.EXTRA_GROUP_CALL, groupCall)
        }
        val acceptPi = PendingIntent.getActivity(
            context,
            "accept-call:$accountID:$callID".hashCode(),
            acceptIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val rejectIntent = Intent(context, CallActionReceiver::class.java).apply {
            action = CallActionReceiver.ACTION_REJECT_CALL
            putExtra(CallActionReceiver.EXTRA_ACCOUNT_ID, accountID)
            putExtra(CallActionReceiver.EXTRA_CALL_ID, callID)
            putExtra(CallActionReceiver.EXTRA_GROUP_CALL, groupCall)
        }
        val rejectPi = PendingIntent.getBroadcast(
            context,
            "reject-call:$accountID:$callID".hashCode(),
            rejectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val typeText = if (video) "视频通话" else "语音通话"
        val callLabel = if (groupCall) "群$typeText" else typeText
        val builder = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(smallIcon())
            .setContentTitle(title.ifBlank { "${appLabel()} 来电" })
            .setContentText("邀请你进行$callLabel")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(contentPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "拒绝", rejectPi)
            .addAction(android.R.drawable.ic_menu_call, "接听", acceptPi)
        avatarLargeIcon(avatar)?.let { builder.setLargeIcon(it) }
        val notification = builder.build()
        return runCatching {
            NotificationManagerCompat.from(context).notify(accountID, CALL_NOTIFY_ID, notification)
            true
        }.getOrDefault(false)
    }

    fun cancelIncomingCall(accountID: String) {
        if (accountID.isBlank()) return
        runCatching { NotificationManagerCompat.from(context).cancel(accountID, CALL_NOTIFY_ID) }
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(accountID, CALL_NOTIFY_ID) }
    }

    /** Cancel every message/call notification belonging to an account (logout/account switch). */
    fun clearAllFor(accountID: String) {
        if (accountID.isBlank()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.cancel(accountID, CALL_NOTIFY_ID)
        linesByConversation.keys.filter { it.startsWith("$accountID|") }.forEach { key ->
            linesByConversation.remove(key)
            val conv = key.substringAfter("|")
            removeConversationShortcut(accountID, conv)
            val id = "$accountID|$conv".hashCode()
            manager?.cancel(accountID, id)
        }
        // Account may have active conversation notifications whose map entries were already removed.
        runCatching {
            val active = manager?.activeNotifications ?: emptyArray()
            active.forEach { sbn ->
                if (sbn.tag == accountID) manager?.cancel(accountID, sbn.id)
            }
        }
    }

    companion object {
        // 新渠道 ID：按提示音/振动组合区分，旧渠道由 ensureChannels 清理。
        // 旧渠道曾复用会漂移的资源 URI，升级后系统缓存导致无提示音，因此换新 ID 重建。
        const val CHANNEL_MESSAGES = "aim_messages_v3_sv"
        const val CHANNEL_MESSAGES_SOUND_ONLY = "aim_messages_v3_s"
        const val CHANNEL_MESSAGES_VIBRATE_ONLY = "aim_messages_v3_v"
        const val CHANNEL_MESSAGES_SILENT = "aim_messages_v3_n"
        private val LEGACY_MESSAGE_CHANNELS = listOf(
            "aim_messages_sound",
            "aim_messages_sound_novibrate",
            "aim_messages_silent",
            "aim_messages_v3",
        )
        const val CHANNEL_CALLS = "aim_calls"

        fun messageChannel(sound: Boolean, vibrate: Boolean): String = when {
            sound && vibrate -> CHANNEL_MESSAGES
            sound -> CHANNEL_MESSAGES_SOUND_ONLY
            vibrate -> CHANNEL_MESSAGES_VIBRATE_ONLY
            else -> CHANNEL_MESSAGES_SILENT
        }
        const val CHANNEL_ACTIVE_CALL = "aim_active_call"
        private const val LEGACY_CHANNEL_CONNECTION = "aim_connection_keepalive"
        private const val LEGACY_CONNECTION_NOTIFY_ID = 2002
        const val CALL_NOTIFY_ID = 2001
        const val EXTRA_ACCOUNT_ID = "aim_account_id"
        const val EXTRA_CONVERSATION_ID = "conversationID"
    }
}