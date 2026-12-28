package com.aim.feature.discovery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.aim.core.design.components.AimCenteredTopBar
import com.aim.core.design.theme.AimShapes

/**
 * 官方账号 / 官方动态功能开关。
 * 当前阶段先不在「发现」页展示这两个入口（后续开发完成后改为 true 恢复），路由与页面代码保持不动。
 */
const val OFFICIAL_ACCOUNTS_ENABLED = false

@Composable
fun DiscoveryScreen(
    onOpenScan: () -> Unit = {},
    onOpenOfficial: () -> Unit = {},
    onOpenOfficialFeed: () -> Unit = {},
    viewModel: DiscoveryViewModel = hiltViewModel(),
) {
    val discoveryState by viewModel.state.collectAsState()
    val showScan = DISCOVERY_SCAN !in discoveryState.hidden
    // 官方账号 / 官方动态暂未开放：发现页先不显示，后续开发完成后把 OFFICIAL_ACCOUNTS_ENABLED 改为 true 即可恢复。
    val showOfficial = OFFICIAL_ACCOUNTS_ENABLED && DISCOVERY_OFFICIAL !in discoveryState.hidden
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        AimCenteredTopBar(title = "发现")
        Spacer(Modifier.size(12.dp))
        // 参考微信「发现」：白底分组列表；入口是否显示由「发现页管理」控制
        if (!showScan && !showOfficial) {
            Text(
                "发现页暂无可用功能，可在「设置 → 通用 → 发现页管理」中开启。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        if (showOfficial) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = AimShapes.lg,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    DiscoveryEntry(
                        icon = Icons.Rounded.Verified,
                        title = "官方账号",
                        subtitle = "平台、企业、品牌与机构的官方主页",
                        onClick = onOpenOfficial,
                    )
                    HorizontalDivider(Modifier.padding(start = 50.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    DiscoveryEntry(
                        icon = Icons.Rounded.Campaign,
                        title = "官方动态",
                        subtitle = "已关注官方账号发布的内容",
                        onClick = onOpenOfficialFeed,
                    )
                }
            }
            Spacer(Modifier.size(12.dp))
        }
        if (showScan) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = AimShapes.lg,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    DiscoveryEntry(
                        icon = Icons.Rounded.QrCodeScanner,
                        title = "扫一扫",
                        onClick = onOpenScan,
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DiscoveryEntry(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AimShapes.lg)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(20.dp),
        )
    }
}