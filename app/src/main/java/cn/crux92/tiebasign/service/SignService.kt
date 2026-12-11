package cn.crux92.tiebasign.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import cn.crux92.tiebasign.App
import cn.crux92.tiebasign.MainActivity
import cn.crux92.tiebasign.R
import cn.crux92.tiebasign.core.sign.RejectReason
import cn.crux92.tiebasign.core.sign.SignEngine
import cn.crux92.tiebasign.core.sign.SignProgress
import cn.crux92.tiebasign.core.sign.SignRunState
import cn.crux92.tiebasign.core.sign.SignSummary
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.data.db.SignRecordEntity
import cn.crux92.tiebasign.data.db.SignStatus
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 签到前台服务。
 *
 * 职责很窄：拿账号 → 跑 [SignEngine] → 把进度/结果映射到通知 → 落库。
 * 真正的签到逻辑全在引擎里，方便单独测试。
 *
 * 用前台服务而不是 WorkManager 的原因：签到要跑几分钟且逐吧推进，
 * WorkManager 的 10 分钟执行窗口做长任务不稳，而前台服务能明确告知用户"正在签"。
 */
@AndroidEntryPoint
class SignService : Service() {

    @Inject
    lateinit var repository: SignRepository

    @Inject
    lateinit var engine: SignEngine

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val notificationManager by lazy { NotificationManagerCompat.from(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val accountId = intent?.getLongExtra(EXTRA_ACCOUNT_ID, 0L) ?: 0L

        // 独占权已由 SignService.start() 的 tryAcquire() 拿到，这里不能再抢一次
        // —— 再抢必然失败，会让每次签到都被自己拒掉。
        // 这里只做「补登记」与「同实例重复启动」的防护。
        if (!SignRunState.running.value) {
            SignRunState.markStarted()
        }

        if (job?.isActive == true) {
            stopSelf(startId)
            notifyRejected(RejectReason.ALREADY_RUNNING)
            return START_NOT_STICKY
        }

        startForegroundCompat()

        job = scope.launch {
            try {
                val account = repository.accountById(accountId) ?: repository.currentAccount()
                if (account == null) {
                    // 状态复位交给 finally，这里只发通知与提示
                    postResult(SignSummary(aborted = true, message = "尚未登录"))
                    notifyRejected(RejectReason.NOT_LOGGED_IN)
                    return@launch
                }

                // 刷新设置，保证设置页改动即时生效
                repository.reloadSettings()

                val summary = engine.run(account, ProgressBridge())

                // 落库与后续动作全部隔离：签到本身已经完成，
                // 任何一步失败都不该让服务崩溃或吞掉结果通知。
                runCatching { repository.persist(summary) }
                runCatching { repository.saveForumSnapshot(summary.uid, summary.forums) }
                runCatching { postResult(summary) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 兜底：连结果通知都失败时也不能让进程死掉
                runCatching {
                    postResult(
                        SignSummary(aborted = true, message = e.message ?: "签到异常终止")
                    )
                }
            } finally {
                SignRunState.markStopped()
                runCatching { stopForegroundCompat() }
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    /**
     * 把「被拒绝」广播给 UI。
     *
     * 用广播而不是别的机制：Service 与 Activity 之间没有直接引用，
     * 而 UI 可能在前台（应立即弹提示）也可能不在（忽略即可）。
     */
    private fun notifyRejected(reason: RejectReason) {
        runCatching {
            sendBroadcast(
                Intent(ACTION_START_REJECTED)
                    .setPackage(packageName)
                    .putExtra(EXTRA_REJECT_REASON, reason.name)
            )
        }
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    // ---------------- 通知 ----------------

    /**
     * 前台服务类型：API 34 起要求显式声明，用字面量 `0x40000000`（SPECIAL_USE）。
     * 该常量是 API 34 才加入的，编译到较低 compileSdk 时符号不存在，
     * 所以不引 `ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE`，运行期判断版本即可。
     */
    private fun fgsType(): Int =
        if (Build.VERSION.SDK_INT >= 34) FGS_TYPE_SPECIAL_USE else 0

    private fun startForegroundCompat() {
        val notification = buildNotification(
            title = "正在签到",
            text = "准备中…",
            ongoing = true,
        )
        ServiceCompat.startForeground(
            this,
            App.NOTIFICATION_ID_PROGRESS,
            notification,
            fgsType(),
        )
    }

    /**
     * 退出前台服务并**清除**进度通知。
     *
     * 必须用 `STOP_FOREGROUND_REMOVE` 而不是 `STOP_FOREGROUND_DETACH`：
     * DETACH 只解除前台状态、把通知留在通知栏里，结果通知随后又单独发一条，
     * 于是「签到完成」进度通知和「签到结果」通知并排挂着 —— 用户看到两条。
     *
     * REMOVE 只清除由 startForeground 绑定的那条（ID = NOTIFICATION_ID_PROGRESS），
     * 结果通知是普通 notify，不受影响。时序上 postResult 在 finally 之前执行，
     * 这里不会误杀结果通知。
     *
     * 2026-12-12 实测确认：REMOVE + cancel 兜底已经能清干净。判断是否残留时
     * 记得看 `dumpsys notification` 的**活跃区**（`mArchive=` 之前），
     * 归档区（mArchive）里保留的是历史记录，不是还挂着的通知。
     */
    private fun stopForegroundCompat() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        // 兜底：清掉可能由上一个被杀的进程实例残留的同 ID 通知
        runCatching {
            notificationManager.cancel(App.NOTIFICATION_ID_PROGRESS)
        }
    }

    /** 把引擎回调翻译成通知更新 */
    private inner class ProgressBridge : SignProgress {

        override fun onStart(userName: String, total: Int) {
            SignRunState.updateProgress("正在为 $userName 签到")
            updateProgress("正在为 $userName 签到", "共 $total 个吧")
        }

        override fun onForumStart(index: Int, total: Int, forumName: String) {
            SignRunState.updateProgress("正在签到 (${index + 1}/$total) $forumName")
            updateProgress(
                "正在签到 (${index + 1}/$total)",
                forumName,
            )
        }

        override fun onForumDone(index: Int, total: Int, record: SignRecordEntity) {
            val mark = when (record.status) {
                SignStatus.SUCCESS -> "✓"
                SignStatus.ALREADY_SIGNED -> "·"
                else -> "✗"
            }
            updateProgress(
                "正在签到 (${index + 1}/$total)",
                "$mark ${record.forumName}",
            )
        }
        override fun onFinish(summary: SignSummary) {
            // 这里刻意什么都不做：结果通知由 postResult 统一发一条。
            // 曾在这里 updateProgress("签到完成", ...)，会让进度通知先闪一下
            // 「签到完成」，与紧接着弹出的结果通知内容重复，视觉上就是两条通知。
            // 进度通知马上会被 stopForegroundCompat() 清掉，没有更新的必要。
        }
    }

    private fun updateProgress(title: String, text: String) {
        runCatching {
            // 用 startForeground 更新而不是 notificationManager.notify()：
            // 这样这条通知始终保持「前台服务通知」的语义（flags 里带
            // FOREGROUND_SERVICE），符合 Android 14 对 FGS 通知的要求。
            // startForeground 是幂等的，重复调用等价于更新同一条通知的内容。
            ServiceCompat.startForeground(
                this,
                App.NOTIFICATION_ID_PROGRESS,
                buildNotification(title, text, ongoing = true),
                fgsType(),
            )
        }
    }

    private fun postResult(summary: SignSummary) {
        val title = when {
            summary.needRelogin -> "签到未完成 · 需要重新登录"
            summary.aborted -> "签到失败"
            else -> "签到完成"
        }
        val text = when {
            summary.needRelogin -> summary.message ?: "登录态已失效，请打开 App 重新登录"
            summary.aborted -> summary.message ?: "签到异常终止"
            else -> "${summary.shortText()}\n${summary.detailText()}"
        }

        val notification = buildNotification(
            title = title,
            text = text,
            ongoing = false,
            channelId = App.CHANNEL_RESULT,
            autoCancel = true,
            bigText = true,
        )
        runCatching {
            notificationManager.notify(resultNotificationId(), notification)
        }
    }

    /**
     * 结果通知用固定 ID。
     *
     * 曾用 `System.currentTimeMillis()`，注释理由是「避免多次结果互相覆盖」。
     * 代价是每签一次就在通知栏堆一条，一个月能攒出几十条，用户要逐条划掉。
     * 固定 ID 下新结果覆盖旧结果，通知栏永远最多一条 —— 签到的结果本来就是
     * 「今天签成没签成」，只有最新一次有意义。
     */
    private fun resultNotificationId(): Int = App.NOTIFICATION_ID_RESULT

    private fun buildNotification(
        title: String,
        text: String,
        ongoing: Boolean,
        channelId: String = App.CHANNEL_PROGRESS,
        autoCancel: Boolean = false,
        bigText: Boolean = false,
    ): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_stat_sign)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(ongoing)
            .setAutoCancel(autoCancel)
            .setOnlyAlertOnce(ongoing)
            .setPriority(
                if (ongoing) NotificationCompat.PRIORITY_LOW
                else NotificationCompat.PRIORITY_DEFAULT
            )

        if (bigText) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))
        }

        if (!ongoing) {
            builder.setCategory(NotificationCompat.CATEGORY_STATUS)
        }

        return builder.build()
    }

