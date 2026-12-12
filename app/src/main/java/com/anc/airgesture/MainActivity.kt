package com.anc.airgesture

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.anc.airgesture.inject.InjectRouter

class MainActivity : Activity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvInject: TextView
    private lateinit var btnToggle: Button
    private lateinit var tvSens: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var pongReceived = false

    /** 手势 key → 界面上那一行的 id，切识别方式时用来显隐 */
    private val rowOf = HashMap<String, Int>()

    private val pongReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            pongReceived = true
            renderInjectState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvInject = findViewById(R.id.tvInject)
        btnToggle = findViewById(R.id.btnToggle)
        tvSens = findViewById(R.id.tvSens)

        btnToggle.setOnClickListener {
            if (!ensurePermissions()) return@setOnClickListener
            val on = Controller.toggle(this)
            Toast.makeText(this, if (on) "已启动" else "已停止", Toast.LENGTH_SHORT).show()
            render()
        }

        findViewById<Button>(R.id.btnPing).setOnClickListener { checkInjectService() }

        findViewById<Button>(R.id.btnA11y).setOnClickListener {
            if (com.anc.airgesture.a11y.InjectAccessibilityService.connected()) {
                Toast.makeText(this, "无障碍注入已开启", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    this,
                    "在列表里找到「隔空手势 · 事件注入」并打开",
                    Toast.LENGTH_LONG
                ).show()
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (t: Throwable) {
                    Toast.makeText(this, "请到系统设置 → 无障碍 里手动开启", Toast.LENGTH_LONG).show()
                }
            }
        }
        findViewById<Button>(R.id.btnUp).setOnClickListener { InjectRouter.send(this, Cmd.SWIPE_UP) }
        findViewById<Button>(R.id.btnDown).setOnClickListener { InjectRouter.send(this, Cmd.SWIPE_DOWN) }
        findViewById<Button>(R.id.btnLeft).setOnClickListener { InjectRouter.send(this, Cmd.SWIPE_LEFT) }
        findViewById<Button>(R.id.btnRight).setOnClickListener { InjectRouter.send(this, Cmd.SWIPE_RIGHT) }
        findViewById<Button>(R.id.btnBack).setOnClickListener { InjectRouter.send(this, Cmd.BACK) }

        val seekBar = findViewById<SeekBar>(R.id.sbSens)
        // 进度越大越灵敏：阈值 0.25（难）→ 0.05（易）
        seekBar.progress = (((0.25f - Prefs.threshold(this)) / 0.2f) * 100f)
            .toInt().coerceIn(0, 100)
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val threshold = 0.25f - progress / 100f * 0.2f
                Prefs.setThreshold(this@MainActivity, threshold)
                renderSensitivity()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                // 阈值在引擎启动时读取，改了要重启服务生效
                if (Prefs.isEnabled(this@MainActivity)) {
                    Controller.stop(this@MainActivity)
                    Controller.start(this@MainActivity)
                }
            }
        })

        setupGestureBindings()
        setupModeControls()
        setupHintControls()
        renderSensitivity()
    }

    /** 识别方式：位移滑动 / 手掌翻转；切换后自动重启服务让引擎读到新配置 */
    private fun setupModeControls() {
        val labels = listOf(
            "位移滑动（手掌上下左右平移）",
            "手掌翻转（原地翻手背 / 手心）",
            "数字手势（先张开手掌，再比 1 / 2 / 3 / 4）"
        )
        val spinner = findViewById<Spinner>(R.id.spMode)
        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            labels
        )
        spinner.setSelection(Prefs.mode(this).coerceIn(0, 2), false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long,
            ) {
                if (position == Prefs.mode(this@MainActivity)) return
                Prefs.setMode(this@MainActivity, position)
                renderSensEnabled()
                renderBindingRows()
                restartIfRunning()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val cbInvert = findViewById<CheckBox>(R.id.cbFlipInvert)
        cbInvert.isChecked = Prefs.flipInvert(this)
        cbInvert.setOnCheckedChangeListener { _, checked ->
            Prefs.setFlipInvert(this, checked)
            restartIfRunning()
        }

        renderSensEnabled()
    }

    /** 位移相关的灵敏度只在位移滑动模式下有意义 */
    private fun renderSensEnabled() {
        val on = Prefs.mode(this) == Prefs.MODE_TRANSLATION
        findViewById<SeekBar>(R.id.sbSens).isEnabled = on
        tvSens.isEnabled = on
        findViewById<CheckBox>(R.id.cbFlipInvert).isEnabled = Prefs.mode(this) == Prefs.MODE_FLIP
    }

    private fun restartIfRunning() {
        if (!Prefs.isEnabled(this)) return
        Controller.stop(this)
        Controller.start(this)
        render()
    }

    /** 提示开关 + 低功耗开关 + 悬浮窗授权 */
    private fun setupHintControls() {
        val cbHint = findViewById<CheckBox>(R.id.cbHint)
        cbHint.isChecked = Prefs.showHint(this)
        cbHint.setOnCheckedChangeListener { _, checked ->
            Prefs.setShowHint(this, checked)
            if (checked && !OverlayHint.canShow(this)) {
                Toast.makeText(this, "还需要授予悬浮窗权限才能显示提示", Toast.LENGTH_LONG).show()
            }
        }

        val cbLowPower = findViewById<CheckBox>(R.id.cbLowPower)
        cbLowPower.isChecked = Prefs.lowPower(this)
        cbLowPower.setOnCheckedChangeListener { _, checked ->
            Prefs.setLowPower(this, checked)
            restartIfRunning()
        }

        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            if (OverlayHint.canShow(this)) {
                Toast.makeText(this, "悬浮窗权限已授权", Toast.LENGTH_SHORT).show()
                OverlayHint.show(this, "提示测试：上滑")
            } else {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (t: Throwable) {
                    Toast.makeText(this, "请到系统设置里手动授权「显示在其他应用上层」", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** 每个手势一个下拉框，绑定动作存到 Prefs，引擎每次识别时实时读取 */
    private fun setupGestureBindings() {
        val names = Cmd.ALL_ACTIONS.map { it.second }
        val spinnerIds = listOf(
            R.id.spG0, R.id.spG1, R.id.spG2, R.id.spG3, R.id.spG4,
            R.id.spG5, R.id.spG6, R.id.spG7, R.id.spG8, R.id.spG9, R.id.spG10
        )
        val rowIds = listOf(
            R.id.rowG0, R.id.rowG1, R.id.rowG2, R.id.rowG3, R.id.rowG4,
            R.id.rowG5, R.id.rowG6, R.id.rowG7, R.id.rowG8, R.id.rowG9, R.id.rowG10
        )
        Prefs.Gesture.ROWS.forEachIndexed { index, (key, _) ->
            rowOf[key] = rowIds[index]
            val spinner = findViewById<Spinner>(spinnerIds[index])
            spinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                names
            )
            val current = Prefs.action(this, key)
            spinner.setSelection(
                Cmd.ALL_ACTIONS.indexOfFirst { it.first == current }.coerceAtLeast(0),
                false
            )
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    Prefs.setAction(this@MainActivity, key, Cmd.ALL_ACTIONS[position].first)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        renderBindingRows()
    }

    /** 只显示当前识别方式用到的那几条绑定，其余整行隐藏 */
    private fun renderBindingRows() {
        val active = Prefs.Gesture.ROWS_BY_MODE[Prefs.mode(this)] ?: emptyList()
        Prefs.Gesture.ROWS.forEach { (key, _) ->
            val id = rowOf[key] ?: return@forEach
            findViewById<View>(id).visibility =
                if (active.contains(key)) View.VISIBLE else View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        ContextCompat.registerReceiver(
            this, pongReceiver, IntentFilter(Cmd.PONG),
            ContextCompat.RECEIVER_EXPORTED
        )
        render()
    }

    override fun onPause() {
        runCatching { unregisterReceiver(pongReceiver) }
        handler.removeCallbacksAndMessages(null)
        super.onPause()
    }

    private fun render() {
        val on = Prefs.isEnabled(this)
        tvStatus.text = if (on) "手势识别：运行中" else "手势识别：已停止"
        btnToggle.text = if (on) "停止手势识别" else "启动手势识别"
    }

    private fun renderSensitivity() {
        tvSens.text = String.format("触发距离阈值：%.2f（可调，越小越灵敏）", Prefs.threshold(this))
    }

    private fun renderInjectState() {
        val base = when (InjectRouter.mode) {
            InjectRouter.MODE_HOOK -> "注入方式：LSPosed（system_server 生效）"
            InjectRouter.MODE_ROOT -> "注入方式：Root 直连（su + input），模块未生效但不影响使用"
            InjectRouter.MODE_A11Y -> "注入方式：无障碍服务（免 root），LSPosed 和 Root 都不可用时使用"
            else -> "注入方式：未确定，点「检测」"
        }
        val err = InjectRouter.lastError
        tvInject.text = if (err.isNullOrEmpty()) base else "$base\n最近错误：$err"
    }

    private fun checkInjectService() {
        tvInject.text = "检测中…"
        Thread {
            val hasRoot = InjectRouter.hasRoot()
            runOnUiThread {
                pongReceived = false
                InjectRouter.probe(this) { mode ->
                    pongReceived = mode == InjectRouter.MODE_HOOK
                    if (mode == InjectRouter.MODE_UNKNOWN) {
                        tvInject.text = "注入方式：都不可用\n- LSPosed 未生效：检查模块作用域是否勾「系统框架」并重启\n- Root 不可用：su 拿不到 uid=0\n- 无障碍没开：点上面「开启无障碍」按钮"
                    } else if (mode == InjectRouter.MODE_ROOT && !hasRoot) {
                        tvInject.text = "注入方式：Root（注意 su 检测异常）"
                    } else {
                        renderInjectState()
                    }
                }
            }
        }.start()
    }

    private fun ensurePermissions(): Boolean {
        val wanted = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) wanted += Manifest.permission.CAMERA
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) wanted += Manifest.permission.POST_NOTIFICATIONS

        if (wanted.isEmpty()) return true
        requestPermissions(wanted.toTypedArray(), REQ_PERMISSIONS)
        return false
    }

    companion object {
        private const val REQ_PERMISSIONS = 10
    }
}