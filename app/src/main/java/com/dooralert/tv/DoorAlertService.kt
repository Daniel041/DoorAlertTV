// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.app.AlarmManager
import android.os.SystemClock
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.dooralert.tv.core.AlertCandidate
import com.dooralert.tv.core.AlertEngine
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.AlertPayload
import com.dooralert.tv.core.AppSettings
import com.dooralert.tv.core.CameraCloudEvent
import com.dooralert.tv.core.CameraDevice
import com.dooralert.tv.core.CameraEventWatch
import com.dooralert.tv.core.MijiaApi
import com.dooralert.tv.core.MijiaAuth
import com.dooralert.tv.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 常驻前台服务：按设定间隔轮询门口事件，命中后自动弹出左上角悬浮实时画面。 */
class DoorAlertService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val api = MijiaApi()
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val store by lazy { SettingsStore(this) }
    private var wakeLock: PowerManager.WakeLock? = null
    private var watch = CameraEventWatch()
    private var engine = AlertEngine()
    private var cachedAuth: MijiaAuth? = null
    private var cachedCameras: List<CameraDevice> = emptyList()
    private var lastFailLog = 0L
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DoorAlertTV::poll").apply {
            setReferenceCounted(false)
            acquire()
        }
        scheduleKeepAlive()
        SelfStartGuard.repair(this)
        BootWatchdogJob.ensure(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        if (!running) {
            running = true
            scope.launch { loop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        cancelKeepAlive()
        scope.cancel()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    /** 每 60 秒由系统闹钟兜底拉起，防止电视厂商省电策略杀死常驻轮询。 */
    private fun scheduleKeepAlive() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setInexactRepeating(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + 60_000L,
            60_000L,
            keepAlivePendingIntent()
        )
    }

    private fun cancelKeepAlive() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(keepAlivePendingIntent())
    }

    private fun keepAlivePendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        this, 1, Intent(this, BootReceiver::class.java).setAction(ACTION_KEEP_ALIVE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) })
        }
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(getString(R.string.service_notification_text))
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private suspend fun loop() {
        AlertLog.add("INFO", "监听服务已启动")
        var lastSettingsHash = ""
        while (running) {
            val settings = store.load()
            val hash = settings.hashCode().toString()
            if (hash != lastSettingsHash) {
                watch = CameraEventWatch(settings.pollSeconds, settings.lookbackSeconds)
                engine = AlertEngine()
                cachedAuth = null
                cachedCameras = emptyList()
                lastSettingsHash = hash
                AlertLog.add("INFO", "配置已生效：模式=${settings.mode}，轮询=${settings.pollSeconds}s，回看=${settings.lookbackSeconds}s")
            }
            if (settings.serviceEnabled && settings.mode != AppSettings.MODE_DEMO) {
                runCatching { pollOnce(settings) }.onFailure { ex ->
                    logFail("轮询失败：${ex.message ?: ex.javaClass.simpleName}")
                }
            }
            delay(settings.pollSeconds * 1000L)
        }
    }

    private suspend fun pollOnce(settings: AppSettings) {
        val candidates = when (settings.mode) {
            AppSettings.MODE_MIJIA -> pollMijia(settings)
            AppSettings.MODE_BRIDGE -> pollBridge(settings)
            else -> emptyList()
        }
        for (c in candidates) {
            if (engine.shouldPopup(c, settings)) {
                showAlert(c, settings)
            }
        }
    }

    private suspend fun pollMijia(settings: AppSettings): List<AlertCandidate> {
        var auth = cachedAuth ?: MijiaAuth.fromJson(settings.authJson)
        if (!auth.isUsable) {
            if (auth.passToken.isEmpty()) {
                logFail("尚未登录米家账号，请在主界面扫码登录")
                return emptyList()
            }
            auth = api.refreshServiceToken(auth)
            cachedAuth = auth
            store.saveAuth(auth.toJson())
            AlertLog.add("INFO", "米家凭证已自动续期")
        }
        if (cachedCameras.isEmpty()) {
            cachedCameras = api.fetchCameraDevices(auth)
            AlertLog.add("INFO", "已发现 ${cachedCameras.size} 台摄像头/猫眼设备")
        }
        val targets = cachedCameras.filter {
            settings.cameraDids.isEmpty() || it.did in settings.cameraDids
        }
        val hits = ArrayList<AlertCandidate>()
        for (cam in targets) {
            val events = api.fetchRecentEvents(auth, cam, settings.lookbackSeconds)
            watch.processPoll(cam, events, settings.alertTypes)?.let { hits.add(it) }
        }
        return hits
    }

    /** 局域网桥接事件协议：GET <go2rtcBase>/api/dooralert/events → {"events":[...]} */
    private fun pollBridge(settings: AppSettings): List<AlertCandidate> {
        val base = settings.go2rtcBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return emptyList()
        val req = Request.Builder().url("$base/api/dooralert/events").get().build()
        val body = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("桥接 HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        val root = JSONObject(body)
        val arr = root.optJSONArray("events") ?: return emptyList()
        val events = ArrayList<CameraCloudEvent>()
        var did = ""
        var name = "门口摄像头"
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (did.isEmpty()) {
                did = o.optString("did", "")
                name = o.optString("name", name)
            }
            var ts = o.optLong("createTimeMs", 0L)
            if (ts in 1..9_999_999_999L) ts *= 1000L
            events.add(CameraCloudEvent(
                fileId = o.optString("fileId", ""),
                imgStoreId = o.optString("imgStoreId", ""),
                eventType = o.optString("eventType", ""),
                createTimeMs = ts,
                isAlarm = o.optBoolean("isAlarm", true)
            ))
        }
        if (did.isEmpty()) return emptyList()
        return listOfNotNull(watch.processPoll(CameraDevice(did, name), events, settings.alertTypes))
    }

    private suspend fun showAlert(c: AlertCandidate, settings: AppSettings) {
        val devices = if (c.device.name.isNotEmpty()) c.device.name else "门口摄像头"
        val authNow = cachedAuth ?: MijiaAuth.fromJson(store.load().authJson).takeIf { it.isUsable }
        // 默认使用电视本机内置取流引擎：并发唤醒门锁、起本机流、拉云端封面，无需电脑桥接
        if (Go2RtcLocal.isLocalBase(settings.go2rtcBaseUrl) && authNow != null && authNow.isUsable) {
            AlertLog.add("ALERT", "${devices} · ${c.event.typeText}，唤醒门锁并准备实时画面")
            val payload = LivePreview.buildForDevice(
                this, api, authNow, c.device, c.event.typeText, settings.dismissSeconds, settings.soundEnabled
            )
            if (settings.soundEnabled) playChime()
            val shown = DoorAlertOverlay.show(this, payload)
            if (!shown) {
                AlertLog.add("WARN", "悬浮窗不可用，回退为 Activity 弹窗")
                val intent = AlertPayload.toIntent(Intent(this, AlertOverlayActivity::class.java), payload)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                startActivity(intent)
            }
            return
        }
        val thumbFile = saveEventThumbnail(c)
        val payload = AlertPayload(
            deviceName = devices,
            typeText = c.event.typeText,
            timeText = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(c.event.createTimeMs)),
            did = c.device.did,
            streamUrl = settings.resolveStreamUrl(c.device.did),
            thumbnailFile = thumbFile,
            dismissSeconds = settings.dismissSeconds,
            sound = settings.soundEnabled,
            popupSize = settings.popupSize
        )
        AlertLog.add("ALERT", "${devices} · ${c.event.typeText}，弹出告警画面（${if (thumbFile != null) "已取云端抓拍" else "无抓拍图"}）")
        if (settings.soundEnabled) playChime()
        // 首选系统级左上角悬浮卡片：不打断电视播放、不切换当前应用
        val shown = DoorAlertOverlay.show(this, payload)
        if (!shown) {
            // 无悬浮窗权限时回退到透明 Activity 覆盖层
            AlertLog.add("WARN", "悬浮窗不可用，回退为 Activity 弹窗")
            val intent = AlertPayload.toIntent(Intent(this, AlertOverlayActivity::class.java), payload)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(intent)
        }
    }

    private suspend fun saveEventThumbnail(c: AlertCandidate): String? {
        if (c.event.imgStoreId.isBlank()) return null
        val auth = cachedAuth ?: MijiaAuth.fromJson(store.load().authJson).takeIf { it.isUsable } ?: return null
        return runCatching {
            val bytes = api.fetchThumbnail(auth, c.device, c.event.imgStoreId) ?: return null
            val dir = java.io.File(cacheDir, "thumbs").apply { mkdirs() }
            val f = java.io.File(dir, "t_${c.device.did}_${c.event.dedupeKey.hashCode()}.jpg")
            f.writeBytes(bytes)
            // 顺手清理旧抓拍缓存，只保留最近 40 张
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(40)?.forEach { it.delete() }
            f.absolutePath
        }.onFailure { AlertLog.add("WARN", "云端抓拍获取失败：${it.message ?: it.javaClass.simpleName}") }.getOrNull()
    }

    private fun playChime() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 85)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
            tone.release()
        }
    }

    private fun logFail(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastFailLog < 60_000L) return
        lastFailLog = now
        AlertLog.add("WARN", msg)
    }

    companion object {
        private const val CHANNEL_ID = "door_alert_watch"
        private const val NOTIFICATION_ID = 20261223
        const val ACTION_KEEP_ALIVE = "com.dooralert.tv.KEEP_ALIVE"

        fun start(context: Context) {
            val intent = Intent(context, DoorAlertService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    context.startForegroundService(intent)
                } catch (ex: Exception) {
                    runCatching { context.startService(intent) }
                }
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) = context.stopService(Intent(context, DoorAlertService::class.java))
    }
}
