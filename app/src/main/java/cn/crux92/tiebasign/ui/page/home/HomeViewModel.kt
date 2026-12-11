package cn.crux92.tiebasign.ui.page.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.crux92.tiebasign.core.sign.RejectReason
import cn.crux92.tiebasign.core.sign.SignRunState
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.data.db.AccountEntity
import cn.crux92.tiebasign.data.db.SignRecordEntity
import cn.crux92.tiebasign.data.db.SignRunEntity
import cn.crux92.tiebasign.data.db.SignStatus
import cn.crux92.tiebasign.service.SignService
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 首页列表里的一行：关注吧 + 它今天的状态 */
data class ForumRow(
    val forumId: String,
    val forumName: String,
    val level: Int,
    val status: Int,
    val statusText: String,
    val errorCode: Int? = null,
    val errorMsg: String? = null,
    /**
     * 连续签到天数，来自服务端缓存。
     *
     * [ForumEntity.UNKNOWN_DAYS](-1) 表示还没拿到 —— 今天还没签到过、或者
     * 签到时这个吧失败了。此时文案退回「今日已签到」，不猜数字。
     */
    val contSignDays: Int = -1,
)

/** 关注吧快照的展示模型，带上服务端的已签标记 */
private data class ForumSnapshotItem(
    val forumId: String,
    val forumName: String,
    val level: Int,
    val serverSigned: Boolean,
    val contSignDays: Int,
)

