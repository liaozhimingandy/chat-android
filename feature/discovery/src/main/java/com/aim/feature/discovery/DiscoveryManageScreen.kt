package com.aim.feature.discovery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.aim.core.design.components.AimSettingItem
import com.aim.core.design.components.AimSettingsGroup
import com.aim.core.design.components.AimTopBar

const val DISCOVERY_SCAN = "scan"

/** 官方账号入口（发现页）。 */
const val DISCOVERY_OFFICIAL = "official"

@Composable
fun DiscoveryManageScreen(
    onBack: () -> Unit,
    viewModel: DiscoveryViewModel = hiltViewModel(),
) {
    val s by viewModel.state.collectAsState()
    Column(Modifier.fillMaxSize()) {
        AimTopBar(title = "发现页管理", onBack = onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            AimSettingsGroup(
                items = listOfNotNull(
                    if (OFFICIAL_ACCOUNTS_ENABLED) {
                        AimSettingItem(
                            icon = Icons.Rounded.Verified,
                            title = "官方账号",
                            trailing = {
                                Switch(
                                    checked = !s.hidden.contains(DISCOVERY_OFFICIAL),
                                    onCheckedChange = { viewModel.toggleVisible(DISCOVERY_OFFICIAL) },
                                )
                            },
                        )
                    } else null,
                    AimSettingItem(
                        icon = Icons.Rounded.QrCodeScanner,
                        title = "扫一扫",
                        trailing = {
                            Switch(
                                checked = !s.hidden.contains(DISCOVERY_SCAN),
                                onCheckedChange = { viewModel.toggleVisible(DISCOVERY_SCAN) },
                            )
                        },
                    ),
                ),
                footer = "关闭后该入口不再在「发现」页显示，随时可以在这里重新开启。",
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}