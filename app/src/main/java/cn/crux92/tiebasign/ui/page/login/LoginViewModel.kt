package cn.crux92.tiebasign.ui.page.login

import android.content.Context
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.crux92.tiebasign.core.device.DeviceProfile
import cn.crux92.tiebasign.core.net.ClientVersion
import cn.crux92.tiebasign.core.net.NetModule
import cn.crux92.tiebasign.core.net.getUserAgent
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.data.db.AccountEntity
import cn.crux92.tiebasign.service.ClientIds
import cn.crux92.tiebasign.service.SignSession
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface LoginState {
    data object Idle : LoginState
    data object Loading : LoginState
    data class Success(val accountId: Long) : LoginState
    data class Error(val message: String) : LoginState
}

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val repository: SignRepository,
    private val session: SignSession,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = mutableStateOf<LoginState>(LoginState.Idle)
    val state: State<LoginState> = _state

    /**
     * 从 WebView cookie 串里提取 BDUSS / STOKEN，再调 `/c/s/login` 验证并换取 tbs。
     *
     * 只处理一次 —— 登录成功后页面可能多次触发 onPageFinished，用状态位挡住重复请求。
     */
    fun onCookieCaptured(rawCookie: String) {
        if (_state.value is LoginState.Loading || _state.value is LoginState.Success) return

        val bduss = rawCookie.cookieValue("BDUSS")
        val sToken = rawCookie.cookieValue("STOKEN")

        if (bduss.isNullOrBlank() || sToken.isNullOrBlank()) {
            _state.value = LoginState.Error("未能获取登录凭证，请完整完成登录流程")
            return
        }

        _state.value = LoginState.Loading

        viewModelScope.launch {
            runCatching {
                val api = NetModule.service
                val ua = getUserAgent(
                    DeviceProfile.userAgent,
                    "bdtb for Android ${ClientVersion.TIEBA_V11.version}"
                )
                val login = api.login(
                    bdussToken = "$bduss|null",
                    sToken = sToken,
                    userId = null,
                    userAgent = ua,
                )
                val tbs = login.anti?.tbs.orEmpty()
                check(tbs.isNotBlank()) { "登录凭证已失效，请重试" }

                val account = AccountEntity(
                    uid = login.user?.id.orEmpty(),
                    name = login.user?.name.orEmpty(),
                    bduss = bduss,
                    sToken = sToken,
                    tbs = tbs,
                    portrait = login.user?.portrait.orEmpty(),
                    cookie = rawCookie,
                    lastRefreshAt = System.currentTimeMillis(),
                )
                val id = repository.saveAccount(account)
                session.invalidate()

                // 顺手刷新 client_id，失败不影响登录
                runCatching { ClientIds.refresh(context) }

                id
            }.onSuccess {
                _state.value = LoginState.Success(it)
            }.onFailure {
                _state.value = LoginState.Error(it.message ?: "登录失败")
            }
        }
    }

    fun reset() {
        _state.value = LoginState.Idle
    }

    private fun String.cookieValue(key: String): String? =
        split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotBlank() }
}
