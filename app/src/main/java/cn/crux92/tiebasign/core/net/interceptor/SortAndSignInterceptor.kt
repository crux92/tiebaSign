package cn.crux92.tiebasign.core.net.interceptor

import cn.crux92.tiebasign.core.net.Param
import cn.crux92.tiebasign.core.net.containsEncodedName
import cn.crux92.tiebasign.core.net.sortedEncodedRaw
import cn.crux92.tiebasign.core.net.sortedRaw
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.Response
import java.security.MessageDigest

/**
 * 排序参数并追加 `sign`。
 *
 * 算法与原项目 `SortAndSignInterceptor` 保持一致：
 *   1. 取 FormBody 全部 `name=value`，按**编码后**的 `name=value` 字典序排序
 *   2. 用空字符串拼接（无 `&` 分隔）
 *   3. 末尾拼 `appSecret`，整体 MD5，作为 `sign` 字段追加
 *
 * 必须跑在 CommonParamInterceptor 之后：依赖 `_client_version` 是否存在作为触发条件。
 */
class SortAndSignInterceptor(private val appSecret: String) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val body = request.body

        if (body !is FormBody ||
            !body.containsEncodedName(Param.CLIENT_VERSION) ||
            body.containsEncodedName(Param.SIGN)
        ) {
            return chain.proceed(request)
        }

        val newBody = FormBody.Builder().apply {
            body.sortedEncodedRaw().split('&').forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx >= 0) {
                    addEncoded(pair.substring(0, idx), pair.substring(idx + 1))
                }
            }
            addEncoded(Param.SIGN, md5Hex(body.sortedRaw(false) + appSecret))
        }.build()

        return chain.proceed(request.newBuilder().method(request.method, newBody).build())
    }
}

internal fun md5Hex(input: String): String {
    return runCatching {
        MessageDigest.getInstance("MD5")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }.getOrDefault(input)
}
