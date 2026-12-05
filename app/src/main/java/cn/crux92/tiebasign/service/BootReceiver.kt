package cn.crux92.tiebasign.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.crux92.tiebasign.core.sign.DayKey
import cn.crux92.tiebasign.data.Prefs
import cn.crux92.tiebasign.data.SignRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 开机自启：若「今天还没签过」就补一次。
 *
 * 你的选择是 4c（不做定时闹钟），所以这里**不注册任何 AlarmManager**，
 * 只在系统开机时补漏，其余场景由用户手动触发（应用内按钮 / 快捷磁贴）。
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var repository: SignRepository

    @Inject
    lateinit var prefs: Prefs

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val account = repository.currentAccount() ?: return@launch
                if (account.uid.isBlank()) return@launch

                val lastDay = prefs.lastRunDay.first()
                if (lastDay == DayKey.today()) return@launch

                SignService.start(context, account.id)
            } finally {
                pending.finish()
            }
        }
    }
}
