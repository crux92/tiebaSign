package cn.crux92.tiebasign.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import cn.crux92.tiebasign.core.sign.SignRunState

/**
 * 下拉通知栏快捷磁贴：点一下立即签到当前账号。
 *
 * 磁贴本身无状态 —— 签到是否成功由通知反馈，避免磁贴状态与真实进度不同步。
 * 但「已在签到中」这种拒绝必须让用户看到，否则点了没反应会以为坏了。
 */
class SignTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            // 有任务在跑时显示为激活态，给用户一个视觉反馈
            state = if (SignRunState.running.value) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "贴吧签到"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()

        if (SignRunState.running.value) {
            // 磁贴场景下用户看不到 App 内的 Snackbar，用 Toast
            Toast.makeText(this, "正在签到中，请等待当前任务完成", Toast.LENGTH_SHORT).show()
            return
        }

        val started = SignService.start(this)
        if (!started) {
            Toast.makeText(this, "正在签到中，请等待当前任务完成", Toast.LENGTH_SHORT).show()
        }
    }
}
