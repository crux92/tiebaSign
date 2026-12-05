package cn.crux92.tiebasign.core.net

import cn.crux92.tiebasign.core.net.exception.TiebaApiException
import java.net.URLDecoder

/**
 * 业务错误在响应头里的标记位。
 *
 * [cn.crux92.tiebasign.core.net.interceptor.FailureResponseInterceptor] 不再抛异常，
 * 而是把 `error_code` / `error_msg` 写进这两个头。拦截器里不抛异常是为了避免
 * 异常从 OkHttp 回调线程逃逸导致进程崩溃（见该拦截器的注释）。
 *
 * 消息经过 URL 编码：HTTP 头只允许 ASCII，中文错误文案（如「亲，你之前已经签过了」）
 * 直接写入会抛 `IllegalArgumentException: Unexpected char`。
 */
object TiebaFailureMarker {

    /** 响应头名，前缀避免与服务端头冲突 */
    const val HEADER_CODE = "X-Tieba-Error-Code"
    const val HEADER_MSG = "X-Tieba-Error-Msg"

    /** 该响应是否携带业务错误 */
    fun isFailure(response: okhttp3.Response): Boolean =
        response.header(HEADER_CODE) != null

    /** 从响应里还原出错误码；无错误时返回 null */
    fun errorCodeOf(response: okhttp3.Response): Int? =
        response.header(HEADER_CODE)?.toIntOrNull()

    /** 从响应里还原出错误消息（已 URL 解码） */
    fun errorMessageOf(response: okhttp3.Response): String? =
        response.header(HEADER_MSG)?.let { raw ->
            runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        }

    /** 把响应头里的错误还原成异常，供调用方在自己的协程里抛出 */
    fun toException(response: okhttp3.Response): TiebaApiException {
        val code = errorCodeOf(response) ?: -1
        val msg = errorMessageOf(response) ?: "接口返回错误 $code"
        return TiebaApiException(code, msg)
    }
}
