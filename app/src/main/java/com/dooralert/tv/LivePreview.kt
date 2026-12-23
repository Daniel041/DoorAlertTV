// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.content.Context
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.AlertPayload
import com.dooralert.tv.core.CameraCloudEvent
import com.dooralert.tv.core.CameraDevice
import com.dooralert.tv.core.MijiaApi
import com.dooralert.tv.core.MijiaAuth
import com.dooralert.tv.core.SettingsStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** 门锁真实实时画面准备流程：电视本机起流 + 云端唤醒门锁 + 拉云端抓拍做秒出封面。 */
object LivePreview {

    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun prepareDoorLockPayload(
        context: Context,
        typeText: String? = null,
        dismissSeconds: Int? = null,
        sound: Boolean = false
    ): AlertPayload = coroutineScope {
        val settings = SettingsStore(context).load()
        val auth = MijiaAuth.fromJson(settings.authJson)
        if (!auth.isUsable) {
            return@coroutineScope AlertPayload(
                deviceName = "未登录米家", typeText = "提示", timeText = nowText(), did = "",
                streamUrl = null, thumbnailFile = null, dismissSeconds = 8, sound = false,
                popupSize = settings.popupSize
            )
        }
        val api = MijiaApi()
        val allDevices = runCatching { api.fetchCameraDevices(auth) }.getOrDefault(emptyList())
        val pool = allDevices.filter { settings.cameraDids.isEmpty() || it.did in settings.cameraDids }
            .ifEmpty { allDevices }
        val target: CameraDevice? = pool.sortedByDescending { it.model.contains(".lock.") }.firstOrNull()
        if (target == null) {
            return@coroutineScope AlertPayload(
                deviceName = "未找到门锁猫眼设备", typeText = "提示", timeText = nowText(), did = "",
                streamUrl = null, thumbnailFile = null, dismissSeconds = 8, sound = false,
                popupSize = settings.popupSize
            )
        }
        buildForDevice(context, api, auth, target, typeText, dismissSeconds ?: settings.dismissSeconds, sound)
    }

    suspend fun buildForDevice(
        context: Context,
        api: MijiaApi,
        auth: MijiaAuth,
        target: CameraDevice,
        typeText: String?,
        dismissSeconds: Int,
        sound: Boolean
    ): AlertPayload = coroutineScope {
        val settings = SettingsStore(context).load()
        val t0 = System.currentTimeMillis()
        // 1) 立即用本地缓存的最近封面（0ms），绝不让云端封面下载阻塞弹窗
        val cachedPoster = latestCachedThumb(context, target.did)
        // 2) 云端拉最新封面放后台独立协程慢慢下：下好存盘供下次秒用，不阻塞本次弹窗
        bgScope.async {
            runCatching {
                val events = api.fetchRecentEvents(auth, target, 3 * 86400)
                val ev = events.firstOrNull { it.imgStoreId.isNotBlank() }
                ev?.let { e ->
                    api.fetchThumbnail(auth, target, e.imgStoreId)?.let { bytes ->
                        saveThumb(context, target.did, e, bytes)
                    }
                }
            }.getOrNull()
        }
        // 3) 本机取流引擎与云端唤醒并行；引擎最多等 6 秒，超时也先弹窗交给播放器重试
        val engineJob = async(kotlinx.coroutines.Dispatchers.IO) {
            Go2RtcLocal.ensureRunning(context, auth, listOf(target))
        }
        bgScope.async {
            runCatching { api.wakeDoorCamera(auth, target.did) }.getOrDefault(false)
        }
        val engineOk = kotlinx.coroutines.withTimeoutOrNull(6000L) { engineJob.await() } ?: false
        AlertLog.add("INFO", "实时画面准备完成：引擎=${if (engineOk) "OK" else "预热中"} 缓存封面=${if (cachedPoster != null) "有" else "无"} 耗时=${System.currentTimeMillis() - t0}ms")

        val useLocal = Go2RtcLocal.isLocalBase(settings.go2rtcBaseUrl)
        val base = if (useLocal) Go2RtcLocal.LOCAL_BASE else settings.go2rtcBaseUrl.trim().trimEnd('/')
        val streamUrl = base.takeIf { it.isNotBlank() }?.plus(settings.streamPathTemplate.replace("{did}", target.did))

        AlertPayload(
            deviceName = target.name.ifEmpty { "门口门锁" },
            typeText = typeText ?: "实时画面",
            timeText = nowText(),
            did = target.did,
            streamUrl = streamUrl,
            thumbnailFile = cachedPoster,
            dismissSeconds = dismissSeconds,
            sound = sound,
            popupSize = settings.popupSize
        )
    }

    private fun latestCachedThumb(context: Context, did: String): String? {
        val dir = File(context.cacheDir, "thumbs")
        return dir.listFiles { f -> f.isFile && f.name.startsWith("live_${did}_") && f.length() > 0 }
            ?.maxByOrNull { it.lastModified() }?.absolutePath
    }

    private fun saveThumb(context: Context, did: String, ev: CameraCloudEvent, bytes: ByteArray): String {
        val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }
        val f = File(dir, "live_${did}_${ev.dedupeKey.hashCode()}.jpg")
        f.writeBytes(bytes)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(30)?.forEach { it.delete() }
        return f.absolutePath
    }

    private fun nowText(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
}
