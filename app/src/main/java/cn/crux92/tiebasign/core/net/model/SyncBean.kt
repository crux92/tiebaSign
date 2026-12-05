package cn.crux92.tiebasign.core.net.model

import com.google.gson.annotations.SerializedName

/** `/c/s/sync` 响应：只需 `client_id` 与 `sample_id`，两者会进后续所有请求的公共参数 */
data class SyncBean(
    val client: Client? = null,
    @SerializedName("wl_config")
    val wlConfig: WlConfig? = null,
) {
    data class Client(
        @SerializedName("client_id")
        val clientId: String = "",
    )

    data class WlConfig(
        @SerializedName("sample_id")
        val sampleId: String = "",
    )
}
