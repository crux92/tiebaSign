package cn.crux92.tiebasign.core.sign

import cn.crux92.tiebasign.core.net.exception.NotLoggedInException
import cn.crux92.tiebasign.core.net.exception.TiebaApiException
import cn.crux92.tiebasign.core.net.exception.TiebaException

/**
 * 登录态是否失效。
 *
 * 「失效」必须和「网络故障」「业务性失败」严格区分：
 *  - 网络超时、DNS 失败、服务端 5xx → **不**是失效，重试可能就好
 *  - `error_code` 指示未登录 / 凭证过期 → 是失效，必须让用户重新登录
 *  - 「这个吧今天已经签过了」→ 也不是失效，属于正常的业务结果
 *
 * 误判成失效会让用户在网络不好时被迫反复登录，所以这里对错误码采用白名单。
 */
object AuthFailure {

    /**
     * 贴吧返回的未登录 / 凭证失效错误码。
     *
     * 这几组值在不同版本、不同接口上出现过：
     *  - 2       : 未登录（最常见）
     *  - 4       : 参数校验失败（通常是 BDUSS 缺失导致的连锁）
     *  - 7       : 未登录（部分老接口）
     *  - 110     : 登录已失效
     *  - 1011    : 帐号未登录
     *  - 300001  : tbs 校验失败（等价于需要刷新/重登）
     *
     * 注意 **340006 不在此列**：它表示「今天已签」。
     * 之前误把它归入登录失效，导致签到一个已签的吧会触发「重新登录」横幅。
     */
    private val AUTH_ERROR_CODES = setOf(2, 4, 7, 110, 1011, 300001)

    /** 「已经签过」类业务提示，绝不能当作登录失效 */
    private val ALREADY_SIGNED_HINTS = listOf(
        "已经签过", "已经签到", "已签到", "重复签到",
    )

    /** 判断一个异常是否表示「需要用户重新登录」 */
    fun isAuthFailure(e: Throwable): Boolean {
        if (e is NotLoggedInException) return true

        val msg = e.message.orEmpty()

        // 「已签」优先排除：它在语义上与登录态无关
        if (ALREADY_SIGNED_HINTS.any { msg.contains(it) }) return false

        if (e is TiebaApiException) {
            return e.code in AUTH_ERROR_CODES || looksLikeAuthMessage(msg)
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
