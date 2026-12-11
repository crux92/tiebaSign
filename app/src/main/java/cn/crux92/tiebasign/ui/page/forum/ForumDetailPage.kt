package cn.crux92.tiebasign.ui.page.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import cn.crux92.tiebasign.data.db.SignStatus
import java.util.Locale

/**
 * 吧详情页。
 *
 * 只展示吧的基本信息 + 签到入口，不显示帖子内容 —— 本 App 的定位只是签到，
 * 加帖子列表会把体积和复杂度拉回去。
 *
 * 数据全部复用首页已缓存的 `forum` 快照（含头像、成员数、主题数、等级名），
 * 冷启动时同步一次即可，进页面不再发请求。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumDetailPage(
    forumId: String,
    onBack: () -> Unit,
    viewModel: ForumDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val toast by viewModel.toast.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    // 拦截系统返回手势：手写路由没有用 Navigation Compose，
    // 不拦截的话手势会直接 finish Activity 回到桌面，而不是退回首页。
    BackHandler(onBack = onBack)

    LaunchedEffect(forumId) { viewModel.load(forumId) }

    LaunchedEffect(toast) {
        toast?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeToast()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                // 吧名放内容区，这里不显示：长吧名会撑满标题栏，
                // 而且和内容区重复。标题栏只保留返回按钮。
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        if (state.loading) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ForumHeader(state = state, onSign = viewModel::signSingle)
        }
    }
}

/**
 * 头部：真实头像 + 等级 + 成员/主题数 + 通栏签到按钮。
 *
 * 按钮改成通栏：之前放在行尾，系统字体放大后会把「已签到」挤成竖排。
 */
@Composable
private fun ForumHeader(
    state: ForumDetailState,
    onSign: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ForumAvatar(state = state)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // 吧名放内容区（不在标题栏），长吧名允许换行，
                // 字号用 titleMedium 而非标题栏的 titleLarge，避免过长时占满整屏。
                Text(
                    text = state.forumName.ifBlank { "未知吧" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                // 等级 + 等级名，如「Lv.14 日以继日」
                if (state.level > 0) {
                    Text(
                        text = buildString {
                            append("Lv.").append(state.level)
                            if (state.levelName.isNotBlank()) {
                                append("  ").append(state.levelName)
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 成员数 · 主题数
                val stats = buildList {
                    if (state.memberCount > 0) add("${state.memberCount.toShortNum()}成员")
                    if (state.threadNum > 0) add("${state.threadNum.toShortNum()}主题")
                }
                if (stats.isNotEmpty()) {
                    Text(
                        text = stats.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }

        Button(
            onClick = onSign,
            enabled = !state.signing && state.status != SignStatus.SUCCESS,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.signing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(
                    text = when (state.status) {
                        SignStatus.SUCCESS, SignStatus.ALREADY_SIGNED ->
                            if (state.contSignDays >= 0) {
                                "已签到 · 连续 ${state.contSignDays} 天"
                            } else {
                                "已签到"
                            }
                        else -> "签到"
                    },
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * 吧头像。
 *
 * 用 Coil 加载服务端给的 URL；没有 URL 或加载失败时回退成吧名首字，
 * 避免出现破图标。
 */
@Composable
private fun ForumAvatar(state: ForumDetailState) {
    val fallback: @Composable () -> Unit = {
        Surface(
            modifier = Modifier.size(56.dp).clip(CircleShape),
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = state.forumName.take(1).ifBlank { "吧" },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                )
            }
        }
    }

    if (state.avatar.isBlank()) {
        fallback()
        return
    }

    SubcomposeAsyncImage(
        model = ImageRequest.Builder(LocalContext.current)
            .data(state.avatar)
            .crossfade(true)
            .build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        loading = { fallback() },
        error = { fallback() },
    )
}

/**
 * 数字缩写：2453000 → 245.3万。
 *
 * 成员数动辄几十万，完整数字会把这一行撑爆。
 */
private fun Int.toShortNum(): String = when {
    this >= 100_000_000 -> String.format(Locale.US, "%.1f亿", this / 100_000_000f)
    this >= 10_000 -> String.format(Locale.US, "%.1f万", this / 10_000f)
    else -> toString()
}
