package cn.crux92.tiebasign.core.sign

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「今日」键。
 *
 * 原项目用 `Calendar.DAY_OF_MONTH`（1~31）判断当天是否已签，跨月会误判 ——
 * 上月 1 号签过、本月 1 号重启会被当成"今天已签"。这里统一用 `yyyyMMdd`。
 */
object DayKey {

    private val fmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())

    fun today(): String = synchronized(fmt) { fmt.format(Date()) }

    fun of(timestamp: Long): String = synchronized(fmt) { fmt.format(Date(timestamp)) }

    /** 保留最近 [days] 天，返回应删除的截止 key（不含） */
    fun cutoffKey(days: Int): String =
        of(System.currentTimeMillis() - days * 24L * 60 * 60 * 1000)
}
