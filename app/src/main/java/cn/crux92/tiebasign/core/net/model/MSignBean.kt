package cn.crux92.tiebasign.core.net.model

import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.lang.reflect.Type

/**
 * `/c/c/forum/msign` 批量签到响应。
 *
 * ## `info` 有两种形态，必须兼容
 *
 * - 成功：`"info": [{"forum_id":"...","signed":"1"}, ...]`
 * - 失败（限速 / 风控 / 无可用吧）：`"info": ""` —— **字符串**
 *
 * 直接把字段声明成 `List<Info>` 时，Gson 遇到字符串会抛 `JsonSyntaxException`。
 * 异常被调用方的 `runCatching { batchSign(...) }.getOrNull()` 吞掉，表现为
 * 「批量签静默什么都没做」，而且日志里一点痕迹都没有。
 * 用 [MSignInfoAdapter] 把非数组形态一律归一成「没有条目」。
 *
 * ## 限速只看 `error.errno`，`error_code` 是骗人的
 *
 * 高峰期服务端真实返回（2026-12-10 实测）：
 *
 * ```json
 * {"info":"", "error":{"errno":"340011","errmsg":"",
 *  "usermsg":"你签得太快了，先看看贴子再来签吧:)"}, "error_code":"0"}
 * ```
 *
 * 顶层 `error_code` 仍然是 `"0"`，所以任何只看 `errorCode` 的判断都会漏掉限速，
 * 把「被限速」当成「批量签没签到任何吧」，然后默默回落到 187 个吧逐个请求。
 */
data class MSignBean(
    val ctime: Int = 0,
    @SerializedName("error_code")
    val errorCode: String? = null,
    @SerializedName("info")
    @JsonAdapter(MSignInfoAdapter::class)
    val info: List<Info> = emptyList(),
    /** 嵌套错误对象。限速、风控的真实原因在这里 */
    val error: Error? = null,
    @SerializedName("is_timeout")
    val isTimeout: String = "0",
    val logid: Long = 0,
    @SerializedName("server_time")
    val serverTime: String = "",
    @SerializedName("show_dialog")
    val showDialog: String = "0",
    @SerializedName("sign_notice")
    val signNotice: String = "",
    @SerializedName("timeout_notice")
    val timeoutNotice: String = "",
    val time: Int = 0,
) {
    data class Error(
        val errno: String = "",
        val errmsg: String = "",
        val usermsg: String = "",
    )

    data class Info(
        @SerializedName("cur_score")
        val curScore: String = "0",
        @SerializedName("forum_id")
        val forumId: String = "",
        @SerializedName("forum_name")
        val forumName: String = "",
        @SerializedName("is_filter")
        val isFilter: String = "0",
        @SerializedName("is_on")
        val isOn: String = "0",
        @SerializedName("sign_day_count")
        val signDayCount: String = "0",
        /** "1" = 该吧签到成功 */
        val signed: String = "0",
    )
}

/**
 * 把 `info` 的两种形态（数组 / 空字符串）统一成列表。
 *
 * 非数组一律返回空列表 —— 调用方据此判断「这批一个都没签成」，
 * 真实的失败原因由 [MSignBean.error] 提供。
 */
class MSignInfoAdapter : JsonDeserializer<List<MSignBean.Info>> {

    override fun deserialize(
        json: JsonElement?,
        typeOfT: Type?,
        context: JsonDeserializationContext?,
    ): List<MSignBean.Info> {
        if (json == null || !json.isJsonArray) return emptyList()
        val ctx = context ?: return emptyList()
        return json.asJsonArray.mapNotNull { element ->
            runCatching {
                ctx.deserialize<MSignBean.Info>(element, MSignBean.Info::class.java)
            }.getOrNull()
        }
    }
}
