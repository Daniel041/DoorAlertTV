// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.SettingsStore

/**
 * 开机自启的第二条独立通道。
 *
 * AlarmManager 闹钟在设备重启后会被系统全部清空，而部分电视系统还会拦截
 * 第三方应用的 BOOT_COMPLETED 静态广播，导致「广播没到 + 闹钟已丢」时进程
 * 永远起不来。JobScheduler 的持久化任务由系统在开机时从 jobs.xml 自行恢复，
 * 不依赖应用接收开机广播，因此作为兜底可把监听服务重新拉起。
 */
class BootWatchdogJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        runCatching {
            SelfStartGuard.repair(this)
            if (SettingsStore(this).load().serviceEnabled) {
                DoorAlertService.start(this)
            }
            // 每次执行都确认闹钟与持久化任务仍在，形成自愈闭环
            ensure(this)
        }.onFailure { ex ->
            AlertLog.add("WARN", "看护任务拉起服务失败：${ex.javaClass.simpleName}")
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        const val JOB_ID = 20261228

        /** 幂等注册：应用启动、服务启动、每次开机广播都会调用。 */
        fun ensure(context: Context) {
            runCatching {
                val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
                if (js.allPendingJobs.any { it.id == JOB_ID }) return
                val job = JobInfo.Builder(JOB_ID, ComponentName(context, BootWatchdogJob::class.java))
                    .setPersisted(true)
                    .setPeriodic(15 * 60 * 1000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                    .setRequiresCharging(false)
                    .setRequiresDeviceIdle(false)
                    .build()
                val result = js.schedule(job)
                AlertLog.add("INFO", "开机守护任务已注册（持久化，每 15 分钟自检）：result=$result")
            }.onFailure { ex ->
                AlertLog.add("WARN", "开机守护任务注册失败：${ex.javaClass.simpleName}")
            }
        }
    }
}
