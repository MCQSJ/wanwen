/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 键面字的**两段式**排版：角标占顶部带，主字占下面那一条。
 *
 * 为什么要单列一套纯算术：旧做法是「角标按 5dp 内距钉在顶部、主字按键心居中」，
 * 两段各算各的、谁也不看谁 —— 44dp 键上括号 `(` `)` 的角标墨迹压到 15dp，主字墨迹从
 * 14.2dp 起，实测重叠 1dp；49dp 键上 `;` 也会贴住。这种错 1dp 的事靠肉眼看不出来，
 * 靠「同一公式算两边」又永远对得上，所以把判据做成可断言的数：
 *
 * ```
 * 角标带：[键顶 + CORNER_TOP_DP, + 角标最坏墨迹高]
 * 间隙  ：CORNER_MAIN_GAP_DP（硬口径 ≥ 2dp）
 * 主字带：[角标带下 + 间隙, 键底 − KEY_LABEL_BOTTOM_ROOM_DP]
 * 主字  ：墨迹中心落在主字带内；能居中就居中，放不下才在带内退让
 * ```
 *
 * 主字「能居中就居中」（而不是永远居中于带心）是刻意的：角标只有 10sp、带子很短，
 * 一旦主字被强行压到带心，字母会整体下坠 6–8dp，看着像掉出键帽。
 *
 * 这里不碰 `android.graphics`，JVM 单测直接传数进来断言间隙。
 */
object KeyLabelBands {
    /**
     * @param centerY 主字墨迹中心该放的 y（px）
     * @param overflow 主字带装不下这行字（调用方要缩字号）
     */
    data class Placement(
        val centerY: Float,
        val overflow: Boolean,
    )

    /** 角标墨迹顶端（px）—— 角标从这条线往下排，不再按 em 框基线算 */
    fun cornerInkTop(
        keyTop: Float,
        density: Float,
    ): Float = keyTop + WanwenSpec.CORNER_TOP_DP * density

    /**
     * 主字墨迹中心。
     *
     * @param cornerInkHeight 当前字号下**最坏**的角标墨迹高（同一排所有键共用同一个值，
     *   否则 `-`（1dp 高）与 `(`（10dp 高）会把两个键的主字顶到不同高度，一排字高低不齐）
     */
    fun place(
        keyTop: Float,
        keyBottom: Float,
        keyCenterY: Float,
        cornerInkHeight: Float,
        mainInkHeight: Float,
        density: Float,
    ): Placement {
        val gap = WanwenSpec.CORNER_MAIN_GAP_DP * density
        val bandTop = cornerInkTop(keyTop, density) + cornerInkHeight + gap
        val bandBottom = keyBottom - WanwenSpec.KEY_LABEL_BOTTOM_ROOM_DP * density
        val minCenter = bandTop + mainInkHeight / 2f
        val maxCenter = bandBottom - mainInkHeight / 2f
        if (minCenter > maxCenter + 0.01f) {
            // 带子装不下：先按带上沿摆，由调用方缩字号重算
            return Placement(minCenter, overflow = true)
        }
        return Placement(keyCenterY.coerceIn(minCenter, maxCenter), overflow = false)
    }

    /** 这一摆法实际留出的间隙（px）：给调试读数与单测用，与 [place] 同一套算式 */
    fun gapPx(
        keyTop: Float,
        cornerInkHeight: Float,
        centerY: Float,
        mainInkHeight: Float,
        density: Float,
    ): Float = (centerY - mainInkHeight / 2f) - (cornerInkTop(keyTop, density) + cornerInkHeight)
}
