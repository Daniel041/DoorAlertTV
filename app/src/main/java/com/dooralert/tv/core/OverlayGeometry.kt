// Copyright (C) 2026 DoorAlertTV contributors
// SPDX-License-Identifier: GPL-3.0-only

package com.dooralert.tv.core

import kotlin.math.roundToInt

/**
 * 左上角悬浮卡片的几何计算。
 *
 * 电视厂商对 density 的定义差异很大（同为 4K 可能是 2.0/2.5/3.0），
 * 因此全部用「屏幕比例 + 统一缩放比」按像素计算，使 75 寸 4K 与 1080p 的
 * 相对尺寸、留白、字号完全一致。
 * - 实时视频 / 横图：画面区严格保持 16:9；
 * - 门锁竖向抓拍图：画面区贴合图片真实宽高比（宽随高按比例伸缩），消除左右黑边并放大画面。
 */
data class OverlayGeometry(
    val cardWidthPx: Int,
    val videoHeightPx: Int,
    val cardHeightPx: Int,
    val marginPx: Int,
    val scale: Float,
    val x: Int,
    val y: Int,
    val isPortrait: Boolean = false
) {
    companion object {
        /** 以 1920×1080 电视为视觉基准。 */
        const val REFERENCE_WIDTH_PX = 1920

        /** 横屏紧凑卡片：屏宽 26%。 */
        const val COMPACT_WIDTH_RATIO = 0.26f

        /** 横屏标准（大尺寸）卡片：屏宽 32%。 */
        const val STANDARD_WIDTH_RATIO = 0.32f

        /** 竖屏抓拍画面高度占屏高比例：紧凑 42%，大尺寸 50%。 */
        const val PORTRAIT_COMPACT_HEIGHT_RATIO = 0.42f
        const val PORTRAIT_STANDARD_HEIGHT_RATIO = 0.50f

        /** 左上角安全留白：屏宽 2.8%。 */
        const val MARGIN_RATIO = 0.028f

        private const val PADDING_AT_REF = 12f
        private const val HEADER_AT_REF = 44f
        private const val FOOTER_AT_REF = 54f

        /** 小于该宽高比视为竖幅画面（如门锁 480×800 = 0.6）。 */
        fun isPortraitRatio(ratio: Float): Boolean = ratio in 0.1f..0.95f

        fun compute(
            screenWidthPx: Int,
            screenHeightPx: Int,
            compact: Boolean = true,
            contentAspectRatio: Float? = null
        ): OverlayGeometry {
            val w = screenWidthPx.coerceAtLeast(320)
            val h = screenHeightPx.coerceAtLeast(240)
            val scale = w / REFERENCE_WIDTH_PX.toFloat()
            val margin = (w * MARGIN_RATIO).roundToInt()
            val padding = (PADDING_AT_REF * scale).roundToInt()
            val ratio = contentAspectRatio ?: 16f / 9f
            val portrait = isPortraitRatio(ratio)

            val videoHeight: Int
            val innerWidth: Int
            if (portrait) {
                val targetRatio = if (compact) PORTRAIT_COMPACT_HEIGHT_RATIO else PORTRAIT_STANDARD_HEIGHT_RATIO
                val chrome = ((HEADER_AT_REF + FOOTER_AT_REF) * scale).roundToInt() + padding * 2 + (20f * scale).roundToInt()
                val maxVideoH = (h - margin * 2 - chrome).coerceAtLeast((h * 0.25f).toInt())
                videoHeight = (h * targetRatio).roundToInt().coerceAtMost(maxVideoH)
                innerWidth = (videoHeight * ratio).roundToInt().coerceAtLeast(120)
            } else {
                val cardW = (w * (if (compact) COMPACT_WIDTH_RATIO else STANDARD_WIDTH_RATIO)).roundToInt()
                innerWidth = (cardW - padding * 2).coerceAtLeast(160)
                videoHeight = (innerWidth * 9f / 16f).roundToInt()
            }

            val cardWidth = innerWidth + padding * 2
            val chrome = ((HEADER_AT_REF + FOOTER_AT_REF) * scale).roundToInt() + padding * 2
            val cardHeight = (videoHeight + chrome).coerceAtMost(h - margin * 2)
            return OverlayGeometry(
                cardWidthPx = cardWidth,
                videoHeightPx = videoHeight,
                cardHeightPx = cardHeight,
                marginPx = margin,
                scale = scale,
                x = margin,
                y = margin,
                isPortrait = portrait
            )
        }
    }
}
