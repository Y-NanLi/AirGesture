package com.anc.airgesture.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Point
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import com.anc.airgesture.Cmd
import de.robv.android.xposed.XposedBridge
import kotlin.math.roundToInt

/**
 * 运行在 system_server 里：接收 App 的指令 → 合成输入事件注入系统输入管线。
 *
 * 为什么放在 system_server：系统 uid 本身就持有 INJECT_EVENTS 权限，
 * 而且是银行类 App / FLAG_SECURE 页面也不拦的唯一位置（无障碍注入会被拦）。
 *
 * 注意：全部逻辑必须包在 try/catch 里，这里崩了就是 system_server 崩，手机会软重启。
 */
object SystemInjector {

    private const val TAG = "AirGesture"

    /** InputManager.INJECT_INPUT_EVENT_MODE_ASYNC */
    private const val MODE_ASYNC = 0

    @Volatile
    private var installed = false

    @Synchronized
    fun install(context: Context) {
        if (installed) return
        installed = true

        val app = context.applicationContext ?: context

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val kind = intent?.getIntExtra(Cmd.EXTRA_KIND, -1) ?: -1
                if (kind == Cmd.PING) {
                    (c ?: app).sendBroadcast(
                        Intent(Cmd.PONG).addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    )
                    return
                }
                perform(app, kind)
            }
        }

        val filter = IntentFilter(Cmd.ACTION)
        try {
            // Android 13+ 动态注册必须声明导出标记
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } catch (t: Throwable) {
            try {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(receiver, filter)
            } catch (e: Throwable) {
                XposedBridge.log("[$TAG] register receiver failed: $e")
                installed = false
                return
            }
        }
        XposedBridge.log("[$TAG] injector installed in system_server")
    }

    private fun perform(context: Context, kind: Int) {
        val start = SystemClock.uptimeMillis()
        try {
            when (kind) {
                Cmd.BACK -> injectKey(KeyEvent.KEYCODE_BACK)
                Cmd.HOME -> injectKey(KeyEvent.KEYCODE_HOME)
                Cmd.RECENTS -> injectKey(KeyEvent.KEYCODE_APP_SWITCH)
                Cmd.VOL_UP -> injectKey(KeyEvent.KEYCODE_VOLUME_UP)
                Cmd.VOL_DOWN -> injectKey(KeyEvent.KEYCODE_VOLUME_DOWN)
                Cmd.PLAY_PAUSE -> injectKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                Cmd.SWIPE_UP, Cmd.SWIPE_DOWN, Cmd.SWIPE_LEFT, Cmd.SWIPE_RIGHT ->
                    injectSwipe(context, kind)
                else -> Log.w(TAG, "unknown cmd $kind")
            }
            Log.d(TAG, "cmd ${Cmd.nameOf(kind)} done in ${SystemClock.uptimeMillis() - start}ms")
        } catch (t: Throwable) {
            XposedBridge.log("[$TAG] perform ${Cmd.nameOf(kind)} failed: $t")
        }
    }

    // ---------------- 滑动 ----------------

    private fun injectSwipe(context: Context, kind: Int) {
        val size = screenSize(context)
        val w = size.x.toFloat()
        val h = size.y.toFloat()
        val cx = w / 2f
        val cy = h / 2f

        val x1: Float
        val y1: Float
        val x2: Float
        val y2: Float
        when (kind) {
            Cmd.SWIPE_UP -> {
                x1 = cx; y1 = cy + h * 0.12f; x2 = cx; y2 = cy - h * 0.12f
            }
            Cmd.SWIPE_DOWN -> {
                x1 = cx; y1 = cy - h * 0.12f; x2 = cx; y2 = cy + h * 0.12f
            }
            Cmd.SWIPE_LEFT -> {
                x1 = cx + w * 0.18f; y1 = cy; x2 = cx - w * 0.18f; y2 = cy
            }
            else -> {
                x1 = cx - w * 0.18f; y1 = cy; x2 = cx + w * 0.18f; y2 = cy
            }
        }
        injectDrag(x1, y1, x2, y2, 180L)
    }

    /**
     * 合成一次拖拽。
     * 不要 recycle：异步注入时事件还在队列里，提前回收可能被系统读到野指针。
     */
    private fun injectDrag(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        val downTime = SystemClock.uptimeMillis()
        val steps = 12

        inject(touchEvent(downTime, downTime, MotionEvent.ACTION_DOWN, x1, y1))

        for (i in 1 until steps) {
            val f = i.toFloat() / steps
            val t = downTime + (durationMs * f).roundToInt()
            val x = x1 + (x2 - x1) * f
            val y = y1 + (y2 - y1) * f
            inject(touchEvent(downTime, t, MotionEvent.ACTION_MOVE, x, y))
        }

        inject(touchEvent(downTime, downTime + durationMs, MotionEvent.ACTION_UP, x2, y2))
    }

    private fun touchEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float,
    ): MotionEvent {
        // 用最简单的公开重载，source / displayId 再反射补上（system_server 有隐藏 API 豁免）
        val event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        setSource(event, InputDevice.SOURCE_TOUCHSCREEN)
        runCatching {
            MotionEvent::class.java
                .getMethod("setDisplayId", Int::class.javaPrimitiveType)
                .invoke(event, Display.DEFAULT_DISPLAY)
        }
        return event
    }

    // ---------------- 按键 ----------------

    private fun injectKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
        val up = KeyEvent(now, now + 30, KeyEvent.ACTION_UP, keyCode, 0)
        setSource(down, InputDevice.SOURCE_KEYBOARD)
        setSource(up, InputDevice.SOURCE_KEYBOARD)
        inject(down)
        inject(up)
    }

    private fun setSource(event: InputEvent, source: Int) {
        try {
            InputEvent::class.java
                .getMethod("setSource", Int::class.javaPrimitiveType)
                .invoke(event, source)
        } catch (t: Throwable) {
            // system_server 有隐藏 API 豁免，正常不会失败；失败也不影响按键分发
        }
    }

    // ---------------- 注入 ----------------

    private fun inject(event: InputEvent): Boolean {
        // Android 14+ 用 InputManagerGlobal；老版本用 InputManager
        if (tryInject("android.hardware.input.InputManagerGlobal", event)) return true
        if (tryInject("android.hardware.input.InputManager", event)) return true
        XposedBridge.log("[$TAG] inject failed: no injector available")
        return false
    }

    private fun tryInject(className: String, event: InputEvent): Boolean {
        return try {
            val cls = Class.forName(className)
            val instance = cls.getMethod("getInstance").invoke(null) ?: return false
            val method = cls.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType
            )
            method.invoke(instance, event, MODE_ASYNC)
            true
        } catch (t: Throwable) {
            false
        }
    }

    // ---------------- 屏幕尺寸 ----------------

    private fun screenSize(context: Context): Point {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val point = Point()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealSize(point)
        return point
    }
}