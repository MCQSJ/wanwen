/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import com.osfans.trime.R

/**
 * HyperOS 风格纯色徽章与底栏图标解析器：
 * 全部采用官方 Google Material Symbols Rounded（Apache-2.0，24x24 光学网格）矢量资源，
 * 彻底替代手绘 Canvas 几何图形，运行时统一 tint。
 */
fun hyperGlyphDrawable(
    context: Context,
    icon: WanwenIcon,
    color: Int,
    filled: Boolean = true,
): Drawable? {
    val resId = resolveHyperGlyphRes(icon, filled)
    return runCatching {
        ContextCompat.getDrawable(context, resId)?.mutate()?.also {
            DrawableCompat.setTint(it, color)
        }
    }.getOrNull()
}

private fun resolveHyperGlyphRes(
    icon: WanwenIcon,
    filled: Boolean,
): Int =
    when (icon) {
        WanwenIcon.HOME -> if (filled) R.drawable.ic_wf_home else R.drawable.ic_wf_home_outline
        WanwenIcon.KEYBOARD -> if (filled) R.drawable.ic_wf_keyboard else R.drawable.ic_wf_keyboard_outline
        WanwenIcon.LAYERS -> if (filled) R.drawable.ic_wf_layers else R.drawable.ic_wf_layers_outline
        WanwenIcon.USER -> if (filled) R.drawable.ic_wf_user else R.drawable.ic_wf_user_outline
        WanwenIcon.SLIDERS -> R.drawable.ic_wf_sliders
        WanwenIcon.SETTINGS -> R.drawable.ic_wf_settings
        WanwenIcon.COPY -> R.drawable.ic_wf_copy
        WanwenIcon.TEXT_CURSOR, WanwenIcon.EDIT -> R.drawable.ic_wf_edit
        WanwenIcon.TYPE -> R.drawable.ic_wf_type
        WanwenIcon.LAYOUT_GRID -> R.drawable.ic_wf_dialpad
        WanwenIcon.PUZZLE -> R.drawable.ic_wf_puzzle
        WanwenIcon.DEVICE -> R.drawable.ic_wf_touch
        WanwenIcon.PANEL_LEFT -> R.drawable.ic_wf_symbols
        WanwenIcon.FLAME -> R.drawable.ic_wf_sound
        WanwenIcon.MOVE -> R.drawable.ic_wf_move
        WanwenIcon.SPARKLES, WanwenIcon.STAR -> R.drawable.ic_wf_sparkles
        WanwenIcon.VIBRATE -> R.drawable.ic_wf_vibrate
        WanwenIcon.MIC -> R.drawable.ic_wf_mic
        WanwenIcon.MIC_OFF -> R.drawable.ic_wf_mic_off
        WanwenIcon.CLOUD -> R.drawable.ic_wf_cloud
        WanwenIcon.CLOUD_OFF -> R.drawable.ic_wf_cloud_off
        WanwenIcon.SHIELD -> R.drawable.ic_wf_shield
        WanwenIcon.LOCK -> R.drawable.ic_wf_lock
        WanwenIcon.FILE_TEXT -> R.drawable.ic_wf_file_text
        WanwenIcon.TRASH, WanwenIcon.DELETE -> R.drawable.ic_wf_trash
        WanwenIcon.GLOBE -> R.drawable.ic_wf_globe
        WanwenIcon.INFO -> R.drawable.ic_wf_info
        WanwenIcon.ALERT -> R.drawable.ic_wf_alert
        WanwenIcon.HELP -> R.drawable.ic_wf_help
        WanwenIcon.CLOCK, WanwenIcon.HISTORY -> R.drawable.ic_wf_clock
        WanwenIcon.MOON -> R.drawable.ic_wf_moon
        WanwenIcon.PLUS -> R.drawable.ic_wf_plus
        WanwenIcon.SEARCH -> R.drawable.ic_wf_search
        WanwenIcon.STICKER -> R.drawable.ic_wf_sticker
        WanwenIcon.SUN -> R.drawable.ic_wf_sun
        WanwenIcon.DOWNLOAD -> R.drawable.ic_wf_download
        WanwenIcon.REFRESH -> R.drawable.ic_wf_refresh
        WanwenIcon.CHECK, WanwenIcon.CHECK_CIRCLE -> R.drawable.ic_wf_check_circle
        WanwenIcon.CHART_COLUMN, WanwenIcon.TREND -> R.drawable.ic_wf_chart
        else -> R.drawable.ic_wf_grid
    }
