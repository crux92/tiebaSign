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
    /**
     * 服务端返回顺序。
     *
     * TiebaLite 不做客户端排序，直接按 `forumGuide` 的返回顺序渲染，
     * 这个顺序大致是「最近访问优先」，比按等级排更符合使用习惯。
     *
     * Room 无法保证 `INSERT` 后的查询顺序，必须显式存下标再 `ORDER BY sortIndex`。
     *
     * `@ColumnInfo(defaultValue = "0")` 不是可选的：SQLite 的
     * `ALTER TABLE ADD COLUMN` 要求 NOT NULL 列必须带默认值，否则迁移无法给
     * 存量行填值。Room 会用这个声明生成 schema 并校验迁移后的表结构，
     * 两边必须一致，否则升级时报「Migration didn't properly handle」。
     */
    @ColumnInfo(name = "sortIndex", defaultValue = "0") val sortIndex: Int = 0,
    /** 吧头像 URL */
    @ColumnInfo(name = "avatar", defaultValue = "") val avatar: String = "",
    /** 成员数 */
    @ColumnInfo(name = "memberCount", defaultValue = "0") val memberCount: Int = 0,
    /** 主题数 */
    @ColumnInfo(name = "threadNum", defaultValue = "0") val threadNum: Int = 0,
    /** 等级名，如「日以继日」 */
    @ColumnInfo(name = "levelName", defaultValue = "") val levelName: String = "",
)
