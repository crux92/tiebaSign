package cn.crux92.tiebasign.core.net

import android.os.Build
import okhttp3.FormBody
import java.net.URLDecoder
import java.net.URLEncoder

/** 协议常量，与原项目 `HttpConstant.kt` 对应，只保留签到链路用到的部分 */
object Header {
    const val NO_ST_PARAMS = "no_st_params"
    const val NO_ST_PARAMS_TRUE = "true"

    const val FORCE_PARAM = "force_param"
    const val FORCE_PARAM_QUERY = "query"

    const val FORCE_LOGIN = "force_login"
    const val FORCE_LOGIN_TRUE = "true"

    const val DROP_PARAMS = "drop_params"
    const val DROP_HEADERS = "drop_headers"
    const val NO_COMMON_PARAMS = "no_common_params"

    const val ACCEPT_LANGUAGE = "Accept-Language"
    const val ACCEPT_LANGUAGE_VALUE = "zh-CN,zh;q=0.9"
    const val COOKIE = "cookie"
    const val HOST = "Host"
    const val USER_AGENT = "User-Agent"
    const val PRAGMA = "Pragma"
    const val CACHE_CONTROL = "Cache-Control"
    const val CUID = "cuid"
    const val CHARSET = "Charset"
    const val CUID_GALAXY2 = "cuid_galaxy2"
    const val CUID_GALAXY3 = "c3_aid"
    const val CUID_GID = "cuid_gid"
    const val CLIENT_TYPE = "client_type"
    const val CLIENT_USER_TOKEN = "client_user_token"
    const val CLIENT_LOG_ID = "client_logid"
}

object Param {
    const val ACTIVE_TIMESTAMP = "active_timestamp"
    const val ANDROID_ID = "android_id"
    const val BAIDU_ID = "baiduid"
    const val BDUSS = "BDUSS"
    const val BRAND = "brand"
    const val CLIENT_VERSION = "_client_version"
    const val CLIENT_TYPE = "_client_type"
    const val CLIENT_ID = "_client_id"
    const val PHONE_IMEI = "_phone_imei"
    const val CMODE = "cmode"
    const val CUID = "cuid"
    const val CUID_GALAXY2 = "cuid_galaxy2"
    const val CUID_GALAXY3 = "c3_aid"
    const val OAID = "oaid"
    const val CUID_GID = "cuid_gid"
    const val DEVICE_SCORE = "device_score"
    const val EVENT_DAY = "event_day"
    const val EXTRA = "extra"
    const val FIRST_INSTALL_TIME = "first_install_time"
    const val FROM = "from"
    const val FRAMEWORK_VER = "framework_ver"
    const val IS_TEENAGER = "is_teenager"
    const val LAST_UPDATE_TIME = "last_update_time"
    const val MAC = "mac"
    const val MODEL = "model"
    const val NET_TYPE = "net_type"
    const val OS_VERSION = "_os_version"
    const val SAMPLE_ID = "sample_id"
    const val SDK_VER = "sdk_ver"
    const val SIGN = "sign"
    const val START_SCHEME = "start_scheme"
    const val START_TYPE = "start_type"
    const val STOKEN = "stoken"
    const val SWAN_GAME_VER = "swan_game_ver"
    const val TIMESTAMP = "timestamp"
    const val Z_ID = "z_id"
}

/** 原项目 `ClientVersion`，签到只用到 V11 */
enum class ClientVersion(val version: String) {
    TIEBA_V11("11.10.8.6"),
}

object Method {
    const val GET = "GET"
    const val POST = "POST"
}

// ---------- 表单操作扩展，逐行对应原项目 api/Extensions.kt ----------

internal typealias ParamExpression = Pair<String, () -> String?>

internal inline fun Array<out ParamExpression>.forEachNonNull(action: (String, String) -> Unit) {
    forEach { (name, valueExpression) ->
        valueExpression()?.let { action(name, it) }
    }
}

internal inline fun List<ParamExpression>.forEachNonNull(action: (String, String) -> Unit) {
    forEach { (name, valueExpression) ->
        valueExpression()?.let { action(name, it) }
    }
}

fun FormBody.containsEncodedName(name: String): Boolean {
    repeat(size) { if (encodedName(it) == name) return true }
    return false
}

fun FormBody.sortedEncodedRaw(separator: Boolean = true): String {
    val list = mutableListOf<String>()
    repeat(size) { list.add("${encodedName(it)}=${encodedValue(it)}") }
    return if (separator) list.sorted().joinToString("&") else list.sorted().joinToString("")
}

fun FormBody.sortedRaw(separator: Boolean = true): String {
    val list = mutableListOf<String>()
    repeat(size) { list.add("${name(it)}=${value(it)}") }
    return if (separator) list.sorted().joinToString("&") else list.sorted().joinToString("")
}

fun FormBody.Builder.addAllEncoded(formBody: FormBody): FormBody.Builder {
    repeat(formBody.size) { addEncoded(formBody.encodedName(it), formBody.encodedValue(it)) }
    return this
}

fun String.urlEncode(): String = runCatching { URLEncoder.encode(this, "UTF-8") }.getOrDefault(this)

fun String.urlDecode(): String = runCatching { URLDecoder.decode(this, "UTF-8") }.getOrDefault(this)

/** 原版 `getUserAgent(appendString)`：系统 UA + 追加串 */
fun getUserAgent(systemUserAgent: String?, appendString: String? = null): String {
    val append = " ${appendString?.trim()}".takeIf { !appendString.isNullOrEmpty() }.orEmpty()
    val fallback =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/135.0.0.0 Mobile Safari/537.36"
    return "${systemUserAgent ?: fallback}$append"
}

/** 拼 cookie，空值自动跳过 */
fun getCookie(vararg cookies: Pair<String, () -> String?>): String {
    return cookies.map { it.first to it.second() }
        .filterNot { it.second.isNullOrEmpty() }
        .joinToString("; ") { "${it.first}:${it.second}" }
}

fun base64Encode(s: String): String {
    return android.util.Base64.encodeToString(
        s.toByteArray(Charsets.UTF_8),
        android.util.Base64.NO_WRAP
    )
}
