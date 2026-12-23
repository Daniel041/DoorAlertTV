// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv.core

import android.content.Context
import org.json.JSONObject

/** 本地配置持久化；米家凭据仅存本机 SharedPreferences，不上传。 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("dooralert_tv", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        mode = prefs.getString("mode", AppSettings.MODE_MIJIA) ?: AppSettings.MODE_MIJIA,
        go2rtcBaseUrl = prefs.getString("go2rtc_base", "http://127.0.0.1:1984") ?: "http://127.0.0.1:1984",
        streamPathTemplate = prefs.getString("stream_path", "/api/stream.mp4?src={did}") ?: "/api/stream.mp4?src={did}",
        pollSeconds = prefs.getInt("poll_seconds", 5).coerceIn(1, 300),
        lookbackSeconds = prefs.getInt("lookback_seconds", 90).coerceIn(30, 600),
        dismissSeconds = prefs.getInt("dismiss_seconds", 40).coerceIn(3, 300),
        soundEnabled = prefs.getBoolean("sound", true),
        alertTypes = prefs.getStringSet("alert_types", EventTypeMapper.DEFAULT_ALERT_TYPES)
            ?: EventTypeMapper.DEFAULT_ALERT_TYPES,
        cameraDids = prefs.getStringSet("camera_dids", emptySet()) ?: emptySet(),
        popupSize = prefs.getString("popup_size", AppSettings.POPUP_LARGE) ?: AppSettings.POPUP_LARGE,
        cooldownSeconds = prefs.getInt("cooldown_seconds", 10).coerceIn(0, 300),
        serviceEnabled = prefs.getBoolean("service_enabled", true),
        authJson = prefs.getString("mijia_auth", "") ?: ""
    )

    fun save(s: AppSettings) {
        prefs.edit()
            .putString("mode", s.mode)
            .putString("go2rtc_base", s.go2rtcBaseUrl)
            .putString("stream_path", s.streamPathTemplate)
            .putInt("poll_seconds", s.pollSeconds)
            .putInt("lookback_seconds", s.lookbackSeconds)
            .putInt("dismiss_seconds", s.dismissSeconds)
            .putBoolean("sound", s.soundEnabled)
            .putStringSet("alert_types", s.alertTypes)
            .putStringSet("camera_dids", s.cameraDids)
            .putString("popup_size", s.popupSize)
            .putInt("cooldown_seconds", s.cooldownSeconds)
            .putBoolean("service_enabled", s.serviceEnabled)
            .putString("mijia_auth", s.authJson)
            .apply()
    }

    fun saveAuth(json: JSONObject) = save(load().copy(authJson = json.toString()))

    fun clearAuth() = save(load().copy(authJson = ""))
}
