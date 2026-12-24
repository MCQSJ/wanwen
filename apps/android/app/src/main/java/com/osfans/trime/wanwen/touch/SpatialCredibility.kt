/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import com.osfans.trime.wanwen.WanwenSpec

/**
 * 落点亚军连续置信度映射（纯 Kotlin，零 Android 依赖）。
 *
 * 将触控层计算的键缝偏离度 `spatialAltGap` 连续映射为引擎音节图边的 log-prob 罚分：
 * - 紧贴两键缝隙（`gap = 0`）→ [SEAM_CREDIBILITY]（`-0.85`，轻罚，方便语言模型整句翻案）；
 * - 靠近外缘截止线（`gap = maxGap`）→ [EDGE_CREDIBILITY]（`-3.40`，重罚，仅在原路径极不通顺时翻盘）；
 * - 超出 `maxGap` 或非有限/负值 → `null`（不注入备选边，绝不干扰正常点按）。
 */
object SpatialCredibility {
    const val SEAM_CREDIBILITY = -0.85
    const val EDGE_CREDIBILITY = -3.40
    const val MIN_CREDIBILITY = -5.80
    const val MAX_CREDIBILITY = -0.50

    fun credibilityForGap(
        gap: Float,
        maxGap: Float = WanwenSpec.TOUCH_SPATIAL_GAP_MAX,
    ): Double? {
        if (!gap.isFinite() || gap < 0f || maxGap <= 0f || gap > maxGap) return null
        val t = (gap / maxGap).toDouble().coerceIn(0.0, 1.0)
        return (SEAM_CREDIBILITY + (EDGE_CREDIBILITY - SEAM_CREDIBILITY) * t)
            .coerceIn(MIN_CREDIBILITY, MAX_CREDIBILITY)
    }
}
