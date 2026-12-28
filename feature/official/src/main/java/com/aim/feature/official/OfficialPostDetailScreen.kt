package com.aim.feature.official

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.aim.core.design.components.AimTopBar
import com.aim.core.design.theme.AimShapes

/**
 * 官方内容详情：标题、正文、媒体。
 * 媒体只使用服务端返回的稳定对象地址（不含短期签名 URL）。
 */
@Composable
fun OfficialPostDetailScreen(
    postID: String,
    onBack: () -> Unit = {},
    onOpenAccount: (String) -> Unit = {},
    viewModel: OfficialAccountViewModel = hiltViewModel(),
) {
    val state by viewModel.post.collectAsState()
    LaunchedEffect(postID) { viewModel.loadPost(postID) }

    Column(Modifier.fillMaxSize()) {
        AimTopBar(title = "详情", onBack = onBack)
        val post = state.post
        when {
            state.error != null -> OfficialStateHint(loading = false, error = state.error, onRetry = { viewModel.loadPost(postID) })
            post == null -> OfficialStateHint(loading = true, error = null)
            else -> Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                post.account?.let { acc ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(AimShapes.lg)
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OfficialAvatar(acc.name, acc.avatarURL, size = 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(acc.name, style = MaterialTheme.typography.titleSmall)
                            OfficialBadge(acc)
                        }
                        Text(
                            if (post.status == "PUBLISHED") formatOfficialTime(post.publishAt) else
                                if (post.status == "DRAFT") "草稿" else "已下架",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (post.title.isNotBlank()) {
                    Text(post.title, style = MaterialTheme.typography.titleLarge)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(post.typeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "可见范围：" + when (post.visibility) {
                            "FOLLOWERS" -> "仅关注者"
                            "PRIVATE" -> "仅本账号"
                            else -> "公开"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (post.body.isNotBlank()) {
                    Text(post.body, style = MaterialTheme.typography.bodyLarge)
                }
                post.media.forEach { media ->
                    if (media.type == "image" && media.objectKey.isNotBlank()) {
                        AsyncImage(
                            model = media.objectKey,
                            contentDescription = null,
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(AimShapes.lg),
                        )
                    } else if (media.objectKey.isNotBlank()) {
                        Text(
                            "附件：${media.objectKey}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                post.account?.let { acc ->
                    Text(
                        "查看官方主页",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .clickable { onOpenAccount(acc.officialAccountID) },
                    )
                }
            }
        }
    }
}