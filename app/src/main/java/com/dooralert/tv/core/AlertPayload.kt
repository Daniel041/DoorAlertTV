// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv.core

import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AlertPayload(
    val deviceName: String,
    val typeText: String,
    val timeText: String,
    val did: String,
    val streamUrl: String?,
    val thumbnailUrl: String? = null,
    val thumbnailFile: String? = null,
    val demo: Boolean = false,
    val dismissSeconds: Int = 40,
    val sound: Boolean = true,
    val popupSize: String = AppSettings.POPUP_COMPACT
) {
    companion object {
        private const val PREFIX = "com.dooralert.tv.alert."

        fun toIntent(intent: Intent, p: AlertPayload): Intent = intent.apply {
            putExtra(PREFIX + "deviceName", p.deviceName)
            putExtra(PREFIX + "typeText", p.typeText)
            putExtra(PREFIX + "timeText", p.timeText)
            putExtra(PREFIX + "did", p.did)
            putExtra(PREFIX + "streamUrl", p.streamUrl)
            putExtra(PREFIX + "thumbnailUrl", p.thumbnailUrl)
            putExtra(PREFIX + "thumbnailFile", p.thumbnailFile)
            putExtra(PREFIX + "demo", p.demo)
            putExtra(PREFIX + "dismissSeconds", p.dismissSeconds)
            putExtra(PREFIX + "sound", p.sound)
            putExtra(PREFIX + "popupSize", p.popupSize)
        }

        fun fromIntent(intent: Intent): AlertPayload = AlertPayload(
            deviceName = intent.getStringExtra(PREFIX + "deviceName").orEmpty(),
            typeText = intent.getStringExtra(PREFIX + "typeText").orEmpty(),
            timeText = intent.getStringExtra(PREFIX + "timeText").orEmpty(),
            did = intent.getStringExtra(PREFIX + "did").orEmpty(),
            streamUrl = intent.getStringExtra(PREFIX + "streamUrl"),
            thumbnailUrl = intent.getStringExtra(PREFIX + "thumbnailUrl"),
            thumbnailFile = intent.getStringExtra(PREFIX + "thumbnailFile"),
            demo = intent.getBooleanExtra(PREFIX + "demo", false),
            dismissSeconds = intent.getIntExtra(PREFIX + "dismissSeconds", 40),
            sound = intent.getBooleanExtra(PREFIX + "sound", true),
            popupSize = intent.getStringExtra(PREFIX + "popupSize") ?: AppSettings.POPUP_COMPACT
        )
    }
}

/** 进程内告警/状态日志，主界面与监听服务共享。 */
object AlertLog {
    data class Entry(
        val time: String,
        val level: String,
        val message: String
    )

    private val entries = java.util.concurrent.CopyOnWriteArrayList<Entry>()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Entry) -> Unit>()
    private val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun add(level: String, message: String) {
        val e = Entry(formatter.format(Date()), level, message)
        runCatching { android.util.Log.i("DoorAlert", "[$level] $message") }
        entries.add(0, e)
        while (entries.size > 120) entries.removeAt(entries.size - 1)
        listeners.forEach { runCatching { it(e) } }
    }

    fun snapshot(): List<Entry> = entries.toList()
    fun observe(listener: (Entry) -> Unit) { listeners.add(listener) }
    fun unobserve(listener: (Entry) -> Unit) { listeners.remove(listener) }
}
