/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout

/**
 * 键盘顶上那条 **58dp 固定槽**：工具栏与候选栏住在同一个槽里，同一时刻只露一个。
 *
 * 以前是「独立顶栏 52 + 候选槽 58」两条常驻，有候选时顶栏还在，两条一起把键盘顶高
 * 110dp；数字层又把槽整条 GONE 掉，键区多吃 58dp ⇒ 切层 / 开面板时高度来回跳
 * （主人：「符号，表情，数字键盘，高度经常和候选打架」）。现在只有这一条：
 *
 * - 有组合串 / 有候选 / 部署进行中 → 候选栏
 * - 系统把密码管理器的凭据建议塞进来（Android 11+ 内联自动填充）→ 那几条建议
 * - 有剪贴板提示 / 粘贴撤销条 → 提示条
 * - 其余（空闲、数字层、搜索模式）→ **工具栏**（品牌 + 六个动作）
 *
 * 优先级由 [SlotPolicy] 判（纯函数、可单测），这里只负责「换得干净」：被中途打断时
 * 把 alpha / visibility 复位，不留半透明残影。
 *
 * 高度恒为 [WanwenSpec.SLOT_BAR_HEIGHT_DP]，**不隐藏、组合也不加高**——键盘顶边不动。
 */
class SlotBar(
    context: Context,
) : FrameLayout(context) {
    private val slotHeight = (WanwenSpec.SLOT_BAR_HEIGHT_DP * resources.displayMetrics.density).toInt()

    private var candidateView: View? = null
    private var inlineView: View? = null
    private var suggestionView: View? = null
    private var toolbarView: View? = null

    /** 现在槽里是不是候选（初值是「否」= 工具栏在位） */
    private var showingCandidates = false

    /** 现在槽里是不是系统的凭据建议（内联自动填充）；有候选时候选优先，空闲时恢复 */
    private var showingInline = false

    /** 现在槽里是不是剪贴板 / 撤销条；为真时工具栏让位 */
    private var showingSuggestion = false

    /** 当前提示条是否为撤销态（粘贴 / 退格快删撤销优先于 inline 凭据） */
    private var showingUndo = false

    /** 任一全幅覆盖层面板打开时全部 GONE，防止跨进程 SurfaceView 穿透 */
    private var overlayOpen = false

    init {
        setBackgroundColor(WanwenSpec.COLOR_KEYBOARD_CANVAS)
    }

    /** 主题调色板变化后刷新槽位底色 */
    fun refreshTheme() {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        invalidate()
    }

    /**
     * 把四个视图挂进槽里（后挂的在上层）：候选、系统凭据建议、剪贴板条、工具栏。
     *
     * 凭据建议 / 剪贴板条只占槽位本身的高度（`Gravity.CENTER_VERTICAL`），
     * 槽位总高一点不改；工具栏与候选栏铺满整条。
     */
    fun bind(
        candidate: View,
        inline: View,
        suggestion: View?,
        toolbar: View,
    ) {
        candidateView = candidate
        inlineView = inline
        suggestionView = suggestion
        toolbarView = toolbar
        removeAllViews()
        addView(
            candidate,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(
            toolbar,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(
            inline,
            LayoutParams(LayoutParams.MATCH_PARENT, slotHeight, Gravity.CENTER_VERTICAL),
        )
        if (suggestion != null) {
            addView(
                suggestion,
                LayoutParams(LayoutParams.MATCH_PARENT, slotHeight, Gravity.CENTER_VERTICAL),
            )
        }
        showingCandidates = false
        showingInline = false
        showingSuggestion = false
        inline.visibility = GONE
        suggestion?.visibility = GONE
        applyVisibility()
    }

    /** 现在槽里露的是候选吗（服务层用它判要不要重复下发） */
    val isShowingCandidates: Boolean get() = showingCandidates

    /** 现在槽里露的是系统凭据建议吗 */
    val isShowingInline: Boolean get() = showingInline

    /** 现在槽里露的是剪贴板 / 撤销条吗 */
    val isShowingSuggestion: Boolean get() = showingSuggestion

    /** 现在槽里露的是工具栏吗（验收读数用） */
    val isShowingToolbar: Boolean get() =
        SlotPolicy.choose(showingInline, showingCandidates, showingSuggestion, showingUndo, overlayOpen) == SlotContent.TOOLBAR

    /** 现在槽里露的是谁（日志 / 验收读数用） */
    val currentContent: SlotContent get() =
        SlotPolicy.choose(showingInline, showingCandidates, showingSuggestion, showingUndo, overlayOpen)

    /**
     * 显示 / 收起剪贴板或撤销条。
     *
     * 撤销态优先于 inline 凭据，因此不再在 `showingInline` 时提前返回。
     */
    fun showSuggestion(
        show: Boolean,
        undo: Boolean = false,
    ) {
        if (suggestionView == null) return
        val nextUndo = show && undo
        if (show && !overlayOpen) visibility = VISIBLE
        if (showingSuggestion == show && showingUndo == nextUndo) return
        showingSuggestion = show
        showingUndo = nextUndo
        applyVisibility()
    }

    /** 覆盖层面板打开 / 关闭：打开时强制隐藏全部槽位子视图（含 inline SurfaceView） */
    fun setOverlayOpen(open: Boolean) {
        if (overlayOpen == open) return
        overlayOpen = open
        applyVisibility()
    }

    /**
     * 换槽里的内容。同一个状态重复调用什么都不做（避免每次按键都重跑一遍）。
     *
     * 候选优先于内联建议：正在输入时不能被系统建议盖死；候选清空后又恢复 inline。
     *
     * @param animate 沿用旧参数，切换已统一为直接换，保留只为调用点不用改
     */
    @Suppress("UNUSED_PARAMETER")
    fun showCandidates(
        show: Boolean,
        animate: Boolean = true,
    ) {
        if (show == showingCandidates) return
        showingCandidates = show
        applyVisibility()
    }

    /**
     * 显示 / 收起系统凭据建议。
     *
     * 收起后按 [showingCandidates] 恢复候选或工具栏——**不改**那个状态本身：
     * 它记的是「引擎那边有没有候选」，与我们临时让位无关。
     */
    fun showInline(show: Boolean) {
        if (inlineView == null) return
        if (show && !overlayOpen) visibility = VISIBLE
        if (showingInline == show) return
        showingInline = show
        applyVisibility()
    }

    /** 四个视图的可见性只在这里改，别处改容易漏掉互斥关系 */
    private fun applyVisibility() {
        val candidate = candidateView
        val inline = inlineView
        val suggestion = suggestionView
        val toolbar = toolbarView
        candidate?.animate()?.cancel()
        candidate?.alpha = 1f
        inline?.alpha = 1f
        when (SlotPolicy.choose(showingInline, showingCandidates, showingSuggestion, showingUndo, overlayOpen)) {
            SlotContent.HIDDEN -> {
                inline?.visibility = GONE
                candidate?.visibility = GONE
                toolbar?.visibility = GONE
                suggestion?.visibility = GONE
            }

            SlotContent.INLINE -> {
                candidate?.visibility = GONE
                toolbar?.visibility = GONE
                suggestion?.visibility = GONE
                inline?.visibility = VISIBLE
            }

            SlotContent.CANDIDATES -> {
                // 候选优先于剪贴板：正在输入时不能被剪贴板提示整条盖掉
                inline?.visibility = GONE
                toolbar?.visibility = GONE
                suggestion?.visibility = GONE
                candidate?.visibility = VISIBLE
            }

            SlotContent.SUGGESTION -> {
                inline?.visibility = GONE
                candidate?.visibility = GONE
                toolbar?.visibility = GONE
                suggestion?.visibility = VISIBLE
            }

            SlotContent.TOOLBAR -> {
                inline?.visibility = GONE
                candidate?.visibility = GONE
                suggestion?.visibility = GONE
                toolbar?.visibility = VISIBLE
            }
        }
    }
}
