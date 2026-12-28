package com.aim.feature.official

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aim.core.model.OfficialAccount
import com.aim.core.model.OfficialPost
import com.aim.core.sdk.OfficialAccountRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 官方账号发现页状态。 */
data class OfficialListUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val accounts: List<OfficialAccount> = emptyList(),
    val total: Long = 0,
    val keyword: String = "",
    val category: String = "",
    val verifiedOnly: Boolean = false,
    val page: Int = 1,
    val hasMore: Boolean = false,
) {
    val empty: Boolean get() = !loading && error == null && accounts.isEmpty()
}

/** 官方主页状态：账号资料 + 已发布动态 + 当前用户在该账号下的身份。 */
data class OfficialDetailUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val account: OfficialAccount? = null,
    val posts: List<OfficialPost> = emptyList(),
    val includeDrafts: Boolean = false,
    val actionError: String? = null,
    val actionNotice: String? = null,
    val working: Boolean = false,
)

data class OfficialPostUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val post: OfficialPost? = null,
)

/** 关注信息流（P2）：已关注官方账号的最新动态。 */
data class FeedUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val posts: List<OfficialPost> = emptyList(),
)

data class OfficialConsoleUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val account: OfficialAccount? = null,
    val submitting: Boolean = false,
    val result: String? = null,
    val myFollowed: List<OfficialAccount> = emptyList(),
)

