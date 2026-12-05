package cn.crux92.tiebasign.core.device

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import cn.crux92.tiebasign.core.helios.Base32
import cn.crux92.tiebasign.core.helios.Hasher
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * 设备标识生成，算法与原项目 `UIDUtil` 逐行对应。
 *
 * `c3_aid`(getAid) 与 `cuid`(getNewCuid) 参与 `msign` / `sign` / `forumGuide` 的公共参数，
 * 算法一旦漂移就会触发 `error_code != 0`，因此不做任何"优化"。
 */
object UIDUtil {

    private const val SP_APP_DATA = "app_data"
    private const val KEY_UUID = "uuid"

    @Volatile
    private var cachedUuid: String? = null

    @Volatile
    private var cachedAndroidId: String? = null

    @Volatile
    private var cachedCuid: String? = null

    @Volatile
    private var cachedAid: String? = null

    lateinit var appContext: Context
        private set

    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    @get:SuppressLint("HardwareIds")
    val androidId: String
        get() = cachedAndroidId ?: getAndroidId("").also { cachedAndroidId = it }

    @SuppressLint("HardwareIds")
    fun getAndroidId(defaultValue: String): String {
        return runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull() ?: defaultValue
    }

    /**
     * `c3_aid`，格式 `A00-{Base32(SHA1)}-{Base32(Hasher)}`
     *
     * 前缀是 `com.helios`，不是拼写错误，不要改成 `com.baidu`。
     */
    fun getAid(): String {
        cachedAid?.let { return it }
        val raw = "com.helios" + getAndroidId("000000000") + uUID
        val encoded = Base32.encode(getSHA1(raw))
        val rawAid = "A00-$encoded-"
        val suffix = Base32.encode(Hasher.hash(rawAid.toByteArray()))
        return "$rawAid$suffix".also { cachedAid = it }
    }

    private fun getSHA1(str: String): ByteArray {
        return runCatching {
            MessageDigest.getInstance("SHA1").digest(str.toByteArray(StandardCharsets.UTF_8))
        }.getOrDefault("".toByteArray())
    }

    /** 完整的 `cuid`（含 `|` 与反转 IMEI 尾缀），等价于原版 `getNewCuid()` */
    val newCUID: String
        get() = "baidutiebaapp$uUID"

    /** 基础 cuid（不含 `|reversedImei` 后缀） */
    val cUID: String
        get() {
            cachedCuid?.let { return it }
            val androidId = androidId
            var imei = MobileInfoUtil.getIMEI(appContext)
            if (TextUtils.isEmpty(imei)) imei = "0"
            val raw = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                imei + androidId + uUID
            } else {
                "com.baidu$androidId"
            }
            return raw.md5().uppercase().also { cachedCuid = it }
        }

    val finalCUID: String
        get() {
            var imei = MobileInfoUtil.getIMEI(appContext)
            if (TextUtils.isEmpty(imei)) imei = "0"
            return cUID + "|" + StringBuffer(imei).reverse()
        }

    /**
     * 本地持久化的随机 UUID。
     *
     * 用 SharedPreferences 而非 DataStore：启动期会被请求参数同步读取，
     * DataStore 的阻塞读代价不划算。
     */
    @get:SuppressLint("ApplySharedPref")
    val uUID: String
        get() {
            cachedUuid?.let { return it }
            synchronized(this) {
                cachedUuid?.let { return it }
                val sp = appContext.getSharedPreferences(SP_APP_DATA, Context.MODE_PRIVATE)
                var uuid = sp.getString(KEY_UUID, null)
                if (uuid == null) {
                    uuid = UUID.randomUUID().toString()
                    sp.edit().putString(KEY_UUID, uuid).commit()
                }
                cachedUuid = uuid
                return uuid
            }
        }
}

internal fun String.md5(): String {
    return runCatching {
        MessageDigest.getInstance("MD5")
            .digest(toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }.getOrDefault(this)
}
