package com.aim.core.model

import org.json.JSONObject

/**
 * AIM 官方系统通知账号（对标「微信团队」）。
 *
 * 身份只由服务端下发的 user_id 决定：该 ID 由服务端迁移种入，普通注册流程无法占用，
 * 且只有服务端以 SysMsgType 身份才能代发消息（客户端 SendMsg 会被服务端拒绝）。
 * 客户端不得根据昵称、头像或消息内容判断「这是不是官方账号」。
 */
object AimTeamAccount {
    const val USER_ID: String = "u_aim_team"
    const val USER_NAME: String = "aim_team"
    const val DISPLAY_NAME: String = "AIM 团队"
    const val DESCRIPTION: String = "AIM 官方系统通知账号"

    fun isAimTeam(userID: String?): Boolean = userID != null && userID == USER_ID

    /** 发送者展示名：官方账号永远显示官方名称，不跟随本地备注/昵称。 */
    fun displayName(userID: String?): String? =
        if (isAimTeam(userID)) DISPLAY_NAME else null
}

/** 通知严重程度，与服务端 severity 字段一致。 */
object NotificationSeverity {
    const val INFO = "info"
    const val WARNING = "warning"
    const val CRITICAL = "critical"
}

/** 通知动作：客户端按 key 打开真实页面，不自行拼路由。 */
object NotificationAction {
    const val NONE = ""
    const val ACCOUNT_SECURITY = "account.security"
    const val ACCOUNT_DEVICES = "account.devices"
    const val ACCOUNT_STATUS = "account.status"
    const val CONTACT_SUPPORT = "support.contact"

    val known = setOf(NONE, ACCOUNT_SECURITY, ACCOUNT_DEVICES, ACCOUNT_STATUS, CONTACT_SUPPORT)
}

/**
 * 一条账号通知的结构化模型，来自官方账号消息的 Ex 字段。
 *
 * 协议由 SDK Core（sdk_struct/account_notify.go）定义，这里只做同构解析；
 * 解析失败不影响消息本身的文本展示。
 */
data class AccountNotification(
    val notificationID: String,
    val eventType: String,
    val title: String,
    val body: String,
    val severity: String,
    val action: String,
    val occurredAt: Long,
) {
    val isHighRisk: Boolean
        get() = severity == NotificationSeverity.WARNING || severity == NotificationSeverity.CRITICAL

    val isCritical: Boolean get() = severity == NotificationSeverity.CRITICAL

    /** 未实现的动作不渲染入口，避免出现点了没反应的按钮。 */
    val hasAction: Boolean get() = action.isNotEmpty() && NotificationAction.known.contains(action)

    companion object {
        fun parse(ex: String?): AccountNotification? {
            val text = ex?.trim().orEmpty()
            if (text.isEmpty() || !text.startsWith("{")) return null
            return runCatching {
                val obj = JSONObject(text)
                val id = obj.optString("notification_id")
                val title = obj.optString("title")
                if (id.isEmpty() || title.isEmpty()) return null
                AccountNotification(
                    notificationID = id,
                    eventType = obj.optString("event_type"),
                    title = title,
                    body = obj.optString("body"),
                    severity = obj.optString("severity").ifEmpty { NotificationSeverity.INFO },
                    action = obj.optString("action"),
                    occurredAt = obj.optLong("occurred_at"),
                )
            }.getOrNull()
        }
    }
}