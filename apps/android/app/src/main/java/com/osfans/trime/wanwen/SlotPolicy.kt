/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/** 固定槽里现在住着谁（同一时刻只有一个） */
enum class SlotContent {
    /** 任一全屏覆盖层（符号 / 表情 / 剪贴板 / 编辑 / AI / 菜单 / 键盘选择）打开时，顶槽全部隐藏，防跨进程 SurfaceView 穿透 */
    HIDDEN,

    /** 系统的内联自动填充（凭据建议）：候选清空且无撤销条时恢复显示 */
    INLINE,

    /** 候选栏：有组合串 / 有候选 / 词库正在编译 */
    CANDIDATES,

    /** 剪贴板提示 / 粘贴或快删撤销条 */
    SUGGESTION,

    /** 工具栏（品牌 + 动作）：没有别的东西可显示时的兜底 */
    TOOLBAR,
}

/**
 * 顶部固定槽的**纯策略**：高度与优先级。
 *
 * 槽位是键盘顶上唯一的一条：工具栏、候选栏、剪贴板条、系统凭据建议都住在里面，
 * 同一时刻只露一个。**高度恒为 [WanwenSpec.SLOT_BAR_HEIGHT_DP]**——不隐藏、不组合加高，
 * 所以切数字层 / 候选来去，键盘顶边一个像素都不动。
 *
 * 优先级（高 → 低）：`覆盖层隐藏 > 候选 / 编译 > 撤销条 > 系统凭据填充 (INLINE) > 剪贴板提示 > 空闲联想 > 工具栏`。
 * 依据：
 * - 任一覆盖层打开时必须把 `INLINE` 等子视图全部 `GONE`，彻底杜绝 Android 11+ `InlineContentView`（跨进程 `SurfaceView`）
 *   穿透盖住面板左上返回钮；
 * - 候选是正在输入的字，不能被系统的内联建议永久盖死；撤销条是刚发生的动作回悔窗口，优先于 `INLINE`；
 * - 剪贴板只弹一次，不压候选与 `INLINE`；工具栏是兜底。
 */
object SlotPolicy {
    /** 槽位高度（dp）：固定值，与「槽里放谁」「组合中不中」都无关 */
    fun heightDp(): Float = WanwenSpec.SLOT_BAR_HEIGHT_DP

    /**
     * 选槽里该露谁。
     *
     * @param inline 系统凭据建议正占着槽
     * @param candidates 有组合串 / 候选 / 本地联想 / 词库部署中
     * @param suggestion 有剪贴板提示或粘贴撤销条在等
     * @param undo 当前提示条是否为撤销态（粘贴撤销 / 退格快删撤销）
     * @param overlayOpen 是否打开了全幅覆盖层面板（符号 / 表情 / 剪贴板 / 编辑 / AI / 菜单 / 键盘选择）
     */
    fun choose(
        inline: Boolean,
        candidates: Boolean,
        suggestion: Boolean,
        undo: Boolean = false,
        overlayOpen: Boolean = false,
    ): SlotContent =
        when {
            overlayOpen -> SlotContent.HIDDEN
            candidates -> SlotContent.CANDIDATES
            undo -> SlotContent.SUGGESTION
            inline -> SlotContent.INLINE
            suggestion -> SlotContent.SUGGESTION
            else -> SlotContent.TOOLBAR
        }

    /**
     * 空闲联想是否应该占住候选槽（`slotBusy()` 里 localPredictions 那一项）。
     *
     * - 剪贴板提示正在显示 → 不让联想挡住；
     * - 撤销条激活（`SuggestionStrip.isActive`）→ 豁免联想，防止异步刷新瞬间把撤销条盖没；
     * - 有新鲜 [clipboardPending] → 不阻塞 `updateSlot()` 释放 pending（解除空闲联想死锁）。
     */
    fun localPredictionBlocks(
        hasLocalPredictions: Boolean,
        clipboardSuggestionShowing: Boolean,
        pendingFresh: Boolean,
        undoActive: Boolean,
    ): Boolean {
        if (!hasLocalPredictions) return false
        if (clipboardSuggestionShowing) return false
        if (undoActive) return false
        if (pendingFresh) return false
        return true
    }
}
