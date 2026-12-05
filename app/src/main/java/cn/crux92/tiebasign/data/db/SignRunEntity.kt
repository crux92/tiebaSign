package cn.crux92.tiebasign.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 一次签到批次的汇总。
 *
 * 用于「今日记录」页面直接展示 N 成功 / M 失败，不必每次聚合明细表。
 */
@Entity(
    tableName = "sign_run",
    indices = [Index(value = ["dayKey", "uid"])],
)
data class SignRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = "",
    val userName: String = "",
    /** yyyyMMdd */
    @ColumnInfo(name = "dayKey") val dayKey: String = "",
    val total: Int = 0,
    val success: Int = 0,
    val failed: Int = 0,
    val alreadySigned: Int = 0,
    /** 是否因为异常提前终止（不是"失败即停"，而是网络/登录态整体挂掉） */
    val aborted: Boolean = false,
    /** 终止原因是登录态失效，需要用户重新登录 */
    val needRelogin: Boolean = false,
    val message: String? = null,
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L,
)
