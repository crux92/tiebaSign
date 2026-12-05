package cn.crux92.tiebasign.core.sign

import cn.crux92.tiebasign.core.net.exception.NotLoggedInException
import cn.crux92.tiebasign.core.net.exception.TiebaApiException
import cn.crux92.tiebasign.core.net.exception.TiebaException

/**
 * 登录态是否失效。
 *
 * 「失效」必须和「网络故障」严格区分：
 *  - 网络超时、DNS 失败、服务端 5xx → **不**是失效，重试可能就好
 *  - `error_code` 指示未登录/凭证过期 → 是失效，必须让用户重新登录
 *
 * 误判成失效会让用户在网络不好时被迫反复登录，所以这里对错误码采用白名单而非黑名单。
 */
object AuthFailure {

    /**
     * 贴吧返回的未登录/凭证失效错误码。
     *
     * 这几组值在不同版本/不同接口上出现过，全部覆盖：
     *  - 2       : 未登录（最常见）
     *  - 4       : 参数校验失败（通常是 BDUSS 缺失导致的连锁）
     *  - 7       : 未登录（部分老接口）
     *  - 110     : 登录已失效
     *  - 1011    : 帐号未登录
     *  - 340006  : 部分接口的鉴权失败
     *  - 300001  : tbs 校验失败（等价于需要刷新/重登）
     */
    private val AUTH_ERROR_CODES = setOf(2, 4, 7, 110, 1011, 340006, 300001)

    /** 判断一个异常是否表示「需要用户重新登录」 */
    fun isAuthFailure(e: Throwable): Boolean {
        if (e is NotLoggedInException) return true

        if (e is TiebaApiException) {
            return e.code in AUTH_ERROR_CODES || e.message.orEmpty().let(::looksLikeAuthMessage)
        }

        // 只有明确的业务异常才看文案，网络异常一律不算
        if (e is TiebaException) return false

        return false
    }

    /** 兜底：部分接口只给中文提示，不给错误码 */
    private fun looksLikeAuthMessage(msg: String): Boolean {
        val keywords = listOf(
            "未登录", "请先登录", "登录已失效", "登录失败",
            "重新登录", "账号异常", "帐号异常",
        )
        return keywords.any { msg.contains(it) }
    }
}
