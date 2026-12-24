/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.osfans.trime.wanwen.ui2.WanwenTheme

/** 键盘选择面板里的一项：**只列真实可用**（没有实现的项不进列表，不画假卡） */
enum class KbdOption(
    val glyph: Glyph,
    val label: String,
) {
    PINYIN(Glyph.KEYBOARD, "26 键拼音"),
    NINE(Glyph.SYMBOLS, "9 键拼音"),
    ENGLISH(Glyph.LANG, "英文"),
    FLOATING(Glyph.EDIT, "悬浮键盘"),
}

/** 键盘选择面板选完之后要做什么（服务层执行） */
interface KbdSelectHost {
    fun onPickKbd(option: KbdOption)

    fun onOpenSystemImePicker()

    fun onFloatingState(): Boolean
}

/**
 * 键盘选择面板：**满幅** 4 列共享玻璃圆钮网格（[GlassCircleGrid]）。
 *
 * - 只摆核心模式：26 键拼音 / 9 键拼音 / 英文 / 悬浮键盘（4 列正好 1 整行）；
 * - 每项：58dp 玻璃圆钮 + 居中图标 + 下方短标题，当前项带薄荷绿描边环；
 * - 右上角地球图标就地打开系统输入法选择器。
 */
class KeyboardSelectPanel(
    context: Context,
    private val host: KbdSelectHost,
) : ImePanelScaffold(context, "键盘选择") {
    private val density = resources.displayMetrics.density
    private val grid =
        GlassCircleGrid(context, columns = 4).apply {
            onPick = { cell -> host.onPickKbd(cell.payload as KbdOption) }
        }

    init {
        onBack = { close() }
        body.addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // 方案 A：地球图标放标题栏右上角，系统输入法切换不再占底部一条横栏
        headerActions.addView(
            PanelIconButton(context).apply {
                glyph = Glyph.LANG
                iconDp = 18f
                contentDescription = "切换输入法"
                onTap = { host.onOpenSystemImePicker() }
            },
            LinearLayout.LayoutParams((48f * density).toInt(), LayoutParams.MATCH_PARENT),
        )
        visibility = View.GONE
        refresh()
    }

    override fun setBottomInset(px: Int) {
        super.setBottomInset(px)
        grid.setBottomInset(px)
    }

    override fun onHapticModeChanged(mode: HapticMode) {
        grid.hapticMode = mode
    }

    /** 按当前状态重画勾选（每次打开 / 切完键盘后调） */
    fun refresh(
        layoutId: String = "",
        ascii: Boolean = false,
    ) {
        val floating = host.onFloatingState()
        val items =
            KbdOption.entries.map { option ->
                val checked =
                    when (option) {
                        KbdOption.PINYIN -> layoutId == KeyLayout.letters.id && !ascii
                        KbdOption.NINE -> layoutId == KeyLayout.t9.id && !ascii
                        KbdOption.ENGLISH -> layoutId == KeyLayout.letters.id && ascii
                        KbdOption.FLOATING -> floating
                    }
                ImeCell(option.glyph, option.label, option, checked)
            }
        grid.submit(items)
    }

    fun open(
        layoutId: String,
        ascii: Boolean,
    ) {
        if (visibility == VISIBLE) return
        refresh(layoutId, ascii)
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(WanwenTheme.T_FADE).start()
    }

    fun close() {
        if (visibility != VISIBLE) return
        animate().cancel()
        visibility = GONE
        alpha = 1f
    }

    fun isOpen(): Boolean = visibility == VISIBLE
}
