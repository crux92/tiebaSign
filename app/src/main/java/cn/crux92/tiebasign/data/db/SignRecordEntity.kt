package cn.crux92.tiebasign.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 单次签到的**逐吧记录**。
 *
 * 一次签到 = 一条 [SignRunEntity] + N 条本表记录（每个吧一条）。
 * `dayKey` 存 `yyyyMMdd`（本地时区），便于按天聚合，避免原版 `signDay` 存
 * `DAY_OF_MONTH` 导致的跨月误判。
 */
@Entity(
    tableName = "sign_record",
    indices = [
        Index(value = ["runId"]),
        Index(value = ["dayKey", "uid"]),
    ],
)
data class SignRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 所属批次 */
    val runId: Long = 0,
    /** 归属账号 uid，多账号时用于隔离 */
    val uid: String = "",
    /** yyyyMMdd */
    @ColumnInfo(name = "dayKey") val dayKey: String = "",
    @ColumnInfo(name = "forumId") val forumId: String = "",
    @ColumnInfo(name = "forumName") val forumName: String = "",
    /** 见 [SignStatus] */
    val status: Int = SignStatus.PENDING,
    val errorCode: Int? = null,
    val errorMsg: String? = null,
    /** 签到成功时返回的经验值（`sign_bonus_point`） */
    val bonusPoint: Int? = null,
    val createdAt: Long = 0L,
)

object SignStatus {
    const val PENDING = 0
    const val SUCCESS = 1
    const val FAILED = 2
    /** 服务端返回"今天已签" */
    const val ALREADY_SIGNED = 3
}
