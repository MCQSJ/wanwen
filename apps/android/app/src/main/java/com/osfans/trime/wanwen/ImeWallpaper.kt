/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import kotlin.math.roundToInt

/**
 * 纯 Kotlin 键盘壁纸参数与对比度数学逻辑（零 Android 依赖，供 JVM 单测直接覆盖）。
 */
object ImeWallpaperLogic {
    const val BLUR_MIN_DP = 0f
    const val BLUR_MAX_DP = 24f
    const val BLUR_STEP_DP = 1f
    const val BLUR_DEFAULT_DP = 0f

    const val DIM_MIN_PERCENT = -50
    const val DIM_MAX_PERCENT = 70
    const val DIM_STEP_PERCENT = 5
    const val DIM_DEFAULT_PERCENT = 20

    const val KEY_ALPHA_MIN = 0
    const val KEY_ALPHA_MAX = 100
    const val KEY_ALPHA_STEP = 5
    const val KEY_ALPHA_DEFAULT = 82

    const val MAX_WIDTH_PX = 1080
    const val MAX_HEIGHT_PX = 640
    const val JPEG_QUALITY = 88

    /** 键帽不透明度低于此阈值时，键帽文字自动切换为自适应壁纸对比度色 */
    const val TRANSPARENT_INK_ALPHA_THRESHOLD = 65

    /** 键帽不透明度低于此阈值时，隐藏键帽投影避免透明玻璃上的灰脏底边 */
    const val HIDE_SHADOW_ALPHA_THRESHOLD = 30

    /**
     * 计算叠加明暗遮罩后的有效亮度（0..1）。
     * - [dimPercent] >= 0：叠加黑色遮罩压暗；
     * - [dimPercent] < 0：叠加白色遮罩提亮。
     */
    fun computeEffectiveLuminance(
        baseLuma: Float,
        dimPercent: Int,
    ): Float {
        val base = baseLuma.coerceIn(0f, 1f)
        val dim = dimPercent.coerceIn(DIM_MIN_PERCENT, DIM_MAX_PERCENT)
        val eff =
            if (dim >= 0) {
                val alpha = dim / 100f
                base * (1f - alpha)
            } else {
                val alpha = (-dim) / 100f
                base * (1f - alpha) + alpha
            }
        return eff.coerceIn(0f, 1f)
    }

    /** 有效亮度偏暗时返回 true（使用浅色/白色文字），偏亮时返回 false（使用深色文字） */
    fun shouldUseLightInk(effectiveLuma: Float): Boolean = effectiveLuma.coerceIn(0f, 1f) < 0.52f

    /** 当键帽半透明且背景落在灰区（对比度易不足）时，开启轻文字描边兜底 */
    fun needsTextStroke(
        effectiveLuma: Float,
        keyAlphaPercent: Int,
    ): Boolean {
        val alpha = keyAlphaPercent.coerceIn(KEY_ALPHA_MIN, KEY_ALPHA_MAX)
        val luma = effectiveLuma.coerceIn(0f, 1f)
        return alpha < 55 && luma in 0.30f..0.72f
    }

    /** 生成叠加在壁纸之上的明暗遮罩 ARGB（0 表示无遮罩） */
    fun overlayColor(dimPercent: Int): Int {
        val dim = dimPercent.coerceIn(DIM_MIN_PERCENT, DIM_MAX_PERCENT)
        if (dim == 0) return 0
        return if (dim > 0) {
            val alpha = (dim / 100f * 255f).roundToInt().coerceIn(0, 255)
            (alpha shl 24)
        } else {
            val alpha = ((-dim) / 100f * 255f).roundToInt().coerceIn(0, 255)
            (alpha shl 24) or 0x00FFFFFF
        }
    }

    /** 按百分比缩放键帽基础色的 alpha 通道 */
    fun applyKeyCapAlpha(
        argb: Int,
        keyAlphaPercent: Int,
    ): Int {
        val pct = keyAlphaPercent.coerceIn(KEY_ALPHA_MIN, KEY_ALPHA_MAX)
        val baseA = (argb ushr 24) and 0xFF
        val newA = (baseA * pct / 100f).roundToInt().coerceIn(0, 255)
        return (newA shl 24) or (argb and 0x00FFFFFF)
    }

    /** 计算采样像素数组的 Rec.709 平均亮度（0..1）；空数组返回 0.5f */
    fun computeBaseLuma(argbPixels: IntArray): Float {
        if (argbPixels.isEmpty()) return 0.5f
        var sum = 0.0
        for (px in argbPixels) {
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            sum += (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
        }
        return (sum / argbPixels.size).toFloat().coerceIn(0f, 1f)
    }

    /** 计算全 API 通用降采样双线性模糊的缩小倍率 */
    fun blurDownsampleFactor(blurDp: Float): Int {
        val d = blurDp.coerceIn(BLUR_MIN_DP, BLUR_MAX_DP)
        if (d <= 0.5f) return 1
        return (1f + d / 2f).roundToInt().coerceIn(2, 14)
    }
}
