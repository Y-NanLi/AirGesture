package com.anc.airgesture.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.anc.airgesture.Cmd
import com.anc.airgesture.MainActivity
import com.anc.airgesture.OverlayHint
import com.anc.airgesture.Prefs
import com.anc.airgesture.R
import com.anc.airgesture.gesture.HandGestureEngine
import com.anc.airgesture.inject.InjectRouter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 常驻前台服务：前置摄像头 → MediaPipe → 指令。
 * 识别在本地完成，画面不落盘、不外传。
 */
class GestureService : LifecycleService() {

    companion object {
        private const val TAG = "AirGesture"
        private const val CHANNEL_ID = "gesture"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.anc.airgesture.action.STOP"
    }

    private var analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private var engine: HandGestureEngine? = null
    private var provider: ProcessCameraProvider? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startAsForeground()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "camera permission missing, stop service")
            Prefs.setEnabled(this, false)
            stopSelf()
            return
        }

        engine = HandGestureEngine(
            this,
            onCommand = { cmd ->
                if (Prefs.showHint(this)) OverlayHint.show(this, Cmd.nameOf(cmd))
                InjectRouter.send(this, cmd)
            },
            onHint = { text ->
                if (Prefs.showHint(this)) OverlayHint.show(this, text)
            },
        ).also { it.start() }

        InjectRouter.probe(this)
        bindFrontCamera()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        runCatching { provider?.unbindAll() }
        engine?.stop()
        engine = null
        OverlayHint.release()
        analysisExecutor.shutdown()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun bindFrontCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val cameraProvider = future.get()
                provider = cameraProvider

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()

                analysis.setAnalyzer(analysisExecutor) { proxy ->
                    val e = engine
                    if (e == null) proxy.close() else e.feed(proxy)
                }

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    analysis
                )
                Log.i(TAG, "camera bound")
            } catch (t: Throwable) {
                Log.e(TAG, "bind camera failed", t)
                Prefs.setEnabled(this, false)
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "隔空手势",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, GestureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("隔空手势运行中")
            .setContentText("前置摄像头识别中，点按关闭")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "停止", stop)
            .build()
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}