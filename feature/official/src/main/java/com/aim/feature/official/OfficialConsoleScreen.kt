package com.aim.feature.official

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.aim.core.design.components.AimTopBar
import com.aim.core.design.theme.AimShapes

private val CONTENT_TYPES = listOf(
    "TEXT" to "动态",
    "ANNOUNCEMENT" to "公告",
    "ARTICLE" to "文章",
    "ACTIVITY" to "活动",
)

/**
 * 运营控制台：发布动态（可选即时广播）。
 * 权限由服务端重新判定；本页只根据返回的能力隐藏不可用动作。
 */
@Composable
fun OfficialConsoleScreen(
    accountID: String,
    onBack: () -> Unit = {},
    onOpenAccount: (String) -> Unit = {},
    viewModel: OfficialAccountViewModel = hiltViewModel(),
) {
    val state by viewModel.console.collectAsState()
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var contentType by remember { mutableStateOf("TEXT") }
    var broadcast by remember { mutableStateOf(false) }

    LaunchedEffect(accountID) { viewModel.loadConsole(accountID) }

    Column(Modifier.fillMaxSize()) {
        AimTopBar(title = "官方账号运营", onBack = onBack)
        val account = state.account
        when {
            state.error != null -> OfficialStateHint(loading = false, error = state.error, onRetry = { viewModel.loadConsole(accountID) })
            account == null -> OfficialStateHint(loading = true, error = null)
            !account.isOperator -> OfficialStateHint(loading = false, error = null, empty = true, emptyText = "你不是该官方账号的运营成员")
            else -> Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(AimShapes.lg)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OfficialAvatar(account.name, account.avatarURL, size = 40.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(account.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "角色：" + account.myRole + " · 可发布：" + if (account.canPublishPost) "是" else "否" +
                                " · 可广播：" + if (account.canBroadcast) "是" else "否",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        "主页",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .clickable { onOpenAccount(accountID) },
                    )
                }

                if (!account.canPublishPost) {
                    Text(
                        "当前角色或账号能力不允许发布内容，请联系所有者或平台开通。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    enabled = account.canPublishPost,
                    label = { Text("标题") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    enabled = account.canPublishPost,
                    label = { Text("正文") },
                    minLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CONTENT_TYPES.forEach { (value, label) ->
                        FilterChip(
                            selected = contentType == value,
                            enabled = account.canPublishPost,
                            onClick = { contentType = value },
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("立即广播给关注者", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "只产生通知与投递台账，不会给关注者插入聊天消息",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = broadcast,
                        enabled = account.canBroadcast,
                        onCheckedChange = { broadcast = it },
                    )
                }
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = { viewModel.publishPost(accountID, title, body, contentType, broadcast && account.canBroadcast) },
                    enabled = account.canPublishPost && !state.submitting,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (state.submitting) "提交中…" else "发布") }
                state.result?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}