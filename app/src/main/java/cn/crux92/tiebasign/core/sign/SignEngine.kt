package cn.crux92.tiebasign.core.sign

import cn.crux92.tiebasign.core.device.DeviceProfile
import cn.crux92.tiebasign.core.net.ClientVersion
import cn.crux92.tiebasign.core.net.NetModule
import cn.crux92.tiebasign.core.net.exception.NotLoggedInException
import cn.crux92.tiebasign.core.net.exception.TiebaException
import cn.crux92.tiebasign.core.net.getUserAgent
import cn.crux92.tiebasign.data.db.AccountEntity
import cn.crux92.tiebasign.data.db.SignRecordEntity
import cn.crux92.tiebasign.data.db.SignStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ThreadLocalRandom

/** 引擎需要的外部能力，全部以函数注入，便于单测与复用 */
interface SignPorts {
    /** 今天（`dayKey`）该账号已成功签到的吧 id 集合 */
    suspend fun signedForumIdsToday(uid: String, dayKey: String): Set<String>

    /** 拿到最新的设置（每次 run 读一次，设置页改完立刻生效） */
    fun settings(): SignSettings
}

/** 运行时设置，对应设置页开关 */
data class SignSettings(
    val slowMode: Boolean = true,
    val useOfficialMSign: Boolean = true,
)

/**
 * 签到引擎。
 *
 * 与原项目 `SingleAccountSigner` 的关键差异：
 *  - **失败不中断**：任何单个吧失败只记一条 FAILED 记录，继续下一个
 *  - **逐吧产出记录**：调用方拿到 [SignRecordEntity] 即可逐条落库
 *  - **统计明确**：`成功 N / 失败 M / 已签 K`
 *
 * 保留的原版行为：msign 批量优先、随机限速、每次刷新 `tbs`、跳过 `is_sign == 1`。
 */
class SignEngine(private val ports: SignPorts) {

    /** 同时只允许一个签到任务，避免定时与手动撞车 */
    private val mutex = Mutex()

    suspend fun run(account: AccountEntity, progress: SignProgress): SignSummary =
        mutex.withLock {
            withContext(Dispatchers.IO) { doRun(account, progress) }
        }