@HiltViewModel
class OfficialAccountViewModel @Inject constructor(
    private val repo: OfficialAccountRepository,
) : ViewModel() {

    private val _list = MutableStateFlow(OfficialListUiState())
    val list: StateFlow<OfficialListUiState> = _list.asStateFlow()

    private val _detail = MutableStateFlow(OfficialDetailUiState())
    val detail: StateFlow<OfficialDetailUiState> = _detail.asStateFlow()

    private val _post = MutableStateFlow(OfficialPostUiState())
    val post: StateFlow<OfficialPostUiState> = _post.asStateFlow()

    private val _console = MutableStateFlow(OfficialConsoleUiState())
    val console: StateFlow<OfficialConsoleUiState> = _console.asStateFlow()

    // ---------- 发现 / 搜索 ----------

    fun loadList(reset: Boolean = true) {
        val s = _list.value
        if (s.loading) return
        val page = if (reset) 1 else s.page + 1
        _list.value = s.copy(
            loading = true,
            refreshing = reset,
            error = null,
            page = page,
        )
        viewModelScope.launch {
            runCatching {
                repo.listAccounts(
                    keyword = _list.value.keyword,
                    category = _list.value.category,
                    verifiedOnly = _list.value.verifiedOnly,
                    page = page,
                )
            }.onSuccess { res ->
                val cur = _list.value
                val merged = if (reset) res.items else (cur.accounts + res.items).distinctBy { it.officialAccountID }
                _list.value = cur.copy(
                    loading = false,
                    refreshing = false,
                    error = null,
                    accounts = merged,
                    total = res.total,
                    hasMore = merged.size < res.total,
                )
            }.onFailure { e ->
                _list.value = _list.value.copy(loading = false, refreshing = false, error = e.message ?: "加载失败")
            }
        }
    }

    fun setKeyword(keyword: String) {
        _list.value = _list.value.copy(keyword = keyword)
    }

    fun search() = loadList(reset = true)

    fun setCategory(category: String) {
        _list.value = _list.value.copy(category = category)
        loadList(reset = true)
    }

    fun setVerifiedOnly(value: Boolean) {
        _list.value = _list.value.copy(verifiedOnly = value)
        loadList(reset = true)
    }

    fun loadMore() {
        if (_list.value.hasMore) loadList(reset = false)
    }

    /** 关注/取消关注：服务端幂等，返回后刷新该账号状态。 */
    fun toggleFollow(account: OfficialAccount) {
        viewModelScope.launch {
            runCatching {
                if (account.followed) repo.unfollow(account.officialAccountID) else repo.follow(account.officialAccountID)
                repo.accountDetail(account.officialAccountID)
            }.onSuccess { fresh ->
                _list.value = _list.value.copy(
                    accounts = _list.value.accounts.map {
                        if (it.officialAccountID == fresh.officialAccountID) fresh else it
                    },
                )
                if (_detail.value.account?.officialAccountID == fresh.officialAccountID) {
                    _detail.value = _detail.value.copy(account = fresh)
                }
            }.onFailure { e ->
                _list.value = _list.value.copy(error = e.message ?: "操作失败")
            }
        }
    }

    // ---------- 主页 ----------

    fun loadDetail(accountID: String, includeDrafts: Boolean = false) {
        _detail.value = _detail.value.copy(loading = true, error = null, actionError = null, actionNotice = null)
        viewModelScope.launch {
            runCatching {
                val acc = repo.accountDetail(accountID)
                // 草稿只有运营成员看得到，普通用户始终请求已发布内容
                val drafts = includeDrafts && acc.isOperator
                val posts = repo.listPosts(accountID, includeDrafts = drafts)
                acc to posts.items
            }.onSuccess { (acc, posts) ->
                _detail.value = OfficialDetailUiState(
                    loading = false,
                    account = acc,
                    posts = posts,
                    includeDrafts = includeDrafts && acc.isOperator,
                )
            }.onFailure { e ->
                _detail.value = _detail.value.copy(loading = false, error = e.message ?: "加载失败")
            }
        }
    }

    fun setIncludeDrafts(accountID: String, includeDrafts: Boolean) = loadDetail(accountID, includeDrafts)

    /** 打开官方私聊，回调携带真实 conversationID（由服务端创建/复用）。 */
    fun openChat(accountID: String, onOpened: (String) -> Unit) {
        _detail.value = _detail.value.copy(working = true, actionError = null)
        viewModelScope.launch {
            runCatching { repo.openChat(accountID) }
                .onSuccess { convID ->
                    _detail.value = _detail.value.copy(working = false)
                    if (convID.isNotBlank()) onOpened(convID)
                    else _detail.value = _detail.value.copy(actionError = "会话创建失败")
                }
                .onFailure { e ->
                    _detail.value = _detail.value.copy(working = false, actionError = e.message ?: "会话创建失败")
                }
        }
    }

    
    // ---------- 关注信息流 ----------

    private val _feed = MutableStateFlow(FeedUiState())
    val feed: StateFlow<FeedUiState> = _feed.asStateFlow()

    fun loadFeed() {
        _feed.value = _feed.value.copy(loading = true, error = null)
        viewModelScope.launch {
            runCatching { repo.feed() }
                .onSuccess { posts -> _feed.value = FeedUiState(posts = posts) }
                .onFailure { e -> _feed.value = FeedUiState(error = e.message ?: "加载失败") }
        }
    }

    // ---------- 动态详情 ----------

    fun loadPost(postID: String) {
        _post.value = OfficialPostUiState(loading = true)
        viewModelScope.launch {
            runCatching { repo.postDetail(postID) }
                .onSuccess { _post.value = OfficialPostUiState(post = it) }
                .onFailure { e -> _post.value = OfficialPostUiState(error = e.message ?: "加载失败") }
        }
    }

    // ---------- 运营控制台 ----------

    fun loadConsole(accountID: String) {
        _console.value = _console.value.copy(loading = true, error = null, result = null)
        viewModelScope.launch {
            runCatching { repo.accountDetail(accountID) }
                .onSuccess { acc -> _console.value = _console.value.copy(loading = false, account = acc) }
                .onFailure { e -> _console.value = _console.value.copy(loading = false, error = e.message ?: "加载失败") }
        }
    }

    /**
     * 发布动态，可选立即广播给关注者。
     * 广播只写投递台账 + 通知事件，不向关注者插入普通 IM 消息（服务端保证）。
     */
    fun publishPost(
        accountID: String,
        title: String,
        body: String,
        contentType: String,
        broadcast: Boolean,
    ) {
        if (title.isBlank() && body.isBlank()) {
            _console.value = _console.value.copy(result = "标题和正文不能同时为空")
            return
        }
        _console.value = _console.value.copy(submitting = true, result = null)
        viewModelScope.launch {
            runCatching {
                val postID = repo.createPost(accountID, title, body, contentType, publish = true)
                if (!broadcast) return@runCatching "已发布动态：$postID"
                val (targets, delivered) = repo.broadcast(accountID, postID)
                "已发布并广播：受众 $targets 人，已投递 $delivered 条"
            }.onSuccess { msg ->
                _console.value = _console.value.copy(submitting = false, result = msg)
                loadDetail(accountID, includeDrafts = true)
            }.onFailure { e ->
                _console.value = _console.value.copy(submitting = false, result = "失败：${e.message ?: "未知错误"}")
            }
        }
    }
}