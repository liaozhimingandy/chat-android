package com.aim.core.notification

import com.aim.core.common.AimAppState
import com.aim.core.common.AimSoundPlayer
import com.aim.core.common.AimVoicePlayer
import com.aim.core.model.CapabilityNotes
import com.aim.core.model.ContentTypes
import com.aim.core.model.MessageBody
import com.aim.core.model.MessageContent
import com.aim.core.model.ConversationIds
import com.aim.core.sdk.AimSdkManager
import com.aim.core.sdk.ConversationRepository
import com.aim.core.sdk.SdkConnectionState
import com.aim.core.sdk.event.AimSdkEvent
import com.aim.core.storage.SettingsStore
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local notifications triggered by real SDK events while the process is alive.
 * Background delivery without a living process requires FCM, which is currently BLOCKED
 * (no google-services.json / server push configuration); nothing here pretends to be FCM.
 */
@Singleton
class NotificationCoordinator @Inject constructor(
    private val sdk: AimSdkManager,
    private val settings: SettingsStore,
    private val helper: NotificationHelper,
    private val conversations: ConversationRepository,
    private val avatarLoader: NotificationAvatarLoader,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val messageMutex = Mutex()
    private val localUnread = ConcurrentHashMap<String, Int>()
    @Volatile
    private var knownAccountID: String = ""

    val fcmStatus: String = CapabilityNotes.FCM

    init {
        scope.launch {
            sdk.connectionState.collect { conn ->
                when (conn) {
                    SdkConnectionState.CONNECTED -> {
                        val uid = sdk.currentUserID()
                        if (uid.isNotBlank()) {
                            knownAccountID = uid
                            // HyperOS 等系统会在退后台约 1 分钟后把普通进程降级为 cached 并切断网络，
                            // 用静默前台服务保住长连接，消息才能持续通过本地通知提醒。
                            helper.startKeepAlive()
                        }
                    }
                    SdkConnectionState.LOGGED_OUT, SdkConnectionState.KICKED,
                    SdkConnectionState.TOKEN_EXPIRED -> {
                        helper.stopKeepAlive()
                        val uid = knownAccountID.ifBlank { sdk.currentUserID() }
                        if (uid.isNotBlank()) {
                            helper.clearAllFor(uid)
                            localUnread.keys.removeIf { it.startsWith("$uid|") }
                        }
                        synchronized(localUnread) { localUnread.clear() }
                        knownAccountID = ""
                        AimSoundPlayer.stopIncomingRing()
                        AimSoundPlayer.releaseAll()
                        AimVoicePlayer.reset()
                    }
                    SdkConnectionState.CLOSED -> {
                        val uid = knownAccountID.ifBlank { sdk.currentUserID() }
                        if (uid.isNotBlank()) {
                            helper.clearAllFor(uid)
                            localUnread.keys.removeIf { it.startsWith("$uid|") }
                        }
                        synchronized(localUnread) { localUnread.clear() }
                        knownAccountID = ""
                        AimSoundPlayer.stopIncomingRing()
                        AimSoundPlayer.releaseAll()
                        AimVoicePlayer.reset()
                    }
                    else -> Unit
                }
            }
        }
        scope.launch {
            sdk.events.collect { event ->
                // 登录建立连接事件可能早于 AimSdkManager 写入 loginUserID，导致上面的
                // connectionState 分支漏启保活；任何后续事件到达时补一次启动即可。
                if (sdk.currentUserID().isNotBlank()) {
                    runCatching { helper.startKeepAlive() }
                }
                when (event) {
                    // Capture the account at event receipt time. If the user logs out or switches
                    // accounts before this coroutine runs, the event must not be posted under the
                    // next account's notification tag (cross-account notification leak).
                    is AimSdkEvent.MessageReceived -> {
                        val eventAccountID = sdk.currentUserID()
                        scope.launch { handleMessage(event, eventAccountID) }
                    }
                    is AimSdkEvent.Rtc -> scope.launch { handleRtc(event) }
                    else -> Unit
                }
            }
        }
    }

    private fun conversationIdOf(event: AimSdkEvent.MessageReceived, me: String): String {
        val m = event.message
        return if (m.groupID.isNotBlank() || m.sessionType == 3) {
            ConversationIds.group(m.groupID)
        } else {
            ConversationIds.direct(m.sendID, me)
        }
    }

    private suspend fun handleMessage(event: AimSdkEvent.MessageReceived, eventAccountID: String) = messageMutex.withLock {
        val me = eventAccountID
        if (me.isBlank() || sdk.currentUserID() != me) return@withLock
        knownAccountID = me
        val m = event.message
        // Own messages never trigger incoming message notifications or sounds.
        if (m.isMine || m.sendID == me) return@withLock
        val enabled = settings.notificationsEnabled.first()
        if (!enabled) {
            android.util.Log.d(TAG, "skip: notifications disabled account=$me")
            return@withLock
        }
        val dnd = settings.dndEnabled.first()
        val soundEnabled = settings.messageSoundEnabled.first()
        val preview = settings.notificationPreviewEnabled.first()

        val convID = conversationIdOf(event, me)
        // 过滤掉"给自己"的会话（AIM ID Standard 1.1：si_<a>$<b>，自己与自己会得到 si_me$me）。
        if (convID.isBlank() || convID == ConversationIds.direct(me, me)) return@withLock
        // The conversation currently visible in the foreground still plays the in-app
        // sound/vibration (according to settings), but suppresses the notification shade.
        val appInForeground = AimAppState.appInForeground
        val visibleConversation = AimAppState.currentConversationID
        val foregroundVisible = appInForeground && visibleConversation == convID
        android.util.Log.d(TAG, "incoming conv=$convID account=$me fg=$appInForeground visible=$visibleConversation")

        var item = conversations.state.value.items.firstOrNull { it.conversationID == convID }
        if (item == null) {
            // ConversationRepository refreshes shortly after MessageReceived; give it one short chance
            // to supply title/mute metadata without blocking the event stream.
            delay(220)
            if (sdk.currentUserID() != me) return@withLock
            item = conversations.state.value.items.firstOrNull { it.conversationID == convID }
        }
        val muted = item?.muted == true
        val sender = m.senderNickname.trim().takeIf { it.isNotBlank() && it != m.sendID }
            ?: if (m.groupID.isNotBlank()) "群成员" else "对方"
        val itemTitle = item?.title?.takeIf { it.isNotBlank() && it != m.sendID }
        val title = itemTitle
            ?: if (m.groupID.isNotBlank()) "群聊" else sender
        val body = runCatching { m.preview }.getOrNull()?.ifBlank { null } ?: "[新消息]"
        // 只有真实 @ 到当前登录用户的群消息才使用 @ 提醒文案；未命中的群成员按普通消息通知。
        val atMe = runCatching {
            if (m.contentType != ContentTypes.AT_TEXT) false else {
                val at = MessageContent.decode(m) as? MessageBody.AtText
                at?.mentions?.any { it.isAll || it.userID == me } == true
            }
        }.getOrDefault(false)
        val notificationTitle = if (atMe) "${title}（有人@你）" else title
        val notificationBody = if (atMe) "@你：$body" else body
        val time = m.sendTime.takeIf { it > 0 } ?: event.receivedAt
        // ConversationRepository refresh is asynchronous, so item.unreadCount may lag one or
        // more events behind. Keep a monotonic local estimate and take the larger value so
        // consecutive messages cannot regress the displayed unread count to a stale "1".
        val key = "$me|$convID"
        val localCount = localUnread.merge(key, 1, Int::plus) ?: 1
        val unread = maxOf(item?.unreadCount ?: 0, localCount)

        val vibrateSetting = settings.vibrationEnabled.first()
        // 「这条消息该不该提醒」统一由 SDK 判定（im.notificationPolicy）：接收选项、静音、
        // 免打扰、被 @ 时恢复提醒、前台会话抑制这些规则在 Android / iOS 共用同一份实现。
        // 端上只负责把用户偏好（总开关/提示音/振动）和当前状态填进请求，再落地通知栏与声音。
        val foregroundConversationID = if (appInForeground) AimAppState.currentConversationID.orEmpty() else ""
        val policy = runCatching {
            sdk.ensureClient().im.notificationPolicy(
                JSONObject()
                    .put("conversationID", convID)
                    .put("recvMsgOpt", if (muted) 2 else 0)
                    .put("groupAtType", if (atMe) 1 else 0)
                    .put("foregroundConversationID", foregroundConversationID)
                    .put("appInForeground", appInForeground)
                    .put("nowMS", time)
                    // Android 侧免打扰目前只有开关、没有时段：SDK 里 start==end 表示「全天」
                    .put("dnd", JSONObject().put("enabled", dnd).put("startMinute", 0).put("endMinute", 0)),
            )
        }.getOrNull()
        if (foregroundVisible) {
            // 正在看这个会话：不推通知栏，但按设置播放应用内提示音与振动（静音会话、免打扰不提醒）。
            if (!dnd && !muted) {
                if (soundEnabled) AimSoundPlayer.playMessage()
                if (vibrateSetting) AimSoundPlayer.vibrateMessage()
                android.util.Log.i(
                    TAG,
                    "foreground conversation conv=$convID sound=$soundEnabled vibrate=$vibrateSetting",
                )
            } else {
                android.util.Log.d(TAG, "foreground conversation suppressed conv=$convID dnd=$dnd muted=$muted")
            }
            return@withLock
        }
        if (policy != null) {
            if (!policy.notify) {
                android.util.Log.d(TAG, "policy suppressed conv=$convID reason=${policy.reason}")
                return@withLock
            }
        } else if (dnd || muted) {
            // SDK policy unavailable: local fallback keeps DND / muted conversation quiet.
            android.util.Log.d(TAG, "policy fallback suppressed conv=$convID dnd=$dnd muted=$muted")
            return@withLock
        }
        val allowSound = soundEnabled && !dnd && (policy?.sound ?: !muted)
        val allowVibrate = vibrateSetting && !dnd && (policy?.vibrate ?: !muted)
        // 后台/非当前会话：交给所选 Android 通知渠道播放 message.wav 与振动，保证系统按重要通知展示为卡片；
        // 应用内开关通过切换 4 个专用渠道严格生效。
        // 通知栏大图标使用发送者头像；关闭预览时不加载头像，避免锁屏泄露联系人身份。
        val avatarURL = when {
            !preview -> null
            m.senderFaceURL.isNotBlank() -> m.senderFaceURL
            else -> item?.faceURL?.takeIf { it.isNotBlank() }
        }
        val avatar = avatarURL?.let { avatarLoader.load(it) }
        // Avatar/policy work may cross an account switch; never post an old account's message
        // after logout or account switch has already torn down the session.
        if (sdk.currentUserID() != me) return@withLock
        val posted = helper.postMessage(
            accountID = me,
            conversationID = convID,
            conversationTitle = notificationTitle,
            sender = sender,
            body = notificationBody,
            time = time,
            unreadCount = unread,
            previewVisible = preview,
            sound = allowSound,
            vibrate = allowVibrate,
            avatar = avatar,
        )
        android.util.Log.i(
            TAG,
            "policy=${policy?.reason ?: "fallback"} sound=$allowSound vibrate=$allowVibrate posted=$posted conv=$convID",
        )
    }

    private companion object {
        const val TAG = "AimNotif"
    }

    private suspend fun handleRtc(event: AimSdkEvent.Rtc) {
        val me = sdk.currentUserID()
        if (me.isBlank()) return
        knownAccountID = me
        val type = event.type
        val data = event.data
        val callID = event.callID.ifBlank { data.callID }
        val isGroup = type.startsWith("rtc.group.call.")
        when {
            type == "rtc.call.incoming" -> {
                if (callID.isBlank()) return
                if (!settings.notificationsEnabled.first()) return
                AimSoundPlayer.startIncomingRing(callID)
                val caller = data.callerID
                val profile = runCatching {
                    sdk.ensureClient().user.usersInfo(listOf(caller)).firstOrNull()
                }.getOrNull()
                val name = profile?.nickname?.trim().orEmpty()
                    .takeIf { it.isNotBlank() && it != caller } ?: "来电用户"
                val avatar = profile?.faceURL?.takeIf { it.isNotBlank() }?.let { avatarLoader.load(it) }
                helper.postIncomingCall(
                    accountID = me,
                    callID = callID,
                    title = name,
                    video = data.video || data.callType == 2,
                    groupCall = false,
                    avatar = avatar,
                )
            }
            type == "rtc.group.call.incoming" -> {
                if (callID.isBlank()) return
                if (!settings.notificationsEnabled.first()) return
                AimSoundPlayer.startIncomingRing(callID)
                val groupID = data.groupID
                val group = runCatching {
                    sdk.ensureClient().im.groupsInfo(listOf(groupID)).firstOrNull()
                }.getOrNull()
                val groupName = group?.groupName.orEmpty().trim().takeIf { it.isNotBlank() && it != groupID } ?: "群通话"
                val avatar = group?.faceURL?.takeIf { it.isNotBlank() }?.let { avatarLoader.load(it) }
                helper.postIncomingCall(
                    accountID = me,
                    callID = callID,
                    title = groupName,
                    video = data.video || data.callType == 2,
                    groupCall = true,
                    avatar = avatar,
                )
            }
            isTerminalOrAnswered(type) && callID.isNotBlank() -> {
                AimSoundPlayer.stopIncomingRing(callID)
                helper.cancelIncomingCall(me)
            }
            "rtc.media.disconnected" == type || "rtc.media.failed" == type -> {
                // Media going down does not by itself prove the business call ended; keep the
                // business notification/ring cleanup driven by explicit call lifecycle events.
            }
        }
    }

    private fun isTerminalOrAnswered(type: String): Boolean {
        if (!type.startsWith("rtc.call.") && !type.startsWith("rtc.group.call.")) return false
        val suffix = type.substringAfterLast('.')
        // "accepted"/"connected"/"disconnected" are intentionally excluded: for a group call,
        // another participant accepting or a transient media disconnect must not dismiss this
        // user's still-ringing invitation. User-initiated accept/reject paths cancel explicitly.
        return suffix in setOf("rejected", "cancel", "cancelled", "canceled", "ended", "failed", "timeout")
    }

    /** Dismiss a conversation's notification and reset its locally tracked unread counter. */
    fun clearConversation(accountID: String, conversationID: String) {
        if (accountID.isBlank() || conversationID.isBlank()) return
        localUnread.remove("$accountID|$conversationID")
        helper.clearMessage(accountID, conversationID)
    }
}

/** FCM availability facts; no fake push service is registered. */
object FcmCapability {
    const val CONFIGURED = false
    const val STATUS = "BLOCKED: google-services.json/服务端 FCM 推送配置未提供"
}