package cn.crux92.tiebasign.core.net.model

import com.google.gson.annotations.SerializedName

/** 所有贴吧 JSON 响应的错误外壳 */
data class CommonResponse(
    @SerializedName("error_code")
    val errorCode: Int? = null,
    @SerializedName("error_msg")
    val errorMsg: String? = null,
    @SerializedName("error")
    val error: String? = null,
    @SerializedName("usermsg")
    val userMsg: String? = null,
    @SerializedName("time")
    val time: Long? = null,
)
