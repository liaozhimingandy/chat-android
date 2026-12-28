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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.aim.core.design.components.AimTopBar
import com.aim.core.design.theme.AimShapes

private val CATEGORIES = listOf(
    "" to "全部",
    "PLATFORM" to "平台",
    "BUSINESS" to "企业",
    "BRAND" to "品牌",
    "MEDIA" to "媒体",
    "ORGANIZATION" to "组织",
)

/**
 * 官方账号发现/搜索页。
 * 数据全部来自 Server（SDK `official.accounts`），没有任何本地种子或推荐假数据。
 */
@Composable
fun OfficialAccountListScreen(
    onBack: () -> Unit = {},
    onOpenAccount: (String) -> Unit = {},
    viewModel: OfficialAccountViewModel = hiltViewModel(),
) {
    val state by viewModel.list.collectAsState()
    var keyword by remember { mutableStateOf(state.keyword) }
    var verifiedOnly by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        AimTopBar(title = "官方账号", onBack = onBack)
        OutlinedTextField(
            value = keyword,
            onValueChange = { keyword = it; viewModel.setKeyword(it) },
            singleLine = true,
            placeholder = { Text("搜索官方账号名称或 username") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { viewModel.search() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CATEGORIES.forEach { (value, label) ->
                FilterChip(
                    selected = state.category == value,
                    onClick = { viewModel.setCategory(value) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = verifiedOnly,
                onClick = { verifiedOnly = !verifiedOnly; viewModel.setVerifiedOnly(verifiedOnly) },
                label = { Text("仅看已认证", style = MaterialTheme.typography.labelMedium) },
            )
            Spacer(Modifier.width(8.dp))
            if (state.total > 0) {
                Text(
                    "共 ${state.total} 个",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (state.empty || state.error != null) {
            OfficialStateHint(
                loading = state.loading,
                error = state.error,
                empty = state.empty,
                emptyText = "没有匹配的官方账号，换个关键词试试",
                onRetry = { viewModel.loadList(reset = true) },
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(state.accounts, key = { it.officialAccountID }) { account ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(AimShapes.lg)
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable { onOpenAccount(account.officialAccountID) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OfficialAvatar(account.name, account.avatarURL, size = 46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                account.name,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OfficialBadge(account)
                        if (account.description.isNotBlank()) {
                            Text(
                                account.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            "${account.followerCount} 人关注",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (account.active) {
                        FollowButton(account) { viewModel.toggleFollow(account) }
                    }
                }
            }
            if (state.hasMore) {
                item {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                        if (state.loading) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        } else {
                            Text(
                                "加载更多",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { viewModel.loadMore() },
                            )
                        }
                    }
                }
            }
        }
    }
}