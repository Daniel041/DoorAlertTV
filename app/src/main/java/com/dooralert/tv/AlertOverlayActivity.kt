// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.dooralert.tv.core.AlertPayload
import com.dooralert.tv.core.AppSettings
import kotlin.math.roundToInt

/** 门口有人时自动弹出的电视覆盖层：实时画面 + 事件信息 + 倒计时自动关闭。 */
class AlertOverlayActivity : Activity() {

    private var player: ExoPlayer? = null
    private var countdownTimer: CountDownTimer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var attempts = 0
    private var disposed = false

    private var onLiveFrameCb: (() -> Unit)? = null
    private var onFallbackCb: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alert)
        val payload = AlertPayload.fromIntent(intent)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDimAmount(0.45f)
        if (payload.sound) playChime()

        val card = findViewById<LinearLayout>(R.id.alertCard)
        val title = findViewById<TextView>(R.id.alertTitle)
        val subtitle = findViewById<TextView>(R.id.alertSubtitle)
        val countdown = findViewById<TextView>(R.id.alertCountdown)
        val playerView = findViewById<PlayerView>(R.id.playerView)
        val snapshotImage = findViewById<ImageView>(R.id.snapshotImage)
        val demoView = findViewById<DoorSceneView>(R.id.demoView)
        val streamError = findViewById<TextView>(R.id.streamError)
        val demoBadge = findViewById<TextView>(R.id.demoBadge)
        val closeBtn = findViewById<Button>(R.id.btnClose)

        title.text = "${payload.typeText}来访 · 实时画面"
        subtitle.text = "${payload.deviceName}  ·  ${payload.timeText} 检测到${payload.typeText}"

        val preBmp = if (!payload.demo && !payload.thumbnailFile.isNullOrBlank())
            runCatching { BitmapFactory.decodeFile(payload.thumbnailFile) }.getOrNull() else null
        val preRatio = if (preBmp != null && payload.streamUrl.isNullOrBlank())
            preBmp.width.toFloat() / preBmp.height.toFloat() else 16f / 9f
        configureSize(card, payload.popupSize, preRatio, findViewById(R.id.videoArea))

        if (payload.demo) {
            demoBadge.visibility = View.VISIBLE
            demoView.visibility = View.VISIBLE
            demoView.start()
        } else if (!payload.streamUrl.isNullOrBlank()) {
            if (preBmp != null) {
                showSnapshot(preBmp, payload.thumbnailFile, snapshotImage, playerView, demoBadge, streamError)
                playerView.visibility = View.VISIBLE
                playerView.alpha = 0f
                demoBadge.text = "连接实时画面中…"
            } else {
                playerView.alpha = 1f
                playerView.visibility = View.VISIBLE
            }
            openStream(payload.streamUrl, playerView, snapshotImage, demoBadge, streamError, payload.thumbnailFile)
        } else if (!showSnapshot(preBmp, payload.thumbnailFile, snapshotImage, playerView, demoBadge, streamError)) {
            title.text = "${payload.typeText}来访"
            streamError.text = "本次事件暂无云端抓拍图\n（实时视频需在主界面另配 go2rtc）"
            streamError.visibility = View.VISIBLE
        } else {
            title.text = "${payload.typeText}来访 · 云端抓拍"
        }

        closeBtn.setOnClickListener { finish() }
        closeBtn.requestFocus()

        val seconds = payload.dismissSeconds.coerceIn(3, 300)
        var timerStarted = false
        val startTimerOnce = {
            if (!timerStarted && !disposed) {
                timerStarted = true
                startCountdown(seconds, countdown)
            }
        }
        if (!payload.demo && !payload.streamUrl.isNullOrBlank()) {
            countdown.text = "连接中"
            onLiveFrameCb = startTimerOnce
            onFallbackCb = startTimerOnce
            mainHandler.postDelayed({ startTimerOnce() }, 35_000L)
        } else {
            startTimerOnce()
        }
    }

    private fun startCountdown(seconds: Int, countdown: TextView) {
        countdownTimer?.cancel()
        countdownTimer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                countdown.text = "${(millisUntilFinished / 1000L).coerceAtLeast(1)}s"
            }
            override fun onFinish() = finish()
        }.start()
    }

    /** 放大详情视图：居中大图；常规告警走左上角悬浮窗，不会启动本 Activity。 */
    private fun configureSize(card: LinearLayout, popupSize: String, contentRatio: Float = 16f / 9f, videoArea: FrameLayout? = null) {
        val display = resources.displayMetrics
        val portrait = com.dooralert.tv.core.OverlayGeometry.isPortraitRatio(contentRatio)
        val videoHeight: Int
        val innerWidth: Int
        val headerFooter = (170f * resources.displayMetrics.density).roundToInt()
        if (portrait) {
            val maxH = display.heightPixels - (140 * resources.displayMetrics.density).roundToInt()
            videoHeight = minOf((display.heightPixels * 0.76f).roundToInt(), maxH - headerFooter).coerceAtLeast(200)
            innerWidth = (videoHeight * contentRatio).roundToInt()
        } else {
            val ratio = if (popupSize == AppSettings.POPUP_COMPACT) 0.68f else 0.80f
            val width = (display.widthPixels * ratio).roundToInt()
            innerWidth = width - (40 * resources.displayMetrics.density).roundToInt()
            videoHeight = (innerWidth * 9f / 16f).roundToInt()
        }
        val pad = (40 * resources.displayMetrics.density).roundToInt()
        videoArea?.let { it.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, videoHeight) }
        card.layoutParams = (card.layoutParams as FrameLayout.LayoutParams).apply {
            width = innerWidth + pad
            height = WindowManager.LayoutParams.WRAP_CONTENT
            gravity = Gravity.CENTER
        }
    }

    private fun showSnapshot(
        preloaded: android.graphics.Bitmap?,
        path: String?,
        imageView: ImageView,
        playerView: PlayerView,
        badge: TextView,
        errorView: TextView
    ): Boolean {
        val bmp = preloaded ?: (if (path.isNullOrBlank()) null else runCatching { BitmapFactory.decodeFile(path) }.getOrNull()) ?: return false
        imageView.setImageBitmap(bmp)
        imageView.visibility = View.VISIBLE
        playerView.visibility = View.GONE
        errorView.visibility = View.GONE
        badge.text = "云端抓拍"
        badge.backgroundTintList = android.content.res.ColorStateList.valueOf(0xCC1E6B4EFF.toInt())
        badge.visibility = View.VISIBLE
        return true
    }

    /** 模仿 MiHomeHub CameraStreamOpener：最多 3 次，间隔 1 秒；失败后回退到云端抓拍图。 */
    private fun openStream(
        url: String,
        playerView: PlayerView,
        imageView: ImageView,
        badge: TextView,
        errorView: TextView,
        snapshotFile: String?
    ) {
        attempts = 0
        fun tryOpen() {
            if (disposed) return
            attempts++
            releasePlayer()
            val p = ExoPlayer.Builder(this).build()
            player = p
            playerView.player = p
            p.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    mainHandler.post {
                        if (disposed) return@post
                        imageView.visibility = View.GONE
                        playerView.alpha = 1f
                        errorView.visibility = View.GONE
                        badge.text = "● 实时"
                        badge.backgroundTintList = android.content.res.ColorStateList.valueOf(0xCC0E7C5B.toInt())
                        badge.visibility = View.VISIBLE
                        onLiveFrameCb?.invoke()
                    }
                }
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    if (disposed) return
                    if (attempts < 5) {
                        mainHandler.postDelayed({ tryOpen() }, 3000L)
                    } else {
                        if (!showSnapshot(null, snapshotFile, imageView, playerView, badge, errorView)) {
                            playerView.visibility = View.GONE
                            errorView.visibility = View.VISIBLE
                            errorView.text = "实时画面连接失败（已重试 5 次）\n${error.message ?: ""}"
                        }
                        onFallbackCb?.invoke()
                    }
                }
            })
            p.setMediaItem(MediaItem.fromUri(url))
            p.prepare()
            p.playWhenReady = true
        }
        tryOpen()
    }

    private fun releasePlayer() {
        player?.let { p ->
            p.stop()
            p.release()
        }
        player = null
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER
        ) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        disposed = true
        countdownTimer?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        releasePlayer()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    companion object {
        fun demoIntent(context: Context, payload: AlertPayload) =
            AlertPayload.toIntent(Intent(context, AlertOverlayActivity::class.java), payload)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        private fun playChime() {
            runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_ALARM, 85)
                tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
                tone.release()
            }
        }
    }
}
