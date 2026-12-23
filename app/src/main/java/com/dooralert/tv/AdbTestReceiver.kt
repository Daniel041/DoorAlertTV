// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.AlertPayload
import com.dooralert.tv.core.AppSettings
import com.dooralert.tv.core.CameraCloudEvent
import com.dooralert.tv.core.CameraDevice
import com.dooralert.tv.core.MijiaApi
import com.dooralert.tv.core.MijiaAuth
import com.dooralert.tv.core.SettingsStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * adb 测试入口，方便在任意界面（桌面/视频 App）直接触发左上角悬浮卡片：
 * 演示弹窗：
 *   adb shell am broadcast -n com.dooralert.tv/.AdbTestReceiver -a com.dooralert.tv.TEST_ALERT
 * 真实云端抓拍测试弹窗（拉门锁最近一次带图事件，不依赖 go2rtc）：
 *   adb shell am broadcast -n com.dooralert.tv/.AdbTestReceiver -a com.dooralert.tv.TEST_ALERT --ez realSnapshot true
 */
class AdbTestReceiver : BroadcastReceiver() {
    private class Snap(val dev: CameraDevice, val ev: CameraCloudEvent, val file: File)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        if (intent.getBooleanExtra("liveStream", false)) {
            val pending = goAsync()
            Thread {
                try {
                    val payload = kotlinx.coroutines.runBlocking {
                        LivePreview.prepareDoorLockPayload(
                            context,
                            dismissSeconds = intent.getIntExtra("dismissSeconds", 40)
                        )
                    }
                    DoorAlertOverlay.show(context, payload)
                } finally {
                    pending.finish()
                }
            }.start()
            return
        }
        if (intent.getBooleanExtra("realSnapshot", false)) {
            val pending = goAsync()
            Thread {
                try {
                    val snap = fetchLatestSnapshot(context)
                    val payload = if (snap != null) AlertPayload(
                        deviceName = snap.dev.name.ifEmpty { "门口门锁" },
                        typeText = intent.getStringExtra("typeText") ?: snap.ev.typeText,
                        timeText = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(snap.ev.createTimeMs)),
                        did = snap.dev.did,
                        streamUrl = null,
                        thumbnailFile = snap.file.absolutePath,
                        demo = false,
                        dismissSeconds = intent.getIntExtra("dismissSeconds", 15),
                        sound = false,
                        popupSize = intent.getStringExtra("popupSize") ?: SettingsStore(context).load().popupSize
                    ) else AlertPayload(
                        deviceName = "真实抓拍测试失败",
                        typeText = "有人",
                        timeText = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()),
                        did = "",
                        streamUrl = null,
                        thumbnailFile = null,
                        demo = false,
                        dismissSeconds = 6,
                        sound = false,
                        popupSize = AppSettings.POPUP_COMPACT
                    )
                    AlertLog.add("ALERT", "adb 真实抓拍测试：${if (snap != null) "已弹出 ${snap.dev.name}" else "未取到图，见上方 WARN"}")
                    DoorAlertOverlay.show(context, payload)
                } finally {
                    pending.finish()
                }
            }.start()
            return
        }

        val payload = AlertPayload(
            deviceName = intent.getStringExtra("deviceName") ?: "门口摄像头（演示）",
            typeText = intent.getStringExtra("typeText") ?: "有人",
            timeText = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()),
            did = "demo",
            streamUrl = intent.getStringExtra("streamUrl"),
            demo = intent.getBooleanExtra("demo", true),
            dismissSeconds = intent.getIntExtra("dismissSeconds", 15),
            sound = intent.getBooleanExtra("sound", true),
            popupSize = intent.getStringExtra("popupSize") ?: SettingsStore(context).load().popupSize
        )
        AlertLog.add("ALERT", "adb 测试弹窗：${payload.typeText}")
        if (!DoorAlertOverlay.show(context, payload)) {
            AlertLog.add("WARN", "adb 测试弹窗失败：缺少悬浮窗权限")
        }
    }

    private fun fetchLatestSnapshot(context: Context): Snap? {
        val auth = MijiaAuth.fromJson(SettingsStore(context).load().authJson)
        if (!auth.isUsable) {
            AlertLog.add("WARN", "真实抓拍测试：未登录米家")
            return null
        }
        val api = MijiaApi()
        return runCatching {
            kotlinx.coroutines.runBlocking {
                val devices = api.fetchCameraDevices(auth)
                AlertLog.add("INFO", "真实抓拍测试：识别设备=${devices.joinToString { it.name + "(" + it.model + ")" }}")
                // 优先门锁猫眼，其次其他摄像头
                val ordered = devices.sortedByDescending { it.model.contains(".lock.") }
                for (dev in ordered) {
                    try {
                        val events = api.fetchRecentEvents(auth, dev, 3 * 86400)
                        val ev = events.firstOrNull { it.imgStoreId.isNotBlank() }
                        if (ev == null) {
                            AlertLog.add("WARN", "真实抓拍测试：${dev.name} 3天内无带图事件（共${events.size}条）")
                            continue
                        }
                        val bytes = try { api.fetchThumbnail(auth, dev, ev.imgStoreId) } catch (e: Exception) {
                            AlertLog.add("WARN", "真实抓拍测试取图失败 ${dev.model}: ${e.message}")
                            null
                        }
                        if (bytes == null) {
                            AlertLog.add("WARN", "真实抓拍测试：${dev.name} 缩略图解密为空")
                            continue
                        }
                        val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }
                        val f = File(dir, "test_${dev.did}_${ev.dedupeKey.hashCode()}.jpg")
                        f.writeBytes(bytes)
                        return@runBlocking Snap(dev, ev, f)
                    } catch (e: Exception) {
                        AlertLog.add("WARN", "真实抓拍测试异常 ${dev.model}: ${e.message}")
                    }
                }
                null
            }
        }.onFailure { AlertLog.add("WARN", "真实抓拍测试设备列表失败：${it.message}") }.getOrNull()
    }

    companion object {
        const val ACTION = "com.dooralert.tv.TEST_ALERT"
    }
}
