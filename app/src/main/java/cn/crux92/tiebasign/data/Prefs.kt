package cn.crux92.tiebasign.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cn.crux92.tiebasign.core.sign.SignSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 全量偏好开关，只有签到真正需要的几项。
 *
 * 原项目这里有 400+ 行、几十个键；签到只用到 3 个功能开关 + 1 个当前账号。
 */
class Prefs(private val context: Context) {

    private object Keys {
        val slowMode = booleanPreferencesKey("slow_mode")
        val useMSign = booleanPreferencesKey("use_msign")
        val currentAccountId = longPreferencesKey("current_account_id")
        val lastRunDay = stringPreferencesKey("last_run_day")
        val skipBatteryHint = booleanPreferencesKey("skip_battery_hint")
        val autoSignOnLaunch = booleanPreferencesKey("auto_sign_on_launch")
        val lastAutoSignKey = stringPreferencesKey("last_auto_sign_key")
    }

    /** 慢速模式：每个吧之间随机 3.5~8s */
    val slowMode: Flow<Boolean> = context.dataStore.data.map { it[Keys.slowMode] ?: true }

    /** 使用官方批量签（msign） */
    val useMSign: Flow<Boolean> = context.dataStore.data.map { it[Keys.useMSign] ?: true }

    val currentAccountId: Flow<Long> = context.dataStore.data.map { it[Keys.currentAccountId] ?: 0L }

    /** 上一次成功完成签到的 dayKey（yyyyMMdd），用于「今天是否已经签过」 */
    val lastRunDay: Flow<String?> = context.dataStore.data.map { it[Keys.lastRunDay] }

    val skipBatteryHint: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.skipBatteryHint] ?: false }

    /** 每天首次打开 App 时自动签一次 */
    val autoSignOnLaunch: Flow<Boolean> =
        context.dataStore.data.map { it[Keys.autoSignOnLaunch] ?: true }

    suspend fun setSlowMode(value: Boolean) {
        context.dataStore.edit { it[Keys.slowMode] = value }
    }

    suspend fun setUseMSign(value: Boolean) {
        context.dataStore.edit { it[Keys.useMSign] = value }
    }

    suspend fun setCurrentAccountId(id: Long) {
        context.dataStore.edit { it[Keys.currentAccountId] = id }
    }

    suspend fun setLastRunDay(dayKey: String) {
        context.dataStore.edit { it[Keys.lastRunDay] = dayKey }
    }

    suspend fun setSkipBatteryHint(value: Boolean) {
        context.dataStore.edit { it[Keys.skipBatteryHint] = value }
    }

    suspend fun setAutoSignOnLaunch(value: Boolean) {
        context.dataStore.edit { it[Keys.autoSignOnLaunch] = value }
    }

    /**
     * 原子地抢占「今天首次启动」。
     *
     * [key] 形如 `yyyyMMdd#uid`，按账号隔离，避免多账号下 A 签过导致 B 不初始化。
     *
     * 一个标记同时承担两件事：
     *  1. 冷启动时把界面重置为「全新一天」，所有吧先显示未签到
     *  2. 决定本次是否触发自动签到
     *
     * 合成一个标记是刻意的：若分开，会出现「界面重置了但没签到」
     * 或「签了但界面还显示昨天的结果」这类不一致。
     *
     * 返回 true 表示本次拿到执行权；false 表示今天已经初始化过。
     *
     * 用 DataStore 的 `edit` 保证读改写原子，避免快速双击启动时重复触发。
     */
    suspend fun tryClaimDailyAutoSign(key: String): Boolean {
        var claimed = false
        context.dataStore.edit { prefs ->
            if (prefs[Keys.lastAutoSignKey] != key) {
                prefs[Keys.lastAutoSignKey] = key
                claimed = true
            }
        }
        return claimed
    }

    /**
     * 当前是否允许自动签到。
     *
     * 这里**不校验**是否已签 —— 是否重复由 [tryClaimDailyAutoSign] 原子判断，
     * 因为「上次跑过」不等于「今天跑过」（上次可能是手动触发的）。
     */
    suspend fun autoSignEnabled(): Boolean =
        context.dataStore.data.first()[Keys.autoSignOnLaunch] ?: true

    suspend fun settings(): SignSettings {
        val prefs = context.dataStore.data.first()
        return SignSettings(
            slowMode = prefs[Keys.slowMode] ?: true,
            useOfficialMSign = prefs[Keys.useMSign] ?: true,
        )
    }

    suspend fun currentAccountIdOnce(): Long =
        context.dataStore.data.first()[Keys.currentAccountId] ?: 0L
}
