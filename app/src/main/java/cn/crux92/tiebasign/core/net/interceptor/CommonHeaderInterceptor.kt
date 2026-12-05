package cn.crux92.tiebasign.core.net.interceptor

import cn.crux92.tiebasign.core.net.ParamExpression
import cn.crux92.tiebasign.core.net.forEachNonNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 静态/动态请求头注入。
 *
 * 只做 `set`，不清理任何内部标记头 —— `force_login` / `no_common_params` / `drop_headers`
 * 这类标记由后续拦截器各自消费，提前删除会让它们失效。
 */
class CommonHeaderInterceptor(private val headers: List<ParamExpression>) : Interceptor {

    constructor(vararg headers: ParamExpression) : this(headers.toList())

    operator fun plus(other: CommonHeaderInterceptor): CommonHeaderInterceptor =
        CommonHeaderInterceptor(this.headers + other.headers)

    override fun intercept(chain: Interceptor.Chain): Response {
        val builder = chain.request().headers.newBuilder()
        headers.forEachNonNull { name, value -> builder.set(name, value) }
        val request = chain.request().newBuilder().headers(builder.build()).build()
        return chain.proceed(request)
    }
}
