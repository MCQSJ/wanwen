/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * A1 底部安全区唯一分发口径（alpha77 拆分两类留白）。
 *
 * 1. **root 永不为底部设 padding**（恒 0），防 clipToPadding 裁出死灰条；
 * 2. **键区与操作面板**（键盘、语音、文本编辑、快捷菜单、键盘选择）：`bottomArea + insetBottom`；
 * 3. **浏览与卡片操作面板**（符号、表情、剪贴板/常用语、展开候选、AI 助手）：仅 `insetBottom`，取消 bottomArea
 *    多余留白，内容自然铺满到底部系统手势区（仅防小白条遮挡）；总键盘高度不变；
 * 4. 浮窗开启时全部归零。
 */
object ImeBottomInsetPlan {
    data class Dispatch(
        val rootPaddingBottom: Int,
        val keyboard: Int,
        val voice: Int,
        val textEdit: Int,
        val commandMenu: Int,
        val keyboardSelect: Int,
        val symbol: Int,
        val emoji: Int,
        val collection: Int,
        val expandedCandidate: Int,
        val aiAssist: Int = collection,
    ) {
        /** 兼容旧排序：符号 / 表情 / 编辑 / 菜单 / 键盘选择 / 剪贴板常用语 */
        val panels: List<Int>
            get() = listOf(symbol, emoji, textEdit, commandMenu, keyboardSelect, collection)
    }

    fun dispatch(
        floatingActive: Boolean,
        bottomAreaPx: Int,
        insetBottom: Int,
    ): Dispatch {
        val full = if (floatingActive) 0 else (bottomAreaPx + insetBottom).coerceAtLeast(0)
        val browse = if (floatingActive) 0 else insetBottom.coerceAtLeast(0)
        return Dispatch(
            rootPaddingBottom = 0,
            keyboard = full,
            voice = full,
            textEdit = full,
            commandMenu = full,
            keyboardSelect = full,
            symbol = browse,
            emoji = browse,
            collection = browse,
            expandedCandidate = browse,
            aiAssist = browse,
        )
    }
}
