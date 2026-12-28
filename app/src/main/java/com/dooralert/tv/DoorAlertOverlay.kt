// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.animation.AnimationUtils
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.dooralert.tv.core.AlertLog
import com.dooralert.tv.core.AlertPayload
import com.dooralert.tv.core.AppSettings
import com.dooralert.tv.core.OverlayGeometry
import kotlin.math.roundToInt

/**
 * 系统级左上角悬浮卡片（TYPE_APPLICATION_OVERLAY）。
 *
 * 不切换任务栈、不抢遥控器焦点；实时流连接期间先展示云端抓拍封面，首帧渲染后无缝切换视频，
 * 卡片宽度随实时视频真实宽高比自适应（竖幅门锁流无左右黑边）。
 */
object DoorAlertOverlay {

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var root: View? = null
    private var player: ExoPlayer? = null
    private var timer: CountDownTimer? = null
    private var attempts = 0
    private var disposed = false
    private var lastVideoRatio = 0f

    fun canDraw(context: Context): Boolean {
        val app = context.applicationContext
        return Settings.canDrawOverlays(app) || OverlayAccessibilityService.isEnabled(app)
    }

    fun isShowing(): Boolean = root != null

    fun show(context: Context, payload: AlertPayload): Boolean {
        val app = context.applicationContext
        if (!canDraw(app)) {
            AlertLog.add("WARN", "缺少悬浮窗权限且无障碍通道未启用；请执行 adb 授权命令")
            return false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return showOnMain(app, payload)
        }
        main.post { showOnMain(app, payload) }
        return true
    }

    fun dismiss() {
        if (Looper.myLooper() == Looper.getMainLooper()) dismissOnMain()
        else main.post { dismissOnMain() }
    }

