// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.SettingsStore

/**
 * 开机自启与保活入口：
 * - BOOT_COMPLETED / LOCKED_BOOT_COMPLETED / HISENSE_BOOT_COMPLETED：电视开机后自动恢复监听；
 * - MY_PACKAGE_REPLACED：adb 覆盖安装后自动恢复，无需手动打开应用；
 * - USER_PRESENT / KEEP_ALIVE：厂商省电策略杀死服务后的兜底拉起。
 *
 * 每次收到广播都会重新注册持久化 JobScheduler 守护任务（重启后闹钟会被清空、广播可能被拦）。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in HANDLED_ACTIONS) return
        if (!SettingsStore(context).load().serviceEnabled) return
        AlertLog.add("INFO", "收到自启/保活广播：$action")
        SelfStartGuard.repair(context)
        BootWatchdogJob.ensure(context)
        runCatching {
            DoorAlertService.start(context)
        }.onFailure { ex ->
            AlertLog.add("WARN", "自启被系统拦截（$action）：${ex.javaClass.simpleName}")
        }
    }

    companion object {
        private val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.LOCKED_BOOT_COMPLETED",
            // 海信/VIDAA 开机完成后额外下发的厂商广播，避开系统对标准 BOOT_COMPLETED 的自启管控
            "android.intent.action.HISENSE_BOOT_COMPLETED",
            "android.intent.action.QUICKBOOT_POWERON",
            Intent.ACTION_USER_PRESENT,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            DoorAlertService.ACTION_KEEP_ALIVE
        )
    }
}
