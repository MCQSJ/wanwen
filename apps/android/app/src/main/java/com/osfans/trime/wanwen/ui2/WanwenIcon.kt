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
    ARROW_DOWN(R.drawable.ic_w_arrow_down),
    ARROW_LEFT(R.drawable.ic_w_arrow_left),
    ARROW_UP(R.drawable.ic_w_arrow_up),
    AWARD(R.drawable.ic_w_award),
    BACKUP(R.drawable.ic_w_archive_restore),
    BASE_DICT(R.drawable.ic_w_library),
    BOOK(R.drawable.ic_w_book_open),
    BOT(R.drawable.ic_w_bot),
    BRAIN(R.drawable.ic_w_brain),
    BUG(R.drawable.ic_w_bug),
    CATEGORY(R.drawable.ic_w_shapes),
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
    CPU(R.drawable.ic_w_cpu),
    ENTER(R.drawable.ic_w_corner_down_left),
    DELETE(R.drawable.ic_w_delete),
    DOWNLOAD(R.drawable.ic_w_download),
    MORE(R.drawable.ic_w_ellipsis),
    EYE(R.drawable.ic_w_eye),
    FILE_TEXT(R.drawable.ic_w_file_text),
    FLAME(R.drawable.ic_w_flame),
    FLOATING(R.drawable.ic_w_picture_in_picture_2),
    GLOBE(R.drawable.ic_w_globe),
    HISTORY(R.drawable.ic_w_history),
    HISTORY_OFF(R.drawable.ic_w_history),
    HOME(R.drawable.ic_w_house),
    INBOX(R.drawable.ic_w_inbox),
    INFO(R.drawable.ic_w_info),
    KEY_ROUND(R.drawable.ic_w_key_round),
    KEYBOARD(R.drawable.ic_w_keyboard),
    LAYERS(R.drawable.ic_w_layers),
    LAYOUT_GRID(R.drawable.ic_w_layout_grid),
    LINK(R.drawable.ic_w_link_2),
    MAP_PIN(R.drawable.ic_w_map_pin),
    MENU(R.drawable.ic_w_menu),
    MESSAGE_CIRCLE(R.drawable.ic_w_message_circle),
    MESSAGE_TEXT(R.drawable.ic_w_message_square_text),
    MIC_OFF(R.drawable.ic_w_mic_off),
    MIC(R.drawable.ic_w_mic),
    MINUS(R.drawable.ic_w_minus),
    DEVICE(R.drawable.ic_w_monitor_smartphone),
    MOON(R.drawable.ic_w_moon),
    MOVE(R.drawable.ic_w_move),
    PALETTE(R.drawable.ic_w_palette),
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
    EXPORT(R.drawable.ic_w_upload),
    FILE_UPLOAD(R.drawable.ic_w_file_up),
    FONT(R.drawable.ic_w_a_large_small),
    FORM_DEVICES(R.drawable.ic_w_devices),
    GESTURE(R.drawable.ic_w_hand),
    IMPORT(R.drawable.ic_w_folder_open),
    LICENSE(R.drawable.ic_w_scale),
    MODEL_NETWORK(R.drawable.ic_w_network),
    ONE_HAND(R.drawable.ic_w_panel_right),
    RSS(R.drawable.ic_w_rss),
    SMILE(R.drawable.ic_w_smile),
    SPEED(R.drawable.ic_w_gauge),
    SPELL_CHECK(R.drawable.ic_w_spell_check),
    STICKER(R.drawable.ic_w_sticker),
    STORE(R.drawable.ic_w_store),
    SUN(R.drawable.ic_w_sun),
    SYMBOLS(R.drawable.ic_w_omega),
    TEXT_CURSOR(R.drawable.ic_w_text_cursor_input),
    TIMER(R.drawable.ic_w_timer),
    TOOLBAR(R.drawable.ic_w_panel_top),
    TOUCH(R.drawable.ic_w_pointer),
    TRANSLATE(R.drawable.ic_w_languages),
    TRASH(R.drawable.ic_w_trash_2),
    TREND(R.drawable.ic_w_trending_up),
    TYPE(R.drawable.ic_w_type),
    UPDATE(R.drawable.ic_w_circle_arrow_up),
    USER(R.drawable.ic_w_user_round),
    USER_DICT(R.drawable.ic_w_book_user),
    VIBRATE(R.drawable.ic_w_vibrate),
    VOLUME(R.drawable.ic_w_volume_2),
    WRENCH(R.drawable.ic_w_wrench),
    CLOSE(R.drawable.ic_w_x),
    KEY(R.drawable.ic_w_key_round),
    LOCK(R.drawable.ic_w_lock),
    STAR(R.drawable.ic_w_star),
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
