package com.aim.core.model

import org.json.JSONObject

/**
 * 官方账号（Official Account）客户端模型。
 *
 * 字段名与 Server /official 接口、SDK Core `aim-protocol/official` 完全一致（snake_case）。
 * 这里只做数据承载与解析，不含任何业务判断：
 * - 是否能发布/广播/私聊由 `capabilities` + `my_permissions` 决定，且以服务端判权为准；
 * - `imUserID` 只是消息传输身份，展示时永远使用 [officialAccountID]/[name]。
 */
data class OfficialAccount(
    val officialAccountID: String,
    val username: String,
    val name: String,
    val avatarURL: String = "",
    val description: String = "",
    val category: String = "BUSINESS",
    val verificationStatus: String = "UNVERIFIED",
    val accountStatus: String = "ACTIVE",
    val followerCount: Long = 0,
    val postCount: Long = 0,
    val recommended: Boolean = false,
    val imUserID: String = "",
    val followed: Boolean = false,
    val ownerType: String = "",
    val ownerName: String = "",
    val capabilities: Map<String, Boolean> = emptyMap(),
    val myRole: String = "",
    val myPermissions: List<String> = emptyList(),
    val notifyPolicy: Map<String, Boolean> = emptyMap(),
) {
    val verified: Boolean get() = verificationStatus == "VERIFIED"
    val active: Boolean get() = accountStatus == "ACTIVE"
    /** 是否为运营成员（任何角色）。 */
    val isOperator: Boolean get() = myRole.isNotEmpty()
    val canPublishPost: Boolean
        get() = myPermissions.contains("post.publish") && capabilities["post"] == true
    val canBroadcast: Boolean
        get() = myPermissions.contains("broadcast.publish") && capabilities["broadcast"] == true
    val canDirectMessage: Boolean get() = capabilities["direct_message"] == true

    fun capabilityLabel(): String = when (category) {
        "PLATFORM" -> "平台"
        "BUSINESS" -> "企业"
        "BRAND" -> "品牌"
        "MEDIA" -> "媒体"
        "ORGANIZATION" -> "组织"
        "CREATOR" -> "创作者"
        else -> category
    }

    companion object {
        fun from(o: JSONObject): OfficialAccount = OfficialAccount(
            officialAccountID = o.optString("official_account_id"),
            username = o.optString("username"),
            name = o.optString("name"),
            avatarURL = o.optString("avatar_url"),
            description = o.optString("description"),
            category = o.optString("category", "BUSINESS"),
            verificationStatus = o.optString("verification_status", "UNVERIFIED"),
            accountStatus = o.optString("account_status", "ACTIVE"),
            followerCount = o.optLong("follower_count"),
            postCount = o.optLong("post_count"),
            recommended = o.optBoolean("recommended"),
            imUserID = o.optString("im_user_id"),
            followed = o.optBoolean("followed"),
            ownerType = o.optString("owner_type"),
            ownerName = o.optString("owner_name"),
            capabilities = o.optJSONObject("capabilities").toBoolMap(),
            myRole = o.optString("my_role"),
            myPermissions = o.optJSONArray("my_permissions").toStringList(),
            notifyPolicy = o.optJSONObject("notify_policy").toBoolMap(),
        )
    }
}

data class OfficialMediaRef(
    val assetID: String = "",
    val objectKey: String = "",
    val type: String = "image",
    val width: Int = 0,
    val height: Int = 0,
    val durationMS: Long = 0,
)

data class OfficialPost(
    val postID: String,
    val officialAccountID: String,
    val authorUserID: String = "",
    val title: String = "",
    val summary: String = "",
    val body: String = "",
    val contentType: String = "TEXT",
    val media: List<OfficialMediaRef> = emptyList(),
    val visibility: String = "PUBLIC",
    val status: String = "PUBLISHED",
    val publishAt: Long = 0,
    val createdAt: Long = 0,
    val account: OfficialAccount? = null,
) {
    val typeLabel: String = when (contentType) {
        "ARTICLE" -> "文章"
        "ANNOUNCEMENT" -> "公告"
        "ACTIVITY" -> "活动"
        "IMAGE" -> "图片"
        "VIDEO" -> "视频"
        else -> "动态"
    }

    companion object {
        fun from(o: JSONObject): OfficialPost {
            val media = mutableListOf<OfficialMediaRef>()
            o.optJSONArray("media")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    media += OfficialMediaRef(
                        assetID = m.optString("asset_id"),
                        objectKey = m.optString("object_key"),
                        type = m.optString("type", "image"),
                        width = m.optInt("width"),
                        height = m.optInt("height"),
                        durationMS = m.optLong("duration_ms"),
                    )
                }
            }
            return OfficialPost(
                postID = o.optString("post_id"),
                officialAccountID = o.optString("official_account_id"),
                authorUserID = o.optString("author_user_id"),
                title = o.optString("title"),
                summary = o.optString("summary"),
                body = o.optString("body"),
                contentType = o.optString("content_type", "TEXT"),
                media = media,
                visibility = o.optString("visibility", "PUBLIC"),
                status = o.optString("status", "PUBLISHED"),
                publishAt = o.optLong("publish_at"),
                createdAt = o.optLong("created_at"),
                account = o.optJSONObject("account")?.let { OfficialAccount.from(it) },
            )
        }
    }
}

data class OfficialPage<T>(
    val total: Long = 0,
    val page: Int = 1,
    val pageSize: Int = 20,
    val items: List<T> = emptyList(),
)

/** JSONObject? → Map<String,Boolean>；null 返回空 map，不伪造默认能力。 */
internal fun JSONObject?.toBoolMap(): Map<String, Boolean> {
    val src = this ?: return emptyMap()
    val out = mutableMapOf<String, Boolean>()
    src.keys().forEach { key -> out[key] = src.optBoolean(key) }
    return out
}

internal fun org.json.JSONArray?.toStringList(): List<String> {
    val arr = this ?: return emptyList()
    val out = mutableListOf<String>()
    for (i in 0 until arr.length()) {
        arr.optString(i).takeIf { it.isNotBlank() }?.let { out += it }
    }
    return out
}