package cn.crux92.tiebasign.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ForumDao {

    @Query("SELECT * FROM forum WHERE uid = :uid ORDER BY forumName ASC")
    fun observeByUid(uid: String): Flow<List<ForumEntity>>

    @Query("SELECT * FROM forum WHERE uid = :uid ORDER BY forumName ASC")
    suspend fun getByUid(uid: String): List<ForumEntity>

    @Insert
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
