package cn.crux92.tiebasign.ui.page.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import cn.crux92.tiebasign.data.db.AccountEntity
import cn.crux92.tiebasign.data.db.SignRunEntity
import cn.crux92.tiebasign.data.db.SignStatus
import cn.crux92.tiebasign.ui.util.NotificationPermissionState
import cn.crux92.tiebasign.ui.util.rememberNotificationPermission
import cn.crux92.tiebasign.ui.widget.InfoRow
import cn.crux92.tiebasign.ui.widget.SectionCard

/**
 * 首页 = 账号卡片 + 关注吧列表（含今日状态） + 今日汇总。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomePage(
    onNavigateLogin: () -> Unit,
    onNavigateSettings: () -> Unit,
    onNavigateForum: (String) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val account by viewModel.account.collectAsState()
    val todayRun by viewModel.todayRun.collectAsState()
    val forumList by viewModel.forumList.collectAsState()
    val running by viewModel.running.collectAsState()
    val progressText by viewModel.progressText.collectAsState()
    val refreshing by viewModel.refreshing.collectAsState()
    val toast by viewModel.toast.collectAsState()

    val notifPermission = rememberNotificationPermission()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(toast) {
        toast?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeToast()
        }
    }

    // 回到前台时重算权限：用户可能刚从系统设置里打开
    LaunchedEffect(Unit) { notifPermission.refresh() }

    // 从 ViewModel 恢复滚动位置：进详情页会销毁本页组合树，
    // rememberLazyListState 的值会丢，位置存在 ViewModel 里才不会跳回顶部。
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = viewModel.scrollIndex,
        initialFirstVisibleItemScrollOffset = viewModel.scrollOffset,
    )
    // 持续记录当前位置，供下次重建时恢复
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }.collect { (index, offset) ->
            viewModel.scrollIndex = index
            viewModel.scrollOffset = offset
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("贴吧签到") },
                actions = {
                    IconButton(onClick = onNavigateSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = "设置")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            // ---- 通知权限提示 ----
            if (account != null && notifPermission.needsAttention) {
                item {
                    NotificationBanner(
                        state = notifPermission.state,
                        onGrant = {
                            if (notifPermission.state == NotificationPermissionState.DISABLED_IN_SYSTEM) {
                                viewModel.openNotificationSettings()
                            } else {
                                notifPermission.request()
                            }
                        },
                    )
                }
            }

            // ---- 账号 ----
            item {
                AccountCard(
                    account = account,
                    onLogin = onNavigateLogin,
                    onSign = viewModel::startSign,
                    onStop = viewModel::stopSign,
                    running = running,
                    progressText = progressText,
                )
            }

            // ---- 今日汇总 ----
            val run = todayRun
            if (run != null) {
                if (run.needRelogin) {
                    item {
                        ReloginBanner(
                            message = run.message ?: "登录态已失效",
                            onRelogin = onNavigateLogin,
                        )
                    }
                }
                item { TodaySummaryCard(run = run) }
            }

            // ---- 关注吧列表 ----
            if (account != null) {
                item {
                    ForumListHeader(
                        count = forumList.forums.size,
                        refreshing = refreshing || forumList.isLoading,
                        onRefresh = viewModel::refreshForumsOnly,
                    )
                }

                if (forumList.forums.isEmpty()) {
                    item {
                        Text(
                            text = if (refreshing) "正在获取关注的吧…"
                            else "还没有关注的吧列表。点上方刷新，或先运行一次签到。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        )
                    }
                } else {
                    items(forumList.forums, key = { it.forumId }) { row ->
                        ForumRowItem(row, onClick = { onNavigateForum(row.forumId) })
                    }
                }
            } else {
                item {
                    Text(
                        text = "还没有登录账号。登录后即可一键签到关注的贴吧。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationBanner(
    state: NotificationPermissionState,
    onGrant: () -> Unit,
) {
    val (title, body) = when (state) {
        NotificationPermissionState.DISABLED_IN_SYSTEM ->
            "通知已被系统关闭" to "签到进度和结果都通过通知展示，建议前往系统设置打开。"

        NotificationPermissionState.DENIED ->
            "通知权限被拒绝" to "没有通知权限就看不到签到进度和结果，可在系统设置中重新授予。"

        else ->
            "开启通知" to "签到在后台跑，进度和结果都通过通知告知。"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.NotificationsOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            TextButton(onClick = onGrant) {
                Text(if (state == NotificationPermissionState.DISABLED_IN_SYSTEM) "去设置" else "开启")
            }
        }
    }
}

@Composable
private fun AccountCard(
    account: AccountEntity?,
    onLogin: () -> Unit,
    onSign: () -> Unit,
    onStop: () -> Unit,
    running: Boolean,
    progressText: String?,
) {
    SectionCard(title = "账号") {
        if (account == null) {
            OutlinedButton(
                onClick = onLogin,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("登录贴吧账号")
            }
        } else {
            AccountContent(
                account = account,
                onLogin = onLogin,
                onSign = onSign,
                onStop = onStop,
                running = running,
                progressText = progressText,
            )
        }
    }
}

@Composable
private fun AccountContent(
    account: AccountEntity,
    onLogin: () -> Unit,
    onSign: () -> Unit,
    onStop: () -> Unit,
    running: Boolean,
    progressText: String?,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.size(40.dp).clip(CircleShape),
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = account.name.take(1).ifBlank { "?" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = account.nameShow?.takeIf { it.isNotBlank() } ?: account.name,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "UID ${account.uid}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Button(
        onClick = onSign,
        // 运行中禁用按钮：第一道拦截，服务端还有原子互斥兜底
        enabled = !running,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (running) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(Modifier.size(8.dp))
            Text("签到中…")
        } else {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text("一键签到")
        }
    }

    AnimatedVisibility(visible = running) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (!progressText.isNullOrBlank()) {
                Text(
                    text = progressText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 运行中显示停止按钮：点击后引擎在下一个吧之前收尾，已签部分保留
            OutlinedButton(
                onClick = onStop,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text("停止签到")
            }
        }
    }

    OutlinedButton(
        onClick = onLogin,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("切换 / 添加账号")
    }
}

@Composable
private fun ForumListHeader(
    count: Int,
    refreshing: Boolean,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "关注的吧",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = if (count > 0) "共 $count 个" else "尚未获取",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (refreshing) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.size(12.dp))
        } else {
            IconButton(onClick = onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = "刷新关注列表")
            }
        }
    }
}

@Composable
private fun ForumRowItem(row: ForumRow, onClick: () -> Unit = {}) {
    val (icon, tint) = when (row.status) {
        SignStatus.SUCCESS -> Icons.Rounded.CheckCircle to MaterialTheme.colorScheme.tertiary
        SignStatus.ALREADY_SIGNED -> Icons.Rounded.CheckCircle to
            MaterialTheme.colorScheme.onSurfaceVariant

        SignStatus.FAILED -> Icons.Rounded.Error to MaterialTheme.colorScheme.error
        else -> Icons.Rounded.RadioButtonUnchecked to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.forumName,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (row.level > 0) {
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = "Lv.${row.level}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = row.statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (row.status == SignStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun ReloginBanner(
    message: String,
    onRelogin: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Error,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "登录已失效",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            TextButton(onClick = onRelogin) {
                Text("重新登录")
            }
        }
    }
}

@Composable
private fun TodaySummaryCard(run: SignRunEntity) {
    SectionCard(title = "今日记录") {
        InfoRow(
            label = run.dayKey,
            value = buildString {
                append("成功 ").append(run.success).append(" 个吧")
                if (run.failed > 0) append("，失败 ").append(run.failed).append(" 个吧")
                if (run.alreadySigned > 0) append("，已签 ").append(run.alreadySigned).append(" 个吧")
            },
        )
        val msg = run.message
        if (run.aborted && !msg.isNullOrBlank()) {
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
