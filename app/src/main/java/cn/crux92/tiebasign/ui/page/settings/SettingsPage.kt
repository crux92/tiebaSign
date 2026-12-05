package cn.crux92.tiebasign.ui.page.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import cn.crux92.tiebasign.ui.widget.SectionCard
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val slowMode by viewModel.slowMode.collectAsState()
    val useMSign by viewModel.useMSign.collectAsState()
    val autoSignOnLaunch by viewModel.autoSignOnLaunch.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    val currentId by viewModel.currentAccountId.collectAsState()
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SectionCard(title = "签到") {
                SwitchRow(
                    title = "每天首次打开自动签到",
                    subtitle = "当天第一次启动 App 时自动签一次；同一天再次打开不会重复",
                    checked = autoSignOnLaunch,
                    onCheckedChange = {
                        scope.launch { viewModel.setAutoSignOnLaunch(it) }
                    },
                )
                SwitchRow(
                    title = "慢速模式",
                    subtitle = "每个吧之间随机等待 3.5~8 秒，可降低风控触发概率",
                    checked = slowMode,
                    onCheckedChange = {
                        scope.launch { viewModel.setSlowMode(it) }
                    },
                )
                SwitchRow(
                    title = "使用官方批量签到",
                    subtitle = "等级达标的吧走 msign 批量接口，速度更快；失败时自动回落到逐个签",
                    checked = useMSign,
                    onCheckedChange = {
                        scope.launch { viewModel.setUseMSign(it) }
                    },
                )
            }

            SectionCard(title = "账号管理") {
                if (accounts.isEmpty()) {
                    Text(
                        text = "暂无账号",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    accounts.forEach { acc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { scope.launch { viewModel.switchAccount(acc.id) } }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = acc.nameShow?.takeIf { it.isNotBlank() } ?: acc.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = "UID ${acc.uid}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (acc.id == currentId) {
                                Text(
                                    text = "当前",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Text(
                                    text = "删除",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier
                                        .clickable { scope.launch { viewModel.deleteAccount(acc.id) } }
                                        .padding(8.dp),
                                )
                            }
                        }
                    }
                }
            }

            SectionCard(title = "关于") {
                Text(
                    text = "贴吧签到 · 独立版\n" +
                        "非官方客户端，仅用于个人账号的每日签到。\n" +
                        "签到请求与官方客户端保持一致，不含任何自动化绕过。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