    private suspend fun doRun(account: AccountEntity, progress: SignProgress): SignSummary {
        val cfg = ports.settings()
        val dayKey = DayKey.today()

        // ---- 1. 刷新登录态（tbs 会过期，必须每次拿新的） ----
        val fresh = try {
            refreshAccount(account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val authFailed = AuthFailure.isAuthFailure(e)
            return aborted(
                account = account,
                message = if (authFailed) {
                    "登录态已失效，请重新登录"
                } else {
                    "登录态刷新失败：${e.readableMessage()}"
                },
                needRelogin = authFailed,
            )
        }

        if (fresh.tbs.isBlank() || fresh.sToken.isBlank()) {
            return aborted(fresh, "登录态无效，请重新登录", needRelogin = true)
        }

        // ---- 2. 拉关注吧列表（自动翻页） ----
        val allForums = try {
            fetchAllForums(fresh.tbs, fresh.sToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val authFailed = AuthFailure.isAuthFailure(e)
            return aborted(
                account = fresh,
                message = if (authFailed) {
                    "登录态已失效，请重新登录"
                } else {
                    "获取关注吧列表失败：${e.readableMessage()}"
                },
                needRelogin = authFailed,
            )
        }

        if (allForums.isEmpty()) {
            val empty = SignSummary(uid = fresh.uid, userName = fresh.name, message = "没有关注的吧")
            progress.onFinish(empty)
            return empty
        }

        // ---- 3. 过滤今日已签 / 跨批次已签 ----
        val serverAlready = allForums.count { it.alreadySigned }
        val doneToday = runCatching { ports.signedForumIdsToday(fresh.uid, dayKey) }
            .getOrDefault(emptySet())
        // doneToday 里可能包含服务端也标了 is_sign 的，避免重复计数
        val doneOnly = allForums
            .filterNot { it.alreadySigned }
            .count { it.forumId in doneToday }
        val alreadyCount = serverAlready + doneOnly

        var remaining = allForums.filterNot { it.alreadySigned || it.forumId in doneToday }

        progress.onStart(fresh.name, remaining.size + alreadyCount)

        var success = 0
        var failed = 0
        val records = mutableListOf<SignRecordEntity>()
        val startedAt = System.currentTimeMillis()

        // ---- 4. msign 批量签 ----
        if (cfg.useOfficialMSign && remaining.isNotEmpty()) {
            val threshold = runCatching { fetchMSignThreshold(fresh) }.getOrNull()
            if (threshold != null) {
                val eligible = remaining
                    .filter { it.level >= threshold.minLevel }
                    .take(threshold.maxCount)
                if (eligible.isNotEmpty()) {
                    val okIds = runCatching { batchSign(fresh, eligible) }.getOrNull()
                    if (okIds != null && okIds.isNotEmpty()) {
                        eligible.filter { it.forumId in okIds }.forEach { forum ->
                            success++
                            records += buildRecord(fresh, dayKey, forum, SignStatus.SUCCESS)
                        }
                        remaining = remaining.filterNot { it.forumId in okIds }
                    }
                }
            }
        }

        // ---- 5. 逐个签剩下的：失败跳过，绝不中断 ----
        val total = remaining.size
        var runtimeAlready = 0
        remaining.forEachIndexed { index, forum ->
            currentCoroutineContext().ensureActive()
            progress.onForumStart(index, total, forum.forumName)

            val record = try {
                signOne(fresh, forum, dayKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toRecord(fresh, dayKey, forum, e)
            }

            when (record.status) {
                SignStatus.SUCCESS -> success++
                SignStatus.ALREADY_SIGNED -> runtimeAlready++
                else -> failed++
            }
            records += record
            progress.onForumDone(index, total, record)

            if (index != remaining.lastIndex) delay(signDelay(cfg))
        }

        val alreadyTotal = alreadyCount + runtimeAlready

        // 用本轮结果覆盖服务端标记，得到「每个吧此刻的今日状态」
        val statusById = records.associateBy { it.forumId }
        val forumsSnapshot = allForums.map { forum ->
            val rec = statusById[forum.forumId]
            forum.copy(
                alreadySigned = forum.alreadySigned ||
                    rec?.status == SignStatus.SUCCESS ||
                    rec?.status == SignStatus.ALREADY_SIGNED,
            )
        }

        val summary = SignSummary(
            uid = fresh.uid,
            userName = fresh.name,
            total = success + failed + alreadyTotal,
            success = success,
            failed = failed,
            alreadySigned = alreadyTotal,
            aborted = false,
            message = if (failed > 0) "$failed 个吧签到失败" else null,
            records = records,
            forums = forumsSnapshot,
            dayKey = dayKey,
            startedAt = startedAt,
        )
        progress.onFinish(summary)
        return summary
    }

    private fun aborted(
        account: AccountEntity,
        message: String,
        needRelogin: Boolean = false,
    ): SignSummary = SignSummary(
        uid = account.uid,
        userName = account.name,
        aborted = true,
        needRelogin = needRelogin,
        message = message,
        dayKey = DayKey.today(),
        startedAt = System.currentTimeMillis(),
    )

    // ---------------- 网络细节 ----------------

    private suspend fun refreshAccount(account: AccountEntity): AccountEntity {
        val api = NetModule.service
        val login = api.login(
            bdussToken = "${account.bduss}|null",
            sToken = account.sToken,
            userId = account.uid.takeIf { it.isNotBlank() },
            userAgent = ua(),
        )

        val tbs = login.anti?.tbs.orEmpty()
        if (tbs.isBlank()) throw TiebaException("tbs 为空，BDUSS 可能已失效")

        // 昵称拿不到不影响签到
        val nameShow = runCatching {
            api.initNickName(account.bduss, account.sToken, userAgent = ua())
                .userInfo?.nameShow
        }.getOrNull()

        return account.copy(
            tbs = tbs,
            uid = login.user?.id?.takeIf { it.isNotBlank() } ?: account.uid,
            name = login.user?.name?.takeIf { it.isNotBlank() } ?: account.name,
            portrait = login.user?.portrait?.takeIf { it.isNotBlank() } ?: account.portrait,
            nameShow = nameShow ?: account.nameShow,
            lastRefreshAt = System.currentTimeMillis(),
        )
    }

    private suspend fun fetchAllForums(tbs: String, sToken: String): List<ForumTarget> {
        val api = NetModule.service
        val result = mutableListOf<ForumTarget>()
        var page = 0
        var hasMore = true

        while (hasMore && page < MAX_PAGES) {
            val resp = api.forumGuide(pageNo = page, tbs = tbs, sToken = sToken)
            resp.likeForum.forEach { f ->
                result += ForumTarget(
                    forumId = f.forumId.toString(),
                    forumName = f.forumName,
                    level = f.levelId,
                    alreadySigned = f.isSign == 1,
                )
            }
            hasMore = resp.likeForumHasMore && resp.likeForum.isNotEmpty()
            page++
        }
        return result
    }

    private data class MSignThreshold(val minLevel: Int, val maxCount: Int)

    private suspend fun fetchMSignThreshold(account: AccountEntity): MSignThreshold? {
        val bean = NetModule.service.getForumList(
            bduss = account.bduss,
            sToken = account.sToken,
            userId = account.uid,
            userAgent = ua(),
        )
        val minLevel = bean.level.toIntOrNull() ?: return null
        val maxCount = bean.msignStepNum.toIntOrNull() ?: return null
        if (maxCount <= 0) return null
        return MSignThreshold(minLevel, maxCount)
    }

    /** 返回本批签到成功的 forumId 集合 */
    private suspend fun batchSign(
        account: AccountEntity,
        forums: List<ForumTarget>,
    ): Set<String> {
        val bean = NetModule.service.mSign(
            forumIds = forums.joinToString(",") { it.forumId },
            tbs = account.tbs,
            userAgent = ua(),
            sToken = account.sToken,
            userId = account.uid,
        )
        return bean.info.filter { it.signed == "1" }.map { it.forumId }.toSet()
    }

    private suspend fun signOne(
        account: AccountEntity,
        forum: ForumTarget,
        dayKey: String,
    ): SignRecordEntity {
        val bean = NetModule.service.sign(
            forumId = forum.forumId,
            forumName = forum.forumName,
            tbs = account.tbs,
            clientUserToken = account.uid,
            userAgent = ua(),
        )

        return buildRecord(
            account, dayKey, forum, SignStatus.SUCCESS,
            bonusPoint = bean.userInfo?.signBonusPoint?.toIntOrNull(),
        )
    }

    private fun toRecord(
        account: AccountEntity,
        dayKey: String,
        forum: ForumTarget,
        e: Throwable,
    ): SignRecordEntity = when {
        e is NotLoggedInException ->
            buildRecord(account, dayKey, forum, SignStatus.FAILED, e.code, "登录态失效")

        e.isAlreadySigned() ->
            buildRecord(account, dayKey, forum, SignStatus.ALREADY_SIGNED, errorMsg = e.readableMessage())

        else ->
            buildRecord(
                account, dayKey, forum, SignStatus.FAILED,
                (e as? TiebaException)?.code,
                e.readableMessage(),
            )
    }

    private fun buildRecord(
        account: AccountEntity,
        dayKey: String,
        forum: ForumTarget,
        status: Int,
        errorCode: Int? = null,
        errorMsg: String? = null,
        bonusPoint: Int? = null,
    ) = SignRecordEntity(
        uid = account.uid,
        dayKey = dayKey,
        forumId = forum.forumId,
        forumName = forum.forumName,
        status = status,
        errorCode = errorCode,
        errorMsg = errorMsg,
        bonusPoint = bonusPoint,
        createdAt = System.currentTimeMillis(),
    )

    private fun ua(): String =
        getUserAgent(DeviceProfile.userAgent, "bdtb for Android ${ClientVersion.TIEBA_V11.version}")

    private fun signDelay(cfg: SignSettings): Long =
        if (cfg.slowMode) ThreadLocalRandom.current().nextLong(3500, 8000) else 1500L

    private fun Throwable.readableMessage(): String =
        message?.takeIf { it.isNotBlank() } ?: this::class.java.simpleName

    private fun Throwable.isAlreadySigned(): Boolean {
        val code = (this as? TiebaException)?.code ?: return false
        return code in ALREADY_SIGNED_CODES
    }

    companion object {
        private const val MAX_PAGES = 40

        /** 1101 / 340006 在不同版本出现过「今天已签」语义 */
        private val ALREADY_SIGNED_CODES = setOf(1101, 340006)
    }
}
