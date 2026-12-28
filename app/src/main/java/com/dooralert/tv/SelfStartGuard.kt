// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.dooralert.tv.core.AlertLog

/**
 * 修复厂商对第三方应用「开机自启」的组件级封锁。
 *
 * 海信 VIDAA 等电视系统会把第三方应用的静态广播接收器写进 PackageManager 的
 * disabledComponents（dumpsys package 可见），导致 BOOT_COMPLETED 等开机广播
 * 永远送不到应用；同时厂商改写过 PMS，adb shell 执行 pm enable 也会抛
 * SecurityException: Shell cannot change component state。
 *
 * 但应用进程本身有权修改自己包内的组件启用状态，因此只要应用获得一次运行机会
 * （手动打开、覆盖安装后启动、守护任务拉起），就主动把被封的接收器解禁，
 * 恢复「开机广播 → 拉起服务」这条通道。每次运行都会幂等检查，开销可忽略。
 */
object SelfStartGuard {

    private val GUARDED_COMPONENTS = listOf(
        "com.dooralert.tv.BootReceiver",
        "com.dooralert.tv.AdbTestReceiver"
    )

    fun repair(context: Context) {
        val pm = context.packageManager
        for (name in GUARDED_COMPONENTS) {
            runCatching {
                val cn = ComponentName(context, name)
                when (pm.getComponentEnabledSetting(cn)) {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> {
                        pm.setComponentEnabledSetting(
                            cn,
                            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                            PackageManager.DONT_KILL_APP
                        )
                        AlertLog.add("INFO", "已解除厂商自启管控：$name")
                    }
                }
            }.onFailure { ex ->
                AlertLog.add("WARN", "解禁 $name 失败：${ex.javaClass.simpleName}")
            }
        }
    }
}
