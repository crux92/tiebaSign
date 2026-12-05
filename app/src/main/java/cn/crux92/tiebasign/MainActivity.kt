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
import cn.crux92.tiebasign.data.Prefs
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.service.SignService
import cn.crux92.tiebasign.ui.page.home.HomePage
import cn.crux92.tiebasign.ui.page.login.LoginPage
import cn.crux92.tiebasign.ui.page.settings.SettingsPage
import cn.crux92.tiebasign.ui.theme.SignTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 极简手写路由：三个页面，不需要引入导航库 */
sealed interface Screen {
    data object Home : Screen
    data object Login : Screen
    data object Settings : Screen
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
     * 每日首次打开自动签到。
     *
     * 用 [Prefs.tryClaimDailyAutoSign] 做原子抢占：
     *  - 同一天第二次打开不会重复签
     *  - 快速双启动/多实例并发也不会重复签
     *
     * 只在冷启动（`savedInstanceState == null`）触发，避免旋转屏幕、切深色模式时误触发。
     */
    private fun maybeAutoSign() {
        lifecycleScope.launch {
            // 未登录时不抢当天的名额，否则登录后当天就无法自动签了
            val account = runCatching { repository.currentAccount() }.getOrNull() ?: return@launch
            if (account.uid.isBlank() || account.bduss.isBlank()) return@launch

            if (!prefs.autoSignEnabled()) return@launch

            // 按「日期#账号」抢占，多账号互不干扰
            val key = "${DayKey.today()}#${account.uid}"
            val claimed = prefs.tryClaimDailyAutoSign(key)
            if (claimed) {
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

    when (screen) {
        Screen.Home -> HomePage(
            onNavigateLogin = { screen = Screen.Login },
            onNavigateSettings = { screen = Screen.Settings },
        )

        Screen.Login -> LoginPage(
            onBack = { screen = Screen.Home },
            onLoggedIn = { screen = Screen.Home },
        )

        Screen.Settings -> SettingsPage(
            onBack = { screen = Screen.Home },
        )
    }
}
