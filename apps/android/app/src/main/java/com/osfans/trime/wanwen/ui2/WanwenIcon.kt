/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.widget.ImageView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import com.osfans.trime.R

/**
 * 图标：一套 Lucide（ISC，24 网格 / 1.75 线宽），不手绘、不用 emoji 当图标。
 *
 * 资源由 `wanwen-ui-kit/assets/icons` 下的 Lucide SVG 生成（脚本化转换，保证与规格板同形），
 * 颜色一律运行时 tint：同一个 drawable 可以出现在任何底色上。
 */
enum class WanwenIcon(
    val drawable: Int,
) {
    ARROW_LEFT(R.drawable.ic_w_arrow_left),
    CHART_COLUMN(R.drawable.ic_w_chart_column),
    CHECK(R.drawable.ic_w_check),
    CHEVRON_DOWN(R.drawable.ic_w_chevron_down),
    CHEVRON_RIGHT(R.drawable.ic_w_chevron_right),
    CHEVRONS_UP(R.drawable.ic_w_chevrons_up),
    ALERT(R.drawable.ic_w_circle_alert),
    CHECK_CIRCLE(R.drawable.ic_w_circle_check),
    HELP(R.drawable.ic_w_circle_help),
    CLOCK(R.drawable.ic_w_clock),
    CLOUD_OFF(R.drawable.ic_w_cloud_off),
    CLOUD(R.drawable.ic_w_cloud),
    COPY(R.drawable.ic_w_copy),
    ENTER(R.drawable.ic_w_corner_down_left),
    DELETE(R.drawable.ic_w_delete),
    DOWNLOAD(R.drawable.ic_w_download),
    MORE(R.drawable.ic_w_ellipsis),
    EYE(R.drawable.ic_w_eye),
    FILE_TEXT(R.drawable.ic_w_file_text),
    FLAME(R.drawable.ic_w_flame),
    GLOBE(R.drawable.ic_w_globe),
    HISTORY(R.drawable.ic_w_history),
    HOME(R.drawable.ic_w_house),
    INBOX(R.drawable.ic_w_inbox),
    INFO(R.drawable.ic_w_info),
    KEYBOARD(R.drawable.ic_w_keyboard),
    LAYERS(R.drawable.ic_w_layers),
    LAYOUT_GRID(R.drawable.ic_w_layout_grid),
    MENU(R.drawable.ic_w_menu),
    MIC_OFF(R.drawable.ic_w_mic_off),
    MIC(R.drawable.ic_w_mic),
    MINUS(R.drawable.ic_w_minus),
    DEVICE(R.drawable.ic_w_monitor_smartphone),
    MOON(R.drawable.ic_w_moon),
    MOVE(R.drawable.ic_w_move),
    PANEL_LEFT(R.drawable.ic_w_panel_left),
    PIN(R.drawable.ic_w_pin),
    PLUS(R.drawable.ic_w_plus),
    PUZZLE(R.drawable.ic_w_puzzle),
    REFRESH(R.drawable.ic_w_refresh_cw),
    SEARCH(R.drawable.ic_w_search),
    SETTINGS(R.drawable.ic_w_settings_2),
    SHIELD(R.drawable.ic_w_shield),
    SLIDERS(R.drawable.ic_w_sliders_horizontal),
    SPARKLES(R.drawable.ic_w_sparkles),
    EDIT(R.drawable.ic_w_square_pen),
    STICKER(R.drawable.ic_w_sticker),
    SUN(R.drawable.ic_w_sun),
    TEXT_CURSOR(R.drawable.ic_w_text_cursor_input),
    TRASH(R.drawable.ic_w_trash_2),
    TREND(R.drawable.ic_w_trending_up),
    TYPE(R.drawable.ic_w_type),
    USER(R.drawable.ic_w_user_round),
    VIBRATE(R.drawable.ic_w_vibrate),
    CLOSE(R.drawable.ic_w_x),
    KEY(R.drawable.ic_w_pin),
    LOCK(R.drawable.ic_w_shield),
    STAR(R.drawable.ic_w_sparkles),
    ;

    /** 20dp 的图标视图（可视尺寸由调用方给，命中区由容器给） */
    fun view(
        context: Context,
        sizeDp: Int = WanwenTheme.D_ICON_M,
        color: Int = WanwenTheme.ink,
    ): ImageView = iconView(context, this, sizeDp, color)
}

/** 取一枚按尺寸渲染、按颜色 tint 的图标 */
fun iconView(
    context: Context,
    icon: WanwenIcon,
    sizeDp: Int,
    color: Int,
): ImageView {
    val px = WanwenTheme.dp(context, sizeDp.toFloat())
    return ImageView(context).apply {
        val tinted =
            runCatching {
                ContextCompat.getDrawable(context, icon.drawable)?.mutate()?.also {
                    DrawableCompat.setTint(it, color)
                }
            }.getOrNull()
        if (tinted != null) setImageDrawable(tinted) else setImageResource(icon.drawable)
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = android.view.ViewGroup.LayoutParams(px, px)
        isClickable = false
        isFocusable = false
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}
