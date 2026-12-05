package cn.crux92.tiebasign.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 关注的吧快照。
 *
 * 签到结果只覆盖「本次签到涉及到的吧」；用户想看完整关注列表（含今天还没轮到的），
 * 需要把 `/c/f/forum/forumGuide` 返回的列表单独存下来。
 *
 * 每个账号一份，按 uid 隔离；每次成功拉取列表后整体替换。
 */
@Entity(
    tableName = "forum",
    indices = [Index(value = ["uid", "forumId"], unique = true)],
)
data class ForumEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = "",
    @ColumnInfo(name = "forumId") val forumId: String = "",
    @ColumnInfo(name = "forumName") val forumName: String = "",
    /** 吧等级（`level_id`） */
    val level: Int = 0,
    /** 拉列表时服务端标记的 `is_sign == 1` */
    val serverSigned: Boolean = false,
    /** 同步时间戳，用于判断快照是否过期 */
    val syncedAt: Long = 0L,
)