/** 关注吧列表的整体状态（含空态与同步中） */
data class ForumListState(
    val forums: List<ForumRow> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
) {
    val isEmpty: Boolean get() = forums.isEmpty() && !isLoading
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val repository: SignRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    /** 当前选中的账号 id；0 表示"未指定，取第一个" */
    private val selectedId = MutableStateFlow(0L)

    val accounts: StateFlow<List<AccountEntity>> =
        repository.observeAccounts()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 当前账号（null = 未登录） */
    val account: StateFlow<AccountEntity?> =
        combine(accounts, selectedId) { list, id ->
            list.firstOrNull { it.id == id } ?: list.firstOrNull()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 今日批次汇总，跟随当前账号 */
    val todayRun: StateFlow<SignRunEntity?> =
        account
            .map { it?.uid.orEmpty() }
            .flatMapLatest { uid ->
                if (uid.isBlank()) flowOf(null) else repository.observeLatestRunToday(uid)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 今日批次明细（只含本轮处理过的吧），用于失败详情 */
    val todayRecords: StateFlow<List<SignRecordEntity>> =
        todayRun
            .flatMapLatest { run ->
                if (run == null) flowOf(emptyList()) else repository.observeRecords(run.id)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 关注吧完整列表 + 每个吧的今日状态。
     *
     * 数据来源分两层：
     *  - 关注吧快照（`forum` 表）：提供「有哪些吧」
     *  - 今日签到明细（`sign_record`）：提供「这个吧今天签没签、失败原因」
     *
     * 两者按 forumId 合并；快照里没有但明细里有的（例如刚取关）也会补进来。
     */
    val forumList: StateFlow<ForumListState> =
        combine(
            account.map { it?.uid.orEmpty() },
            todayRecords,
        ) { uid, records -> uid to records }
            .flatMapLatest { (uid, records) ->
                if (uid.isBlank()) {
                    flowOf(ForumListState())
                } else {
                    repository.observeForums(uid).map { snapshot ->
                        // 把服务端 is_sign 标记一并带出来：本轮没有签到记录的
                        // 吧（批量签跳过的、或今天早先已签的）要靠它判断状态。
                        val items = snapshot.map {
                            ForumSnapshotItem(
                                forumId = it.forumId,
                                forumName = it.forumName,
                                level = it.level,
                                serverSigned = it.serverSigned,
                                contSignDays = it.contSignDays,
                            )
                        }
                        buildForumRows(items, records)
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ForumListState())

    private fun buildForumRows(
        snapshot: List<ForumSnapshotItem>,
        records: List<SignRecordEntity>,
    ): ForumListState {
        val byId = records.associateBy { it.forumId }
        // 用 LinkedHashMap 去重：LazyColumn 的 key 必须唯一，重复会抛
        // IllegalArgumentException 直接崩溃。数据层已尽力去重，这里是最后防线。
        val rows = LinkedHashMap<String, ForumRow>()

        // 快照已按服务端返回顺序排好（SQL 里 ORDER BY sortIndex ASC, id ASC）
        snapshot.forEach { item ->
            val rec = byId[item.forumId]
            // 天数优先用本轮记录（刚签完，最新），否则用快照缓存
            val days = rec?.contSignDays ?: item.contSignDays
            rows.putIfAbsent(
                item.forumId,
                ForumRow(
                    forumId = item.forumId,
                    forumName = item.forumName,
                    level = item.level,
                    status = resolveStatus(rec, item.serverSigned),
                    statusText = resolveStatusText(rec, item.serverSigned, days),
                    errorCode = rec?.errorCode,
                    errorMsg = rec?.errorMsg,
                    contSignDays = days ?: -1,
                )
            )
        }

        // 快照缺失但今天有记录的（例如刚取关，或老版本升级后还没同步快照）
        val snapshotIds = snapshot.map { it.forumId }.toSet()
        records.filterNot { it.forumId in snapshotIds }.forEach { rec ->
            rows.putIfAbsent(
                rec.forumId,
                ForumRow(
                    forumId = rec.forumId,
                    forumName = rec.forumName,
                    level = 0,
                    status = rec.status,
                    statusText = resolveStatusText(rec, serverSigned = false, rec.contSignDays),
                    errorCode = rec.errorCode,
                    errorMsg = rec.errorMsg,
                    contSignDays = rec.contSignDays ?: -1,
                )
            )
        }

        return ForumListState(forums = rows.values.toList())
    }

    /**
     * 状态判定的优先级：**服务端 `is_sign` > 本轮记录 > 未签到**。
     *
     * 为什么服务端优先：本地 `sign_record` 是历史积累，可能包含昨天的结果；
     * 而用户关心的是「此刻服务端认为这个吧签没签」。只信本地会出现
     * 「显示已签到、实际没签」或「显示未签到、实际已签」。
     *
     * 本轮记录只在服务端没给标记时兜底（例如刚签完，快照还没刷新）。
     */
    private fun resolveStatus(rec: SignRecordEntity?, serverSigned: Boolean): Int = when {
        serverSigned -> SignStatus.ALREADY_SIGNED
        rec?.status == SignStatus.SUCCESS -> SignStatus.SUCCESS
        rec?.status == SignStatus.ALREADY_SIGNED -> SignStatus.ALREADY_SIGNED
        rec?.status == SignStatus.FAILED -> SignStatus.FAILED
        else -> SignStatus.PENDING
    }

    /**
     * 状态文案。
     *
     * 刻意不显示「经验 +N」：那个值来自签到成功那一刻的响应，是历史快照，
     * 不代表「今天此刻的状态」。而且等级进度条本身没有真实经验数据，
     * 显示经验值只会让人误以为进度是准确的。
     *
     * 连续签到天数（`contSignDays`）是服务端返回的缓存值，只在「已签」时展示：
     * 未拿到（-1）就退回「今日已签到」，不猜数字 —— 0 天是合法的漏签清零，
     * 猜错了比不显示更糟。
     */
    private fun resolveStatusText(
        rec: SignRecordEntity?,
        serverSigned: Boolean,
        contSignDays: Int?,
    ): String {
        val signed = serverSigned || rec?.status == SignStatus.SUCCESS ||
            rec?.status == SignStatus.ALREADY_SIGNED
        return when {
            // 失败要保留原因：用户需要区分「网络问题」和「吧被禁言」
            rec?.status == SignStatus.FAILED && !serverSigned ->
                rec.errorMsg?.let { "失败：$it" } ?: "签到失败"

            signed && contSignDays != null && contSignDays >= 0 ->
                "已签到 · 连续 $contSignDays 天"

            signed -> "今日已签到"

            else -> "未签到"
        }
    }

    // ---------------- 运行状态 ----------------

    /**
     * 列表滚动位置。
     *
     * 存在 ViewModel 而不是 `rememberLazyListState`：进入详情页时 HomePage 的
     * 组合树会被销毁，`remember` 的值随之丢失，返回后列表跳回顶部。
     * ViewModel 绑定 Activity 的 ViewModelStore，切页面不销毁，位置得以保留。
     */
    var scrollIndex: Int = 0
    var scrollOffset: Int = 0

    /** 是否正在签到（跨组件共享，磁贴/自动签触发的也能反映到这里） */
    val running: StateFlow<Boolean> = SignRunState.running

    /** 进度文本，例如「正在签到 (3/48) 某某吧」 */
    val progressText: StateFlow<String?> = SignRunState.progressText

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /**
     * 监听服务端的拒绝广播。
     *
     * 放在 ViewModel 里而不是 Composable：配置变更（转屏）时不会被解绑重建。
     */
    private val rejectReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != SignService.ACTION_START_REJECTED) return
            val reason = intent.getStringExtra(SignService.EXTRA_REJECT_REASON)
            _toast.value = when (reason) {
                RejectReason.ALREADY_RUNNING.name -> "正在签到中，请等待当前任务完成"
                RejectReason.NOT_LOGGED_IN.name -> "请先登录"
                RejectReason.START_FAILED.name -> "无法启动签到，请检查后台运行权限"
                else -> "无法开始签到"
            }
        }
    }

    init {
        viewModelScope.launch {
            selectedId.value = repository.currentAccount()?.id ?: 0L
        }
        ContextCompat.registerReceiver(
            context,
            rejectReceiver,
            IntentFilter(SignService.ACTION_START_REJECTED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onCleared() {
        runCatching { context.unregisterReceiver(rejectReceiver) }
        super.onCleared()
    }

    fun consumeToast() {
        _toast.value = null
    }

    /**
     * 一键签到。
     *
     * 已在运行时不再启动服务，只给提示 —— 双重保险：
     * 这里挡掉能免掉一次 IPC，服务端 [SignService.start] 还会再挡一次。
     */
    fun startSign() {
        if (running.value) {
            _toast.value = "正在签到中，请等待当前任务完成"
            return
        }
        val acc = account.value
        if (acc == null) {
            _toast.value = "请先登录"
            return
        }
        val started = SignService.start(context, acc.id)
        if (started) {
            _toast.value = "已开始签到，结果会通过通知告知"
        }
        // 失败时由广播回提示，这里不重复弹
    }

    /**
     * 停止当前签到。
     *
     * 只置标记，引擎会在「下一个吧开始前」收尾退出，已签成功的部分正常落库。
     * 会等一小会儿（最多一个随机延迟，约 8 秒）才真正停下。
     */
    fun stopSign() {
        val stopped = SignService.stop()
        _toast.value = if (stopped) "正在停止，已签的部分会保留…" else "当前没有进行中的签到"
    }

    /**
     * 手动刷新关注吧列表。
     *
     * 走一次轻量的「只签到但全跳过」不现实，这里直接复用签到流程太重；
     * 折中办法：直接触发签到任务，它内部本来就会拉最新列表并落快照。
     * 但如果用户只是想看列表，用 [refreshForumsOnly] 更合适。
     */
    fun refreshForumsOnly() {
        val acc = account.value ?: return
        if (running.value) {
            _toast.value = "正在签到中，请稍后再试"
            return
        }
        viewModelScope.launch {
            _refreshing.value = true
            val result = runCatching { repository.syncForums(acc) }
            _refreshing.value = false
            result.onSuccess { count ->
                _toast.value = if (count > 0) "已更新 $count 个关注的吧" else "没有关注的吧"
            }.onFailure {
                _toast.value = "更新失败：${it.message ?: "网络异常"}"
            }
        }
    }

    fun switchAccount(id: Long) {
        viewModelScope.launch {
            repository.setCurrentAccount(id)
            selectedId.value = id
        }
    }

    /**
     * 跳到系统的本应用通知设置页。
     *
     * 权限被永久拒绝或用户关掉了通知总开关时，App 内无法再弹框，
     * 只能把用户送到设置页自己开。
     */
    fun openNotificationSettings() {
        runCatching {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            _toast.value = "无法打开系统设置，请手动前往"
        }
    }

    fun deleteAccount(id: Long) {
        viewModelScope.launch {
            repository.deleteAccount(id)
            selectedId.value = repository.currentAccount()?.id ?: 0L
            _toast.value = "已删除账号"
        }
    }
}
