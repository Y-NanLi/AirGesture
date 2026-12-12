package com.anc.airgesture.gesture

/**
 * 手掌翻转判定：手背朝向镜头 ↔ 手心朝向镜头。
 *
 * 关键点本身不带「正反面」信息，但可以用手性的几何关系判断：
 * 取食指根(5)→小指根(17) 的向量 v1，和手腕(0)→中指根(9) 的向量 v2，
 * 叉积符号会在手心/手背朝向时翻转，且与手掌在画面里的旋转、位置无关。
 *
 * 左右手的符号相反，所以不做硬编码：第一次稳定识别到的姿态直接当作「手心」，
 * 之后只看相对符号。真判反了，用设置里的「翻转方向相反」纠正。
 */
class FlipDetector(
    private val stableMs: Long = 150L,
    private val cooldownMs: Long = 800L,
    private val crossThreshold: Float = 0.0004f,
) {
    enum class Side { UNKNOWN, PALM, BACK }

    /** 手心/手背的基准极性，0 表示还没校准 */
    private var polarity = 0f
    private var side = Side.UNKNOWN
    private var pendingSide = Side.UNKNOWN
    private var pendingSince = 0L
    private var lastFlipAt = 0L
    private var invert = false

    fun setInvert(v: Boolean) {
        invert = v
        reset()
    }

    fun reset() {
        side = Side.UNKNOWN
        pendingSide = Side.UNKNOWN
        pendingSince = 0L
    }

    /**
     * @return FLIP_TO_PALM / FLIP_TO_BACK，没翻转返回 0
     */
    fun onSample(sideRaw: Side, now: Long): Int {
        if (sideRaw == Side.UNKNOWN) {
            pendingSide = Side.UNKNOWN
            return 0
        }
        if (sideRaw != pendingSide) {
            pendingSide = sideRaw
            pendingSince = now
            return 0
        }
        if (now - pendingSince < stableMs) return 0
        if (sideRaw == side) return 0

        val previous = side
        side = sideRaw
        if (previous == Side.UNKNOWN) return 0
        if (now < lastFlipAt + cooldownMs) return 0
        lastFlipAt = now
        return if (sideRaw == Side.PALM) FLIP_TO_PALM else FLIP_TO_BACK
    }

    /** 由关键点算出当前是手心还是手背；侧掌/边界时返回 UNKNOWN */
    fun sideOf(landmarks: List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>): Side {
        val v1x = landmarks[5].x() - landmarks[17].x()
        val v1y = landmarks[5].y() - landmarks[17].y()
        val v2x = landmarks[9].x() - landmarks[0].x()
        val v2y = landmarks[9].y() - landmarks[0].y()
        val cross = v1x * v2y - v1y * v2x
        if (kotlin.math.abs(cross) < crossThreshold) return Side.UNKNOWN

        if (polarity == 0f) {
            // 第一次稳定识别，把当前姿态记为「手心」
            polarity = if (cross > 0f) 1f else -1f
        }
        val isPalm = (cross > 0f) == (polarity > 0f)
        val palm = if (invert) !isPalm else isPalm
        return if (palm) Side.PALM else Side.BACK
    }

    companion object {
        const val FLIP_TO_PALM = 1
        const val FLIP_TO_BACK = -1
    }
}