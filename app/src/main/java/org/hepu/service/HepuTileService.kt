package org.hepu.service

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * 通知栏快捷开关：点一下打开赫普设置中心。
 *
 * 系统不允许应用自己往通知栏放磁贴——用户需在「下拉通知栏 → 编辑/添加磁贴」里手动添加「赫普服务」。
 * 本服务只声明 QS_TILE 意图过滤器与 BIND_QUICK_SETTINGS_TILE 权限（系统要求），无需任何额外权限。
 */
class HepuTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.label = getString(R.string.app_name)
        tile.icon = Icon.createWithResource(this, R.mipmap.ic_launcher)
        tile.state = Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = "设置中心"
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, SettingsCenterActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (isLocked) {
            // 锁屏状态下系统要求先解锁再启动界面
            unlockAndRun { openCenter(intent) }
        } else {
            openCenter(intent)
        }
    }

    /**
     * Android 14（API 34）起，targetSdk 34 的应用调用 startActivityAndCollapse(Intent) 会抛
     * UnsupportedOperationException，必须改传 PendingIntent；更低版本仍用 Intent 重载。
     */
    private fun openCenter(intent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}