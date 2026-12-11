package cn.crux92.tiebasign

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import cn.crux92.tiebasign.core.device.DeviceProfile
import cn.crux92.tiebasign.core.device.UIDUtil
import cn.crux92.tiebasign.core.net.NetModule
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.service.ClientIds
import cn.crux92.tiebasign.service.SignSession
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class App : Application() {

    @Inject
    lateinit var repository: SignRepository

    @Inject
    lateinit var signSession: SignSession

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        INSTANCE = this

        // 设备指纹与网络栈，必须在任何请求前就位
        UIDUtil.attach(this)
        DeviceProfile.init(this)
        ClientIds.init(this)
        NetModule.init(this)
        NetModule.installSession(signSession)

        createNotificationChannels()

        appScope.launch {
            runCatching { repository.purgeOld(30) }
        }
    }

    private fun createNotificationChannels() {        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS,
                "签到进度",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
        )

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESULT,
                "签到结果",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setShowBadge(true) }
        )
    }

    companion object {
        const val CHANNEL_PROGRESS = "sign_progress"
        const val CHANNEL_RESULT = "sign_result"

        /** 进度通知固定 id；结果通知用它自己的固定 id，新结果覆盖旧结果 */
        const val NOTIFICATION_ID_PROGRESS = 1001
        const val NOTIFICATION_ID_RESULT = 1002

        lateinit var INSTANCE: App
            private set
    }
}
