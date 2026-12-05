package cn.crux92.tiebasign.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SignDao {

    // ---- 批次 ----

    @Insert
    suspend fun insertRun(run: SignRunEntity): Long

    /** 当天该账号最近一次批次（含 `needRelogin` 等状态，供首页提醒） */
    @Query("SELECT * FROM sign_run WHERE dayKey = :dayKey AND uid = :uid ORDER BY id DESC LIMIT 1")
    fun observeLatestRunOfDay(uid: String, dayKey: String): Flow<SignRunEntity?>

    @Query("SELECT * FROM sign_run WHERE dayKey = :dayKey ORDER BY id DESC")
    suspend fun getRunsOfDay(dayKey: String): List<SignRunEntity>

    // ---- 明细 ----

    @Insert
    suspend fun insertRecords(records: List<SignRecordEntity>)

    @Query("SELECT * FROM sign_record WHERE runId = :runId ORDER BY status ASC, forumName ASC")
    fun observeRecords(runId: Long): Flow<List<SignRecordEntity>>

    /**
     * 今天该账号已成功签到的吧 id。
     *
     * 引擎用它做跨批次去重：上次签到中途被杀，重启后不会重复请求已成功的吧。
     */
    @Query("SELECT forumId FROM sign_record WHERE dayKey = :dayKey AND uid = :uid AND status = ${SignStatus.SUCCESS}")
    suspend fun getSignedForumIdsToday(uid: String, dayKey: String): List<String>

    /**
     * 该账号今天在某个吧的最近一条记录。
     *
     * 详情页用它显示单个吧的状态：先看今天有没有签过，再看服务端标记。
     * `ORDER BY id DESC LIMIT 1` 保证同一天多次尝试时取最新结果。
     */
    @Query(
        "SELECT * FROM sign_record WHERE uid = :uid AND forumId = :forumId " +
            "AND dayKey = :dayKey ORDER BY id DESC LIMIT 1"
    )
    suspend fun getLatestRecordOfForumToday(
        uid: String,
        forumId: String,
        dayKey: String,
    ): SignRecordEntity?

    /**
     * 清理历史。
     *
     * `dayKey` 是 `yyyyMMdd` 定长字符串，字典序与时间序一致，可以直接用 `<` 比较；
     * 跨年也没问题（20261231 < 20270101）。
     */
    @Query("DELETE FROM sign_record WHERE dayKey < :cutoffDayKey")
    suspend fun purgeRecordsOlderThan(cutoffDayKey: String)

    @Query("DELETE FROM sign_run WHERE dayKey < :cutoffDayKey")
    suspend fun purgeRunsOlderThan(cutoffDayKey: String)
}
