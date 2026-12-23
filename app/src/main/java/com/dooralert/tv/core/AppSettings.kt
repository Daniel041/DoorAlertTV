// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv.core

data class AppSettings(
    val mode: String = MODE_MIJIA,
    val go2rtcBaseUrl: String = "",
    val streamPathTemplate: String = "/api/stream.mp4?src={did}",
    val pollSeconds: Int = 5,
    val lookbackSeconds: Int = 90,
    val dismissSeconds: Int = 40,
    val soundEnabled: Boolean = true,
    val alertTypes: Set<String> = EventTypeMapper.DEFAULT_ALERT_TYPES,
    val cameraDids: Set<String> = emptySet(),
    val popupSize: String = POPUP_COMPACT,
    val cooldownSeconds: Int = 10,
    val serviceEnabled: Boolean = true,
    val authJson: String = ""
) {
    companion object {
        const val MODE_MIJIA = "mijia"
        const val MODE_BRIDGE = "bridge"
        const val MODE_DEMO = "demo"
        const val POPUP_COMPACT = "compact"
        const val POPUP_STANDARD = "standard"
        // 旧配置值兼容：统一映射到左上角悬浮卡片
        const val POPUP_LARGE = POPUP_STANDARD
        const val POPUP_PIP = POPUP_COMPACT
    }

    fun resolveStreamUrl(did: String): String? {
        val base = go2rtcBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return null
        return base + streamPathTemplate.replace("{did}", did)
    }
}

/** 弹窗节流：同一台摄像头在冷却时间内只弹一次，避免云端重复上报造成电视频繁闪烁。 */
class AlertEngine(
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val lastPopupAt = HashMap<String, Long>()

    fun shouldPopup(candidate: AlertCandidate, settings: AppSettings): Boolean {
        val did = candidate.device.did
        if (settings.cameraDids.isNotEmpty() && did !in settings.cameraDids) return false
        if (!CameraEventWatch.isTypeAllowed(candidate.event.typeText, settings.alertTypes)) return false
        val now = nowProvider()
        val last = lastPopupAt[did]
        if (last != null && now - last < settings.cooldownSeconds * 1000L) return false
        lastPopupAt[did] = now
        return true
    }

    fun clear() = lastPopupAt.clear()
}
