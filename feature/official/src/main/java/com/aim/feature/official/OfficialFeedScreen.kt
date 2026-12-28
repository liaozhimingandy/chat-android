package com.aim.feature.official

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.aim.core.design.components.AimTopBar

/**
 * 官方动态信息流：已关注账号的已发布内容。
 * 采用「读时计算」（fan-out-on-read），打开即查，不在客户端缓存权限结果。
 */
@Composable
fun OfficialFeedScreen(
    onBack: () -> Unit = {},
    onOpenPost: (String) -> Unit = {},
    onOpenAccount: (String) -> Unit = {},
    viewModel: OfficialAccountViewModel = hiltViewModel(),
) {
    val state by viewModel.feed.collectAsState()
    LaunchedEffect(Unit) { viewModel.loadFeed() }

    Column(Modifier.fillMaxSize()) {
        AimTopBar(title = "官方动态", onBack = onBack)
        if (state.error != null || (state.posts.isEmpty() && !state.loading)) {
            OfficialStateHint(
                loading = state.loading,
                error = state.error,
                empty = state.posts.isEmpty(),
                emptyText = "关注官方账号后，这里会显示它们发布的内容",
                onRetry = { viewModel.loadFeed() },
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(state.posts, key = { it.postID }) { post ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    post.account?.let { acc ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OfficialAvatar(acc.name, acc.avatarURL, size = 28.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                acc.name,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.clickable { onOpenAccount(acc.officialAccountID) },
                            )
                            Spacer(Modifier.width(6.dp))
                            OfficialBadge(acc)
                        }
                    }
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
}