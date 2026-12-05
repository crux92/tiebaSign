package cn.crux92.tiebasign.ui.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat

/**
 * 通知权限状态。
 *
 * 分两层，缺一不可：
 *  1. `POST_NOTIFICATIONS` 运行时权限（Android 13+）
 *  2. 系统通知总开关（用户在设置里关掉时权限还是 granted，但通知不会显示）
 */
enum class NotificationPermissionState {
    /** 可以正常发通知 */
    GRANTED,

    /** 还没申请过，可以弹系统对话框 */
    NOT_REQUESTED,

    /** 权限被拒（含"不再询问"），只能引导去设置 */
    DENIED,

    /** 权限有但用户在系统设置里关掉了通知开关 */
    DISABLED_IN_SYSTEM,
}

@Composable
fun rememberNotificationPermission(): NotificationPermission {
    val context = LocalContext.current
    var state by remember { mutableStateOf(checkNotificationPermission(context)) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        // 无论结果如何都重算一次：系统可能给出"仅这次允许"等中间态
        state = checkNotificationPermission(context)
    }

    return remember(state, launcher) {
        NotificationPermission(
            state = state,
            request = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    // 13 以下没有运行时权限，直接看系统开关
                    state = checkNotificationPermission(context)
                }
            },
            refresh = { state = checkNotificationPermission(context) },
        )
    }
}

class NotificationPermission(
    val state: NotificationPermissionState,
    val request: () -> Unit,
    val refresh: () -> Unit,
) {
    /** 需要提示用户去处理（显示横幅） */
    val needsAttention: Boolean
        get() = state != NotificationPermissionState.GRANTED
}

fun checkNotificationPermission(context: Context): NotificationPermissionState {
    // 系统通知总开关关掉时，权限有没有都发不出来
    val enabled = NotificationManagerCompat.from(context).areNotificationsEnabled()

    val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

    return when {
        runtimeGranted && enabled -> NotificationPermissionState.GRANTED
        runtimeGranted && !enabled -> NotificationPermissionState.DISABLED_IN_SYSTEM
        // 权限没给：区分"从没申请过"和"拒过"，决定是弹框还是引导
        shouldShowRationale(context) -> NotificationPermissionState.DENIED
        else -> NotificationPermissionState.NOT_REQUESTED
    }
}

private fun shouldShowRationale(context: Context): Boolean {
    val activity = context as? androidx.activity.ComponentActivity ?: return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        false
    }
}
