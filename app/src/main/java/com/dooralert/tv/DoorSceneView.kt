// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

/** 演示模式下的合成门口画面：无真实摄像头时也能在电视上验证弹窗交互。 */
class DoorSceneView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val wallPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3A4358") }
    private val doorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#232B3C") }
    private val personPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C9D3E8") }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF6B5B") }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
    }
    private var startMs = System.currentTimeMillis()
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    fun start() {
        startMs = System.currentTimeMillis()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        wallPaint.shader = LinearGradient(0f, 0f, 0f, h,
            Color.parseColor("#151B28"), Color.parseColor("#0B0F18"), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, wallPaint)

        // 门框与走廊地面
        val frame = RectF(w * 0.22f, h * 0.08f, w * 0.78f, h * 0.92f)
        canvas.drawRoundRect(frame, 12f, 12f, framePaint)
        val door = RectF(frame.left + 18f, frame.top + 18f, frame.right - 18f, frame.bottom - 18f)
        canvas.drawRoundRect(door, 8f, 8f, doorPaint)
        canvas.drawRect(0f, h * 0.88f, w, h, framePaint)

        // 模拟门口人影缓慢走近/走动
        val elapsed = (System.currentTimeMillis() - startMs) / 1000f
        val cx = w * (0.5f + 0.14f * sin(elapsed * 0.9f))
        val headR = minOf(w, h) * 0.055f
        val headY = h * 0.38f
        canvas.drawCircle(cx, headY, headR, personPaint)
        val body = RectF(cx - headR * 1.35f, headY + headR * 1.2f,
            cx + headR * 1.35f, h * 0.87f)
        canvas.drawRoundRect(body, headR, headR, personPaint)

        // 检测框 + 状态点
        val box = RectF(body.left - 18f, headY - headR - 18f, body.right + 18f, body.bottom + 12f)
        accentPaint.style = Paint.Style.STROKE
        accentPaint.strokeWidth = 4f
        canvas.drawRoundRect(box, 10f, 10f, accentPaint)
        accentPaint.style = Paint.Style.FILL
        canvas.drawCircle(28f, 30f, 9f, accentPaint)
        textPaint.textSize = maxOf(20f, h * 0.045f)
        canvas.drawText("有人 · 演示", 48f, 38f, textPaint)
        canvas.drawText(timeFormat.format(Date()), 28f, h - 26f, textPaint)

        postDelayed({ invalidate() }, 80L)
    }
}
