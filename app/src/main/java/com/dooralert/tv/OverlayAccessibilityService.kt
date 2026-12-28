// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.provider.Settings
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * 无悬浮窗权限的备用弹窗通道。
 *
 * 海信 VIDAA 等电视固件会在每次开机时强制把第三方应用的
 * SYSTEM_ALERT_WINDOW appops 重置为 ignore，即便在系统设置里手动开启也一样，
 * 且应用自身无权修改 appops，导致重启后弹窗永久失效。
 *
 * Android 允许"已启用的无障碍服务"添加 TYPE_ACCESSIBILITY_OVERLAY 窗口，
 * 该类型不检查 SYSTEM_ALERT_WINDOW；而 enabled_accessibility_services 是
 * secure setting，重启不会丢失，系统开机也会自动绑定该服务。
 * 因此用一次 adb 授权把本服务加入无障碍服务列表，即可永久绕过厂商的悬浮窗重置。
 *
 * 本服务不读取屏幕内容、不监听按键、不联网，唯一作用是取得覆盖窗口资格。
 */
class OverlayAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /** 服务自身的 WindowManager 携带窗口 token，TYPE_ACCESSIBILITY_OVERLAY 必须用它添加。 */
    override fun onServiceConnected() {
        serviceWindowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
    }

    override fun onDestroy() {
        serviceWindowManager = null
        super.onDestroy()
    }

    companion object {
        private const val FULL = "com.dooralert.tv/com.dooralert.tv.OverlayAccessibilityService"
        private const val SHORT = "com.dooralert.tv/.OverlayAccessibilityService"

        @Volatile
        private var serviceWindowManager: WindowManager? = null

        fun windowManager(): WindowManager? = serviceWindowManager

        fun isEnabled(context: Context): Boolean = runCatching {
            val value = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            value?.split(':')?.any { it.equals(FULL, true) || it.equals(SHORT, true) } == true
        }.getOrDefault(false)
    }
}
