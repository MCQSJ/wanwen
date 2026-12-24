/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 中英文切换键（「中」/「英」）双字几何结果：所有坐标与字号均以调用方像素单位计，不依赖 `sp()` 系统字号缩放。
 */
data class LangKeyLayout(
    val zhCx: Float,
    val zhCy: Float,
    val zhSizePx: Float,
    val enCx: Float,
    val enCy: Float,
    val enSizePx: Float,
)

/**
 * 方案 A（大主字 + 右下角小辅字，去掉中间斜线）纯 Kotlin 几何计算器（零 Android 依赖）。
 *
 * - 宽键帽（`width > height * 1.25f`，如九键 / 横屏 / 悬浮）：水平并排留白，不画斜线；
 * - 标准 / 窄键帽（如竖屏 26 键 / 单手窄键 / 42dp 矮键）：左上「中」+ 右下「英」主次角标排布，
 *   按内框最小边动态封顶字号，保证任意宽高比、系统字体缩放与动画中间帧下均 **0 重叠、0 溢出**。
 */
object LangKeyGeometry {
    private const val WIDE_RATIO = 1.25f
    private const val PAD_X_RATIO = 0.11f
    private const val PAD_Y_RATIO = 0.10f

    fun compute(
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        zhActiveRatio: Float,
    ): LangKeyLayout {
        val ratio = zhActiveRatio.coerceIn(0f, 1f)
        val padX = width * PAD_X_RATIO
        val padY = height * PAD_Y_RATIO
        val innerLeft = left + padX
        val innerTop = top + padY
        val innerRight = left + width - padX
        val innerBottom = top + height - padY
        val innerW = (innerRight - innerLeft).coerceAtLeast(0f)
        val innerH = (innerBottom - innerTop).coerceAtLeast(0f)

        if (width > height * WIDE_RATIO) {
            val activeSize = minOf(innerH * 0.48f, innerW * 0.36f)
            val idleSize = activeSize * 0.68f
            val rawZhSize = idleSize + (activeSize - idleSize) * ratio
            val rawEnSize = activeSize + (idleSize - activeSize) * ratio
            val rawGap = maxOf(innerW * 0.09f, activeSize * 0.24f)
            val totalRawW = rawZhSize + rawGap + rawEnSize
            val scale = if (totalRawW > innerW && totalRawW > 0f) innerW / totalRawW else 1f
            val zhSize = rawZhSize * scale
            val enSize = rawEnSize * scale
            val gap = rawGap * scale
            val totalW = zhSize + gap + enSize
            val startX = left + (width - totalW) / 2f
            val cy = top + height / 2f
            return LangKeyLayout(
                zhCx = startX + zhSize / 2f,
                zhCy = cy,
                zhSizePx = zhSize,
                enCx = startX + zhSize + gap + enSize / 2f,
                enCy = cy,
                enSizePx = enSize,
            )
        }

        val cx = left + width / 2f
        val cy = top + height / 2f
        val minSide = minOf(width, height)
        val activeSize = minSide * 0.36f
        val idleSize = activeSize * 0.62f
        val rawZhSize = idleSize + (activeSize - idleSize) * ratio
        val rawEnSize = activeSize + (idleSize - activeSize) * ratio
        val rawGapX = minSide * 0.04f
        val rawShiftY = minSide * 0.14f
        val rawClusterW = rawZhSize + rawGapX + rawEnSize
        val rawClusterH = maxOf(rawZhSize, rawEnSize) + rawShiftY
        val scale =
            minOf(
                1f,
                if (rawClusterW > 0f) innerW / rawClusterW else 1f,
                if (rawClusterH > 0f) innerH / rawClusterH else 1f,
            )
        val zhSize = rawZhSize * scale
        val enSize = rawEnSize * scale
        val gapX = rawGapX * scale
        val shiftY = rawShiftY * scale
        val clusterW = zhSize + gapX + enSize
        return LangKeyLayout(
            zhCx = cx - clusterW / 2f + zhSize / 2f,
            zhCy = cy - shiftY / 2f,
            zhSizePx = zhSize,
            enCx = cx + clusterW / 2f - enSize / 2f,
            enCy = cy + shiftY / 2f,
            enSizePx = enSize,
        )
    }
}
