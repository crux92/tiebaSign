package cn.crux92.tiebasign.core.net

import cn.crux92.tiebasign.core.net.model.ForumGuideBean
import cn.crux92.tiebasign.core.net.model.GetForumListBean
import cn.crux92.tiebasign.core.net.model.InitNickNameBean
import cn.crux92.tiebasign.core.net.model.LoginBean
import cn.crux92.tiebasign.core.net.model.MSignBean
import cn.crux92.tiebasign.core.net.model.SignResultBean
import cn.crux92.tiebasign.core.net.model.SyncBean
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.Headers
import retrofit2.http.POST

/**
 * 签到链路用到的全部接口，共 7 个。
 *
 * baseUrl 是 `http://c.tieba.baidu.com/`，明文 HTTP，不能改成 https —— 服务端按 Host 分流。
 *
 * 各接口的 `@Headers` 与原项目逐字对应，改动会导致 `error_code != 0`。
 *
 * 注意 [Header] 与 [Param] 是本包的常量对象；这里不能 `import retrofit2.http.Header`，
 * 否则同包声明优先，`Header.USER_AGENT` 会被解析成注解类，编译失败。
 * 因此 `@Header` 一律写全限定名 `@retrofit2.http.Header`。
 */
interface TiebaApiService {

    /**
     * 换取 `tbs`。
     *
     * `bdusstoken` 的格式必须是 `"{BDUSS}|null"`，只传裸 BDUSS 会返回 `error_code=2`（未登录）。
     */
    @Headers(
        "${Header.COOKIE}: ka=open",
        "${Header.DROP_HEADERS}: ${Header.CHARSET},${Header.CLIENT_TYPE}",
        "${Header.DROP_PARAMS}: ${Param.BDUSS}",
    )
    @POST("/c/s/login")
    @FormUrlEncoded
    suspend fun login(
        @Field("bdusstoken") bdussToken: String,
        @Field(Param.STOKEN) sToken: String,
        @Field("user_id") userId: String?,
        @Field("channel_id") channelId: String = "",
        @Field("channel_uid") channelUid: String = "",
        @Field("_client_version") clientVersion: String = ClientVersion.TIEBA_V11.version,
        @retrofit2.http.Header(Header.USER_AGENT) userAgent: String,
        @Field("authsid") authsid: String = "null",
    ): LoginBean

    /**
     * 拉取 `name_show`（昵称显示名）。
     *
     * 失败可以忽略，不影响签到，仅影响界面上显示的名字。
     */
    @Headers(
        "${Header.COOKIE}: ka=open",
        "${Header.DROP_HEADERS}: ${Header.CHARSET},${Header.CLIENT_TYPE}",
    )
    @POST("/c/s/initNickname")
    @FormUrlEncoded
    suspend fun initNickName(
        @Field(Param.BDUSS) bduss: String,
        @Field(Param.STOKEN) sToken: String,
        @Field("_client_version") clientVersion: String = ClientVersion.TIEBA_V11.version,
        @retrofit2.http.Header(Header.USER_AGENT) userAgent: String,
    ): InitNickNameBean

    /**
     * 关注吧列表（分页）。
     *
     * `call_from = 4` 是签到页使用的来源标识；`res_num = 50` 是单页上限。
     * 翻页靠响应里的 `like_forum_has_more`。
     */
    @Headers("${Header.FORCE_LOGIN}: ${Header.FORCE_LOGIN_TRUE}")
    @POST("/c/f/forum/forumGuide")
    @FormUrlEncoded
    suspend fun forumGuide(
        @Field("sort_type") sortType: Int? = 3,
        @Field("call_from") callFrom: Int? = 4,
        @Field("page_no") pageNo: Int = 0,
        @Field("res_num") resNum: Int = 50,
        @Field("top_forum_num") topForumNum: Int? = 0,
        @Field("tbs") tbs: String?,
        @Field(Param.STOKEN) sToken: String,
    ): ForumGuideBean

