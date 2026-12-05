package cn.crux92.tiebasign.core.net.interceptor

import com.google.gson.Gson
import cn.crux92.tiebasign.core.net.exception.TiebaApiException
import cn.crux92.tiebasign.core.net.model.CommonResponse
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 提前解析响应体里的 `error_code`，非 0 直接抛 [TiebaApiException]。
 *
 * 贴吧接口在 HTTP 200 下用 body 里的 `error_code` 表达业务错误，Retrofit 不会自动识别，
 * 所以必须在拦截器层拦掉。**这是签到"失败跳过"能拿到错误码的前提。**
 */
object FailureResponseInterceptor : Interceptor {

    private val gson = Gson()

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val body = response.body
        if (!response.isSuccessful || body == null || body.contentLength() == 0L) {
            return response
        }

        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8

        val peek = runCatching {
            val source = body.source()
            source.request(Long.MAX_VALUE)
            val clone = source.buffer.clone()
            val text = clone.readString(charset)
            gson.fromJson(text, CommonResponse::class.java)
        }.getOrNull() ?: return response

        val errorCode = peek.errorCode
        if (errorCode != null && errorCode != 0) {
            throw TiebaApiException(errorCode, peek.errorMsg ?: peek.error ?: "接口返回错误 $errorCode")
        }

        return response
    }
}
