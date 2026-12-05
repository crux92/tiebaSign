package cn.crux92.tiebasign.core.net.model

import com.google.gson.annotations.SerializedName

/** `/c/s/login` 响应：换取 `tbs` 与用户基础信息 */
data class LoginBean(
    val anti: Anti? = null,
    val ctime: Int = 0,
    @SerializedName("error_code")
    val errorCode: String? = null,
    val logid: Long = 0,
    @SerializedName("server_time")
    val serverTime: String? = null,
    val time: Long = 0,
    val user: User? = null,
) {
    data class Anti(val tbs: String? = null)

    data class User(
        val id: String = "",
        val name: String = "",
        val portrait: String = "",
    )
}
