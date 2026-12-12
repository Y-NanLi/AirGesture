package com.anc.airgesture.gesture

import com.anc.airgesture.Cmd
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 方向滑动判定（纯逻辑，可单元测试）。
 *
 * 输入是手掌中心在「正向竖屏图像」里的归一化坐标（0~1，y 向下）。
 * 判定规则：手掌张开时记录起点，位移超过阈值 → 按主轴方向出一次指令，
 * 然后进入冷却，避免一次挥手连发多条。
 */
class SwipeTracker(
    var threshold: Float = 0.12f,
    private val maxDurationMs: Long = 600L,
    private val cooldownMs: Long = 650L,
    var mirrorX: Boolean = true,
) {
    private var armed = false
    private var startX = 0f
    private var startY = 0f
    private var startTime = 0L
    private var lockedUntil = 0L

    fun reset() {
        armed = false
    }

    fun onSample(px: Float, py: Float, now: Long, openPalm: Boolean): Int? {
        if (!openPalm) {
            // 手型不对（握拳、只伸一根手指）就作废，防止误触
            armed = false
            return null
        }
        if (now < lockedUntil) return null

        if (!armed) {
            armed = true
            startX = px
            startY = py
            startTime = now
            return null
        }

        // 停留太久，重新起算起点，避免一次缓慢移动被当成滑动
        if (now - startTime > maxDurationMs) {
            startX = px
            startY = py
            startTime = now
            return null
        }

        val rawDx = px - startX
        val dx = if (mirrorX) -rawDx else rawDx
        val dy = py - startY
        if (hypot(dx.toDouble(), dy.toDouble()) < threshold) return null

        armed = false
        lockedUntil = now + cooldownMs
        return if (abs(dx) > abs(dy)) {
            if (dx > 0) Cmd.SWIPE_RIGHT else Cmd.SWIPE_LEFT
        } else {
            if (dy > 0) Cmd.SWIPE_DOWN else Cmd.SWIPE_UP
        }
    }
}