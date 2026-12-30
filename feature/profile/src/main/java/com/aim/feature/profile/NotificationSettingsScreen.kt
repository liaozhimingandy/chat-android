package com.aim.feature.profile

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DoNotDisturb
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.aim.core.design.components.AimBannerTone
import com.aim.core.design.components.AimInfoBanner
import com.aim.core.design.components.AimSettingItem
import com.aim.core.design.components.AimSettingsGroup
import com.aim.core.design.components.AimTopBar
import com.aim.core.common.AimSoundPlayer
import com.aim.core.notification.NotificationHelper

private data class NotificationBannerState(
    val text: String,
    val actionLabel: String,
    val onAction: () -> Unit,
)

@Composable
fun NotificationSettingsScreen(
    onBack: () -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsState()
    val context = LocalContext.current
    val resumedTick = rememberResumedTick()
    var permissionTick by remember { mutableIntStateOf(0) }
    var pendingEnable by remember { mutableStateOf(false) }
    val permissionName = notificationPermission()
    val appLabel = remember(context) {
        runCatching { context.packageManager.getApplicationLabel(context.applicationInfo).toString() }.getOrDefault("快聊")
    }
    val isXiaomiRom = remember {
        Build.MANUFACTURER.contains("Xiaomi", ignoreCase = true) ||
            Build.MANUFACTURER.contains("Redmi", ignoreCase = true) ||
            Build.BRAND.contains("Redmi", ignoreCase = true)
    }
    val activeChannelId = NotificationHelper.messageChannel(
        sound = s.messageSoundEnabled && !s.dndEnabled,
        vibrate = s.vibrationEnabled && !s.dndEnabled,
    )
    val systemStatus = remember(resumedTick, permissionTick, activeChannelId) {
        notificationSystemStatus(context, activeChannelId)
    }
    val canRequest = remember(resumedTick, permissionTick) {
        canRequestNotificationPermission(context)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionTick++
    }
    val systemReady = systemStatus.systemReady
    val batteryIgnored = remember(resumedTick, permissionTick) {
        isIgnoringBatteryOptimizations(context)
    }
    val soundBlocked = systemStatus.channelSoundBlocked &&
        s.messageSoundEnabled && !s.dndEnabled

    LaunchedEffect(resumedTick, permissionTick, systemReady, pendingEnable) {
        if (pendingEnable && systemReady) {
            viewModel.setNotifications(true)
            pendingEnable = false
        }
    }

    fun requestNotificationPermission() {
        pendingEnable = true
        if (permissionName != null && canRequest) {
            markNotificationPermissionRequested(context)
            permissionLauncher.launch(permissionName)
        } else {
            openAppNotificationSettings(context)
        }
    }

    fun enableNotifications() {
        pendingEnable = true
        when {
            !systemStatus.runtimeGranted -> requestNotificationPermission()
            !systemStatus.appNotificationsEnabled -> openAppNotificationSettings(context)
            systemStatus.channelBlocked -> openAppNotificationSettings(context, systemStatus.channelId)
            else -> viewModel.setNotifications(true)
        }
    }

    val banner = when {
        !systemStatus.runtimeGranted -> NotificationBannerState(
            text = if (canRequest) "系统通知权限未开启，无法收到新消息与来电提醒。"
            else "系统通知权限已被拒绝，请到系统设置中开启 $appLabel 的通知权限。",
            actionLabel = if (canRequest) "开启" else "去设置",
            onAction = { requestNotificationPermission() },
        )
        !systemStatus.appNotificationsEnabled -> NotificationBannerState(
            text = "系统已关闭 $appLabel 的通知，应用内开关无法覆盖。",
            actionLabel = "去设置",
            onAction = {
                pendingEnable = true
                openAppNotificationSettings(context)
            },
        )
        systemStatus.channelBlocked -> NotificationBannerState(
            text = "系统已关闭 $appLabel 的消息通知渠道，无法收到新消息提醒。",
            actionLabel = "去开启",
            onAction = {
                pendingEnable = true
                openAppNotificationSettings(context, systemStatus.channelId)
            },
        )
        soundBlocked -> NotificationBannerState(
            text = "系统已静音 $appLabel 的消息通知渠道，消息提示音不会响。",
            actionLabel = "去设置",
            onAction = { openAppNotificationSettings(context, systemStatus.channelId) },
        )
        !batteryIgnored -> NotificationBannerState(
            text = "系统可能限制后台运行，退到后台后消息连接会被断开。请在系统省电策略中选择「无限制」（或允许忽略电池优化）。",
            actionLabel = "去设置",
            onAction = { openBatteryOptimizationSettings(context) },
        )
        else -> null
    }

    Column(Modifier.fillMaxSize()) {
        AimTopBar(title = "通知", onBack = onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (banner != null) {
                AimInfoBanner(
                    text = banner.text,
                    tone = AimBannerTone.WARNING,
                    actionLabel = banner.actionLabel,
                    onAction = banner.onAction,
                    modifier = Modifier.padding(bottom = 18.dp),
                )
            }
            if (isXiaomiRom) {
                AimInfoBanner(
                    text = "小米澎湃OS会把应用在后台发的本地通知默认收纳进「更多通知」，导致不响铃、不振动，这是系统规则，应用无法直接关闭。" +
                        "收到通知后下拉通知栏，长按 $appLabel 的通知，点「不收纳」→「确定」，之后消息就会直接显示在通知中心并正常提醒。",
                    tone = AimBannerTone.INFO,
                    modifier = Modifier.padding(bottom = 18.dp),
                )
            }
            AimSettingsGroup(
                items = listOf(
                    AimSettingItem(
                        icon = Icons.Rounded.Notifications,
                        title = "新消息通知",
                        trailing = {
                            Switch(
                                checked = s.notificationsEnabled && systemReady,
                                onCheckedChange = { enabled ->
                                    if (enabled) {
                                        enableNotifications()
                                    } else {
                                        pendingEnable = false
                                        viewModel.setNotifications(false)
                                    }
                                },
                            )
                        },
                    ),
                    AimSettingItem(
                        icon = Icons.Rounded.DoNotDisturb,
                        title = "免打扰",
                        trailing = {
                            Switch(
                                checked = s.dndEnabled,
                                enabled = s.notificationsEnabled && systemReady,
                                onCheckedChange = viewModel::setDnd,
                            )
                        },
                    ),
                    AimSettingItem(
                        icon = Icons.AutoMirrored.Rounded.Message,
                        title = "消息提示音",
                        trailing = {
                            Switch(
                                checked = s.messageSoundEnabled,
                                enabled = s.notificationsEnabled && systemReady && !s.dndEnabled,
                                onCheckedChange = viewModel::setMessageSound,
                            )
                        },
                    ),
                    AimSettingItem(
                        icon = Icons.Rounded.Vibration,
                        title = "消息振动",
                        trailing = {
                            Switch(checked = s.vibrationEnabled, enabled = s.notificationsEnabled && systemReady && !s.dndEnabled, onCheckedChange = { viewModel.setVibration(it) })
                        },
                    ),
                    AimSettingItem(
                        icon = Icons.Rounded.VolumeUp,
                        title = "试听提示音与振动",
                        value = if (s.notificationsEnabled && systemReady && !s.dndEnabled) "试听" else "未开启",
                        onClick = {
                            if (s.notificationsEnabled && systemReady && !s.dndEnabled) {
                                if (s.messageSoundEnabled) AimSoundPlayer.playMessage()
                                if (s.vibrationEnabled) AimSoundPlayer.vibrateMessage()
                            }
                        },
                    ),
                    AimSettingItem(
                        icon = Icons.Rounded.VisibilityOff,
                        title = "显示消息预览",
                        trailing = {
                            Switch(
                                checked = s.notificationPreviewEnabled,
                                enabled = s.notificationsEnabled && systemReady,
                                onCheckedChange = viewModel::setNotificationPreview,
                            )
                        },
                    ),
                AimSettingItem(
                        icon = Icons.Rounded.Notifications,
                        title = "后台消息保活",
                        value = if (batteryIgnored) "已允许" else "去设置",
                        onClick = { openBatteryOptimizationSettings(context) },
                    ),
                ),
                footer = "新消息使用 message.wav，语音/视频来电使用 live.wav；提示音与振动由应用内开关直接控制。若系统通知权限或通知渠道被关闭，需按上方提示前往系统设置开启。为保证退到后台仍能及时收到消息，应用会保留一个静默的低优先级后台连接前台服务；在小米澎湃OS上还需按上方说明将通知设为「不收纳」，否则系统会把后台本地通知折叠进「更多通知」并静音。彻底解决离线提醒建议后续接入厂商推送（如小米推送）。",
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
