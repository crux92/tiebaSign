package cn.crux92.tiebasign.data

import cn.crux92.tiebasign.core.device.DeviceProfile
import cn.crux92.tiebasign.core.net.ClientVersion
import cn.crux92.tiebasign.core.net.NetModule
import cn.crux92.tiebasign.core.net.getUserAgent
import cn.crux92.tiebasign.core.sign.DayKey
import cn.crux92.tiebasign.core.sign.ForumTarget
import cn.crux92.tiebasign.core.sign.SignPorts
import cn.crux92.tiebasign.core.sign.SignSettings
import cn.crux92.tiebasign.core.sign.SignSummary
import cn.crux92.tiebasign.data.db.AccountDao
import cn.crux92.tiebasign.data.db.AccountEntity
import cn.crux92.tiebasign.data.db.ForumDao
import cn.crux92.tiebasign.data.db.ForumEntity
import cn.crux92.tiebasign.data.db.SignDao
import cn.crux92.tiebasign.data.db.SignRecordEntity
import cn.crux92.tiebasign.data.db.SignRunEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/**
 * 账号 + 签到记录的统一入口，同时作为 [SignPorts] 实现。
 *
 * 引擎只依赖接口，所以换存储或写单测时不需要动核心逻辑。
 */
class SignRepository(
    private val accountDao: AccountDao,
    private val signDao: SignDao,
    private val forumDao: ForumDao,
    private val prefs: Prefs,
) : SignPorts {

    // ---------------- 账号 ----------------

    fun observeAccounts(): Flow<List<AccountEntity>> = accountDao.observeAll()

    suspend fun currentAccount(): AccountEntity? {
        val id = prefs.currentAccountIdOnce()
        if (id != 0L) accountDao.getById(id)?.let { return it }
        return accountDao.getAll().firstOrNull()
    }

    suspend fun accountById(id: Long): AccountEntity? = accountDao.getById(id)

    suspend fun setCurrentAccount(id: Long) = prefs.setCurrentAccountId(id)

    /**
     * 按 uid upsert。
     *
     * 存库时把 `tbs` 清空 —— 它 24 小时就失效，存着只会让下次误用陈旧值，
     * 每次签到前都会重新拉。
     */
    suspend fun saveAccount(account: AccountEntity): Long {
        val existing = accountDao.getByUid(account.uid)
        val id = if (existing != null) {
            accountDao.upsert(account.copy(id = existing.id, tbs = ""))
            existing.id
        } else {
            accountDao.upsert(account.copy(tbs = ""))
        }
        prefs.setCurrentAccountId(id)
        return id
    }

    suspend fun deleteAccount(id: Long) {
        accountDao.deleteById(id)
        if (prefs.currentAccountIdOnce() == id) {
            val next = accountDao.getAll().firstOrNull()
            prefs.setCurrentAccountId(next?.id ?: 0L)
        }
    }

    // ---------------- 签到记录 ----------------

    fun observeLatestRunToday(uid: String): Flow<SignRunEntity?> =
        signDao.observeLatestRunOfDay(uid, DayKey.today())

    fun observeRecords(runId: Long): Flow<List<SignRecordEntity>> =
        signDao.observeRecords(runId)

    /**
     * 把一次签到整体落库：先插批次拿 id，再把明细 `runId` 补齐后批量写。
     */
    suspend fun persist(summary: SignSummary): Long {
        val dayKey = summary.dayKey.ifBlank { DayKey.today() }
        val runId = signDao.insertRun(
            SignRunEntity(
                uid = summary.uid,
                userName = summary.userName,
                dayKey = dayKey,
                total = summary.total,
                success = summary.success,
                failed = summary.failed,
                alreadySigned = summary.alreadySigned,
                aborted = summary.aborted,
                needRelogin = summary.needRelogin,
                message = summary.message,
                startedAt = summary.startedAt,
                finishedAt = System.currentTimeMillis(),
            )
        )
        if (summary.records.isNotEmpty()) {
            signDao.insertRecords(summary.records.map { it.copy(runId = runId) })
        }
        prefs.setLastRunDay(dayKey)
        return runId
    }

    /** 只保留最近 [keepDays] 天记录 */
    suspend fun purgeOld(keepDays: Int = 30) {
        val cutoff = DayKey.cutoffKey(keepDays)
        signDao.purgeRecordsOlderThan(cutoff)
        signDao.purgeRunsOlderThan(cutoff)
    }

    // ---------------- 关注吧列表 ----------------

    fun observeForums(uid: String): Flow<List<ForumEntity>> =
        if (uid.isBlank()) flowOf(emptyList()) else forumDao.observeByUid(uid)

    /** 单个吧的快照，供详情页使用 */
    suspend fun forumById(uid: String, forumId: String): ForumEntity? =
        if (uid.isBlank()) null else forumDao.getByForumId(uid, forumId)

    /**
     * 标记单个吧为「已签」。
     *
     * 详情页签完后调用，让首页列表无需手动刷新就能反映最新状态 ——
     * 首页的状态判定以 `serverSigned` 为准，改这里即可。
     */
    suspend fun markForumSigned(uid: String, forumId: String, contSignDays: Int? = null) {
        if (uid.isBlank() || forumId.isBlank()) return
        runCatching { forumDao.markSigned(uid, forumId) }
        if (contSignDays != null && contSignDays >= 0) {
            runCatching { forumDao.updateContSignDays(uid, forumId, contSignDays) }
        }
    }

    /**
     * 冷启动时重置界面状态：清空所有吧的「已签」标记。
     *
     * `serverSigned` 是上次同步的持久化结果，昨天的 `true` 会残留到今天，
     * 让界面误显示「今日已签到」。清零后先呈现「未签到」，
     * 再由 [syncForums] 拉服务端最新状态填入。
     */
    suspend fun resetDailySignState(uid: String) {
        if (uid.isBlank()) return
        runCatching { forumDao.clearServerSigned(uid) }
    }

    /** 该账号今天在这个吧的签到记录（取最近一条） */
    suspend fun recordOfForumToday(
        uid: String,
        forumId: String,
        dayKey: String,
    ): SignRecordEntity? = signDao.getLatestRecordOfForumToday(uid, forumId, dayKey)

    /**
     * 记录详情页的单吧签到结果。
     *
     * 单独插一条记录（而不是并入某个 run），让它和首页列表共用同一份数据源。
     * `runId` 留 0，表示「不属于任何一次完整签到」。
     */
    suspend fun recordSingleSign(
        account: AccountEntity,
        forumId: String,
        forumName: String,
        result: cn.crux92.tiebasign.core.sign.SingleSignResult,
    ) {
        val dayKey = DayKey.today()
        val existing = signDao.getLatestRecordOfForumToday(account.uid, forumId, dayKey)
        // 已经成功过就不重复写，避免列表里堆多条
        if (existing?.status == cn.crux92.tiebasign.data.db.SignStatus.SUCCESS) return

        val record = SignRecordEntity(
            runId = 0,
            uid = account.uid,
            dayKey = dayKey,
            forumId = forumId,
            forumName = forumName,
            status = when (result) {
                is cn.crux92.tiebasign.core.sign.SingleSignResult.Success ->
                    cn.crux92.tiebasign.data.db.SignStatus.SUCCESS

                cn.crux92.tiebasign.core.sign.SingleSignResult.AlreadySigned ->
                    cn.crux92.tiebasign.data.db.SignStatus.ALREADY_SIGNED

                else -> cn.crux92.tiebasign.data.db.SignStatus.FAILED
            },
            bonusPoint = (result as? cn.crux92.tiebasign.core.sign.SingleSignResult.Success)
                ?.bonusPoint,
            contSignDays = (result as? cn.crux92.tiebasign.core.sign.SingleSignResult.Success)
                ?.contSignDays ?: -1,
            createdAt = System.currentTimeMillis(),
        )
        runCatching { signDao.insertRecords(listOf(record)) }
    }

    /** 快照是否还新鲜（[maxAgeMillis] 内） */
    suspend fun forumsAreStale(uid: String, maxAgeMillis: Long = FORUM_SNAPSHOT_TTL): Boolean {
        if (uid.isBlank()) return true
        val last = forumDao.lastSyncedAt(uid) ?: return true
        return System.currentTimeMillis() - last > maxAgeMillis
    }

    /**
     * 只刷新关注吧列表，不签到。
     *
     * 刻意不经过 [cn.crux92.tiebasign.core.sign.SignEngine]：引擎要通过本类做端口注入，
     * 反向引用会形成循环依赖。这里直接打两个接口，逻辑与引擎里那份一致。
     *
     * @return 刷新到的吧数量；列表为空也算成功（用户可能没关注任何吧）
     */
    suspend fun syncForums(account: AccountEntity): Int = withContext(Dispatchers.IO) {
        val api = NetModule.service
        val ua = getUserAgent(
            DeviceProfile.userAgent,
            "bdtb for Android ${ClientVersion.TIEBA_V11.version}",
        )

        // 刷新 tbs
        val login = api.login(
            bdussToken = "${account.bduss}|null",
            sToken = account.sToken,
            userId = account.uid.takeIf { it.isNotBlank() },
            userAgent = ua,
        )
        val tbs = login.anti?.tbs.orEmpty()
        if (tbs.isBlank()) throw IllegalStateException("登录态已失效，请重新登录")

        val uid = login.user?.id?.takeIf { it.isNotBlank() } ?: account.uid

        // 翻页拉全量关注吧。page_no 从 1 开始（与 TiebaLite 一致），
        // 并按 forumId 去重 —— 分页边界可能返回重复项。
        val deduped = LinkedHashMap<String, ForumTarget>()
        var page = 1
        var hasMore = true
        while (hasMore && page <= MAX_FORUM_PAGES) {
            val resp = api.forumGuide(pageNo = page, tbs = tbs, sToken = account.sToken)
            resp.likeForum.forEach { f ->
                val id = f.forumId.toString()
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
        val forums = deduped.values.toList()

        saveForumSnapshot(uid, forums)

        // 把刷新后的登录态写回（tbs 不入库，其余字段刷新）
        runCatching {
            accountDao.upsert(
                account.copy(
                    tbs = "",
                    uid = uid,
                    name = login.user?.name?.takeIf { it.isNotBlank() } ?: account.name,
                    portrait = login.user?.portrait?.takeIf { it.isNotBlank() } ?: account.portrait,
                    lastRefreshAt = System.currentTimeMillis(),
                )
            )
        }

        forums.size
    }

    /**
     * 用签到过程中拉到的列表整体替换关注吧快照。
     *
     * 三步都可能抛异常，逐个包住：签到本身已经成功，不能因为快照写库失败
     * 就让整个流程崩掉（曾经就是这里导致「某个吧失败后 App 直接退出」）。
     */
    suspend fun saveForumSnapshot(uid: String, forums: List<ForumTarget>) {
        if (uid.isBlank() || forums.isEmpty()) return

        // 防御性去重：调用方理论上已去重，但这里是最后一道防线，
        // 重复的 forumId 会撞唯一索引 (uid, forumId)。
        val unique = LinkedHashMap<String, ForumTarget>()
        forums.forEach { unique.putIfAbsent(it.forumId, it) }

        // 连续天数需要继承旧值：快照是「整表替换」，但列表来源 forumGuide
        // 没有这个字段（恒为 UNKNOWN_DAYS）。若直接写 -1，会把上次签到
        // 收集到的真实天数抹掉。所以先读出旧值，本轮没拿到就沿用。
        val prevDays = runCatching {
            forumDao.getByUid(uid).associate { it.forumId to it.contSignDays }
        }.getOrDefault(emptyMap())

        val now = System.currentTimeMillis()
        runCatching { forumDao.deleteByUid(uid) }
        runCatching {
            forumDao.insertAll(
                // 用 withIndex 记录服务端返回顺序：
                // Room 不保证 INSERT 后的查询顺序，必须存下标再 ORDER BY。
                unique.values.withIndex().map { (index, it) ->
                    ForumEntity(
                        uid = uid,
                        forumId = it.forumId,
                        forumName = it.forumName,
                        level = it.level,
                        serverSigned = it.alreadySigned,
                        syncedAt = now,
                        sortIndex = index,
                        avatar = it.avatar,
                        memberCount = it.memberCount,
                        threadNum = it.threadNum,
                        levelName = it.levelName,
                        contSignDays = if (it.contSignDays != ForumTarget.UNKNOWN_DAYS) {
                            it.contSignDays
                        } else {
                            prevDays[it.forumId] ?: ForumEntity.UNKNOWN_DAYS
                        },
                    )
                }
            )
        }
    }

    // ---------------- SignPorts ----------------

    override suspend fun signedForumIdsToday(uid: String, dayKey: String): Set<String> =
        signDao.getSignedForumIdsToday(uid, dayKey).toSet()

    override fun settings(): SignSettings = cachedSettings

    /** 每次签到开始前由调用方刷新一次，避免 settings() 变 suspend */
    @Volatile
    private var cachedSettings: SignSettings = SignSettings()

    suspend fun reloadSettings(): SignSettings =
        prefs.settings().also { cachedSettings = it }

    companion object {
        /** 关注吧快照的保鲜期：超过就认为该重新拉一次 */
        const val FORUM_SNAPSHOT_TTL = 12L * 60 * 60 * 1000

        /** 关注吧翻页上限，防止异常响应导致死循环 */
        private const val MAX_FORUM_PAGES = 40
    }
}
