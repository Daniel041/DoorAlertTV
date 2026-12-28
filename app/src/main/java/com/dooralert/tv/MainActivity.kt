// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.AlertPayload
import com.dooralert.tv.core.AppSettings
import com.dooralert.tv.core.EventTypeMapper
import com.dooralert.tv.core.MijiaAuth
import com.dooralert.tv.core.SettingsStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Android TV 主界面：数据源配置、账号登录、演示弹窗与运行日志。 */
class MainActivity : Activity() {

    private val store by lazy { SettingsStore(this) }
    private val typeChecks = LinkedHashMap<String, CheckBox>()
    private var serviceRunning = false
    // 后台轮询线程也会写 AlertLog；切回主线程再刷新 TextView，避免跨线程 setText 造成测量高度错误
    private val logHandler = Handler(Looper.getMainLooper())
    private val logListener: (AlertLog.Entry) -> Unit = {
        logHandler.post { if (!isFinishing) refreshLog() }
    }

    private lateinit var statusText: TextView
    private lateinit var modeGroup: RadioGroup
    private lateinit var modeMijia: RadioButton
    private lateinit var modeBridge: RadioButton
    private lateinit var modeDemo: RadioButton
    private lateinit var editBaseUrl: EditText
    private lateinit var editStreamPath: EditText
    private lateinit var editPoll: EditText
    private lateinit var editDismiss: EditText
    private lateinit var editCooldown: EditText
    private lateinit var checkSound: CheckBox
    private lateinit var checkPip: CheckBox
    private lateinit var btnToggle: Button
    private lateinit var btnOverlayPermission: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViews()
        buildTypeChecks()
        loadUi(store.load())
        // 只要手动打开过一次应用，就解除厂商对自启组件的封锁并注册持久化守护任务
        SelfStartGuard.repair(this)
        BootWatchdogJob.ensure(this)

        findViewById<Button>(R.id.btnSave).setOnClickListener { saveUi() }
        findViewById<Button>(R.id.btnDemo).apply {
            text = "测试实时画面"
            setOnClickListener {
                if (currentMode() == AppSettings.MODE_DEMO) {
                    showDemoPopup()
                } else {
                    Toast.makeText(this@MainActivity, "正在唤醒门锁并连接实时画面…", Toast.LENGTH_SHORT).show()
                    Thread {
                        val payload = kotlinx.coroutines.runBlocking {
                            LivePreview.prepareDoorLockPayload(this@MainActivity, dismissSeconds = store.load().dismissSeconds)
                        }
                        DoorAlertOverlay.show(this@MainActivity, payload)
                    }.start()
                }
            }
        }
        findViewById<Button>(R.id.btnLogin).setOnClickListener {
            startActivityForResult(Intent(this, LoginActivity::class.java), REQ_LOGIN)
        }
        btnToggle.setOnClickListener {
            serviceRunning = !serviceRunning
            if (serviceRunning) DoorAlertService.start(this) else DoorAlertService.stop(this)
            updateStatus()
        }
        btnOverlayPermission.setOnClickListener { checkOverlayPermission() }
        modeGroup.setOnCheckedChangeListener { _, _ ->
            val mode = currentMode()
            store.save(store.load().copy(mode = mode))
            refreshModeLabels()
            updateStatus()
            Toast.makeText(this, "已切换为：${modeLabel(mode)}，立即生效", Toast.LENGTH_SHORT).show()
            AlertLog.add("INFO", "数据源切换为 ${modeLabel(mode)}")
        }
        checkSound.tag = "弹窗提示音"
        checkPip.tag = "大尺寸卡片"
        listOf(checkSound, checkPip).forEach { cb ->
            cb.setOnCheckedChangeListener { _, _ -> refreshCheckLabel(cb) }
        }
        refreshModeLabels()
        refreshCheckLabel(checkSound)
        refreshCheckLabel(checkPip)

