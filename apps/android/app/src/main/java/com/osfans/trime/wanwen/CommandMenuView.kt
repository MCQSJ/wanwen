/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.ui2.WanwenTheme

import android.content.Context
import android.view.View

/**
 * 菜单里的一项（**数据驱动**：加一项只往 [MenuCatalog] 的列表里加一行，不动版式）。
 *
 * 8 项 4×2 满两排（去除了与顶栏/键面重复的符号、数字、编辑、表情、键盘选择及低频关于），
 * 专放打字时随手要用的快捷内容与即时开关；2–6 字纯中文、无花名与英文。
 */
enum class MenuCommand(
    val glyph: Glyph,
    val label: String,
) {
    CLIPBOARD(Glyph.CLIPBOARD, "剪贴板"),
    PHRASE(Glyph.PHRASE, "常用语"),
    ONE_HAND(Glyph.KEYBOARD, "单手模式"),
    FLOATING(Glyph.SELECT, "悬浮键盘"),
    TRADITIONAL(Glyph.LANG, "简繁转换"),
    AI_ASSIST(Glyph.PLUGIN, "智能助手"),
    APPEARANCE(Glyph.SLIDERS, "外观主题"),
    SETTINGS(Glyph.GEAR, "更多设置"),
}

/**
 * 菜单目录：**唯一数据源**。
 *
 * 8 项（4 列刚好 2 排）；以后加项自动按行往下长，超过可视高度就在网格里滚。
 */
object MenuCatalog {
    /** 4 列（IA §1.1）——列数写在这里，视口与单测共用同一个数 */
    const val COLUMNS = 4

    val items: List<MenuCommand> get() = MenuCommand.entries.toList()

    /** 这个条目数要几行（菜单 8 项 = 2 行；以后加项自动加行，不写死高度） */
    fun rows(
        columns: Int = COLUMNS,
        count: Int = items.size,
    ): Int = if (count <= 0) 0 else (count + columns - 1) / columns
}

/**
 * 菜单面板（顶栏第一个动作）：**满幅**，不是「白卡 + 下方空白」。
 *
 * 结构（`ImePanelScaffold`）：标题栏「菜单」+ 4 列网格（格高 88dp）+ 底栏状态行。
 * 外层直接铺画布，从顶栏下沿铺到键盘底；8 项两行也照铺满。
 * 点面板空白处 = 收起（不盖一层遮罩：面板只占键盘区，键盘本来就看不见）。
 */
class CommandMenuView(
    context: Context,
) : ImePanelScaffold(context, "菜单") {
    var onCommand: ((MenuCommand) -> Unit)? = null

    /** 开始收起 / 已经收起（服务层用来维护层栈） */
    var onDismiss: (() -> Unit)? = null

    var onClosed: (() -> Unit)? = null

    private val grid =
        GlassCircleGrid(context, MenuCatalog.COLUMNS).apply {
            submit(MenuCatalog.items.map { ImeCell(it.glyph, it.label, it) })
            onPick = { cell ->
                val command = cell.payload as MenuCommand
                onCommand?.invoke(command)
            }
        }

    init {
        onBack = { close() }
        // 网格吃满标题栏以下的整块面（不再挂一条「N 项 · 4 列」的装饰底栏：
        // 底栏只放能做的动作，计数不是决定）
        body.addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // 面板空白处点一下就收起（网格自己的点击已经被 RecyclerView 吃掉）
        setOnClickListener { close() }
        visibility = View.GONE
    }

    override fun setBottomInset(px: Int) {
        super.setBottomInset(px)
        grid.setBottomInset(px)
    }

    override fun onHapticModeChanged(mode: HapticMode) {
        grid.hapticMode = mode
    }

    fun open() {
        if (visibility == VISIBLE) return
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(WanwenTheme.T_FADE).start()
    }

    /** 收起：0ms 直接 GONE（面板之间切换不做全屏飞入，见 IA §1.1） */
    fun close() {
        if (visibility == GONE) return
        animate().cancel()
        visibility = GONE
        alpha = 1f
        onDismiss?.invoke()
        onClosed?.invoke()
    }

    fun isOpen(): Boolean = visibility == VISIBLE
}
