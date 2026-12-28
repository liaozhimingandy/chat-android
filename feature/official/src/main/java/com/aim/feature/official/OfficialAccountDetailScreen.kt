package com.aim.feature.official

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.aim.core.design.components.AimTopBar
import com.aim.core.design.theme.AimShapes

/**
 * 官方账号主页：头像、名称、认证、类别、简介、关注者、关注/私聊入口、动态列表。
 * 只展示服务端声明可用的入口（能力 + 当前用户在该账号的角色），不摆空按钮。
 */
@Composable
fun OfficialAccountDetailScreen(
    accountID: String,
    onBack: () -> Unit = {},
    onOpenPost: (String) -> Unit = {},
    onOpenChat: (conversationID: String) -> Unit = {},
    onOpenConsole: (String) -> Unit = {},
    viewModel: OfficialAccountViewModel = hiltViewModel(),
) {
    val state by viewModel.detail.collectAsState()
    LaunchedEffect(accountID) { viewModel.loadDetail(accountID) }

    Column(Modifier.fillMaxSize()) {
        AimTopBar(title = state.account?.name ?: "官方账号", onBack = onBack)
        if (state.error != null) {
            OfficialStateHint(loading = state.loading, error = state.error, onRetry = { viewModel.loadDetail(accountID) })
            return@Column
        }
        val account = state.account
        if (account == null) {
            OfficialStateHint(loading = true, error = null)
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(AimShapes.lg)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OfficialAvatar(account.name, account.avatarURL, size = 60.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(account.name, style = MaterialTheme.typography.titleMedium)
                            OfficialBadge(account)
                            Text(
                                "@${account.username} · ${account.followerCount} 人关注 · ${account.postCount} 条内容",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (account.description.isNotBlank()) {
                        Text(account.description, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (account.ownerName.isNotBlank()) {
                        Text(
                            "运营主体：${account.ownerName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (account.active) {
                            FollowButton(account, enabled = !state.working) { viewModel.toggleFollow(account) }
                        }
                        if (account.active && account.canDirectMessage) {
                            OutlinedButton(
                                onClick = { viewModel.openChat(accountID) { convID -> onOpenChat(convID) } },
                                enabled = !state.working,
                            ) { Text("发消息") }
                        }
                        if (account.isOperator) {
                            Button(onClick = { onOpenConsole(accountID) }) { Text("运营") }
                        }
                    }
                    state.actionError?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (account.isOperator) {
                        Text(
                            "我的角色：${roleLabel(account.myRole)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (account.isOperator) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(AimShapes.lg)
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("显示草稿", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(
                            checked = state.includeDrafts,
                            onCheckedChange = { viewModel.setIncludeDrafts(accountID, it) },
                        )
                    }
                }
            }

            if (state.posts.isEmpty()) {
                item {
                    OfficialStateHint(loading = state.loading, error = null, empty = true, emptyText = "还没有发布任何内容")
                }
            }

            items(state.posts, key = { it.postID }) { post ->
                OfficialPostRow(
                    title = post.title,
                    summary = post.summary.ifBlank { post.body },
                    typeLabel = post.typeLabel,
                    timeMS = if (post.publishAt > 0) post.publishAt else post.createdAt,
                    status = post.status,
                    onClick = { onOpenPost(post.postID) },
                )
            }
        }
    }
}

private fun roleLabel(role: String): String = when (role) {
    "OWNER" -> "所有者"
    "ADMIN" -> "管理员"
    "EDITOR" -> "编辑"
    "OPERATOR" -> "运营"
    "ANALYST" -> "数据分析"
    else -> role
}