    /**
     * 取 msign 的门槛与上限：
     *  - `level`           允许批量签的最低吧等级
     *  - `msign_step_num`  一次 msign 最多签几个吧
     */
    @Headers(
        "${Header.FORCE_LOGIN}: ${Header.FORCE_LOGIN_TRUE}",
        "${Header.NO_COMMON_PARAMS}: ${Param.BDUSS}",
    )
    @POST("/c/f/forum/getforumlist")
    @FormUrlEncoded
    suspend fun getForumList(
        @Field(Param.BDUSS) bduss: String,
        @Field(Param.STOKEN) sToken: String,
        @Field("user_id") userId: String,
        @Field("_client_version") clientVersion: String = ClientVersion.TIEBA_V11.version,
        @retrofit2.http.Header(Header.USER_AGENT) userAgent: String,
    ): GetForumListBean

    /** 官方批量签到，一次提交逗号分隔的多个 forum_id */
    @Headers("${Header.FORCE_LOGIN}: ${Header.FORCE_LOGIN_TRUE}")
    @POST("/c/c/forum/msign")
    @FormUrlEncoded
    suspend fun mSign(
        @Field("forum_ids") forumIds: String,
        @Field("tbs") tbs: String,
        @Field("_client_version") clientVersion: String = ClientVersion.TIEBA_V11.version,
        @retrofit2.http.Header(Header.USER_AGENT) userAgent: String,
        @Field("authsid") authsid: String = "null",
        @Field(Param.STOKEN) sToken: String,
        @Field("user_id") userId: String,
    ): MSignBean

    /** 单吧签到 */
    @Headers(
        "${Header.FORCE_LOGIN}: ${Header.FORCE_LOGIN_TRUE}",
        "${Header.COOKIE}: ka=open",
        "${Header.DROP_HEADERS}: ${Header.CHARSET},${Header.CLIENT_TYPE}",
        "${Header.NO_COMMON_PARAMS}: ${Param.OAID}",
    )
    @POST("/c/c/forum/sign")
    @FormUrlEncoded
    suspend fun sign(
        @Field("fid") forumId: String,
        @Field("kw") forumName: String,
        @Field("tbs") tbs: String,
        @retrofit2.http.Header(Header.CLIENT_USER_TOKEN) clientUserToken: String?,
        @Field("_client_version") clientVersion: String = ClientVersion.TIEBA_V11.version,
        @retrofit2.http.Header(Header.USER_AGENT) userAgent: String,
    ): SignResultBean

    /**
     * `/c/s/sync`：换取 `client_id` / `sample_id`。
     *
     * 这两个值参与几乎所有接口的公共参数，缺失时服务端按「新设备」从宽处理，
     * 首次启动换一次后落盘复用即可。
     *
     * `md5` / `signmd5` / `versioncode` 是原版客户端上报的固定值，服务端不校验其语义，
     * 但缺失会改变风控画像，因此原样保留。
     */
    @Headers(
        "${Header.DROP_HEADERS}: ${Header.CHARSET},${Header.CLIENT_TYPE}",
        "${Header.NO_COMMON_PARAMS}: ${Param.OAID},mac,_phone_imei,android_id,swan_game_ver,sdk_ver",
    )
    @POST("/c/s/sync")
    @FormUrlEncoded
    suspend fun sync(
        @Field(Param.CLIENT_ID) clientId: String?,
        @Field("_phone_screen") phoneScreen: String,
        @Field("board") board: String,
        @Field("brand") brand: String,
        @Field("cam") cam: String,
        @Field("di_diordna") androidIdReversed: String,
        @Field("iemi") imeiReversed: String,
        @Field("incremental") incremental: String,
        @Field("scr_dip") scrDip: String,
        @Field("scr_h") scrH: String,
        @Field("scr_w") scrW: String,
        @Field(Param.STOKEN) sToken: String?,
        @retrofit2.http.Header(Header.COOKIE) cookie: String,
        @Field("_msg_status") msgStatus: String = "1",
        @Field("_pic_quality") picQuality: String = "0",
        @Field("md5") md5: String = "F86F4C238491AB3BEBFA33AC42C1582B",
        @Field("signmd5") signmd5: String = "225172691",
        @Field("package") packageName: String = "com.baidu.tieba",
        @Field("versioncode") versionCode: String = "202965248",
        @Field("running_abi") runningAbi: Int = 64,
        @Field("support_abi") supportAbi: Int = 64,
    ): SyncBean
}
