package cn.crux92.tiebasign.core.net.model

import com.google.gson.annotations.SerializedName

/** `/c/s/initNickname` 响应：拿 `name_show`（签到接口里的 `name_show` 参数） */
data class InitNickNameBean(
    val ctime: Int = 0,
    @SerializedName("error_code")
    val errorCode: String? = null,
    val logid: Long = 0,
    @SerializedName("server_time")
    val serverTime: String? = null,
    @SerializedName("user_info")
    val userInfo: UserInfo? = null,
) {
    data class UserInfo(
        @SerializedName("name_show")
        val nameShow: String = "",
        @SerializedName("tieba_uid")
        val tiebaUid: String = "",
        @SerializedName("user_name")
        val userName: String = "",
        @SerializedName("user_nickname")
        val userNickname: String = "",
    )
}