    @SuppressLint("InflateParams")
    private fun showOnMain(app: Context, payload: AlertPayload): Boolean {
        dismissOnMain()
        val useA11y = OverlayAccessibilityService.isEnabled(app)
        val manager = (if (useA11y) OverlayAccessibilityService.windowManager() else null)
            ?: (app.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
        wm = manager
        val metrics = app.resources.displayMetrics
        val compact = payload.popupSize == AppSettings.POPUP_COMPACT
        val preloadedBmp = if (!payload.demo && !payload.thumbnailFile.isNullOrBlank())
            runCatching { BitmapFactory.decodeFile(payload.thumbnailFile) }.getOrNull() else null
        val posterRatio = if (preloadedBmp != null) preloadedBmp.width.toFloat() / preloadedBmp.height.toFloat() else 16f / 9f
        val initialRatio = if (preloadedBmp != null && OverlayGeometry.isPortraitRatio(posterRatio)) posterRatio else 16f / 9f
        val geo = OverlayGeometry.compute(metrics.widthPixels, metrics.heightPixels, compact, initialRatio)
        val s = geo.scale
        lastVideoRatio = 0f

        val view = LayoutInflater.from(app).inflate(R.layout.view_alert_overlay, null, false)
        val card = view.findViewById<LinearLayout>(R.id.overlayCard)
        val title = view.findViewById<TextView>(R.id.overlayTitle)
        val countdown = view.findViewById<TextView>(R.id.overlayCountdown)
        val videoArea = view.findViewById<FrameLayout>(R.id.overlayVideoArea)
        val playerView = view.findViewById<PlayerView>(R.id.overlayPlayerView)
        val snapshotImage = view.findViewById<ImageView>(R.id.overlaySnapshotImage)
        val demoView = view.findViewById<DoorSceneView>(R.id.overlayDemoView)
        val streamError = view.findViewById<TextView>(R.id.overlayStreamError)
        val demoBadge = view.findViewById<TextView>(R.id.overlayDemoBadge)
        val subtitle = view.findViewById<TextView>(R.id.overlaySubtitle)
        val btnExpand = view.findViewById<Button>(R.id.overlayBtnExpand)
        val btnClose = view.findViewById<Button>(R.id.overlayBtnClose)

        val pad = (12f * s).roundToInt()
        val gap = (8f * s).roundToInt()
        card.setPadding(pad, pad, pad, pad)
        card.setOnClickListener { dismissOnMain() }
        (card.background as? android.graphics.drawable.GradientDrawable)?.cornerRadius = 16f * s
        (card.getChildAt(0) as? LinearLayout)?.setPadding(0, 0, 0, gap)
        (card.getChildAt(2) as? LinearLayout)?.setPadding(0, gap, 0, 0)
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30f * s)
        countdown.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * s)
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, (if (geo.isPortrait) 18f else 20f) * s)
        subtitle.maxLines = 1
        subtitle.ellipsize = TextUtils.TruncateAt.END
        streamError.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f * s)
        demoBadge.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * s)
        listOf(btnExpand, btnClose).forEach { b ->
            b.minHeight = 0
            b.minWidth = 0
            b.setPadding((12f * s).roundToInt(), 0, (12f * s).roundToInt(), 0)
            b.setTextSize(TypedValue.COMPLEX_UNIT_PX, (if (geo.isPortrait) 18f else 20f) * s)
            b.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, (42f * s).roundToInt()
            ).apply { leftMargin = gap }
        }
        title.text = "${payload.typeText}来访"
        subtitle.text = "${payload.deviceName} · ${payload.timeText}"
        videoArea.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, geo.videoHeightPx
        )
        btnExpand.setOnClickListener {
            val detail = payload.copy(sound = false)
            dismissOnMain()
            runCatching {
                app.startActivity(AlertPayload.toIntent(
                    Intent(app, AlertOverlayActivity::class.java), detail
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        btnClose.setOnClickListener { dismissOnMain() }

        disposed = false
        attempts = 0
        val seconds = payload.dismissSeconds.coerceIn(3, 300)
        var timerStarted = false
        val startTimerOnce: () -> Unit = {
            if (!timerStarted && !disposed) {
                timerStarted = true
                startCountdown(seconds, countdown)
            }
        }
        if (payload.demo) {
            demoBadge.visibility = View.VISIBLE
            demoView.visibility = View.VISIBLE
            demoView.start()
        } else if (!payload.streamUrl.isNullOrBlank()) {
            playerView.useController = false
            playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            if (preloadedBmp != null) {
                showSnapshot(preloadedBmp, payload.thumbnailFile, snapshotImage, videoArea, playerView, demoBadge, streamError, view, compact)
                playerView.visibility = View.VISIBLE
                playerView.alpha = 0f
                demoBadge.text = "连接实时画面中…"
            } else {
                playerView.alpha = 1f
                playerView.visibility = View.VISIBLE
            }
            countdown.text = "连接中"
            openStream(
                app, payload.streamUrl, playerView, snapshotImage, videoArea, demoBadge, streamError,
                payload.thumbnailFile, view, compact,
                onLiveFrame = startTimerOnce,
                onStaticFallback = startTimerOnce
            )
            // 连接兜底：即使一直卡在握手阶段，最多 35 秒也开始倒计时，不会无限挂屏
            main.postDelayed({ startTimerOnce() }, 35_000L)
        } else if (!showSnapshot(preloadedBmp, payload.thumbnailFile, snapshotImage, videoArea, playerView, demoBadge, streamError, view, compact)) {
            streamError.text = "本次事件暂无云端抓拍图"
            streamError.visibility = View.VISIBLE
        }

        val lp = WindowManager.LayoutParams(
            geo.cardWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = geo.x
            y = geo.y
        }

        // 优先用无障碍覆盖窗口（厂商开机重置 SYSTEM_ALERT_WINDOW 时仍可用），
        // 若系统不认则回退到常规覆盖窗口。
        val types = if (useA11y) intArrayOf(
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        ) else intArrayOf(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        var added = false
        var lastError = ""
        for (t in types) {
            lp.type = t
            try {
                manager.addView(view, lp)
                added = true
                break
            } catch (ex: Exception) {
                lastError = ex.message ?: ex.javaClass.simpleName
                AlertLog.add("WARN", "覆盖窗口类型 $t 添加失败：$lastError")
                runCatching { manager.removeViewImmediate(view) }
            }
        }
        if (!added) {
            releasePlayer()
            AlertLog.add("WARN", "悬浮窗添加失败：$lastError")
            return false
        }
        root = view
        view.startAnimation(AnimationUtils.loadAnimation(app, R.anim.overlay_in))
        if (payload.demo || payload.streamUrl.isNullOrBlank()) {
            timerStarted = true
            startCountdown(seconds, countdown)
        }
        AlertLog.add(
            "INFO",
            "左上角悬浮卡片已弹出（${geo.cardWidthPx}px 宽，${if (useA11y) "无障碍通道" else "悬浮窗通道"}，实时画面起算 ${seconds}s）"
        )
        return true
    }

    private fun applyRatio(hostView: View, videoArea: FrameLayout, compact: Boolean, ratio: Float) {
        val metrics = hostView.resources.displayMetrics
        val g = OverlayGeometry.compute(metrics.widthPixels, metrics.heightPixels, compact, ratio)
        videoArea.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, g.videoHeightPx)
        val curLp = hostView.layoutParams as? WindowManager.LayoutParams
        if (curLp != null && hostView.parent != null) {
            curLp.width = g.cardWidthPx
            curLp.height = WindowManager.LayoutParams.WRAP_CONTENT
            runCatching { wm?.updateViewLayout(hostView, curLp) }
        }
    }

    private fun showSnapshot(
        preloaded: Bitmap?,
        path: String?,
        imageView: ImageView,
        videoArea: FrameLayout,
        playerView: PlayerView,
        badge: TextView,
        errorView: TextView,
        hostView: View,
        compact: Boolean
    ): Boolean {
        val bmp = preloaded ?: (if (path.isNullOrBlank()) null else runCatching { BitmapFactory.decodeFile(path) }.getOrNull()) ?: return false
        val ratio = bmp.width.toFloat() / bmp.height.toFloat()
        if (OverlayGeometry.isPortraitRatio(ratio)) {
            applyRatio(hostView, videoArea, compact, ratio)
        }
        imageView.setImageBitmap(bmp)
        imageView.scaleType = ImageView.ScaleType.FIT_CENTER
        imageView.visibility = View.VISIBLE
        playerView.visibility = View.GONE
        errorView.visibility = View.GONE
        badge.text = "云端抓拍"
        badge.backgroundTintList = ColorStateList.valueOf(0xCC1E5FD9.toInt())
        badge.visibility = View.VISIBLE
        return true
    }

    /** 门锁冷启动含云端唤醒与 P2P 握手：最多 6 次，失败后间隔 2 秒重试；期间封面常显，失败后回退封面。 */
    private fun openStream(
        app: Context,
        url: String,
        playerView: PlayerView,
        imageView: ImageView,
        videoArea: FrameLayout,
        badge: TextView,
        errorView: TextView,
        snapshotFile: String?,
        hostView: View,
        compact: Boolean,
        onLiveFrame: () -> Unit,
        onStaticFallback: () -> Unit
    ) {
        val maxAttempts = 6
        fun tryOpen() {
            if (disposed) return
            attempts++
            releasePlayer()
            val httpFactory = DefaultHttpDataSource.Factory()
                .setConnectTimeoutMs(5000)
                .setReadTimeoutMs(15000)
            val mediaSourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(app, httpFactory))
            val p = ExoPlayer.Builder(app).setMediaSourceFactory(mediaSourceFactory).build()
            player = p
            playerView.player = p
            p.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (disposed || videoSize.width <= 0 || videoSize.height <= 0) return
                    val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
                    if (ratio in 0.2f..3.5f && kotlin.math.abs(ratio - lastVideoRatio) > 0.01f) {
                        lastVideoRatio = ratio
                        applyRatio(hostView, videoArea, compact, ratio)
                        AlertLog.add("INFO", "实时画面尺寸 ${videoSize.width}×${videoSize.height}，已自适应卡片比例")
                    }
                }

                override fun onRenderedFirstFrame() {
                    main.post {
                        if (disposed) return@post
                        imageView.visibility = View.GONE
                        playerView.alpha = 1f
                        errorView.visibility = View.GONE
                        badge.text = "● 实时"
                        badge.backgroundTintList = ColorStateList.valueOf(0xCC0E7C5B.toInt())
                        badge.visibility = View.VISIBLE
                        onLiveFrame()
                        AlertLog.add("INFO", "实时画面首帧已渲染，开始完整倒计时")
                    }
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    if (disposed) return
                    AlertLog.add("WARN", "实时流第 $attempts 次连接失败：${error.message ?: error.errorCodeName}")
                    if (attempts < maxAttempts) {
                        main.postDelayed({ tryOpen() }, 2000L)
                    } else {
                        releasePlayer()
                        playerView.visibility = View.GONE
                        if (!showSnapshot(null, snapshotFile, imageView, videoArea, playerView, badge, errorView, hostView, compact)) {
                            errorView.visibility = View.VISIBLE
                            errorView.text = "实时画面连接失败\n${error.message ?: ""}"
                        }
                        onStaticFallback()
                    }
                }
            })
            p.setMediaItem(MediaItem.fromUri(url))
            p.prepare()
            p.playWhenReady = true
        }
        tryOpen()
    }

    private fun startCountdown(seconds: Int, countdown: TextView) {
        timer?.cancel()
        timer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(ms: Long) {
                countdown.text = "${(ms / 1000L).coerceAtLeast(1)}s"
            }
            override fun onFinish() = dismissOnMain()
        }.start()
    }

    private fun dismissOnMain() {
        disposed = true
        timer?.cancel()
        timer = null
        main.removeCallbacksAndMessages(null)
        releasePlayer()
        root?.let { v ->
            runCatching { wm?.removeViewImmediate(v) }
        }
        root = null
    }

    private fun releasePlayer() {
        player?.let { p ->
            runCatching {
                p.stop()
                p.release()
            }
        }
        player = null
    }
}
