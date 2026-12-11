package cn.crux92.tiebasign.core.sign

import cn.crux92.tiebasign.data.db.SignRecordEntity
import cn.crux92.tiebasign.data.db.SignStatus

/** 单个吧的签到目标 */
data class ForumTarget(
    val forumId: String,
    val forumName: String,
    val level: Int,
    /** 服务端标记今天已签（`is_sign == 1`） */
    val alreadySigned: Boolean,
    /** 吧头像 URL，`forumGuide` 的 `avatar` 字段 */
    val avatar: String = "",
    /** 成员数 */
    val memberCount: Int = 0,
    /** 主题数 */
    val threadNum: Int = 0,
    /** 等级名，如「日以继日」 */
    val levelName: String = "",
    /**
     * 连续签到天数，来自服务端，**不做本地推算**。
     *
     * `forumGuide` 没有这个字段，所以拉列表时恒为 [UNKNOWN_DAYS]；
     * 真实的连续天数只在签到响应里出现（`msign` 的 `sign_day_count` /
     * `sign` 的 `cont_sign_num`），由 [cn.crux92.tiebasign.core.sign.SignEngine]
     * 在签成功后回填。
     */
    val contSignDays: Int = UNKNOWN_DAYS,
) {
    companion object {
        /** 尚未拿到服务端的连续天数。不能用 0 —— 0 天是合法值（漏签清零） */
        const val UNKNOWN_DAYS = -1
    }
}

/** 签到过程中的实时回调，服务层用它驱动通知 */
interface SignProgress {

    /** 准备完成，拿到本轮待签总数 */
    fun onStart(userName: String, total: Int) {}

    /** 即将签某个吧（index 从 0 开始） */
    fun onForumStart(index: Int, total: Int, forumName: String) {}

    /** 某个吧处理完毕（成功或失败） */
    fun onForumDone(index: Int, total: Int, record: SignRecordEntity) {}

    /** 全部结束 */
    fun onFinish(summary: SignSummary) {}
}

/**
 * 一次签到的最终统计，直接对应「成功 N 个吧，失败 M 个吧」。
 */
data class SignSummary(
    val uid: String = "",
    val userName: String = "",
    /** 本次涉及的总数（成功 + 失败 + 已签） */
    val total: Int = 0,
    val success: Int = 0,
    val failed: Int = 0,
    /** 服务端说今天已签的，既不算成功也不算失败 */
    val alreadySigned: Int = 0,
    /** 整体异常终止（如登录态失效 / 拉列表失败），此时 failed 不完整 */
    val aborted: Boolean = false,
    /**
     * 终止原因是「登录态失效」。
     *
     * 与 [aborted] 分开：aborted 包含网络故障，而本字段只在确实需要用户重新登录时为 true。
     * 界面据此显示红点提醒，网络问题则不该骚扰用户。
     */
    val needRelogin: Boolean = false,
    val message: String? = null,
    /** 逐吧明细，供调用方落库 */
    val records: List<SignRecordEntity> = emptyList(),
    /**
     * 本次拉到的完整关注吧列表，供调用方存快照。
     *
     * 与 [records] 的区别：records 只有「本轮真正处理过的吧」，
     * 而 forums 是用户关注的全部吧 —— 首页列表要展示后者。
     */
    val forums: List<ForumTarget> = emptyList(),
    val dayKey: String = "",
    val startedAt: Long = 0L,
) {
    /** 通知标题用的短描述 */
    fun shortText(): String = buildString {
        append("成功 ").append(success).append(" 个吧")
        if (failed > 0) append("，失败 ").append(failed).append(" 个吧")
        if (alreadySigned > 0) append("，今日已签 ").append(alreadySigned).append(" 个吧")
    }

    /** 通知正文：失败时列出前几个失败的吧名 */
    fun detailText(limit: Int = 5): String {
        if (aborted) return message ?: "签到异常终止"
        val failedNames = records
            .filter { it.status == SignStatus.FAILED }
            .map { it.forumName }
        return when {
            failedNames.isEmpty() -> "全部签到成功"
            else -> buildString {
                append("失败：")
                append(failedNames.take(limit).joinToString("、"))
                if (failedNames.size > limit) append(" 等 ").append(failedNames.size).append(" 个")
            }
        }
    }
}
