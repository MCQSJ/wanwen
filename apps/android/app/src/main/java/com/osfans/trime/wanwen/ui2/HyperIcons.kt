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
        WanwenIcon.EDIT -> R.drawable.ic_wf_edit
        WanwenIcon.TEXT_CURSOR, WanwenIcon.MESSAGE_TEXT -> R.drawable.ic_wf_phrase
        WanwenIcon.MESSAGE_CIRCLE -> R.drawable.ic_wf_bubble
        WanwenIcon.TYPE -> R.drawable.ic_wf_type
        WanwenIcon.FONT -> R.drawable.ic_wf_font
        WanwenIcon.TRANSLATE -> R.drawable.ic_wf_translate
        WanwenIcon.LAYOUT_GRID -> R.drawable.ic_wf_dialpad
        WanwenIcon.PUZZLE -> R.drawable.ic_wf_puzzle
        WanwenIcon.WRENCH -> R.drawable.ic_wf_wrench
        WanwenIcon.DEVICE, WanwenIcon.FORM_DEVICES -> R.drawable.ic_wf_devices
        WanwenIcon.TOUCH -> R.drawable.ic_wf_touch
        WanwenIcon.ONE_HAND -> R.drawable.ic_wf_one_hand
        WanwenIcon.GESTURE -> R.drawable.ic_wf_gesture
        WanwenIcon.PANEL_LEFT, WanwenIcon.SYMBOLS -> R.drawable.ic_wf_symbol_omega
        WanwenIcon.FLOATING -> R.drawable.ic_wf_floating
        WanwenIcon.TOOLBAR -> R.drawable.ic_wf_toolbar
        WanwenIcon.PALETTE -> R.drawable.ic_wf_palette
        WanwenIcon.BOT -> R.drawable.ic_wf_bot
        WanwenIcon.BRAIN -> R.drawable.ic_wf_brain
        WanwenIcon.MODEL_NETWORK -> R.drawable.ic_wf_hub
        WanwenIcon.BOOK -> R.drawable.ic_wf_book
        WanwenIcon.BASE_DICT -> R.drawable.ic_wf_library_books
        WanwenIcon.USER_DICT -> R.drawable.ic_wf_dict_user
        WanwenIcon.CPU -> R.drawable.ic_wf_cpu
        WanwenIcon.MAP_PIN -> R.drawable.ic_wf_map_pin
        WanwenIcon.AWARD -> R.drawable.ic_wf_award
        WanwenIcon.CATEGORY -> R.drawable.ic_wf_category
        WanwenIcon.STORE -> R.drawable.ic_wf_store
        WanwenIcon.LINK -> R.drawable.ic_wf_link
        WanwenIcon.RSS -> R.drawable.ic_wf_rss
        WanwenIcon.BACKUP -> R.drawable.ic_wf_backup
        WanwenIcon.EXPORT -> R.drawable.ic_wf_export
        WanwenIcon.IMPORT -> R.drawable.ic_wf_import
        WanwenIcon.FILE_UPLOAD -> R.drawable.ic_wf_file_upload
        WanwenIcon.LICENSE -> R.drawable.ic_wf_license
        WanwenIcon.BUG -> R.drawable.ic_wf_bug
        WanwenIcon.SPELL_CHECK -> R.drawable.ic_wf_spellcheck
        WanwenIcon.INBOX -> R.drawable.ic_wf_inbox
        WanwenIcon.UPDATE -> R.drawable.ic_wf_update
        WanwenIcon.KEY_ROUND, WanwenIcon.KEY -> R.drawable.ic_wf_key
        WanwenIcon.FLAME, WanwenIcon.VOLUME -> R.drawable.ic_wf_sound
        WanwenIcon.MOVE -> R.drawable.ic_wf_move
        WanwenIcon.SPARKLES -> R.drawable.ic_wf_sparkles
        WanwenIcon.STAR -> R.drawable.ic_wf_star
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
        WanwenIcon.CLOCK -> R.drawable.ic_wf_clock
        WanwenIcon.HISTORY -> R.drawable.ic_wf_history
        WanwenIcon.HISTORY_OFF -> R.drawable.ic_wf_history_off
        WanwenIcon.TIMER -> R.drawable.ic_wf_timer
        WanwenIcon.SPEED -> R.drawable.ic_wf_speed
        WanwenIcon.MOON -> R.drawable.ic_wf_moon
        WanwenIcon.PLUS -> R.drawable.ic_wf_plus
        WanwenIcon.SEARCH -> R.drawable.ic_wf_search
        WanwenIcon.SMILE -> R.drawable.ic_wf_smile
        WanwenIcon.STICKER -> R.drawable.ic_wf_sticker
        WanwenIcon.SUN -> R.drawable.ic_wf_sun
        WanwenIcon.DOWNLOAD -> R.drawable.ic_wf_download
        WanwenIcon.REFRESH -> R.drawable.ic_wf_refresh
        WanwenIcon.CHECK, WanwenIcon.CHECK_CIRCLE -> R.drawable.ic_wf_check_circle
        WanwenIcon.CHART_COLUMN -> R.drawable.ic_wf_chart
        WanwenIcon.TREND -> R.drawable.ic_wf_trending_up
        else -> R.drawable.ic_wf_grid
    }
