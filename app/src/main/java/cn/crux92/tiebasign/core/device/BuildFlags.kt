package cn.crux92.tiebasign.core.device

import android.os.Build

/**
 * `Build` 静态字段的间接封装。
 *
 * 直接写 `Build.MODEL` 在 Kotlin 里没问题，但散落各处不好替换（测试/降级）。
 * 集中到一处，也顺手处理 `null` 字段。
 */
object BuildFlags {
    val brand: String get() = Build.BRAND.orEmpty()
    val model: String get() = Build.MODEL.orEmpty()
    val sdkInt: Int get() = Build.VERSION.SDK_INT
    val incremental: String get() = Build.VERSION.INCREMENTAL.orEmpty()
    val board: String get() = Build.BOARD.orEmpty()
}
