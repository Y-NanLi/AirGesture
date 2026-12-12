package com.anc.airgesture.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Point
import android.media.AudioManager
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.anc.airgesture.Cmd

/**
 * 无 root 时的注入通道：用无障碍服务模拟滑动、系统按键和音量调节。
 *
 * 不读取窗口内容（canRetrieveWindowContent=false），只具备「执行手势」和
 * 「全局动作」两项能力，权限提示会比全功能无障碍轻一些。
 */
class InjectAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var current: InjectAccessibilityService? = null

        /** 服务是否已连上（用户在设置里开过无障碍且系统没杀掉） */
        fun connected(): Boolean = current != null

        /** 由 InjectRouter 调用，返回是否成功发出事件 */
        fun perform(kind: Int): Boolean {
            val svc = current ?: return false
            return svc.dispatch(kind)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    private fun dispatch(kind: Int): Boolean = try {
        val size = screenSize()
        when (kind) {
            Cmd.SWIPE_UP -> swipe(size, size.x / 2, (size.y * 0.65f).toInt(), size.x / 2, (size.y * 0.35f).toInt())
            Cmd.SWIPE_DOWN -> swipe(size, size.x / 2, (size.y * 0.35f).toInt(), size.x / 2, (size.y * 0.65f).toInt())
            Cmd.SWIPE_LEFT -> swipe(size, (size.x * 0.75f).toInt(), size.y / 2, (size.x * 0.25f).toInt(), size.y / 2)
            Cmd.SWIPE_RIGHT -> swipe(size, (size.x * 0.25f).toInt(), size.y / 2, (size.x * 0.75f).toInt(), size.y / 2)
            Cmd.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            Cmd.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            Cmd.RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            Cmd.VOL_UP -> adjustVolume(AudioManager.ADJUST_RAISE)
            Cmd.VOL_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER)
            Cmd.PLAY_PAUSE -> mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            else -> false
        }
    } catch (t: Throwable) {
        false
    }

    private fun swipe(size: Point, x1: Int, y1: Int, x2: Int, y2: Int): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 180L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun adjustVolume(direction: Int): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return false
        am.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
        return true
    }

    private fun mediaKey(code: Int): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return false
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return true
    }

    private fun screenSize(): Point {
        val wm = getSystemService(WindowManager::class.java)
        val point = Point()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealSize(point)
        if (point.x <= 0 || point.y <= 0) {
            val dm = resources.displayMetrics
            point.set(dm.widthPixels, dm.heightPixels)
        }
        return point
    }
}