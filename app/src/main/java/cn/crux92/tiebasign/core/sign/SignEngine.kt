package cn.crux92.tiebasign.core.sign

import cn.crux92.tiebasign.core.device.DeviceProfile
import cn.crux92.tiebasign.core.net.ClientVersion
import cn.crux92.tiebasign.core.net.NetModule
import cn.crux92.tiebasign.core.net.exception.NotLoggedInException
import cn.crux92.tiebasign.core.net.exception.TiebaApiException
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
        // 记录批量签走了多少个，用于把进度分母还原成「本轮真正要处理的全部吧」，
        // 而不是「扣除批量后的剩余数」—— 后者会让用户看到「正在签到 1/3」，
        // 但实际关注了 53 个吧，容易误解成跳过了一大半。
        var msignHandled = 0

        /**
         * 本轮收集到的连续签到天数，forumId → 天数。
         *
         * 只有签到响应里才有这个值：批量签看 `sign_day_count`，
         * 单个签看 `cont_sign_num`。没签成功的吧不会出现在这里，
         * 快照落库时保留库里的旧值而不是清零。
         */
        val daysById = HashMap<String, Int>()

        /** 本批 msign 返回的天数，供成功项取用 */
        var batchDays = emptyMap<String, Int>()

        if (cfg.useOfficialMSign && remaining.isNotEmpty()) {
            val threshold = runCatching { fetchMSignThreshold(fresh) }.getOrNull()
            if (threshold != null) {
                // 官方批量签只处理「等级最高的一批」，上限 msign_step_num（实测 50）。
                // 超出的部分由下面的逐个签兜底 —— 这是设计如此，不是缺陷。
                val eligible = remaining
                    .filter { it.level >= threshold.minLevel }
                    .take(threshold.maxCount)
                if (eligible.isNotEmpty()) {
                    val batch = runCatching { batchSign(fresh, eligible) }
                    val rateLimited = batch.exceptionOrNull()?.isRateLimited() == true
                    if (rateLimited) {
                        // 340011 实测并非只是「高峰期」—— 2026-12-12 01:50 今天已批量签过
                        // 之后再点，同样返回 340011。真实语义更接近
                        // 「这个账号今天这批不能再用 msign 签了」。
                        //
                        // 处理策略（方案 A）：
                        //  - 若剩下的吧全部已签 → 没有可做的事，整轮正常结束（不算失败）
                        //  - 否则**跳过批量、继续逐个签**。已签的吧会立刻返回 160002，
                        //    几乎零成本；未签的吧能被补上，这才是用户期望的行为。
                        //
                        // 曾在这里无条件 aborted，导致「有未签吧也永远签不上」——
                        // 因为每次都被限速挡在批量那一步，永远走不到逐个签。
                        val pending = remaining.count { !it.alreadySigned }
                        if (pending == 0) {
                            // 全部已签：直接以「已签」收尾，不必浪费上百次请求
                            val alreadyTotalEarly = alreadyCount + remaining.size
                            val summary = SignSummary(
                                uid = fresh.uid,
                                userName = fresh.name,
                                total = alreadyTotalEarly,
                                success = 0,
                                failed = 0,
                                alreadySigned = alreadyTotalEarly,
                                aborted = false,
                                message = null,
                                records = records,
                                forums = allForums,
                                dayKey = dayKey,
                                startedAt = startedAt,
                            )
                            progress.onFinish(summary)
                            return summary
                        }
                        // 有未签的吧：跳过批量，继续逐个签
                    }
                    val batchResult = batch.getOrNull()
                    val okIds = batchResult?.signedIds.orEmpty()
                    batchDays = batchResult?.days ?: emptyMap()
                    if (okIds.isNotEmpty()) {
                        eligible.filter { it.forumId in okIds }.forEach { forum ->
                            success++
                            // 批量签响应里带连续天数（sign_day_count），一并收集
                            batchDays[forum.forumId]?.let { daysById[forum.forumId] = it }
                            records += buildRecord(
                                fresh, dayKey, forum, SignStatus.SUCCESS,
                                contSignDays = batchDays[forum.forumId] ?: -1,
                            )
                        }
                        remaining = remaining.filterNot { it.forumId in okIds }
                        msignHandled = eligible.count { it.forumId in okIds }
                    }
                }
            }
        }

        // ---- 5. 逐个签剩下的：失败跳过，绝不中断 ----
        // 分母 = 批量签已完成的 + 剩余待签的，即本轮实际处理的全部吧
        val total = msignHandled + remaining.size
        var runtimeAlready = 0

        /**
         * 用户中途点了「停止」。
         *
         * 刻意不用协程 cancel：那会丢掉本轮已经签成功的部分，用户返回界面
         * 发现记录是空的。这里只跳出循环，让下面的统计与落库照常执行，
         * 结果标记为「部分完成」。
         */
        var stoppedByUser = false

        for ((index, forum) in remaining.withIndex()) {
            currentCoroutineContext().ensureActive()

            // 每签一个吧之前检查一次停止标记：粒度=1 个吧，最坏等一个随机延迟
            if (SignRunState.shouldStop()) {
                stoppedByUser = true
                break
            }

            // 进度从批量签之后接着数，避免又从 1 开始
            progress.onForumStart(msignHandled + index, total, forum.forumName)

            val record = try {
                signOne(fresh, forum, dayKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toRecord(fresh, dayKey, forum, e)
            }

            // 单个签成功时响应里带 cont_sign_num，收集起来
            daysById[forum.forumId] = record.contSignDays

            when (record.status) {
                SignStatus.SUCCESS -> success++
                SignStatus.ALREADY_SIGNED -> runtimeAlready++
                else -> failed++
            }
            records += record
            progress.onForumDone(msignHandled + index, total, record)

            if (index != remaining.lastIndex) delay(signDelay(cfg))
        }

        val alreadyTotal = alreadyCount + runtimeAlready

        // 用本轮结果覆盖服务端标记，得到「每个吧此刻的今日状态」。
        // 连续天数同理：本轮拿到的写进去，没拿到的保留 [ForumTarget.UNKNOWN_DAYS]，
        // 由落库层决定是覆盖还是沿用库里旧值。
        val statusById = records.associateBy { it.forumId }
        val forumsSnapshot = allForums.map { forum ->
            val rec = statusById[forum.forumId]
            forum.copy(
                alreadySigned = forum.alreadySigned ||
                    rec?.status == SignStatus.SUCCESS ||
                    rec?.status == SignStatus.ALREADY_SIGNED,
                contSignDays = daysById[forum.forumId] ?: forum.contSignDays,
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
            message = when {
                stoppedByUser -> "已停止：成功 $success 个，剩余未签"
                failed > 0 -> "$failed 个吧签到失败"
                else -> null
            },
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

    /**
     * 拉取全部关注的吧。
     *
     * `page_no` 从 **1** 开始，与 TiebaLite 的 `allForumGuideFlow` 一致。
     * 之前从 0 开始会导致第一页重复请求、后续页码整体偏移，
     * 拿到的列表可能漏吧或重复，进而让签到总数对不上。
     *
     * 用 `LinkedHashMap` 按 forumId 去重：分页边界偶尔会返回重复项，
     * 去重后的数量才是真实总数。
     */
    private suspend fun fetchAllForums(tbs: String, sToken: String): List<ForumTarget> {
        val api = NetModule.service
        val deduped = LinkedHashMap<String, ForumTarget>()
        var page = 1
        var hasMore = true

        while (hasMore && page <= MAX_PAGES) {
            val resp = api.forumGuide(pageNo = page, tbs = tbs, sToken = sToken)

            // 拦截器不再抛异常，这里显式检查业务错误码
            if (resp.errorCode != 0) {
                throw TiebaApiException(
                    resp.errorCode,
                    resp.errorMsg.takeIf { it.isNotBlank() } ?: "获取关注列表失败（${resp.errorCode}）",
                )
            }

            resp.likeForum.forEach { f ->
                val id = f.forumId.toString()
                // 同一 forumId 只保留首次出现的那条
                if (!deduped.containsKey(id)) {
                    deduped[id] = ForumTarget(
                        forumId = id,
                        forumName = f.forumName,
                        level = f.levelId,
                        alreadySigned = f.isSign == 1,
                        avatar = f.avatar,
                        memberCount = f.memberCount,
                        threadNum = f.threadNum,
                        levelName = f.levelName,
                    )
                }
            }
            hasMore = resp.likeForumHasMore && resp.likeForum.isNotEmpty()
            page++
        }
        return deduped.values.toList()
    }

    private data class MSignThreshold(val minLevel: Int, val maxCount: Int)

    private suspend fun fetchMSignThreshold(account: AccountEntity): MSignThreshold? {
        val bean = NetModule.service.getForumList(
            bduss = account.bduss,
            sToken = account.sToken,
            userId = account.uid,
            userAgent = ua(),
        )
        // error_code 是字符串类型，非 "0" 视为失败；拿不到阈值就不走批量签，
        // 由后续逐个签兜底，属于降级而非错误。
        if (bean.errorCode != "0") return null

        val minLevel = bean.level.toIntOrNull() ?: return null
        val maxCount = bean.msignStepNum.toIntOrNull() ?: return null
        if (maxCount <= 0) return null
        return MSignThreshold(minLevel, maxCount)
    }

    /**
     * 批量签的结果。
     *
     * 除了「哪些吧签成功了」，还要带上 `sign_day_count` —— 连续签到天数
     * 只有签到响应里才有，`forumGuide` 完全没有这个字段。
     */
    private data class BatchOutcome(
        /** 本批签到成功的 forumId */
        val signedIds: Set<String>,
        /** forumId → 连续签到天数；响应里没给或解析不出的不在此列 */
        val days: Map<String, Int>,
    )

    private suspend fun batchSign(
        account: AccountEntity,
        forums: List<ForumTarget>,
    ): BatchOutcome {
        val bean = NetModule.service.mSign(
            forumIds = forums.joinToString(",") { it.forumId },
            tbs = account.tbs,
            userAgent = ua(),
            sToken = account.sToken,
            userId = account.uid,
        )

        // 限速 / 风控：顶层 error_code 仍是 "0"，真实原因在 error.errno。
        // 2026-12-10 实测高峰期返回 340011「你签得太快了」。
        // 抛出去让上层区分「限速」和「批量签没命中」，不要静默降级成 187 个逐个签 ——
        // 那会把一次限速放大成 187 次请求，触发更严格的风控。
        val nestedErrno = bean.error?.errno?.trim().orEmpty()
        if (nestedErrno.isNotEmpty() && nestedErrno != "0") {
            val msg = bean.error?.usermsg?.takeIf { it.isNotBlank() }
                ?: bean.error?.errmsg?.takeIf { it.isNotBlank() }
                ?: "批量签到被拒绝（$nestedErrno）"
            throw TiebaApiException(nestedErrno.toIntOrNull() ?: -1, msg)
        }

        // 顶层 error_code 非 0：已知的「已签」类码不算失败，交给上层按已签记录；
        // 其余码（含把限速码放错位置的变体）一律抛出，避免静默回落逐个签。
        // 目前没抓到这种样本，属于防御性写法 —— 见 QuietHours 的「尚未覆盖的缺口」。
        val topCode = bean.errorCode?.trim()?.toIntOrNull()
        if (topCode != null && topCode != 0 && topCode !in ALREADY_SIGNED_CODES) {
            val msg = bean.error?.usermsg?.takeIf { it.isNotBlank() }
                ?: "批量签到失败（$topCode）"
            throw TiebaApiException(topCode, msg)
        }

        val signed = bean.info.filter { it.signed == "1" }
        return BatchOutcome(
            signedIds = signed.map { it.forumId }.toSet(),
            days = signed.mapNotNull { info ->
                info.signDayCount.toIntOrNull()?.let { info.forumId to it }
            }.toMap(),
        )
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

        // 业务错误在响应体里，拦截器不再抛异常（那样会在 OkHttp 线程崩溃），
        // 所以必须在这里判断。抛出的异常位于本协程，会被上层的 try/catch 接住。
        val errCode = bean.errorCode?.toIntOrNull()
        if (errCode != null && errCode != 0) {
            throw TiebaApiException(
                errCode,
                bean.errorMsg?.takeIf { it.isNotBlank() } ?: "签到失败（$errCode）",
            )
        }

        return buildRecord(
            account, dayKey, forum, SignStatus.SUCCESS,
            bonusPoint = bean.userInfo?.signBonusPoint?.toIntOrNull(),
            // 单吧签到响应里的连续天数（按吧维度）
            contSignDays = bean.userInfo?.contSignNum?.toIntOrNull() ?: -1,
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
        contSignDays: Int = -1,
    ) = SignRecordEntity(
        uid = account.uid,
        dayKey = dayKey,
        forumId = forum.forumId,
        forumName = forum.forumName,
        status = status,
        errorCode = errorCode,
        errorMsg = errorMsg,
        bonusPoint = bonusPoint,
        contSignDays = contSignDays,
        createdAt = System.currentTimeMillis(),
    )

    private fun ua(): String =
        getUserAgent(DeviceProfile.userAgent, "bdtb for Android ${ClientVersion.TIEBA_V11.version}")

    private fun signDelay(cfg: SignSettings): Long =
        if (cfg.slowMode) ThreadLocalRandom.current().nextLong(3500, 8000) else 1500L

    private fun Throwable.readableMessage(): String =
        message?.takeIf { it.isNotBlank() } ?: this::class.java.simpleName

    private fun Throwable.isAlreadySigned(): Boolean {
        val code = (this as? TiebaException)?.code
        // 错误码命中，或服务端用文案表达「已签」
        if (code != null && code in ALREADY_SIGNED_CODES) return true
        val msg = message.orEmpty()
        return ALREADY_SIGNED_HINTS.any { msg.contains(it) }
    }

    /**
     * 是否被限速 / 风控拒绝。
     *
     * `340011` 是 2026-12 实测的高峰期限速码（"你签得太快了"）。
     * 官方在 0:00–1:00 的签到高峰期会整批拒绝，此时继续逐个请求只会加重风控。
     */
    private fun Throwable.isRateLimited(): Boolean {
        val code = (this as? TiebaException)?.code
        if (code != null && code in RATE_LIMIT_CODES) return true
        val msg = message.orEmpty()
        return RATE_LIMIT_HINTS.any { msg.contains(it) }
    }

    companion object {
        private const val MAX_PAGES = 40

        /** 1101 / 340006 / 160002 都出现过「今天已签」语义（160002 为 2026-12 实测） */
        private val ALREADY_SIGNED_CODES = setOf(1101, 340006, 160002)

        /**
         * 服务端只用文案表达「已签」的情况。
         *
         * 百度在已签到时返回 `error_code=1101` 且 `error_msg="亲，你之前已经签过了"`，
         * 但部分接口变体会返回其他码值却沿用同一句文案，因此文案也要兜住。
         */
        private val ALREADY_SIGNED_HINTS = listOf(
            "已经签过",
            "已经签到",
            "已签到",
            "重复签到",
        )

        /**
         * 批量签被服务端拒绝的码。
         *
         * `340011` 的文案是「你签得太快了，先看看贴子再来签吧:)」，但它**不只是**
         * 高峰期专属：2026-12-12 实测，今天已经批量签过之后再点，01:50 同样返回
         * 340011。所以它的语义更接近「这批吧此刻不允许用 msign 再签一次」。
         *
         * 命中后**不中止整轮**，而是跳过批量、继续逐个签（见 doRun 里的处理）。
         */
        private val RATE_LIMIT_CODES = setOf(340011)

        /** 文案兜底，防止服务端改用其他码值 */
        private val RATE_LIMIT_HINTS = listOf(
            "签得太快",
            "太快了",
            "稍后再签",
            "操作频繁",
        )
    }
}
