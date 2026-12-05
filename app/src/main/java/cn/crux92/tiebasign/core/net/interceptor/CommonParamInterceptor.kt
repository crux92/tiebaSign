package cn.crux92.tiebasign.core.net.interceptor

import cn.crux92.tiebasign.core.net.Header
import cn.crux92.tiebasign.core.net.Method
import cn.crux92.tiebasign.core.net.ParamExpression
import cn.crux92.tiebasign.core.net.addAllEncoded
import cn.crux92.tiebasign.core.net.containsEncodedName
import cn.crux92.tiebasign.core.net.forEachNonNull
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 注入公共参数（`BDUSS` / `_client_id` / `_client_version` / `_timestamp` / 设备信息等）。
 *
 * 与原项目同名拦截器等价，支持：
 *  - `force_param: query` 头：强制塞进 URL query 而非 body
 *  - `no_common_params: a,b` 头：跳过指定参数
 */
class CommonParamInterceptor(private val additionParams: List<ParamExpression>) : Interceptor {

    constructor(vararg additionParams: ParamExpression) : this(additionParams.toList())

    operator fun plus(other: CommonParamInterceptor): CommonParamInterceptor =
        CommonParamInterceptor(additionParams + other.additionParams)

    operator fun minus(name: String): CommonParamInterceptor =
        CommonParamInterceptor(additionParams.filter { it.first != name })

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var headers = request.headers
        var url = request.url
        val originalBody = request.body
        var newBody = originalBody

        var forceQuery = false
        headers[Header.FORCE_PARAM]?.let {
            if (it == Header.FORCE_PARAM_QUERY) forceQuery = true
            headers = headers.newBuilder().removeAll(Header.FORCE_PARAM).build()
        }

        val skip = mutableSetOf<String>()
        headers[Header.NO_COMMON_PARAMS]?.let {
            skip.addAll(it.split(",").map(String::trim).filter(String::isNotEmpty))
            headers = headers.newBuilder().removeAll(Header.NO_COMMON_PARAMS).build()
        }

        when {
            request.method == Method.GET || forceQuery -> {
                url = request.url.newBuilder().apply {
                    additionParams.forEachNonNull { name, value ->
                        if (request.url.queryParameter(name) == null && name !in skip) {
                            addQueryParameter(name, value)
                        }
                    }
                }.build()
            }

            originalBody == null || originalBody.contentLength() == 0L -> {
                newBody = FormBody.Builder().apply {
                    additionParams.forEachNonNull { name, value ->
                        if (name !in skip) add(name, value)
                    }
                }.build()
            }

            originalBody is FormBody -> {
                newBody = FormBody.Builder().addAllEncoded(originalBody).apply {
                    additionParams.forEachNonNull { name, value ->
                        if (!originalBody.containsEncodedName(name) && name !in skip) {
                            add(name, value)
                        }
                    }
                }.build()
            }

            else -> Unit
        }

        return chain.proceed(
            request.newBuilder().headers(headers).url(url).method(request.method, newBody).build()
        )
    }
}
