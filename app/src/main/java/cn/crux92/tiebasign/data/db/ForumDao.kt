package cn.crux92.tiebasign.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ForumDao {

    /**
     * 按服务端返回顺序输出。
     *
     * TiebaLite 不做客户端排序，直接沿用 `forumGuide` 的顺序
     * （大致是「最近访问优先」）。这个顺序比按等级排更接近使用习惯。
     *
     * `sortIndex` 是写入时记录的下标，`id` 作为次级键保证稳定性。
     */
    @Query(
        "SELECT * FROM forum WHERE uid = :uid " +
            "ORDER BY sortIndex ASC, id ASC"
    )
    fun observeByUid(uid: String): Flow<List<ForumEntity>>

    @Query(
        "SELECT * FROM forum WHERE uid = :uid " +
            "ORDER BY sortIndex ASC, id ASC"
    )
    suspend fun getByUid(uid: String): List<ForumEntity>

    /** 单个吧的信息，供详情页使用 */
    @Query("SELECT * FROM forum WHERE uid = :uid AND forumId = :forumId LIMIT 1")
    fun observeByForumId(uid: String, forumId: String): Flow<ForumEntity?>

    @Query("SELECT * FROM forum WHERE uid = :uid AND forumId = :forumId LIMIT 1")
    suspend fun getByForumId(uid: String, forumId: String): ForumEntity?

    /**
     * 冲突时替换。
     *
     * 服务端分页偶尔会返回重复的 forumId（尤其翻页边界），
     * 用 REPLACE 而不是默认的 ABORT，否则整批插入会因唯一索引冲突抛
     * SQLiteConstraintException 而中断。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(forums: List<ForumEntity>)

    @Query("DELETE FROM forum WHERE uid = :uid")
    suspend fun deleteByUid(uid: String)

    @Query("SELECT COUNT(*) FROM forum WHERE uid = :uid")
    suspend fun countByUid(uid: String): Int

    /** 最近一次同步时间，0 表示还没同步过 */
    @Query("SELECT MAX(syncedAt) FROM forum WHERE uid = :uid")
    suspend fun lastSyncedAt(uid: String): Long?

    @Query("DELETE FROM forum WHERE uid = :uid AND forumId IN (:forumIds)")
    suspend fun deleteByForumIds(uid: String, forumIds: List<String>)

    /**
     * 把该账号所有吧的「已签」标记清空。
     *
     * 冷启动时调用：`serverSigned` 是上一次同步的持久化结果，
     * 昨天的 `true` 会一直留到今天，导致界面显示「今日已签到」而实际没签。
     * 清零后由后续的 `syncForums` 填入服务端最新状态。
     */
    @Query("UPDATE forum SET serverSigned = 0 WHERE uid = :uid")
    suspend fun clearServerSigned(uid: String)

    /** 把单个吧标记为已签，供详情页签到后同步首页状态 */
    @Query("UPDATE forum SET serverSigned = 1 WHERE uid = :uid AND forumId = :forumId")
    suspend fun markSigned(uid: String, forumId: String)

    /**
     * 更新单个吧的连续签到天数。
     *
     * 详情页单吧签成功后调用：`/c/c/forum/sign` 的 `user_info.cont_sign_num`
     * 是该吧此刻的真实值，比缓存里的更新。
     */
    @Query("UPDATE forum SET contSignDays = :days WHERE uid = :uid AND forumId = :forumId")
    suspend fun updateContSignDays(uid: String, forumId: String, days: Int)
}
