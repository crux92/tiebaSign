package cn.crux92.tiebasign.core.net.interceptor

import cn.crux92.tiebasign.core.net.Header
import cn.crux92.tiebasign.core.net.exception.NotLoggedInException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 处理 `force_login` 标记：未登录时直接抛 [NotLoggedInException]，不发请求。
 *
 * 是否登录由外部 [isLoggedIn] 提供（独立 app 里是"当前账号 BDUSS 是否非空"）。
 */
class ForceLoginInterceptor(private val isLoggedIn: () -> Boolean) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val raw = request.headers[Header.FORCE_LOGIN]
        val headers = if (raw != null) {
            request.headers.newBuilder().removeAll(Header.FORCE_LOGIN).build()
        } else {
            request.headers
        }

        if (raw == Header.FORCE_LOGIN_TRUE && !isLoggedIn()) {
            throw NotLoggedInException()
        }

        return chain.proceed(request.newBuilder().headers(headers).build())
    }
}
