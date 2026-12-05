package cn.crux92.tiebasign.core.net.exception

/** 贴吧业务异常基类 */
open class TiebaException(message: String) : Exception(message) {
    open val code: Int get() = -1
}

class TiebaApiException(
    override val code: Int,
    message: String,
) : TiebaException(message)

class NotLoggedInException : TiebaException("尚未登录") {
    override val code: Int get() = 11
}

class NetworkException(message: String = "网络连接失败") : TiebaException(message) {
    override val code: Int get() = 10
}

class ParseException(message: String = "数据解析失败") : TiebaException(message) {
    override val code: Int get() = -2
}
