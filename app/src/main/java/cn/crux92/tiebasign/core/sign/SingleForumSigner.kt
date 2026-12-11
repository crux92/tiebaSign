package cn.crux92.tiebasign.core.sign

import cn.crux92.tiebasign.core.device.DeviceProfile
import cn.crux92.tiebasign.core.net.ClientVersion
import cn.crux92.tiebasign.core.net.NetModule
import cn.crux92.tiebasign.core.net.exception.TiebaApiException
import cn.crux92.tiebasign.core.net.getUserAgent
import cn.crux92.tiebasign.data.db.AccountEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 单个吧的签到。
 *
 * 详情页的「签到」按钮用它，而不是整轮引擎 —— 用户只想补签一个吧时，
 * 不该为此跑一遍 187 个吧的完整流程。
 *
 * 与 [SignEngine] 共用同一套接口和错误判定规则，但不涉及 msign 批量
 * （单个吧没有批量的意义），也不做分页与限速。
 */
class SingleForumSigner @Inject constructor() {

    /**
     * 签到单个吧。
     *
     * @return 本次签到的结果
     */
    suspend fun sign(
        account: AccountEntity,
        forumId: String,
        forumName: String,
    ): SingleSignResult = withContext(Dispatchers.IO) {
        val ua = getUserAgent(
            DeviceProfile.userAgent,
            "bdtb for Android ${ClientVersion.TIEBA_V11.version}",
        )

        // 每次都刷新 tbs：它 24 小时过期，详情页可能在任何时刻被打开。
        val login = try {
            NetModule.service.login(
                bdussToken = "${account.bduss}|null",
                sToken = account.sToken,
                userId = account.uid.takeIf { it.isNotBlank() },
                userAgent = ua,
            )
        } catch (e: Throwable) {
            return@withContext SingleSignResult.Failure(e.message ?: "登录态刷新失败")
        }

        val tbs = login.anti?.tbs.orEmpty()
        if (tbs.isBlank()) {
            return@withContext SingleSignResult.NeedRelogin
        }

        try {
            val bean = NetModule.service.sign(
                forumId = forumId,
                forumName = forumName,
                tbs = tbs,
                clientUserToken = account.uid,
                userAgent = ua,
            )

            val errCode = bean.errorCode?.toIntOrNull()
            if (errCode != null && errCode != 0) {
                val msg = bean.errorMsg?.takeIf { it.isNotBlank() } ?: "签到失败（$errCode）"
                // 「已经签过」不是错误，是正常结果
                if (ALREADY_SIGNED_HINTS.any { msg.contains(it) }) {
                    return@withContext SingleSignResult.AlreadySigned
                }
                return@withContext SingleSignResult.Failure(msg)
            }

            SingleSignResult.Success(
                bonusPoint = bean.userInfo?.signBonusPoint?.toIntOrNull(),
                contSignDays = bean.userInfo?.contSignNum?.toIntOrNull(),
            )
        } catch (e: TiebaApiException) {
            val msg = e.message.orEmpty()
            if (ALREADY_SIGNED_HINTS.any { msg.contains(it) }) {
                SingleSignResult.AlreadySigned
            } else {
                SingleSignResult.Failure(msg.ifBlank { "签到失败（${e.code}）" })
            }
        } catch (e: Throwable) {
            SingleSignResult.Failure(e.message ?: "网络异常")
        }
    }

    private companion object {
        /** 与 SignEngine 保持一致的「已签」判定 */
        val ALREADY_SIGNED_HINTS = listOf(
            "已经签过", "已经签到", "已签到", "重复签到",
        )
    }
}

/** 单吧签到的结果 */
sealed interface SingleSignResult {
    /**
     * @param bonusPoint 本次签到得到的经验
     * @param contSignDays 服务端返回的连续签到天数（`cont_sign_num`），解析不出为 null
     */
    data class Success(
        val bonusPoint: Int? = null,
        val contSignDays: Int? = null,
    ) : SingleSignResult

    data object AlreadySigned : SingleSignResult
    data object NeedRelogin : SingleSignResult
    data class Failure(val message: String) : SingleSignResult
}