    companion object {
        const val EXTRA_ACCOUNT_ID = "account_id"
        const val ACTION_START = "cn.crux92.tiebasign.action.START_SIGN"

        /** 请求停止当前签到 */
        const val ACTION_STOP = "cn.crux92.tiebasign.action.STOP_SIGN"

        /** 启动被拒时广播，UI 收到后提示用户 */
        const val ACTION_START_REJECTED = "cn.crux92.tiebasign.action.START_REJECTED"
        const val EXTRA_REJECT_REASON = "reject_reason"

        /** `ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE`，API 34 引入 */
        private const val FGS_TYPE_SPECIAL_USE = 0x40000000

        /**
         * 发起签到。
         *
         * 已在运行时不发 Intent，直接回 [RejectReason.ALREADY_RUNNING]，
         * 避免无谓地拉起一个立刻自杀的服务实例。
         */
        fun start(context: Context, accountId: Long = 0L): Boolean {
            if (!SignRunState.tryAcquire()) {
                // 权限交还给真正在跑的那个任务：这里只做拒绝提示
                context.sendBroadcast(
                    Intent(ACTION_START_REJECTED)
                        .setPackage(context.packageName)
                        .putExtra(EXTRA_REJECT_REASON, RejectReason.ALREADY_RUNNING.name)
                )
                return false
            }

            val intent = Intent(context, SignService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ACCOUNT_ID, accountId)
            }
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Throwable) {
                // 启动失败（如后台启动限制）要释放占位，否则状态会永远卡在"运行中"
                SignRunState.markStopped()
                runCatching {
                    context.sendBroadcast(
                        Intent(ACTION_START_REJECTED)
                            .setPackage(context.packageName)
                            .putExtra(EXTRA_REJECT_REASON, RejectReason.START_FAILED.name)
                    )
                }
                false
            }
        }

        /**
         * 请求停止当前签到。
         *
         * 只置进程内标记，引擎会在「下一个吧开始前」跳出循环并正常收尾落库，
         * 不会丢掉已经签成功的记录。
         *
         * 不走 `stopService`：那会直接 cancel 协程，本轮结果全丢。
         */
        fun stop(): Boolean = SignRunState.requestStop()
    }
}
