package com.anc.airgesture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * 手势触发时的悬浮提示。
 *
 * 为什么不用 Toast：Android 11+ 后台 Service 发的 Toast 会被系统直接吞掉，
 * 只有当前有可见界面的 App 才能弹。所以用 TYPE_APPLICATION_OVERLAY 自己画一个，
 * 需要「显示在其他应用上层」权限。
 */
object OverlayHint {

    private const val TAG = "AirGesture"
    private const val SHOW_MS = 650L
    private const val FADE_MS = 180L

    private val handler = Handler(Looper.getMainLooper())
    private var view: TextView? = null
    private var wm: WindowManager? = null
    private var attached = false
    private var hideTask: Runnable? = null

    fun canShow(context: Context): Boolean {
        return try {
            Settings.canDrawOverlays(context)
        } catch (t: Throwable) {
            false
        }
    }

    fun show(context: Context, text: String) {
        if (!canShow(context)) {
            Log.d(TAG, "overlay permission missing, skip hint: $text")
            return
        }
        handler.post { showInternal(context.applicationContext, text) }
    }

    @SuppressLint("InflateParams")
    private fun showInternal(context: Context, text: String) {
        try {
            if (wm == null) wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val manager = wm ?: return

            val tv = view ?: TextView(context).apply {
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                val pad = (14 * resources.displayMetrics.density).toInt()
                setPadding(pad, (pad * 0.6f).toInt(), pad, (pad * 0.6f).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 28 * resources.displayMetrics.density
                    setColor(Color.parseColor("#CC111111"))
                }
            }
            tv.text = text
            view = tv

            if (!attached) {
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    y = (140 * context.resources.displayMetrics.density).toInt()
                }
                manager.addView(tv, params)
                attached = true
            }

            tv.alpha = 1f
            hideTask?.let { handler.removeCallbacks(it) }
            val task = Runnable {
                view?.let { v -> v.animate().alpha(0f).setDuration(FADE_MS).start() }
            }
            hideTask = task
            handler.postDelayed(task, SHOW_MS)
        } catch (t: Throwable) {
            Log.w(TAG, "overlay show failed", t)
        }
    }

    /** 服务停止时清掉悬浮层 */
    fun release() {
        handler.post {
            try {
                if (attached) view?.let { wm?.removeView(it) }
            } catch (t: Throwable) {
                Log.w(TAG, "overlay release failed", t)
            }
            attached = false
            view = null
        }
    }
}