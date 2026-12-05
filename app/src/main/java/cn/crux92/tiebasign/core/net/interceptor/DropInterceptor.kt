package cn.crux92.tiebasign.core.net.interceptor

import cn.crux92.tiebasign.core.net.Header
import cn.crux92.tiebasign.core.net.Method
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 按 `drop_params` / `drop_headers` 标记剔除指定参数与请求头。
 *
 * `/c/c/forum/sign` 这类接口要求去掉 `Charset` / `client_type` 头，
 * 不去会读到 `error_code=4`（参数校验失败）。
 */
object DropInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var headers = request.headers
        var url = request.url
        var body = request.body

        headers[Header.DROP_HEADERS]?.let { raw ->
            headers = headers.newBuilder().apply {
                removeAll(Header.DROP_HEADERS)
                raw.split(",").map(String::trim).filter(String::isNotEmpty)
                    .forEach { removeAll(it) }
            }.build()
        }

        headers[Header.DROP_PARAMS]?.let { raw ->
            headers = headers.newBuilder().removeAll(Header.DROP_PARAMS).build()
            val drop = raw.split(",").map(String::trim).filter(String::isNotEmpty)

            if (request.method == Method.GET) {
                url = request.url.newBuilder().apply {
                    drop.forEach { removeAllQueryParameters(it) }
                }.build()
            } else {
                val formBody = body as? FormBody
                if (formBody != null) {
                    val builder = FormBody.Builder()
                    for (i in 0 until formBody.size) {
                        val name = formBody.name(i)
                        if (name !in drop) builder.add(name, formBody.value(i))
                    }
                    body = builder.build()
                }
            }
        }

        return chain.proceed(
            request.newBuilder().headers(headers).url(url).method(request.method, body).build()
        )
    }
}
