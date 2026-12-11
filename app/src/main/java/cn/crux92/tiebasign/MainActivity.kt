package cn.crux92.tiebasign

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import cn.crux92.tiebasign.core.sign.DayKey
import cn.crux92.tiebasign.core.sign.QuietHours
import cn.crux92.tiebasign.data.Prefs
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.service.SignService
import cn.crux92.tiebasign.ui.page.forum.ForumDetailPage
import cn.crux92.tiebasign.ui.page.home.HomePage
import cn.crux92.tiebasign.ui.page.login.LoginPage
import cn.crux92.tiebasign.ui.page.settings.SettingsPage
import cn.crux92.tiebasign.ui.theme.SignTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 极简手写路由：四个页面，不需要引入导航库 */
sealed interface Screen {
    data object Home : Screen
    data object Login : Screen
    data object Settings : Screen

    /** 吧详情页，只展示基本信息与签到入口 */
    data class ForumDetail(val forumId: String) : Screen
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var prefs: Prefs

    @Inject
    lateinit var repository: SignRepository

    /**
     * 通知权限请求。
     *
     * 在 Activity 层申请而不是 Compose 里：自动签到可能在 UI 就绪前就启动，
     * 若此时没有通知权限，前台服务通知会被系统静默丢弃，用户看不到任何进度。
     */
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 结果由首页横幅按实际状态展示，这里不需要额外处理 */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            ensureNotificationPermission()
            maybeAutoSign()
        }

        setContent {
            SignTheme {
                SignApp()
            }
        }
    }

    /**
     * Android 13+ 首次启动时申请通知权限。
     *
     * 只申请一次：用户拒绝后不再骚扰，首页会显示可点击的横幅引导去系统设置。
     * 用 SharedPreferences 而非 DataStore —— 这里在 onCreate 同步路径上，
     * 而且失败也不影响功能。
     */
    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return

        val sp = getSharedPreferences("permission_prompt", MODE_PRIVATE)
        if (sp.getBoolean(KEY_NOTIFICATION_ASKED, false)) return

        sp.edit().putBoolean(KEY_NOTIFICATION_ASKED, true).apply()
        runCatching {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /**
     * 每日首次冷启动的统一入口。
     *
     * 一个标记（[Prefs.tryClaimDailyAutoSign]）同时驱动两件事：
     *  1. **重置界面状态** —— 清空所有吧的「已签」标记。`serverSigned` 是上次
     *     同步的持久化结果，昨天的 `true` 会残留到今天，让界面误显示
     *     「今日已签到」而实际没签。
     *  2. **触发自动签到** —— 若用户在设置里开启了自动签。
     *
     * 合成一个标记是刻意的：分开会出现「重置了但没签」或「签了但界面是昨天的」
     * 这类不一致。
     *
     * 只在冷启动（`savedInstanceState == null`）触发，避免转屏、切深色模式时误跑。
     *
     * ## 0:00–1:00 不自动签（转钟保护）
     *
     * 官方批量签在零点后的高峰期整批拒绝，实测返回 `340011「你签得太快了」`
     * （见 [cn.crux92.tiebasign.core.sign.SignEngine] 的限速处理）。App 挂在后台
     * 跨过零点、或被系统回收后零点出头重新拉起时，`onCreate` 会走到这里，
     * 于是「刚过零点就自动签」——必然失败，还把当日自动签的机会用掉了。
     *
     * 因此高峰期只做界面重置与列表同步（保证状态不显示成昨天），
     * **不抢占当日标记、不发起签到**。标记留着，白天首次打开仍会自动签。
     */
    private fun maybeAutoSign() {
        lifecycleScope.launch {
            // 未登录时不抢当天的名额，否则登录后当天就无法初始化了
            val account = runCatching { repository.currentAccount() }.getOrNull() ?: return@launch
            if (account.uid.isBlank() || account.bduss.isBlank()) return@launch

            // ---- 零点高峰期：只刷新界面，不签、不抢标记 ----
            if (QuietHours.isActive()) {
                runCatching { repository.resetDailySignState(account.uid) }
                runCatching { repository.syncForums(account) }
                return@launch
            }

            // 按「日期#账号」抢占，多账号互不干扰
            val key = "${DayKey.today()}#${account.uid}"
            val firstLaunchToday = prefs.tryClaimDailyAutoSign(key)

            if (!firstLaunchToday) return@launch

            // ---- 今天第一次启动：先重置为「全新一天」 ----
            runCatching { repository.resetDailySignState(account.uid) }

            // ---- 拉服务端真实状态 ----
            // 两种情况需要立即同步：
            //  a) 开启自动签到：先拿到准确基线，签完再更新一次
            //  b) 老版本升级上来：forum 表缺 avatar/memberCount 等字段，
            //     不拉一次详情页会一直是空的
            val needInitialSync = prefs.autoSignEnabled() ||
                runCatching { repository.forumsAreStale(account.uid, 0L) }.getOrDefault(false)

            if (needInitialSync) {
                runCatching { repository.syncForums(account) }
            }

            // ---- 自动签到 ----
            if (prefs.autoSignEnabled()) {
                SignService.start(this@MainActivity, account.id)
            }
        }
    }

    companion object {
        /** 通知权限"已问过一次"的标记，避免每次启动都弹 */
        private const val KEY_NOTIFICATION_ASKED = "notification_asked"
    }
}

@Composable
private fun SignApp() {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

    when (val current = screen) {
        Screen.Home -> HomePage(
            onNavigateLogin = { screen = Screen.Login },
            onNavigateSettings = { screen = Screen.Settings },
            onNavigateForum = { forumId -> screen = Screen.ForumDetail(forumId) },
        )

        Screen.Login -> LoginPage(
            onBack = { screen = Screen.Home },
            onLoggedIn = { screen = Screen.Home },
        )

        Screen.Settings -> SettingsPage(
            onBack = { screen = Screen.Home },
        )

        is Screen.ForumDetail -> ForumDetailPage(
            forumId = current.forumId,
            onBack = { screen = Screen.Home },
        )
    }
}
