package cn.crux92.tiebasign.service

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import cn.crux92.tiebasign.core.device.BuildFlags
import cn.crux92.tiebasign.core.device.DeviceProfile
import cn.crux92.tiebasign.core.device.MobileInfoUtil
import cn.crux92.tiebasign.core.device.UIDUtil
import cn.crux92.tiebasign.core.net.NetModule
import cn.crux92.tiebasign.core.net.base64Encode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ThreadLocalRandom

private val Context.clientDataStore by preferencesDataStore(name = "client_ids")

/**
 * `/c/s/sync` 换来的 `client_id` / `sample_id` 缓存。
 *
 * 这两个值参与几乎所有接口的公共参数，缺失时服务端会按"新设备"从宽处理，
 * 首次启动换一次后落盘复用。
 */
object ClientIds {

    private val KEY_CLIENT_ID = stringPreferencesKey("client_id")
    private val KEY_SAMPLE_ID = stringPreferencesKey("sample_id")
    private val KEY_BAIDU_ID = stringPreferencesKey("baidu_id")

    @Volatile
    var clientId: String? = null
        private set

    @Volatile
    var sampleId: String? = null
        private set

    @Volatile
    var baiduId: String? = null
        private set

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = runBlocking {
                runCatching { context.clientDataStore.data.first() }.getOrNull()
            }
            clientId = prefs?.get(KEY_CLIENT_ID)
            sampleId = prefs?.get(KEY_SAMPLE_ID)
            baiduId = prefs?.get(KEY_BAIDU_ID)

            if (baiduId.isNullOrBlank()) {
                val generated = randomBaiduId()
                baiduId = generated
                runBlocking { runCatching { persist(context, baiduId = generated) } }
            }
            initialized = true
        }
    }

    /** 调 `/c/s/sync` 刷新 client_id / sample_id */
    suspend fun refresh(context: Context) {
        runCatching {
            val bean = NetModule.service.sync(
                clientId = clientId,
                phoneScreen = "${DeviceProfile.screenWidth},${DeviceProfile.screenHeight}",
                board = BuildFlags.board,
                brand = BuildFlags.brand,
                cam = base64Encode("02:00:00:00:00:00"),
                androidIdReversed = base64Encode(UIDUtil.getAndroidId("000").reversed()),
                imeiReversed = base64Encode(MobileInfoUtil.getIMEI(context).reversed()),
                incremental = BuildFlags.incremental,
                scrDip = DeviceProfile.density.toString(),
                scrH = DeviceProfile.screenHeight.toString(),
                scrW = DeviceProfile.screenWidth.toString(),
                sToken = null,
                cookie = "ka=open;BAIDUID=${baiduId.orEmpty()}",
            )
            val newClientId = bean.client?.clientId?.takeIf { it.isNotBlank() }
            val newSampleId = bean.wlConfig?.sampleId?.takeIf { it.isNotBlank() }
            newClientId?.let { clientId = it }
            newSampleId?.let { sampleId = it }
            if (newClientId != null || newSampleId != null) {
                persist(context, newClientId, newSampleId)
            }
        }
    }

    private suspend fun persist(
        context: Context,
        clientId: String? = null,
        sampleId: String? = null,
        baiduId: String? = null,
    ) {
        context.clientDataStore.edit { prefs ->
            clientId?.let { prefs[KEY_CLIENT_ID] = it }
            sampleId?.let { prefs[KEY_SAMPLE_ID] = it }
            baiduId?.let { prefs[KEY_BAIDU_ID] = it }
        }
    }

    /** 百度 UID cookie，32 位十六进制；缺省随机生成一次后固定 */
    private fun randomBaiduId(): String {
        val chars = "0123456789ABCDEF"
        return buildString {
            repeat(32) {
                append(chars[ThreadLocalRandom.current().nextInt(chars.length)])
            }
        }
    }
}
