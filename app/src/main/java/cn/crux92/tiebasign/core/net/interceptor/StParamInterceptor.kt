package cn.crux92.tiebasign.core.net.interceptor

import cn.crux92.tiebasign.core.net.Header
import cn.crux92.tiebasign.core.net.Method
import cn.crux92.tiebasign.core.net.addAllEncoded
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.roundToInt

/**
 * 注入 `st*` 系列参数（`stErrorNums` / `stMethod` / `stMode` / `stTimesNum` / `stTime` / `stSize`）。
 *
 * 原项目用这组伪随机值模拟客户端上报的"统计信息"，服务端不校验其语义，
 * 但缺失会改变风控画像。100~120 之间时不带任何 st 参数，其余情况带上。
 */
class StParamInterceptor(private val method: Boolean = false) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var headers = request.headers
        var url = request.url
        var body = request.body

        var addStParam = true
        headers[Header.NO_ST_PARAMS]?.let {
            headers = headers.newBuilder().removeAll(Header.NO_ST_PARAMS).build()
            addStParam = it != Header.NO_ST_PARAMS_TRUE
        }
        if (!addStParam) {
            return chain.proceed(request.newBuilder().headers(headers).build())
        }

        var forceQuery = false
        headers[Header.FORCE_PARAM]?.let {
            if (it == Header.FORCE_PARAM_QUERY) forceQuery = true
            headers = headers.newBuilder().removeAll(Header.FORCE_PARAM).build()
        }

        val num = ThreadLocalRandom.current().nextInt(100, 850)
        var stErrorNums = "0"
        var stMethod: String? = null
        var stMode: String? = null
        var stTimesNum: String? = null
        var stTime: String? = null
        var stSize: String? = null

        if (num !in 100..120) {
            stErrorNums = "1"
            stMethod = if (method) "2" else "1"
            stMode = "1"
            stTimesNum = "1"
            stTime = num.toString()
            stSize = ((Math.random() * 8 + 0.4) * num).roundToInt().toString()
        }

        val pairs = arrayOf(
            "stErrorNums" to stErrorNums,
            "stMethod" to stMethod,
            "stMode" to stMode,
            "stTimesNum" to stTimesNum,
            "stTime" to stTime,
            "stSize" to stSize,
        )

        when {
            request.method == Method.GET || forceQuery -> {
                url = request.url.newBuilder().apply {
                    pairs.forEach { (n, v) -> if (v != null) addQueryParameter(n, v) }
                }.build()
            }

            body == null || body.contentLength() == 0L -> {
                body = FormBody.Builder().apply {
                    pairs.forEach { (n, v) -> if (v != null) add(n, v) }
                }.build()
            }

            body is FormBody -> {
                body = FormBody.Builder().addAllEncoded(body).apply {
                    pairs.forEach { (n, v) -> if (v != null) add(n, v) }
                }.build()
            }

            else -> Unit
        }

        return chain.proceed(
            request.newBuilder().headers(headers).url(url).method(request.method, body).build()
        )
    }
}
