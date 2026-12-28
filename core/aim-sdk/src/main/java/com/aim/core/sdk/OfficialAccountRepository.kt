package com.aim.core.sdk

import com.aim.core.model.OfficialAccount
import com.aim.core.model.OfficialPage
import com.aim.core.model.OfficialPost
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton
import android.content.Context

/**
 * 官方账号数据源：唯一入口是 SDK Core 的统一协议方法（official.*），
 * 不在 Android 端重复实现任何服务端业务规则（认证、RBAC、能力、受众过滤）。
 *
 * 传输层使用 `AIMCore.callRaw("official.xxx", JSONObject)`：
 * - 与 im/rtc 等方法共用同一张方法表与会话（token、重连、错误码统一）；
 * - 服务端返回 snake_case DTO，由 [OfficialAccount]/[OfficialPost] 解析；
 * - 任何失败都向调用方抛出，不返回空列表冒充成功。
 */
@Singleton
class OfficialAccountRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sdk: AimSdkManager,
) {
    private suspend fun call(method: String, args: JSONObject = JSONObject()): JSONObject =
        withContext(Dispatchers.IO) { sdk.ensureClient().core.callRaw(method, args) }

    suspend fun listAccounts(
        keyword: String = "",
        category: String = "",
        verifiedOnly: Boolean = false,
        recommended: Boolean = false,
        page: Int = 1,
        pageSize: Int = 20,
    ): OfficialPage<OfficialAccount> {
        val args = JSONObject()
            .put("keyword", keyword.trim())
            .put("category", category)
            .put("verified_only", verifiedOnly)
            .put("recommended", recommended)
            .put("page", page)
            .put("page_size", pageSize)
        val res = call("official.accounts", args)
        val items = mutableListOf<OfficialAccount>()
        res.optJSONArray("accounts")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { items += OfficialAccount.from(it) }
            }
        }
        return OfficialPage(
            total = res.optLong("total"),
            page = res.optInt("page", page),
            pageSize = res.optInt("page_size", pageSize),
            items = items,
        )
    }

    suspend fun accountDetail(accountID: String): OfficialAccount =
        OfficialAccount.from(call("official.account.get", JSONObject().put("official_account_id", accountID)))

    suspend fun follow(accountID: String): Boolean =
        call("official.follow", JSONObject().put("officialAccountID", accountID)).optBoolean("following", true)

    suspend fun unfollow(accountID: String): Boolean =
        call("official.unfollow", JSONObject().put("officialAccountID", accountID)).optBoolean("following", false)

    /** 开通/复用官方私聊，返回会话 ID（直接用于聊天页导航）。 */
    suspend fun openChat(accountID: String): String =
        call("official.chat.open", JSONObject().put("officialAccountID", accountID)).optString("conversation_id")

    suspend fun listPosts(accountID: String, includeDrafts: Boolean = false, page: Int = 1, pageSize: Int = 20): OfficialPage<OfficialPost> {
        val args = JSONObject()
            .put("official_account_id", accountID)
            .put("include_drafts", includeDrafts)
            .put("page", page)
            .put("page_size", pageSize)
        val res = call("official.posts", args)
        val items = mutableListOf<OfficialPost>()
        res.optJSONArray("posts")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { items += OfficialPost.from(it) }
            }
        }
        return OfficialPage(
            total = res.optLong("total"),
            page = res.optInt("page", page),
            pageSize = res.optInt("page_size", pageSize),
            items = items,
        )
    }

    suspend fun postDetail(postID: String): OfficialPost =
        OfficialPost.from(call("official.post.get", JSONObject().put("postID", postID)))

    /** 已关注账号的动态信息流。 */
    suspend fun feed(page: Int = 1, pageSize: Int = 20): List<OfficialPost> {
        val res = call("official.feed", JSONObject().put("page", page).put("pageSize", pageSize))
        val items = mutableListOf<OfficialPost>()
        res.optJSONArray("posts")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { items += OfficialPost.from(it) }
            }
        }
        return items
    }

    suspend fun createPost(
        accountID: String,
        title: String,
        body: String,
        contentType: String = "TEXT",
        publish: Boolean = true,
    ): String =
        call(
            "official.post.create",
            JSONObject()
                .put("official_account_id", accountID)
                .put("title", title)
                .put("body", body)
                .put("content_type", contentType)
                .put("visibility", "PUBLIC")
                .put("publish", publish),
        ).optString("postID")

    /** 创建广播任务并立即投递（只写投递台账，不发 IM 消息）。 */
    suspend fun broadcast(accountID: String, postID: String): Pair<Int, Int> {
        val id = call(
            "official.broadcast.create",
            JSONObject().put("officialAccountID", accountID).put("postID", postID),
        ).optString("broadcastID")
        val preview = call("official.broadcast.preview", JSONObject().put("broadcastID", id))
        val started = call("official.broadcast.start", JSONObject().put("broadcastID", id))
        return (preview.optInt("total_targets")) to (started.optInt("delivered"))
    }
}