        AlertLog.add("INFO", "门口看护 TV 已就绪，按遥控器方向键操作")
        AlertLog.observe(logListener)
        refreshLog()
        updateStatus()
        requestNotificationPermissionIfNeeded()
    }

    private fun findViews() {
        statusText = findViewById(R.id.statusText)
        modeGroup = findViewById(R.id.modeGroup)
        modeMijia = findViewById(R.id.modeMijia)
        modeBridge = findViewById(R.id.modeBridge)
        modeDemo = findViewById(R.id.modeDemo)
        editBaseUrl = findViewById(R.id.editBaseUrl)
        editStreamPath = findViewById(R.id.editStreamPath)
        editPoll = findViewById(R.id.editPoll)
        editDismiss = findViewById(R.id.editDismiss)
        editCooldown = findViewById(R.id.editCooldown)
        checkSound = findViewById(R.id.checkSound)
        checkPip = findViewById(R.id.checkPip)
        btnToggle = findViewById(R.id.btnToggle)
        btnOverlayPermission = findViewById(R.id.btnOverlayPermission)
    }

    private fun buildTypeChecks() {
        val container = findViewById<LinearLayout>(R.id.typeContainer)
        val names = EventTypeMapper.KNOWN_ALERT_TYPES.toList()
        val rowHeight = (30f * resources.displayMetrics.density).roundToInt()
        val gap = (3f * resources.displayMetrics.density).roundToInt()
        var row: LinearLayout? = null
        names.forEachIndexed { index, name ->
            if (index % 4 == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, rowHeight
                    ).apply { topMargin = gap }
                }
                container.addView(row)
            }
            val cb = CheckBox(this).apply {
                tag = name
                text = name
                textSize = 12f
                isChecked = name in EventTypeMapper.DEFAULT_ALERT_TYPES
                buttonDrawable = null
                background = getDrawable(R.drawable.sel_chip)
                setTextColor(getColor(R.color.sel_chip_text))
                gravity = Gravity.CENTER
                minHeight = 0
                minWidth = 0
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    .apply { leftMargin = gap }
            }
            cb.setOnCheckedChangeListener { _, _ -> refreshCheckLabel(cb) }
            typeChecks[name] = cb
            row?.addView(cb)
        }
    }

    private fun modeLabel(mode: String): String = when (mode) {
        AppSettings.MODE_BRIDGE -> "局域网桥接"
        AppSettings.MODE_DEMO -> "演示模式"
        else -> "米家云直连"
    }

    private fun refreshModeLabels() {
        listOf(modeMijia, modeBridge, modeDemo).forEach { rb ->
            val base = when (rb.id) {
                R.id.modeBridge -> "局域网桥接"
                R.id.modeDemo -> "演示模式"
                else -> "米家云直连"
            }
            rb.text = if (rb.isChecked) "✓ $base" else base
        }
    }

    private fun refreshCheckLabel(cb: CheckBox) {
        val base = cb.tag as? String ?: return
        cb.text = if (cb.isChecked) "✓ $base" else base
    }

    private fun loadUi(s: AppSettings) {
        when (s.mode) {
            AppSettings.MODE_BRIDGE -> modeBridge.isChecked = true
            AppSettings.MODE_DEMO -> modeDemo.isChecked = true
            else -> modeMijia.isChecked = true
        }
        editBaseUrl.setText(s.go2rtcBaseUrl)
        editStreamPath.setText(s.streamPathTemplate)
        editPoll.setText(s.pollSeconds.toString())
        editDismiss.setText(s.dismissSeconds.toString())
        editCooldown.setText(s.cooldownSeconds.toString())
        checkSound.isChecked = s.soundEnabled
        checkPip.isChecked = s.popupSize == AppSettings.POPUP_STANDARD || s.popupSize == AppSettings.POPUP_LARGE
        typeChecks.forEach { (name, cb) -> cb.isChecked = name in s.alertTypes }
        serviceRunning = s.serviceEnabled
        btnToggle.text = if (serviceRunning) "停止监听" else "启动监听"
        if (serviceRunning) DoorAlertService.start(this)
    }

    private fun saveUi() {
        val s = store.load().copy(
            mode = when {
                modeBridge.isChecked -> AppSettings.MODE_BRIDGE
                modeDemo.isChecked -> AppSettings.MODE_DEMO
                else -> AppSettings.MODE_MIJIA
            },
            go2rtcBaseUrl = editBaseUrl.text.toString().trim(),
            streamPathTemplate = editStreamPath.text.toString().trim().ifEmpty { "/api/stream.mp4?src={did}" },
            pollSeconds = editPoll.text.toString().toIntOrNull()?.coerceIn(1, 300) ?: 5,
            dismissSeconds = editDismiss.text.toString().toIntOrNull()?.coerceIn(3, 300) ?: 40,
            cooldownSeconds = editCooldown.text.toString().toIntOrNull()?.coerceIn(0, 300) ?: 10,
            soundEnabled = checkSound.isChecked,
            popupSize = if (checkPip.isChecked) AppSettings.POPUP_STANDARD else AppSettings.POPUP_COMPACT,
            alertTypes = typeChecks.filterValues { it.isChecked }.keys.toSet(),
            serviceEnabled = serviceRunning
        )
        store.save(s)
        updateStatus()
        Toast.makeText(this, "配置已保存", Toast.LENGTH_SHORT).show()
        AlertLog.add("INFO", "配置已保存")
    }

    private fun currentMode(): String = when {
        modeBridge.isChecked -> AppSettings.MODE_BRIDGE
        modeDemo.isChecked -> AppSettings.MODE_DEMO
        else -> AppSettings.MODE_MIJIA
    }

    private fun updateStatus() {
        val s = store.load()
        val auth = MijiaAuth.fromJson(s.authJson)
        val login = if (auth.isUsable) "已登录(米家)" else "未登录"
        val mode = when (currentMode()) {
            AppSettings.MODE_BRIDGE -> "局域网桥接"
            AppSettings.MODE_DEMO -> "演示模式"
            else -> "米家云直连"
        }
        val stream = if (s.go2rtcBaseUrl.isNotBlank()) s.resolveStreamUrl("{did}") else "未配置"
        val overlay = if (DoorAlertOverlay.canDraw(this)) "已授予 ✓" else "未授予"
        statusText.text = "数据源：$mode  |  账号：$login  |  监听：${if (serviceRunning) "运行中" else "已停止"}  |  弹窗通道：$overlay\n" +
            "轮询 ${s.pollSeconds}s / 回看 ${s.lookbackSeconds}s / 弹窗 ${s.dismissSeconds}s / 冷却 ${s.cooldownSeconds}s · 左上角卡片\n" +
            "画面源：$stream"
        btnOverlayPermission.text = if (DoorAlertOverlay.canDraw(this))
            "弹窗通道：已就绪 ✓" else "弹窗授权（未就绪）"
    }

    private fun checkOverlayPermission() {
        if (DoorAlertOverlay.canDraw(this)) {
            Toast.makeText(this, "悬浮窗权限已授予，看视频或其他应用时也能弹出", Toast.LENGTH_SHORT).show()
            return
        }
        AlertLog.add("WARN", "adb 授权命令：pm grant com.dooralert.tv android.permission.SYSTEM_ALERT_WINDOW")
        runCatching {
            startActivity(Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(this, "请通过电脑 adb 脚本授予悬浮窗权限", Toast.LENGTH_LONG).show()
        }
    }

    private fun showDemoPopup() {
        val s = store.load()
        val payload = AlertPayload(
            deviceName = "门口摄像头（演示）",
            typeText = "有人",
            timeText = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()),
            did = "demo",
            streamUrl = null,
            demo = true,
            dismissSeconds = s.dismissSeconds,
            sound = s.soundEnabled,
            popupSize = s.popupSize
        )
        AlertLog.add("ALERT", "演示弹窗：门口有人")
        if (s.soundEnabled) playChime()
        val shown = DoorAlertOverlay.show(this, payload)
        if (!shown) {
            Toast.makeText(this, "悬浮窗权限未授予，请执行 adb 授权脚本", Toast.LENGTH_LONG).show()
            startActivity(AlertOverlayActivity.demoIntent(this, payload.copy(sound = false)))
        }
    }

    private fun playChime() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 85)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
            tone.release()
        }
    }

    private fun refreshLog() {
        val tv = findViewById<TextView>(R.id.logText)
        val scroll = findViewById<ScrollView>(R.id.logScroll)
        // AlertLog 内部最新在前；界面按时间正序排列（最新在底部），只取最近 40 条并滚到底，避免最后一行被裁半
        val recent = AlertLog.snapshot().take(40).asReversed()
        val sb = StringBuilder()
        recent.forEachIndexed { idx, e ->
            if (idx > 0) sb.append('\n')
            sb.append(e.time).append(" [").append(e.level).append("] ").append(e.message)
        }
        tv.text = sb.toString()
        scroll.post {
            scroll.fullScroll(ScrollView.FOCUS_DOWN)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_LOGIN && resultCode == Activity.RESULT_OK) {
            updateStatus()
            Toast.makeText(this, "登录成功，已保存凭证", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        AlertLog.unobserve(logListener)
        super.onDestroy()
    }

    companion object {
        private const val REQ_LOGIN = 1001
    }
}
