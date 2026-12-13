package com.anc.airgesture

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * 控制中心快捷开关（TileService）。
 * 红米 HyperOS：下拉控制中心 → 编辑 → 在开关列表里找到「隔空手势」拖进面板。
 *
 * 开启走 [TileLaunchActivity] 中转（绕开 Android 14+ 对后台启动摄像头前台服务的拦截），
 * 关闭直接 stopService，没有限制。
 */
class GestureTileService : TileService() {

    companion object {
        private const val TAG = "AirGesture"
        private const val REQ_LAUNCH = 100
    }

    private var stateReceiver: BroadcastReceiver? = null

    override fun onStartListening() {
        super.onStartListening()
        registerStateReceiver()
        // 进程被杀过：Prefs 可能残留 true 但服务已经不在，纠正为真实状态
        if (Prefs.isEnabled(this) && !Controller.running && !Controller.starting) {
            Prefs.setEnabled(this, false)
        }
        render()
    }

    override fun onStopListening() {
        unregisterStateReceiver()
        super.onStopListening()
    }

    override fun onDestroy() {
        unregisterStateReceiver()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (Prefs.isEnabled(this) || Controller.starting) {
            Controller.stop(this)
            render()
            return
        }
        // 借前台 Activity 启动服务，绕开后台上限
        val intent = Intent(this, TileLaunchActivity::class.java)
            .setAction(TileLaunchActivity.ACTION_TILE_START)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            this, REQ_LAUNCH, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "startActivityAndCollapse failed, fallback to direct start", t)
            Controller.start(this)
        }
        // 乐观显示：服务 4 秒内没起来会自动回滚熄灭
        render(optimistic = true)
    }

    private fun registerStateReceiver() {
        if (stateReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                render()
            }
        }
        ContextCompat.registerReceiver(
            this, receiver, IntentFilter(Controller.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        stateReceiver = receiver
    }

    private fun unregisterStateReceiver() {
        stateReceiver?.let { runCatching { unregisterReceiver(it) } }
        stateReceiver = null
    }

    private fun render(optimistic: Boolean = false) {
        val tile = qsTile ?: return
        val on = optimistic || Prefs.isEnabled(this)
        tile.label = getString(R.string.app_name)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        // setToggleable 是 @SystemApi，公开 SDK 里没有。传 false：
        // 不让系统自己抢着改状态，状态完全由这里控制，避免「系统点亮 → 我们又改回来」的闪烁。
        runCatching {
            Tile::class.java
                .getMethod("setToggleable", Boolean::class.javaPrimitiveType)
                .invoke(tile, false)
        }
        tile.updateTile()
    }
}