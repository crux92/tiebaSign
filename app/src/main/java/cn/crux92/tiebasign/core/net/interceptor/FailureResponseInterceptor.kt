package cn.crux92.tiebasign.core.net.interceptor

import cn.crux92.tiebasign.core.net.TiebaFailureMarker
import com.google.gson.JsonParser
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * 识别响应体里的业务错误码，写进响应头，**绝不抛异常**。
 *
 * ## 为什么不能抛（这是线上崩溃的根因）
 *
 * 崩溃栈（R8 映射还原后）：
 *
 * ```
 * FATAL EXCEPTION: OkHttpClient Dispatcher
 * TiebaApiException: 亲，你之前已经签过了
 *   at FailureResponseInterceptor.intercept
 *   at DropInterceptor / CommonHeaderInterceptor
 *   at okhttp3.internal.connection.RealCall
 * ```
 *
 * Retrofit 的 `suspend` 接口在 OkHttp 回调线程完成请求。若此时协程已被取消
 * （用户退出、前台服务被回收、上游 withContext 结束），`resumeWithException`
 * 找不到接收者，异常直接交给 `Thread.uncaughtExceptionHandler` —— 进程崩溃。
 * 调用方的 `try/catch` 接不住，因为根本不在同一调用栈。
 *
 * 改成写响应头后，异常只能在调用方 `await()` 处产生，一定能被捕获。
 *
 * ## 为什么不用 Gson 解析成 CommonResponse
 *
 * 各接口的 `error_code` 类型不一致：`SignResultBean` / `MSignBean` / `LoginBean`
 * 是 String，`ForumGuideBean` 是 Int。用固定类型反序列化会在某些接口上失败，
 * 导致错误标记漏判。这里用 `JsonParser` 读原始 JSON，兼容两种类型。
 */
object FailureResponseInterceptor : Interceptor {

    private val mediaType = "application/json; charset=utf-8".toMediaType()

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (!response.isSuccessful) return response

        val body = response.body ?: return response
        if (body.contentLength() == 0L) return response

        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8

        // 一次性读全文；后续用同一份文本重建，避免 source 被消费后读空。
        val rawText = runCatching {
            val source = body.source()
            source.request(Long.MAX_VALUE)
            source.buffer.clone().readString(charset)
        }.getOrNull() ?: return response

        val builder = response.newBuilder()
            .body(rawText.toByteArray(charset).toResponseBody(mediaType))

        // 兼容 error_code 为数字或字符串两种形态
        val parsed = runCatching {
            JsonParser.parseString(rawText).takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull()

        if (parsed != null) {
            val codeText = parsed.get("error_code")?.let { el ->
                if (el.isJsonPrimitive) el.asJsonPrimitive.asString else null
            }
            val code = codeText?.trim()?.toIntOrNull()

            if (code != null && code != 0) {
                val message = parsed.get("error_msg")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: parsed.get("error")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: parsed.get("usermsg")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: "接口返回错误 $code"

                // HTTP 头只能是 ASCII：中文消息（如「亲，你之前已经签过了」）
                // 直接塞进 header 会抛 IllegalArgumentException（Unexpected char 0x4eb2），
                // 且同样发生在 OkHttp 线程上导致崩溃。这里做 URL 编码。
                builder.header(TiebaFailureMarker.HEADER_CODE, code.toString())
                builder.header(TiebaFailureMarker.HEADER_MSG, urlEncode(message))
            }
        }

        return builder.build()
    }

    /**
     * HTTP 头值必须是 ASCII。
     *
     * 用 `URLEncoder` 而不是 Base64：编码后仍可读，日志排查方便。
     * 调用方通过 [TiebaFailureMarker.toException] 解码还原。
     */
    private fun urlEncode(text: String): String =
        runCatching { java.net.URLEncoder.encode(text, "UTF-8") }.getOrDefault("unknown")
}
