package com.anc.airgesture.inject

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Point
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.anc.airgesture.Cmd
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 指令路由：优先走 LSPosed（system_server 注入，无延迟），
 * 其次 root（su + input 命令），最后退到无障碍服务（无需 root）。
 */
object InjectRouter {

    private const val TAG = "AirGesture"

    const val MODE_UNKNOWN = 0
    const val MODE_HOOK = 1
    const val MODE_ROOT = 2
    const val MODE_A11Y = 3

    @Volatile
    var mode = MODE_UNKNOWN
        private set

    @Volatile
    var lastError: String? = null
        private set

    private val pongFlag = AtomicBoolean(false)
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var receiverRegistered = false

    fun init(context: Context) {
        if (receiverRegistered) return
        receiverRegistered = true
        ContextCompat.registerReceiver(
            context.applicationContext,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    pongFlag.set(true)
                }
            },
            IntentFilter(Cmd.PONG),
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    /** 探测模块是否在线，决定后续走 hook 还是 root */
    fun probe(context: Context, onResult: (Int) -> Unit = {}) {
        init(context)
        pongFlag.set(false)
        sendViaHook(context, Cmd.PING)
        handler.postDelayed({
            val result = if (pongFlag.get()) {
                MODE_HOOK
            } else if (hasRoot()) {
                MODE_ROOT
            } else if (com.anc.airgesture.a11y.InjectAccessibilityService.connected()) {
                MODE_A11Y
            } else {
                MODE_UNKNOWN
            }
            mode = result
            Log.i(TAG, "probe result=$result")
            onResult(result)
        }, 600)
    }

    /** 强制走 root（模块能用但想对比时，可在设置里调用） */
    fun forceRoot() {
        mode = MODE_ROOT
    }

    fun send(context: Context, kind: Int) {
        if (kind == Cmd.OFF) return
        when (mode) {
            MODE_HOOK -> sendViaHook(context, kind)
            MODE_ROOT -> executor.execute { runRoot(kind, context) }
            MODE_A11Y -> if (!sendViaA11y(kind)) executor.execute { runRoot(kind, context) }
            else -> {
                // 没探测过：先广播试一次，同时用 root / 无障碍兜底
                sendViaHook(context, kind)
                if (!sendViaA11y(kind)) {
                    executor.execute { runRoot(kind, context) }
                }
            }
        }
    }

    /** 无障碍通道：必须在主线程发手势 */
    private fun sendViaA11y(kind: Int): Boolean {
        if (!com.anc.airgesture.a11y.InjectAccessibilityService.connected()) return false
        handler.post {
            if (!com.anc.airgesture.a11y.InjectAccessibilityService.perform(kind)) {
                lastError = "无障碍服务未连接或被系统关闭"
            }
        }
        return true
    }

    fun sendViaHook(context: Context, kind: Int) {
        val intent = Intent(Cmd.ACTION)
            .putExtra(Cmd.EXTRA_KIND, kind)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        context.sendBroadcast(intent)
    }

    // ---------------- root 兜底 ----------------

    fun hasRoot(): Boolean {
        return try {
            val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out.contains("uid=0")
        } catch (t: Throwable) {
            Log.w(TAG, "hasRoot false: $t")
            false
        }
    }

    private fun runRoot(kind: Int, context: Context) {
        val cmd = buildCommand(kind, context) ?: return
        try {
            val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            val code = p.waitFor()
            if (code != 0) lastError = "root cmd exit=$code $out"
            Log.d(TAG, "root cmd [$cmd] exit=$code $out")
        } catch (t: Throwable) {
            lastError = t.toString()
            Log.w(TAG, "root exec failed", t)
        }
    }

    private fun buildCommand(kind: Int, context: Context): String? {
        val size = screenSize(context)
        val w = size.x
        val h = size.y
        val cx = w / 2
        val cy = h / 2
        return when (kind) {
            Cmd.SWIPE_UP -> "input swipe $cx ${(h * 0.62f).toInt()} $cx ${(h * 0.38f).toInt()} 180"
            Cmd.SWIPE_DOWN -> "input swipe $cx ${(h * 0.38f).toInt()} $cx ${(h * 0.62f).toInt()} 180"
            Cmd.SWIPE_LEFT -> "input swipe ${(w * 0.72f).toInt()} $cy ${(w * 0.28f).toInt()} $cy 180"
            Cmd.SWIPE_RIGHT -> "input swipe ${(w * 0.28f).toInt()} $cy ${(w * 0.72f).toInt()} $cy 180"
            Cmd.BACK -> "input keyevent 4"
            Cmd.HOME -> "input keyevent 3"
            Cmd.RECENTS -> "input keyevent 187"
            Cmd.VOL_UP -> "input keyevent 24"
            Cmd.VOL_DOWN -> "input keyevent 25"
            Cmd.PLAY_PAUSE -> "input keyevent 85"
            else -> null
        }
    }

    private fun screenSize(context: Context): Point {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val point = Point()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealSize(point)
        return point
    }

    fun modeText(): String = when (mode) {
        MODE_HOOK -> "LSPosed 注入（system_server）"
        MODE_ROOT -> "Root 直连（su + input）"
        MODE_A11Y -> "无障碍服务（免 root）"
        else -> "未确定"
    }
}