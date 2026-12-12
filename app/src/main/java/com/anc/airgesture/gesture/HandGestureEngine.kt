package com.anc.airgesture.gesture

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.anc.airgesture.Cmd
import com.anc.airgesture.Prefs
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark

/**
 * 把 CameraX 的分析帧喂给 MediaPipe HandLandmarker，
 * 再用关键点判断「张开手掌的方向滑动」「手掌翻转」「数字手势」。
 */
class HandGestureEngine(
    private val context: Context,
    private val onCommand: (Int) -> Unit,
    private val onHint: (String) -> Unit = {},
    /** 每帧看到手就回调一次，用来把相机从闲置帧率拉到全速 */
    private val onHandSeen: () -> Unit = {},
) {
    companion object {
        private const val TAG = "AirGesture"
        private const val FIST_HOLD_MS = 700L
        private const val FIST_COOLDOWN_MS = 900L
    }

    private var landmarker: HandLandmarker? = null
    private var lastTimestamp = 0L

    private val tracker = SwipeTracker(
        threshold = Prefs.threshold(context),
        mirrorX = Prefs.mirrorX(context),
    )

    /** 识别方式：位移滑动 / 手掌翻转 / 数字手势 */
    private val mode = Prefs.mode(context)

    private val flipDetector = FlipDetector(
        stableMs = Prefs.flipStableMs(context),
    ).apply { setInvert(Prefs.flipInvert(context)) }

    private val digitDetector = DigitGestureDetector()

    private var fistStart = 0L
    private var fistFired = false
    private var fistLockedUntil = 0L

    fun start() {
        // 优先 GPU：同样一帧推理时间更短，CPU 占用和耗电都低；不支持时回退 CPU
        landmarker = try {
            create(Delegate.GPU)
        } catch (t: Throwable) {
            Log.w(TAG, "GPU delegate unavailable, fall back to CPU", t)
            create(Delegate.CPU)
        }
        lastTimestamp = 0L
        Log.i(TAG, "engine started, threshold=${tracker.threshold}, mirror=${tracker.mirrorX}")
    }

    private fun create(delegate: Delegate): HandLandmarker {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .setDelegate(delegate)
            .build()

        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result, _ -> handleResult(result) }
            .setErrorListener { e -> Log.w(TAG, "landmarker error", e) }
            .build()

        return HandLandmarker.createFromOptions(context, options)
    }

    fun stop() {
        runCatching { landmarker?.close() }
        landmarker = null
    }

    /** 在分析线程里调用，内部会负责 close(proxy) */
    fun feed(proxy: ImageProxy) {
        val lm = landmarker
        if (lm == null) {
            proxy.close()
            return
        }
        try {
            val bitmap = proxy.toBitmap()
            val rotation = proxy.imageInfo.rotationDegrees

            var ts = SystemClock.uptimeMillis()
            if (ts <= lastTimestamp) ts = lastTimestamp + 1
            lastTimestamp = ts

            // 旋转交给 MediaPipe 内部做，省掉每帧一次整幅 Bitmap 的旋转拷贝
            val imageOptions = ImageProcessingOptions.builder()
                .setRotationDegrees(rotation)
                .build()

            lm.detectAsync(BitmapImageBuilder(bitmap).build(), imageOptions, ts)
        } catch (t: Throwable) {
            Log.w(TAG, "feed failed", t)
        } finally {
            proxy.close()
        }
    }

    private fun handleResult(result: HandLandmarkerResult) {
        val hand = result.landmarks().firstOrNull()
        if (hand == null) {            tracker.reset()
            flipDetector.reset()
            digitDetector.onSample(DigitGestureDetector.Pose.NONE, SystemClock.uptimeMillis())
            fistStart = 0L
            fistFired = false
            return
        }

        val now = SystemClock.uptimeMillis()
        val palm = hand[9] // 中指掌指关节，最稳定的手掌中心参考点

        // 画面里有手 → 通知相机切到全速帧率（闲置时是低帧率）
        onHandSeen()

        if (mode == Prefs.MODE_DIGIT) {
            // 数字手势：先张开手掌待命，再比 1（下滑）/ 2（上滑）
            val flags = digitDetector.onSample(digitPoseOf(hand), now)
            if (flags and DigitGestureDetector.FLAG_READY != 0) {
                onHint("就绪：比 1/2/3/4")
            }
            if (flags and DigitGestureDetector.FLAG_ONE != 0) fire(Prefs.Gesture.DIGIT_1)
            if (flags and DigitGestureDetector.FLAG_TWO != 0) fire(Prefs.Gesture.DIGIT_2)
            if (flags and DigitGestureDetector.FLAG_THREE != 0) fire(Prefs.Gesture.DIGIT_3)
            if (flags and DigitGestureDetector.FLAG_FOUR != 0) fire(Prefs.Gesture.DIGIT_4)
            return
        }

        if (mode == Prefs.MODE_FLIP) {
            // 翻转模式：只看「手背 ↔ 手心」的切换，手可以在原地翻，不用平移
            if (!isHandOpen(hand)) {
                flipDetector.reset()
                return
            }
            when (flipDetector.onSample(flipDetector.sideOf(hand), now)) {
                FlipDetector.FLIP_TO_PALM -> fire(Prefs.Gesture.FLIP_PALM)
                FlipDetector.FLIP_TO_BACK -> fire(Prefs.Gesture.FLIP_BACK)
            }
            return
        }

        when {
            isOpenPalm(hand) -> {
                fistStart = 0L
                fistFired = false
                tracker.onSample(palm.x(), palm.y(), now, true)?.let { direction ->
                    fire(gestureKeyOf(direction))
                }
            }

            isFist(hand) -> {
                tracker.reset()
                if (now < fistLockedUntil) return
                if (fistStart == 0L) {
                    fistStart = now
                } else if (!fistFired && now - fistStart >= FIST_HOLD_MS) {
                    fistFired = true
                    fistLockedUntil = now + FIST_COOLDOWN_MS
                    fire(Prefs.Gesture.FIST)
                }
            }

            else -> {
                tracker.reset()
                fistStart = 0L
                fistFired = false
            }
        }
    }

    /** 手势 → 用户在设置里绑定的动作；绑定为「关闭」就不发指令 */
    private fun gestureKeyOf(direction: Int): String = when (direction) {
        Cmd.SWIPE_UP -> Prefs.Gesture.UP
        Cmd.SWIPE_DOWN -> Prefs.Gesture.DOWN
        Cmd.SWIPE_LEFT -> Prefs.Gesture.LEFT
        else -> Prefs.Gesture.RIGHT
    }

    private fun fire(gestureKey: String) {
        val action = Prefs.action(context, gestureKey)
        if (action == Cmd.OFF) return
        onCommand(action)
    }

    /**
     * 数字手势的姿态判定：
     * 四指全伸 = 张开手掌（待命）；只伸食指 =「1」；食指+中指 =「2」；其它忽略。
     */
    private fun digitPoseOf(lm: List<NormalizedLandmark>): DigitGestureDetector.Pose {
        val index = isExtended(lm, 8, 6)
        val middle = isExtended(lm, 12, 10)
        val ring = isExtended(lm, 16, 14)
        val pinky = isExtended(lm, 20, 18)
        return when {
            // 四指全伸再看拇指：外张=张开手掌（待命），扣在掌心=「4」
            index && middle && ring && pinky ->
                if (isThumbOut(lm)) DigitGestureDetector.Pose.PALM
                else DigitGestureDetector.Pose.FOUR
            index && middle && ring && !pinky -> DigitGestureDetector.Pose.THREE
            index && middle && !ring && !pinky -> DigitGestureDetector.Pose.TWO
            index && !middle && !ring && !pinky -> DigitGestureDetector.Pose.ONE
            else -> DigitGestureDetector.Pose.NONE
        }
    }

    /**
     * 拇指是否外张：拇指尖到小指根的距离，明显大于手掌宽度（食指根到小指根）。
     * 拇指扣进掌心时这段距离会缩到掌宽以内。
     */
    private fun isThumbOut(lm: List<NormalizedLandmark>): Boolean {
        val palmWidth = distance(lm, 5, 17)
        val thumbSpan = distance(lm, 4, 17)
        if (palmWidth <= 0.0001) return true
        return thumbSpan > palmWidth * 1.12
    }

    private fun distance(lm: List<NormalizedLandmark>, a: Int, b: Int): Double =
        kotlin.math.hypot(
            (lm[a].x() - lm[b].x()).toDouble(),
            (lm[a].y() - lm[b].y()).toDouble()
        )

    /** 手指是否伸直：指尖离手腕明显比指根远（和手掌旋转角度无关） */
    private fun isExtended(lm: List<NormalizedLandmark>, tip: Int, pip: Int): Boolean {
        val wx = lm[0].x()
        val wy = lm[0].y()
        val dTip = kotlin.math.hypot(
            (lm[tip].x() - wx).toDouble(), (lm[tip].y() - wy).toDouble()
        )
        val dPip = kotlin.math.hypot(
            (lm[pip].x() - wx).toDouble(), (lm[pip].y() - wy).toDouble()
        )
        return dTip > dPip * 1.15
    }

    /**
     * 翻转模式用的宽松判定：四指里至少 3 根是伸直的。
     * 用「指尖到手腕的距离 > 指根到手腕的距离」判断，和手的旋转角度无关，
     * 这样手横着拿、斜着翻都能判。
     */
    private fun isHandOpen(lm: List<NormalizedLandmark>): Boolean {
        val tips = intArrayOf(8, 12, 16, 20)
        val pips = intArrayOf(6, 10, 14, 18)
        var extended = 0
        for (i in tips.indices) {
            if (isExtended(lm, tips[i], pips[i])) extended++
        }
        return extended >= 3
    }

    /** 五指基本伸直（拇指外张） */
    private fun isOpenPalm(lm: List<NormalizedLandmark>): Boolean {
        val tips = intArrayOf(8, 12, 16, 20)
        val pips = intArrayOf(6, 10, 14, 18)
        var extended = 0
        for (i in tips.indices) {
            if (lm[tips[i]].y() < lm[pips[i]].y()) extended++
        }
        val thumbOut = kotlin.math.abs(lm[4].x() - lm[2].x()) > 0.04f
        return extended >= 3 && thumbOut
    }

    /** 四指全部收拢 */
    private fun isFist(lm: List<NormalizedLandmark>): Boolean {
        val tips = intArrayOf(8, 12, 16, 20)
        val pips = intArrayOf(6, 10, 14, 18)
        var folded = 0
        for (i in tips.indices) {
            if (lm[tips[i]].y() > lm[pips[i]].y()) folded++
        }
        return folded == 4
    }
}