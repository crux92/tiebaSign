package cn.crux92.tiebasign.core.device

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager

/** 与原项目 `MobileInfoUtil` 等价；Android 10+ 一律返回全零占位串 */
object MobileInfoUtil {

    const val DEFAULT_IMEI = "000000000000000"

    @SuppressLint("HardwareIds", "MissingPermission")
    fun getIMEI(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return DEFAULT_IMEI
        return try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            @Suppress("DEPRECATION")
            tm?.deviceId ?: DEFAULT_IMEI
        } catch (_: SecurityException) {
            DEFAULT_IMEI
        } catch (_: Exception) {
            DEFAULT_IMEI
        }
    }
}
