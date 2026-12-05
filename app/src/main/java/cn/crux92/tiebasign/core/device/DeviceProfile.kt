package cn.crux92.tiebasign.core.device

import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.util.DisplayMetrics
import android.webkit.WebSettings

/**
 * 设备指纹快照。
 *
 * 对应原项目 `App.kt` 里的 `Config` / `ScreenInfo` 两个 object，但去掉了 Compose 依赖，
 * 改为显式的 [init]，避免启动期隐式读 Context。
 *
 * OAID 说明：原项目接的是 `Android_CN_OAID` 第三方 SDK。这里刻意不引，走 SDK 缺席时的
 * 同一条降级路径（`support=0 / statusCode=-200 / value=""`），这与原版在无 OAID 设备上
 * 产生的 `oaid` 参数 JSON 完全一致，服务端行为不产生差异。
 */
object DeviceProfile {

    @Volatile
    private var initialized = false

    var isOAIDSupported: Boolean = false
        private set

    var oaidStatusCode: Int = -200
        private set

    /*** 明文 OAID，未接入 SDK 时恒为空 */
    var oaid: String = ""
        private set

    /*** 上报给服务端的 `oaid` 参数实际取值（见类注释） */
    var encodedOAID: String = ""
        private set

    var isTrackLimited: Boolean = false
        private set

    var userAgent: String? = null
        private set

    var appFirstInstallTime: Long = 0L
        private set

    var appLastUpdateTime: Long = 0L
        private set

    // ---- ScreenInfo ----

    @JvmField
    var exactScreenWidth: Int = 1080

    @JvmField
    var exactScreenHeight: Int = 2340

    @JvmField
    var density: Float = 3f

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            runCatching {
                userAgent = WebSettings.getDefaultUserAgent(context)
            }
            runCatching {
                val pi = context.packageManager.getPackageInfo(context.packageName, 0)
                appFirstInstallTime = pi.firstInstallTime
                appLastUpdateTime = pi.lastUpdateTime
            }
            runCatching {
                val metrics = readRealMetrics(context)
                exactScreenWidth = metrics.first
                exactScreenHeight = metrics.second
                density = metrics.third
            }
            initialized = true
        }
    }

    private fun readRealMetrics(context: Context): Triple<Int, Int, Float> {
        val dm = DisplayMetrics()
        val realDm = Resources.getSystem().displayMetrics
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager
        @Suppress("DEPRECATION")
        wm?.defaultDisplay?.getRealMetrics(dm)
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            return Triple(dm.widthPixels, dm.heightPixels, dm.density)
        }
        return Triple(realDm.widthPixels, realDm.heightPixels, realDm.density)
    }

    /** 原版 `long/double` 混用，这里统一成 Int，供 `scr_w` / `scr_h` 使用 */
    val screenWidth: Int get() = exactScreenWidth
    val screenHeight: Int get() = exactScreenHeight
}

/** 与原版 `App.ScreenInfo` 对齐的短别名，方便请求体拼装代码逐字搬 */
val screenWidth: Int get() = DeviceProfile.screenWidth
val screenHeight: Int get() = DeviceProfile.screenHeight
val screenDensity: Float get() = DeviceProfile.density
val buildVersion: Int get() = Build.VERSION.SDK_INT
