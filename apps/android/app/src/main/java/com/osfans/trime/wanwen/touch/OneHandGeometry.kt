/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import android.graphics.RectF

/** 单手模式：关闭 / 贴左 / 贴右 */
enum class OneHandMode {
    OFF,
    LEFT,
    RIGHT,
    ;

    val isActive: Boolean get() = this != OFF

    companion object {
        fun fromKey(key: String?): OneHandMode =
            entries.firstOrNull { it.name == key } ?: OFF
    }
}

/** 单手模式纯几何：键盘内容宽度约 84%，留空侧一条操作条（切换左右 / 恢复全宽） */
data class OneHandFrame(
    val contentWidthPx: Float,
    val offsetPx: Float,
    val stripLeftPx: Float,
    val stripRightPx: Float,
    val switchRect: RectF,
    val resetRect: RectF,
    val switchCx: Float,
    val switchCy: Float,
    val resetCx: Float,
    val resetCy: Float,
    val halfButtonPx: Float,
) {
    // 纯算术命中判定（不依赖 Android RectF.contains()，确保 JVM 单测可直跑且随 density 缩放）
    fun containsSwitch(x: Float, y: Float): Boolean =
        kotlin.math.abs(x - switchCx) <= halfButtonPx && kotlin.math.abs(y - switchCy) <= halfButtonPx

    fun containsReset(x: Float, y: Float): Boolean =
        kotlin.math.abs(x - resetCx) <= halfButtonPx && kotlin.math.abs(y - resetCy) <= halfButtonPx
}

object OneHandGeometry {
    const val CONTENT_FRACTION = 0.84f

    fun frame(
        widthPx: Float,
        heightPx: Float,
        mode: OneHandMode,
        density: Float,
    ): OneHandFrame? {
        if (mode == OneHandMode.OFF || widthPx <= 0f || heightPx <= 0f || density <= 0f) return null
        val content = widthPx * CONTENT_FRACTION
        val strip = widthPx - content
        val offset = if (mode == OneHandMode.RIGHT) strip else 0f
        // 操作条贴在留空侧中央：上方切换左右、下方恢复全宽
        val left = if (mode == OneHandMode.LEFT) content else 0f
        val right = if (mode == OneHandMode.LEFT) widthPx else strip
        val cx = (left + right) / 2f
        val cy = heightPx * 0.5f
        val button = 34f * density
        val gap = 16f * density
        val switch =
            RectF(
                cx - button / 2f,
                cy - button - gap / 2f,
                cx + button / 2f,
                cy - gap / 2f,
            )
        val reset =
            RectF(
                cx - button / 2f,
                cy + gap / 2f,
                cx + button / 2f,
                cy + gap / 2f + button,
            )
        return OneHandFrame(
            content,
            offset,
            left,
            right,
            switch,
            reset,
            cx,
            cy - gap / 2f - button / 2f,
            cx,
            cy + gap / 2f + button / 2f,
            button / 2f,
        )
    }
}
