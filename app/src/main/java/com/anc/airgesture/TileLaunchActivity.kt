package com.anc.airgesture

import android.app.Activity
import android.os.Bundle

/**
 * 控制中心的「一次性中转页」，无界面，启动完立刻 finish。
 *
 * 为什么要有它：从 TileService 直接 startForegroundService 启动 foregroundServiceType=camera
 * 的服务，Android 14 起会被系统判为「后台启动摄像头前台服务」并拦截，服务起来就死。
 * 由一个前台 Activity 发起的启动不受这个限制。
 */
class TileLaunchActivity : Activity() {

    companion object {
        const val ACTION_TILE_START = "com.anc.airgesture.action.TILE_START"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == ACTION_TILE_START) {
            // 状态可能是脏的（服务被系统清掉过），先纠正，避免这次点击变成「关闭」
            if (Prefs.isEnabled(this) && !Controller.running) {
                Prefs.setEnabled(this, false)
            }
            if (!Prefs.isEnabled(this)) {
                Controller.start(this)
            }
        }
        finish()
    }
}