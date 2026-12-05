package cn.crux92.tiebasign.core.net.model

import com.google.gson.annotations.SerializedName

/** `/c/c/forum/msign` 批量签到响应 */
data class MSignBean(
    val ctime: Int = 0,
    @SerializedName("error_code")
    val errorCode: String? = null,
    val info: List<Info> = emptyList(),
    @SerializedName("is_timeout")
    val isTimeout: String = "0",
    val logid: Long = 0,
    @SerializedName("server_time")
    val serverTime: String = "",
    @SerializedName("show_dialog")
    val showDialog: String = "0",
    @SerializedName("sign_notice")
    val signNotice: String = "",
    val time: Int = 0,
) {
    data class Info(
        @SerializedName("cur_score")
        val curScore: String = "0",
        @SerializedName("forum_id")
        val forumId: String = "",
        @SerializedName("forum_name")
        val forumName: String = "",
        @SerializedName("is_filter")
        val isFilter: String = "0",
        @SerializedName("is_on")
        val isOn: String = "0",
        @SerializedName("sign_day_count")
        val signDayCount: String = "0",
        /** "1" = 该吧签到成功 */
        val signed: String = "0",
    )
}
