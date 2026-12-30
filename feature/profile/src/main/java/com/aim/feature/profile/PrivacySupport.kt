package com.aim.feature.profile

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private const val NOTIFICATION_PROMPT_PREFS = "aim_notification_prompt"
private const val NOTIFICATION_PROMPT_REQUESTED_KEY = "post_notifications_requested"

@Composable
fun rememberResumedTick(): Int {
    val owner = LocalLifecycleOwner.current
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) tick++
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return tick
}

fun isPermissionGranted(context: Context, permission: String): Boolean =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

fun openAppSystemSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

/**
 * 打开本应用的系统通知设置；指定 channelId 时优先直达该通知渠道。
 * 旧版系统或不支持通知设置页的 ROM 回退到应用详情页。
 */
fun openAppNotificationSettings(context: Context, channelId: String? = null) {
    runCatching {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !channelId.isNullOrBlank()) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(intent)
    }.onFailure { openAppSystemSettings(context) }
}

/** 系统是否已允许本应用忽略电池优化（后台不受 Doze / 省电限制）。 */
fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
    val pm = context.getSystemService(PowerManager::class.java) ?: return true
    return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
}

/**
 * 引导用户把 AIM 加入电池优化白名单：优先弹出系统请求页，ROM 不支持时回落到电池优化列表 / 应用详情。
 */
fun openBatteryOptimizationSettings(context: Context) {
    val appContext = context.applicationContext
    val packageUri = Uri.parse("package:${appContext.packageName}")
    val candidates = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            add(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
            add(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }
    }
    for (intent in candidates) {
        if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) return
    }
    openAppSystemSettings(context)
}

fun notificationPermission(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.POST_NOTIFICATIONS else null

/** 系统层通知可用状态：运行时权限、应用通知总开关、消息通知渠道（是否被关闭/静音）。 */
data class NotificationSystemStatus(
    val runtimeGranted: Boolean,
    val appNotificationsEnabled: Boolean,
    val channelBlocked: Boolean,
    val channelSoundBlocked: Boolean,
    val channelId: String,
) {
    val systemReady: Boolean get() = runtimeGranted && appNotificationsEnabled && !channelBlocked
}

fun notificationSystemStatus(context: Context, channelId: String): NotificationSystemStatus {
    val permission = notificationPermission()
    val runtimeGranted = permission == null || isPermissionGranted(context, permission)
    val appEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    var channelBlocked = false
    var channelSoundBlocked = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && channelId.isNotBlank()) {
        val channel = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(channelId)
        if (channel != null) {
            channelBlocked = channel.importance == NotificationManager.IMPORTANCE_NONE
            if (!channelBlocked) {
                channelSoundBlocked = channel.importance < NotificationManager.IMPORTANCE_DEFAULT ||
                    channel.sound == null
            }
        }
    }
    return NotificationSystemStatus(
        runtimeGranted = runtimeGranted,
        appNotificationsEnabled = appEnabled,
        channelBlocked = channelBlocked,
        channelSoundBlocked = channelSoundBlocked,
        channelId = channelId,
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 是否还能弹出系统权限授权框：从未请求过时可以弹；请求过后只有系统仍允许解释（shouldShowRationale）
 * 才可再次弹出，否则说明被永久拒绝，应引导去系统通知设置页。
 */
fun canRequestNotificationPermission(context: Context): Boolean {
    val permission = notificationPermission() ?: return false
    if (isPermissionGranted(context, permission)) return true
    val prefs = context.getSharedPreferences(NOTIFICATION_PROMPT_PREFS, Context.MODE_PRIVATE)
    if (!prefs.getBoolean(NOTIFICATION_PROMPT_REQUESTED_KEY, false)) return true
    val activity = context.findActivity() ?: return true
    return ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
}

fun markNotificationPermissionRequested(context: Context) {
    context.getSharedPreferences(NOTIFICATION_PROMPT_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(NOTIFICATION_PROMPT_REQUESTED_KEY, true)
        .apply()
}
