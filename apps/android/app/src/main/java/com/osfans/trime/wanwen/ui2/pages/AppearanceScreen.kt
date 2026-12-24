/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.osfans.trime.wanwen.FloatingKeyboardPermission
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.rime.RimeCompat
import com.osfans.trime.wanwen.ui2.model.HapticBuckets
import com.osfans.trime.wanwen.ui2.model.SettingsCatalog

/**
 * 键盘（设置根页）：顶部搜索 + 视觉手感 / 智能与内容两大清晰分组，
 * 每行带统一圆角图标徽章 + 实时配置摘要副字，一眼掌握全部状态。
 */
class AppearanceScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/appearance", isRoot = false, title = "外观") {
    private val settings = host.settings
    private val preview = KbdPreview(ctx)
    private val sliders = mutableListOf<Pair<() -> Float, (Float) -> Unit>>()
    private val rows = mutableListOf<com.osfans.trime.wanwen.ui2.SliderRow>()

    override fun build() {
        val previewCard = SquircleCard(ctx, paddingDp = WanwenTheme.S3)
        previewCard.addView(preview, fullWidth(0))
        column.addView(previewCard, fullWidth(0))

        val card = SettingsGroup(ctx)
        addSlider(
            card,
            "键盘高度",
            WanwenSpec.KEYBOARD_HEIGHT_MIN_DP.toFloat(),
            WanwenSpec.KEYBOARD_HEIGHT_MAX_DP.toFloat(),
            1f,
            { settings.keyboardHeightDp.toFloat() },
            { settings.keyboardHeightDp = it.toInt() },
        )
        addSlider(
            card,
            "底部区域",
            WanwenSpec.BOTTOM_AREA_MIN_DP.toFloat(),
            WanwenSpec.BOTTOM_AREA_MAX_DP.toFloat(),
            2f,
            { settings.bottomAreaDp.toFloat() },
            { settings.bottomAreaDp = it.toInt() },
        )
        addSlider(
            card,
            "左右留白",
            WanwenSpec.KEYBOARD_SIDE_PADDING_MIN_DP.toFloat(),
            WanwenSpec.KEYBOARD_SIDE_PADDING_MAX_DP.toFloat(),
            1f,
            { settings.sidePaddingDp },
            { settings.sidePaddingDp = it },
        )
        addSlider(
            card,
            "键距",
            WanwenSpec.KEY_GAP_H_MIN_DP.toFloat(),
            WanwenSpec.KEY_GAP_H_MAX_DP.toFloat(),
            0.5f,
            { settings.keyGapDp },
            { settings.keyGapDp = it },
        )
        addSlider(
            card,
            "键帽圆角",
            WanwenSpec.KEY_RADIUS_MIN_DP.toFloat(),
            WanwenSpec.KEY_RADIUS_MAX_DP.toFloat(),
            0.5f,
            { settings.keyRadiusDp },
            { settings.keyRadiusDp = it },
        )
        card.actionRow("恢复本页默认") {
            WanwenDialog.show(
                ctx,
                "恢复本页默认",
                "只会重置外观这 5 项，不影响触感与词库设置。",
                confirm = "恢复",
                destructive = true,
            ) {
                settings.keyboardHeightDp = WanwenSpec.KEYBOARD_HEIGHT_DEFAULT_DP
                settings.bottomAreaDp = WanwenSpec.BOTTOM_AREA_DEFAULT_DP
                settings.sidePaddingDp = WanwenSpec.KEYBOARD_SIDE_PADDING_DP
                settings.keyGapDp = WanwenSpec.KEY_GAP_H_DP
                settings.keyRadiusDp = WanwenSpec.KEY_RADIUS_DP
                sliders.forEachIndexed { index, (read, _) -> rows[index].value = read() }
                preview.refresh()
                host.toast("已恢复外观默认")
            }
        }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    override fun onShown() {
        sliders.forEachIndexed { index, (read, _) -> rows[index].value = read() }
        preview.refresh()
    }

    private fun addSlider(
        card: SettingsGroup,
        title: String,
        min: Float,
        max: Float,
        step: Float,
        read: () -> Float,
        write: (Float) -> Unit,
    ) {
        val slider =
            com.osfans.trime.wanwen.ui2.SliderRow(ctx, title, min, max, step, "dp") { v ->
                if (step >= 1f) "${v.toInt()} dp" else "${"%.1f".format(v)} dp"
            }
        slider.value = read()
        slider.onChange { v ->
            write(v)
            preview.refresh()
        }
        sliders += read to write
        rows += slider
        card.addRow(slider)
    }
}
