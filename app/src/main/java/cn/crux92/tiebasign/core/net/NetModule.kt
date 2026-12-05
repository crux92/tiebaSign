package cn.crux92.tiebasign.core.net

import cn.crux92.tiebasign.core.device.BuildFlags
import cn.crux92.tiebasign.core.device.CuidUtils
import cn.crux92.tiebasign.core.device.DeviceProfile
import cn.crux92.tiebasign.core.device.MobileInfoUtil
import cn.crux92.tiebasign.core.device.UIDUtil
import cn.crux92.tiebasign.core.net.interceptor.CommonHeaderInterceptor
import cn.crux92.tiebasign.core.net.interceptor.CommonParamInterceptor
import cn.crux92.tiebasign.core.net.interceptor.DropInterceptor
import cn.crux92.tiebasign.core.net.interceptor.FailureResponseInterceptor
import cn.crux92.tiebasign.core.net.interceptor.ForceLoginInterceptor
import cn.crux92.tiebasign.core.net.interceptor.SortAndSignInterceptor
import cn.crux92.tiebasign.core.net.interceptor.StParamInterceptor
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 网络栈装配。
 *
 * 拦截器顺序与原项目 `RetrofitTiebaApi.createJsonApi` 保持一致：
 *   业务头 → 公共 Param → StParam → Drop → FailureResponse → ForceLogin → SortAndSign
 *
 * `SortAndSign` 必须放在最后：它依赖前面步骤（尤其是 PublicParam 注入的
 * `_client_version`）全部完成，否则签名覆盖的字段集合不完整。
 */
object NetModule {

    const val BASE_URL = "http://c.tieba.baidu.com/"

    /** 原版硬编码的签名密钥，不可改 */
    private const val APP_SECRET = "tiebaclient!!!"

    private const val TIMEOUT = 30L

    private val initTime = System.currentTimeMillis()

    /** `/c/s/sync` 拿不到 client_id 时的兜底值 */
    val randomClientId = "wappc_${initTime}_${(Math.random() * 1000).toInt()}"

    /**
     * 登录态与设备标识的提供者。
     *
     * 做成接口而非直接读全局单例：网络层不该知道存储细节，
     * 也方便在后台服务里替换成"某个指定账号"。
     */
    interface SessionProvider {
        val bduss: String?
        val sToken: String?
        val uid: String?
        val clientId: String?
        val sampleId: String?
        val baiduId: String?
        val isLoggedIn: Boolean
    }

    @Volatile
    private var session: SessionProvider? = null

    fun installSession(provider: SessionProvider) {
        session = provider
    }

    private fun requireSession(): SessionProvider =
        session ?: throw IllegalStateException("NetModule.installSession() 尚未调用")

    private lateinit var appCtx: android.content.Context

    fun init(context: android.content.Context) {
        appCtx = context.applicationContext
    }

    private fun baseCommonParams(): List<ParamExpression> {
        val s = requireSession()
        return listOf(
            Param.BDUSS to { s.bduss },
            Param.CLIENT_ID to { s.clientId ?: randomClientId },
            Param.CLIENT_TYPE to { "2" },
            Param.OS_VERSION to { BuildFlags.sdkInt.toString() },
            Param.MODEL to { BuildFlags.model },
            Param.NET_TYPE to { "1" },
            Param.PHONE_IMEI to { MobileInfoUtil.getIMEI(appCtx) },
            Param.TIMESTAMP to { System.currentTimeMillis().toString() },
        )
    }

    private fun officialParams(): CommonParamInterceptor {
        val s = requireSession()
        return CommonParamInterceptor(*baseCommonParams().toTypedArray()).plus(
            CommonParamInterceptor(
                Param.CUID to { CuidUtils.getNewCuid() },
                Param.CUID_GALAXY2 to { CuidUtils.getNewCuid() },
                Param.CUID_GID to { "" },
                Param.CUID_GALAXY3 to { UIDUtil.getAid() },
                Param.BAIDU_ID to { s.baiduId },
                Param.BRAND to { BuildFlags.brand },
                Param.CMODE to { "1" },
                Param.EVENT_DAY to {
                    SimpleDateFormat("yyyyMdd", Locale.getDefault()).format(Date())
                },
                Param.EXTRA to { "" },
                Param.FIRST_INSTALL_TIME to { DeviceProfile.appFirstInstallTime.toString() },
                Param.FRAMEWORK_VER to { "3340042" },
                Param.FROM to { "tieba" },
                Param.IS_TEENAGER to { "0" },
                Param.LAST_UPDATE_TIME to { DeviceProfile.appLastUpdateTime.toString() },
                Param.MAC to { "02:00:00:00:00:00" },
                Param.SAMPLE_ID to { s.sampleId },
                Param.SDK_VER to { "2.34.0" },
                Param.START_SCHEME to { "" },
                Param.START_TYPE to { "1" },
                Param.SWAN_GAME_VER to { "1038000" },
                Param.CLIENT_VERSION to { ClientVersion.TIEBA_V11.version },
                Param.OAID to { oaidJson() },
            )
        )
    }

    private fun headerInterceptor(): CommonHeaderInterceptor {
        val s = requireSession()
        return CommonHeaderInterceptor(
            Header.COOKIE to {
                "CUID=${CuidUtils.getNewCuid()};ka=open;TBBRAND=${BuildFlags.model};BAIDUID=${s.baiduId};"
            },
            Header.CUID to { CuidUtils.getNewCuid() },
            Header.CUID_GALAXY2 to { CuidUtils.getNewCuid() },
            Header.CUID_GID to { "" },
            Header.CUID_GALAXY3 to { UIDUtil.getAid() },
            Header.CLIENT_TYPE to { "2" },
            Header.CHARSET to { "UTF-8" },
            Header.CLIENT_LOG_ID to { initTime.toString() },
            Header.USER_AGENT to {
                getUserAgent(
                    DeviceProfile.userAgent,
                    "bdtb for Android ${ClientVersion.TIEBA_V11.version}"
                )
            },
            Header.PRAGMA to { "no-cache" },
        )
    }

    val service: TiebaApiService by lazy {
        val client = OkHttpClient.Builder()
            .readTimeout(TIMEOUT, TimeUnit.SECONDS)
            .connectTimeout(TIMEOUT, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT, TimeUnit.SECONDS)
            .addInterceptor(headerInterceptor())
            .addInterceptor(officialParams())
            .addInterceptor(StParamInterceptor())
            .addInterceptor(DropInterceptor)
            .addInterceptor(FailureResponseInterceptor)
            .addInterceptor(ForceLoginInterceptor { requireSession().isLoggedIn })
            .addInterceptor(SortAndSignInterceptor(APP_SECRET))
            .build()

        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(TiebaApiService::class.java)
    }

    /**
     * `oaid` 参数的 JSON 形态。
     *
     * 未接 OAID SDK 时固定输出 `{"v":"","sc":-200,"sup":0,"isTrackLimited":0}`，
     * 与原版在无 OAID 设备上完全一致。
     */
    private fun oaidJson(): String =
        """{"v":"${DeviceProfile.encodedOAID}","sc":${DeviceProfile.oaidStatusCode},"sup":${if (DeviceProfile.isOAIDSupported) 1 else 0},"isTrackLimited":${if (DeviceProfile.isTrackLimited) 1 else 0}}"""
}
