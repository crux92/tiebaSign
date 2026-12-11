package cn.crux92.tiebasign.ui.page.forum

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.crux92.tiebasign.core.sign.DayKey
import cn.crux92.tiebasign.core.sign.SingleForumSigner
import cn.crux92.tiebasign.core.sign.SingleSignResult
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.data.db.AccountEntity
import cn.crux92.tiebasign.data.db.SignStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 详情页的展示数据 */
data class ForumDetailState(
    val forumId: String = "",
    val forumName: String = "",
    val level: Int = 0,
    /** 等级名，如「日以继日」 */
    val levelName: String = "",
    /** 吧头像 URL */
    val avatar: String = "",
    /** 成员数 */
    val memberCount: Int = 0,
    /** 主题数 */
    val threadNum: Int = 0,
    /** 见 [SignStatus] */
    val status: Int = SignStatus.PENDING,
    val errorMsg: String? = null,
    /** 连续签到天数（服务端缓存值），-1 表示未知 */
    val contSignDays: Int = -1,
    /** 页面是否还在加载 */
    val loading: Boolean = true,
    /** 是否正在执行签到 */
    val signing: Boolean = false,
)

@HiltViewModel
class ForumDetailViewModel @Inject constructor(
    private val repository: SignRepository,
    private val signer: SingleForumSigner,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val forumId = MutableStateFlow("")
    private val signing = MutableStateFlow(false)

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    val state: StateFlow<ForumDetailState> =
        combine(
            forumId,
            repository.observeAccounts().map { list -> list.firstOrNull { it.id == currentId } ?: list.firstOrNull() },
            signing,
        ) { id, account, isSigning ->
            Triple(id, account, isSigning)
        }.map { (id, account, isSigning) ->
            if (id.isBlank() || account == null) {
                ForumDetailState(forumId = id, loading = true)
            } else {
                buildState(account, id, isSigning)
            }
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ForumDetailState(),
        )

    private var currentId: Long = 0L

    init {
        viewModelScope.launch {
            currentId = repository.currentAccount()?.id ?: 0L
        }
    }

    /** 进入页面时调用 */
    fun load(id: String) {
        forumId.value = id
    }

    private suspend fun buildState(
        account: AccountEntity,
        id: String,
        isSigning: Boolean,
    ): ForumDetailState {
        val forum = runCatching { repository.forumById(account.uid, id) }.getOrNull()
        val record = runCatching {
            repository.recordOfForumToday(account.uid, id, DayKey.today())
        }.getOrNull()

        // 服务端 is_sign 优先，其次才是本地记录 —— 与首页保持一致，
        // 避免「显示已签到但实际没签」
        val status = when {
            forum?.serverSigned == true -> SignStatus.ALREADY_SIGNED
            record?.status == SignStatus.SUCCESS -> SignStatus.SUCCESS
            record?.status == SignStatus.ALREADY_SIGNED -> SignStatus.ALREADY_SIGNED
            record?.status == SignStatus.FAILED -> SignStatus.FAILED
            else -> SignStatus.PENDING
        }

        return ForumDetailState(
            forumId = id,
            forumName = forum?.forumName.orEmpty(),
            level = forum?.level ?: 0,
            levelName = forum?.levelName.orEmpty(),
            avatar = forum?.avatar.orEmpty(),
            memberCount = forum?.memberCount ?: 0,
            threadNum = forum?.threadNum ?: 0,
            status = status,
            errorMsg = record?.errorMsg,
            // 本轮记录优先（刚签完最新），否则用快照缓存
            contSignDays = record?.contSignDays ?: forum?.contSignDays ?: -1,
            loading = false,
            signing = isSigning,
        )
    }

    /** 点击签到按钮 */
    fun signSingle() {
        if (signing.value) {
            _toast.value = "正在签到中…"
            return
        }
        val s = state.value
        if (s.forumId.isBlank()) return

        viewModelScope.launch {
            signing.value = true
            val account = repository.currentAccount()
            if (account == null) {
                signing.value = false
                _toast.value = "请先登录"
                return@launch
            }

            val result = signer.sign(account, s.forumId, s.forumName)
            signing.value = false

            _toast.value = when (result) {
                is SingleSignResult.Success -> "签到成功"
                SingleSignResult.AlreadySigned -> "今天已经签过了"
                SingleSignResult.NeedRelogin -> "登录态已失效，请重新登录"
                is SingleSignResult.Failure -> "签到失败：${result.message}"
            }

            // 成功或已签都写一条记录，并同步更新 forum 表的 serverSigned，
            // 这样返回首页时列表能立刻反映，不需要用户手动刷新。
            if (result is SingleSignResult.Success || result == SingleSignResult.AlreadySigned) {
                runCatching {
                    repository.recordSingleSign(account, s.forumId, s.forumName, result)
                    repository.markForumSigned(
                        account.uid,
                        s.forumId,
                        contSignDays = (result as? SingleSignResult.Success)?.contSignDays,
                    )
                }
            }
        }
    }

    fun consumeToast() {
        _toast.value = null
    }
}
