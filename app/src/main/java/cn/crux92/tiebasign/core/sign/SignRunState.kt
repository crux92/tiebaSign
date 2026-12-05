package cn.crux92.tiebasign.core.sign

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 签到运行状态，用于「已在签到中就不要重复触发」。
 *
 * 为什么需要跨组件共享：
 *  - 首页按钮、快捷磁贴、开机补签、每日自动签都能发起签到
 *  - [cn.crux92.tiebasign.service.SignService] 通过
 *    `START_NOT_STICKY` + 内部的 `job.isActive` 只能挡住「服务存活期间」的重复启动，
 *    而 UI 拿不到服务内部状态，用户点了按钮看不到任何反馈，会以为没反应继续点
 *
 * 这里用进程内单例做单一事实来源：
 *  - [SignService] 在真正开始时置为 true，结束时复位
 *  - 首页观察它来禁用按钮、显示「签到中」
 *  - 重复启动请求进来时，服务拒绝执行并回一个 [RejectReason]
 *
 * 注意：进程被杀后状态自然归零，不会出现「永远卡在运行中」的假死。
 */
object SignRunState {

    private val _running = MutableStateFlow(false)

    /** true 表示当前有签到任务在跑 */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /** 正在签到的吧名 / 进度文本，供 UI 显示 */
    private val _progressText = MutableStateFlow<String?>(null)
    val progressText: StateFlow<String?> = _progressText.asStateFlow()

    /** 占位时刻，用于超时自愈 */
    @Volatile
    private var acquiredAt: Long = 0L

    /** 只在 SignService 内部调用 */
    fun markStarted() {
        _running.value = true
        _progressText.value = null
        acquiredAt = System.currentTimeMillis()
    }

    fun updateProgress(text: String) {
        _progressText.value = text
    }

    fun markStopped() {
        _running.value = false
        _progressText.value = null
        acquiredAt = 0L
    }

    /**
     * 尝试独占启动。
     *
     * @return true 表示本次调用拿到执行权；false 表示已有任务在跑。
     */
    fun tryAcquire(): Boolean {
        if (_running.value) {
            // 自愈：占位超过 [ACQUIRE_TIMEOUT] 却从未真正开始，说明
            // startForegroundService 被系统丢弃了（后台限制、崩溃等）。
            // 不修的话用户会被永久锁在"签到中"状态，只能杀进程。
            val stalled = acquiredAt > 0L &&
                System.currentTimeMillis() - acquiredAt > ACQUIRE_TIMEOUT
            if (!stalled) return false
            markStopped()
        }
        _running.value = true
        acquiredAt = System.currentTimeMillis()
        return true
    }

    /** 占位超时：前台服务正常应在数百毫秒内回调 onStartCommand */
    private const val ACQUIRE_TIMEOUT = 15_000L
}

/** 拒绝原因，用于给用户一句准确的提示 */
enum class RejectReason {
    /** 已经在签到中 */
    ALREADY_RUNNING,

    /** 尚未登录 */
    NOT_LOGGED_IN,

    /** 系统拒绝启动前台服务（后台限制、权限等） */
    START_FAILED,
}
