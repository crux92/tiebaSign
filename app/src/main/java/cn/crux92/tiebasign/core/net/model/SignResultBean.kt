package cn.crux92.tiebasign.core.net.model

import com.google.gson.annotations.SerializedName

/** `/c/c/forum/sign` 单吧签到响应 */
data class SignResultBean(
    @SerializedName("user_info")
    val userInfo: UserInfo? = null,
    @SerializedName("error_code")
    val errorCode: String? = null,
    @SerializedName("error_msg")
    val errorMsg: String? = null,
    val time: Long? = null,
) {
    data class UserInfo(
        @SerializedName("user_id")
        val userId: String? = null,
        @SerializedName("is_sign_in")
        val isSignIn: String? = null,
        /** 连续签到天数（按吧维度）。2026-12-11 实测：签成功返回，160002 时没有 user_info */
        @SerializedName("cont_sign_num")
        val contSignNum: String? = null,
        /** 累计签到天数 */
        @SerializedName("total_sign_num")
        val totalSignNum: String? = null,
        @SerializedName("user_sign_rank")
        val userSignRank: String? = null,
        @SerializedName("sign_time")
        val signTime: String? = null,
        @SerializedName("sign_bonus_point")
        val signBonusPoint: String? = null,
        @SerializedName("level_name")
        val levelName: String? = null,
        @SerializedName("levelup_score")
        val levelUpScore: String? = null,
    )
}
