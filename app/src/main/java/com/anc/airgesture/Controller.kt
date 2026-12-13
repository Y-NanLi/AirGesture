package com.anc.airgesture

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.anc.airgesture.service.GestureService

/**
 * 启动 / 停止手势服务，App、快捷开关共用。
 *
 * 关键点：从控制中心（TileService）直接 startForegroundService 启动「camera」类型的
 * 前台服务，在 Android 14+ 会被判定为「后台启动摄像头前台服务」而拦掉，表现就是
 * 图标亮一下就灭、服务根本没起来。所以 Tile 点击走 [TileLaunchActivity] 中转，
 * 由前台 Activity 发起启动。
 */
object Controller {

    private const val TAG = "AirGesture"
    const val ACTION_STATE_CHANGED = "com.anc.airgesture.STATE_CHANGED"

    /** 服务是否真的活着（GestureService 维护，同进程内共享） */
    @Volatile
    var running: Boolean = false
        private set

    /** 刚发起启动、还没收到服务回调的过渡期，避免被 Tile 误判为「已停止」 */
    @Volatile
    var starting: Boolean = false
        private set

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    /** 启动失败回滚：4 秒内服务没起来就把状态改回去、把图标熄灭 */
    private val rollback = Runnable {
        starting = false
        val ctx = appContext
        if (ctx != null && !running && Prefs.isEnabled(ctx)) {
            Log.w(TAG, "service did not start within 4s, rollback")
            Prefs.setEnabled(ctx, false)
            notifyTile(ctx)
        }
    }

    fun start(context: Context) {
        appContext = context.applicationContext
        Prefs.setEnabled(context, true)
        starting = true
        notifyTile(context)
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, GestureService::class.java)
            )
        } catch (t: Throwable) {
            Log.w(TAG, "startForegroundService failed", t)
            starting = false
            Prefs.setEnabled(context, false)
            notifyTile(context)
            return
        }
        handler.removeCallbacks(rollback)
        handler.postDelayed(rollback, 4000)
    }

    fun stop(context: Context) {
        appContext = context.applicationContext
        starting = false
        handler.removeCallbacks(rollback)
        Prefs.setEnabled(context, false)
        context.stopService(Intent(context, GestureService::class.java))
        notifyTile(context)
    }

    fun toggle(context: Context): Boolean {
        val next = !Prefs.isEnabled(context)
        if (next) start(context) else stop(context)
        return next
    }

    /** 服务侧回调：真正起来了 */
    internal fun onServiceStarted(context: Context) {
        running = true
        starting = false
        handler.removeCallbacks(rollback)
        Prefs.setEnabled(context, true)
        notifyTile(context)
    }

    /** 服务侧回调：已经停止 */
    internal fun onServiceStopped(context: Context) {
        running = false
        starting = false
        handler.removeCallbacks(rollback)
        Prefs.setEnabled(context, false)
        notifyTile(context)
    }

    /** 通知控制中心刷新状态（面板收起再开时系统也会自己刷） */
    private fun notifyTile(context: Context) {
        runCatching {
            context.sendBroadcast(
                Intent(ACTION_STATE_CHANGED).setPackage(context.packageName)
            )
        }
    }
}