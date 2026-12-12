package com.anc.airgesture.camera

import android.content.Context
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService

/**
 * 前置摄像头采集，按「有没有手」在两个功耗档之间切换：
 *
 * - 闲置（画面里没有手）：AE 目标帧率锁 5fps，传感器几乎不耗电，推理负担也只有 1/6
 * - 活跃（看到手）：升到全速，保证手势判定跟得上
 * - 熄屏：直接解绑相机，亮屏再绑回来
 *
 * 分析流分辨率固定 320×240（MediaPipe 内部本来就会缩到 224×224，给大图纯属浪费）。
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraController(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val executor: ExecutorService,
    private val onFrame: (ImageProxy) -> Unit,
) {
    companion object {
        private const val TAG = "AirGesture"
        private const val ACTIVE_HOLD_MS = 2000L
        private val IDLE_FPS = Range.create(5, 5)
        private val ACTIVE_FPS = Range.create(30, 30)
        private val TARGET_SIZE = Size(320, 240)
    }

    private val main = Handler(Looper.getMainLooper())
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null

    @Volatile
    private var started = false

    @Volatile
    private var paused = false

    @Volatile
    private var active = false

    @Volatile
    private var currentRange: Range<Int>? = null

    /** 省电总开关：关掉就全程默认帧率，不做闲置降频 */
    @Volatile
    var lowPower: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            main.post { rebindIfNeeded() }
        }

    private val idleTask = Runnable {
        if (!active) return@Runnable
        active = false
        Log.d(TAG, "hand lost -> idle fps")
        rebindIfNeeded()
    }

    fun start() {
        started = true
        paused = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            provider = runCatching { future.get() }.getOrNull()
            if (started && !paused) bind()
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        started = false
        main.removeCallbacks(idleTask)
        val p = provider
        main.post { runCatching { p?.unbindAll() } }
        provider = null
        analysis = null
        currentRange = null
    }

    /** 熄屏：只解绑用例，provider 和线程都留着，亮屏秒回 */
    fun pause() {
        if (!started || paused) return
        paused = true
        Log.d(TAG, "camera paused (screen off)")
        main.removeCallbacks(idleTask)
        main.post {
            runCatching { provider?.unbindAll() }
            analysis = null
            currentRange = null
        }
    }

    fun resume() {
        if (!started || !paused) return
        paused = false
        Log.d(TAG, "camera resumed (screen on)")
        main.post { bind() }
    }

    /** 引擎每帧看到手就调一次；2 秒没有手就退回闲置帧率 */
    fun onHandSeen() {
        main.removeCallbacks(idleTask)
        main.postDelayed(idleTask, ACTIVE_HOLD_MS)
        if (active) return
        active = true
        Log.d(TAG, "hand seen -> full fps")
        main.post { rebindIfNeeded() }
    }

    private fun targetRange(): Range<Int>? = when {
        paused -> null
        !lowPower -> null // 不省电：不下发 AE 覆盖，用系统默认
        active -> ACTIVE_FPS
        else -> IDLE_FPS
    }

    private fun rebindIfNeeded() {
        if (!started || paused) return
        if (targetRange() == currentRange) return
        bind()
    }

    private fun bind() {
        val p = provider ?: return
        if (!started || paused) return
        p.unbindAll()

        val builder = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            TARGET_SIZE,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                        )
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)

        val range = targetRange()
        if (range != null) {
            try {
                Camera2Interop.Extender(builder)
                    .setCaptureRequestOption(
                        CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                        range
                    )
            } catch (t: Throwable) {
                Log.w(TAG, "AE fps range failed", t)
                currentRange = null
            }
        }

        val useCase = builder.build()
        useCase.setAnalyzer(executor) { proxy -> onFrame(proxy) }
        analysis = useCase
        currentRange = range

        try {
            p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, useCase)
            Log.i(TAG, "camera bound fps=$range lowPower=$lowPower active=$active")
        } catch (t: Throwable) {
            Log.e(TAG, "bind camera failed", t)
        }
    }
}
