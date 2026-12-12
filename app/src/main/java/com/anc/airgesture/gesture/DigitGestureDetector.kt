package com.anc.airgesture.gesture

/**
 * 数字手势状态机：先张开手掌「上膛」，手掌消失或超时就自动退回待机。
 *
 * 待命窗口内比 1（只伸食指）或 2（食指+中指）各触发一次；
 * 离开该姿态后才会再次触发，防止一个动作连续刷屏。
 */
class DigitGestureDetector(
    private val armStableMs: Long = 250L,
    private val poseStableMs: Long = 220L,
    private val cooldownMs: Long = 700L,
    private val holdMs: Long = 7000L,
    private val lostResetMs: Long = 1200L,
) {
    enum class Pose { NONE, PALM, ONE, TWO, THREE, FOUR }

    var armed = false
        private set

    private var armStart = 0L
    private var armUntil = 0L
    private var lastSeen = 0L
    private var pose = Pose.NONE
    private var pending = Pose.NONE
    private var pendingSince = 0L
    private var lastFireAt = 0L

    fun reset() {
        armed = false
        armStart = 0L
        armUntil = 0L
        lastSeen = 0L
        pose = Pose.NONE
        pending = Pose.NONE
        pendingSince = 0L
    }

    /**
     * @return 位标志：FLAG_READY / FLAG_ONE / FLAG_TWO 的组合，没有事件返回 0
     */
    fun onSample(poseRaw: Pose, now: Long): Int {
        if (poseRaw == Pose.NONE) {
            // 手不见了：短时间内允许下一帧继续，超过 lostResetMs 彻底重置
            if (lastSeen != 0L && now - lastSeen > lostResetMs) reset()
            pending = Pose.NONE
            return 0
        }
        lastSeen = now

        if (poseRaw != pending) {
            pending = poseRaw
            pendingSince = now
            return 0
        }
        if (now - pendingSince < poseStableMs) return 0

        var flags = 0

        // 张开手掌 → 进入待命
        if (poseRaw == Pose.PALM) {
            pose = Pose.PALM
            if (!armed) {
                if (armStart != pendingSince) armStart = pendingSince
                if (now - armStart >= armStableMs) {
                    armed = true
                    armUntil = now + holdMs
                    flags = FLAG_READY
                }
            } else {
                armUntil = now + holdMs // 手掌一直举着就续命
            }
            return flags
        }

        if (!armed) {
            pose = poseRaw
            return 0
        }
        if (now > armUntil) {
            reset()
            return 0
        }
        if (poseRaw == pose) return 0
        if (now < lastFireAt + cooldownMs) return 0

        pose = poseRaw
        lastFireAt = now
        armUntil = now + holdMs
        flags = when (poseRaw) {
            Pose.ONE -> FLAG_ONE
            Pose.TWO -> FLAG_TWO
            Pose.THREE -> FLAG_THREE
            Pose.FOUR -> FLAG_FOUR
            else -> 0
        }
        return flags
    }

    companion object {
        const val FLAG_READY = 1
        const val FLAG_ONE = 2
        const val FLAG_TWO = 4
        const val FLAG_THREE = 8
        const val FLAG_FOUR = 16
    }
}