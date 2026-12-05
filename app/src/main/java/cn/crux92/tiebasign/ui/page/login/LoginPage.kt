package cn.crux92.tiebasign.ui.page.login

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel

/**
 * 网页登录页。
 *
 * 思路与原项目一致：打开百度通行证，用户登录完成后从 [CookieManager] 捞
 * `BDUSS` / `STOKEN`，再交给 ViewModel 换取 `tbs`。
 *
 * 与原版的差异：只在 URL 回到 tieba 域时才尝试读取 cookie，避免在登录过程中
 * 反复轮询。原版是 500ms 轮询整页，成本偏高。
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginPage(
    onBack: () -> Unit,
    onLoggedIn: () -> Unit,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    var loading by remember { mutableStateOf(true) }
    val state by viewModel.state

    LaunchedEffect(state) {
        if (state is LoginState.Success) onLoggedIn()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = if (loading) "登录中…" else "贴吧登录") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            userAgentString =
                                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
                                    "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                        }
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                if (url == null) return
                                // 登录成功后百度会跳回 tieba 域
                                if (url.contains("tieba.baidu.com") ||
                                    url.contains("wappass.baidu.com/static/captcha")
                                ) {
                                    val cookie = CookieManager.getInstance().getCookie(url).orEmpty()
                                    if (cookie.contains("BDUSS=")) {
                                        viewModel.onCookieCaptured(cookie)
                                    }
                                }
                            }
                        }

                        loadUrl(LOGIN_URL)
                    }
                },
                onRelease = {
                    it.stopLoading()
                    it.destroy()
                },
            )

            if (loading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth(),
                )
            }

            if (state is LoginState.Loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

/** 登录入口地址，与原项目一致 */
const val LOGIN_URL =
    "https://wappass.baidu.com/passport?login&u=https%3A%2F%2Ftieba.baidu.com%2Findex%2Ftbwise%2Fmine"
