package cn.crux92.tiebasign.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 账号表。
 *
 * 字段与原项目 `Account` 对齐（只保留签到需要的），`uid` 加唯一索引 ——
 * 原版按 uid upsert，重复登录同一账号不会产生脏数据。
 */
@Entity(
    tableName = "account",
    indices = [Index(value = ["uid"], unique = true)],
)
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = "",
    val name: String = "",
    val bduss: String = "",
    /** 签到必传，来自 `/c/s/login` 的 `anti.tbs` */
    val tbs: String = "",
    val portrait: String = "",
    @ColumnInfo(name = "stoken") val sToken: String = "",
    val cookie: String = "",
    @ColumnInfo(name = "nameshow") val nameShow: String? = null,
    @ColumnInfo(name = "tiebauid") val tiebaUid: String? = null,
    @ColumnInfo(name = "last_refresh") val lastRefreshAt: Long = 0L,
)
