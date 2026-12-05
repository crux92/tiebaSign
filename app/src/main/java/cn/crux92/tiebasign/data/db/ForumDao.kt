package cn.crux92.tiebasign.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ForumDao {

    /**
     * 按等级降序、同级按吧名升序。
     *
     * 与 TiebaLite 的签到顺序一致：等级高的吧先签（这些吧通常是自己最常去的）。
     * 服务端 `forumGuide` 用 `sort_type=3` 返回的顺序不保证稳定，
     * 所以在本地显式排序，避免每次刷新后列表跳动。
     */
    @Query(
        "SELECT * FROM forum WHERE uid = :uid " +
            "ORDER BY level DESC, forumName ASC"
    )
    fun observeByUid(uid: String): Flow<List<ForumEntity>>

    @Query(
        "SELECT * FROM forum WHERE uid = :uid " +
            "ORDER BY level DESC, forumName ASC"
    )
    suspend fun getByUid(uid: String): List<ForumEntity>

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
}
