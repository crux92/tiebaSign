package cn.crux92.tiebasign.core.net.model

import com.google.gson.annotations.SerializedName

/**
 * `/c/f/forum/getforumlist` 响应，只关心两个字段：
 *  - `level`：允许使用官方批量签（msign）的最低等级门槛
 *  - `msign_step_num`：一次 msign 最多能签多少个吧
 */
data class GetForumListBean(
    @SerializedName("error_code")
    val errorCode: String = "0",
    val level: String = "0",
    @SerializedName("msign_step_num")
    val msignStepNum: String = "0",
    @SerializedName("sign_max_num")
    val signMaxNum: String = "0",
    val time: Int = 0,
)
