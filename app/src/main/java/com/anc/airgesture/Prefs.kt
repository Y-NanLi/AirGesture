package com.anc.airgesture

import android.content.Context

/**
 * 极简配置存储。全部键值都在 airgesture.xml 里，改错了清数据即可。
 */
object Prefs {
    private const val FILE = "airgesture"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_THRESHOLD = "threshold"
    private const val KEY_MIRROR = "mirror"
    private const val KEY_HINT = "show_hint"
    private const val KEY_LOW_POWER = "low_power"
    private const val KEY_FLIP_MODE = "flip_mode"
    private const val KEY_MODE = "gesture_mode"
    private const val KEY_FLIP_INVERT = "flip_invert"
    private const val KEY_FLIP_STABLE = "flip_stable"

    /** 识别方式 */
    const val MODE_TRANSLATION = 0  // 张开手掌平移滑动
    const val MODE_FLIP = 1         // 原地翻手背/手心
    const val MODE_DIGIT = 2        // 先张开手掌待命，再比 1 / 2

    /** 每个手势可独立绑定的动作 */
    object Gesture {
        const val UP = "g_up"
        const val DOWN = "g_down"
        const val LEFT = "g_left"
        const val RIGHT = "g_right"
        const val FIST = "g_fist"
        const val FLIP_PALM = "g_flip_palm"
        const val FLIP_BACK = "g_flip_back"
        const val DIGIT_1 = "g_digit_1"
        const val DIGIT_2 = "g_digit_2"
        const val DIGIT_3 = "g_digit_3"
        const val DIGIT_4 = "g_digit_4"

        /** 默认只开上滑、下滑（刷视频/翻页最常用），其余默认关闭 */
        val DEFAULTS = mapOf(
            UP to Cmd.SWIPE_UP,
            DOWN to Cmd.SWIPE_DOWN,
            LEFT to Cmd.OFF,
            RIGHT to Cmd.OFF,
            FIST to Cmd.OFF,
            FLIP_PALM to Cmd.SWIPE_UP,
            FLIP_BACK to Cmd.SWIPE_DOWN,
            DIGIT_1 to Cmd.SWIPE_DOWN,
            DIGIT_2 to Cmd.SWIPE_UP,
            DIGIT_3 to Cmd.VOL_DOWN,
            DIGIT_4 to Cmd.VOL_UP,
        )

        /** 界面上展示顺序与名称 */
        val ROWS = listOf(
            UP to "张开手掌 · 上滑",
            DOWN to "张开手掌 · 下滑",
            LEFT to "张开手掌 · 左滑",
            RIGHT to "张开手掌 · 右滑",
            FIST to "握拳 · 保持",
            FLIP_PALM to "手背翻成手心（掌心朝上翻）",
            FLIP_BACK to "手心翻成手背（掌心朝下翻）",
            DIGIT_1 to "比「1」（食指）",
            DIGIT_2 to "比「2」（食指+中指）",
            DIGIT_3 to "比「3」（食指+中指+无名指）",
            DIGIT_4 to "比「4」（四指，拇指扣住）",
        )

        /** 每种识别方式各自对应哪几条绑定，界面只显示这几条 */
        val ROWS_BY_MODE = mapOf(
            MODE_TRANSLATION to listOf(UP, DOWN, LEFT, RIGHT, FIST),
            MODE_FLIP to listOf(FLIP_PALM, FLIP_BACK),
            MODE_DIGIT to listOf(DIGIT_1, DIGIT_2, DIGIT_3, DIGIT_4),
        )
    }

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        sp(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** 手掌在画面里移动多少（归一化距离）算一次滑动，越小越灵敏 */
    fun threshold(context: Context): Float =
        sp(context).getFloat(KEY_THRESHOLD, 0.12f)

    fun setThreshold(context: Context, v: Float) {
        sp(context).edit().putFloat(KEY_THRESHOLD, v).apply()
    }

    /**
     * 前置摄像头的分析帧没有做镜像：用户手往自己右边动时，画面里的 x 是减小的。
     * 所以默认翻转 x。若发现左右方向相反，把这里改成 false。
     */
    fun mirrorX(context: Context): Boolean =
        sp(context).getBoolean(KEY_MIRROR, true)

    fun setMirrorX(context: Context, v: Boolean) {
        sp(context).edit().putBoolean(KEY_MIRROR, v).apply()
    }

    fun action(context: Context, gestureKey: String): Int =
        sp(context).getInt(gestureKey, Gesture.DEFAULTS[gestureKey] ?: Cmd.OFF)

    fun setAction(context: Context, gestureKey: String, action: Int) {
        sp(context).edit().putInt(gestureKey, action).apply()
    }

    /** 手势触发时是否在屏幕上飘一条提示 */
    fun showHint(context: Context): Boolean =
        sp(context).getBoolean(KEY_HINT, true)

    fun setShowHint(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_HINT, on).apply()
    }

    /**
     * 低功耗：画面里没手时把相机 AE 帧率压到 5fps，看到手再升速；
     * 熄屏自动暂停相机（这条不受开关影响）。
     */
    fun lowPower(context: Context): Boolean =
        sp(context).getBoolean(KEY_LOW_POWER, true)

    fun setLowPower(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_LOW_POWER, on).apply()
    }

    /**
     * 识别方式：false = 位移滑动（手要平移）；true = 手掌翻转（原地翻手背/手心）。
     * 默认位移滑动，因为它对摆放姿势更宽容。
     */
    fun flipMode(context: Context): Boolean = mode(context) == MODE_FLIP

    fun setFlipMode(context: Context, on: Boolean) {
        setMode(context, if (on) MODE_FLIP else MODE_TRANSLATION)
    }

    fun mode(context: Context): Int {
        val sp = sp(context)
        // 兼容 1.1.0 的布尔开关
        if (sp.contains(KEY_MODE)) return sp.getInt(KEY_MODE, MODE_TRANSLATION)
        return if (sp.getBoolean(KEY_FLIP_MODE, false)) MODE_FLIP else MODE_TRANSLATION
    }

    fun setMode(context: Context, m: Int) {
        sp(context).edit().putInt(KEY_MODE, m).putBoolean(KEY_FLIP_MODE, m == MODE_FLIP).apply()
    }

    /** 判反了就用它翻转手心/手背的基准 */
    fun flipInvert(context: Context): Boolean =
        sp(context).getBoolean(KEY_FLIP_INVERT, false)

    fun setFlipInvert(context: Context, on: Boolean) {
        sp(context).edit().putBoolean(KEY_FLIP_INVERT, on).apply()
    }

    /** 新姿态要稳定多久才认作一次翻转，越大越不容易误触 */
    fun flipStableMs(context: Context): Long =
        sp(context).getLong(KEY_FLIP_STABLE, 150L)

    fun setFlipStableMs(context: Context, v: Long) {
        sp(context).edit().putLong(KEY_FLIP_STABLE, v).apply()
    }
}