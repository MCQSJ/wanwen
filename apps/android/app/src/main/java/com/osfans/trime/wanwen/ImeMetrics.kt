/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.view.inputmethod.EditorInfo

/**
 * 输入法窗的**纯算术**：不碰 View、不碰 WindowManager，JVM 单测可以直接断言。
 *
 * 这里只放「一旦算错就会顶边 / 裁切 / 丢键」的那几条口径。
 */
object ImeMetrics {
    /**
     * 键盘左右留白 = **max(设置值, 安全区)**。
     *
     * 不是相加：相加会让有挖孔的机器比普通机器多出一截空白，键区无端变窄。
     *
     * @param settingsSideDp 设置页的「左右留白」
     * @param safePx 左右安全区的较大者（px）
     * @param density 当前屏幕密度
     */
    fun sideDp(
        settingsSideDp: Float,
        safePx: Int,
        density: Float,
    ): Float {
        if (safePx <= 0 || density <= 0f) return settingsSideDp
        return maxOf(settingsSideDp, safePx / density)
    }

    /**
     * 输入法窗口总高：`键区 + 顶部固定槽 + 底部留白 + 系统 inset`。
     *
     * 四项各占各的（谁也不压谁）——工具栏住在顶部固定槽里（不再单独占一行），
     * 所以这里**没有**顶栏项；少算槽位，键区就会矮 58dp、字被压扁；
     * 少算底部 inset，最后一排键会被手势条盖住。
     */
    fun windowHeight(
        keyAreaPx: Int,
        slotPx: Int,
        bottomAreaPx: Int,
        insetBottomPx: Int,
    ): Int = keyAreaPx + slotPx + bottomAreaPx + insetBottomPx

    /** 竖屏键区上限：`min(标称, 屏高 × 比例)`，键高调大时保护输入框不被挤没 */
    fun portraitKeyArea(
        nominalPx: Int,
        screenHeightPx: Int,
        maxRatio: Float,
    ): Int {
        if (screenHeightPx <= 0 || maxRatio <= 0f) return nominalPx
        return minOf(nominalPx, (screenHeightPx * maxRatio).toInt())
    }

    /** 横屏键区上限：`min(标称, 屏高 × 比例)`，保证横屏不会把内容顶出屏幕 */
    fun landscapeKeyArea(
        nominalPx: Int,
        screenHeightPx: Int,
        maxRatio: Float,
    ): Int = minOf(nominalPx, (screenHeightPx * maxRatio).toInt())
}

/**
 * 回车该干什么（服务层照这条执行，单测直接断言三条分支）。
 *
 * 1. 有组合串 → 先上屏组合，这一下不算回车；
 * 2. 动作型（发送 / 搜索 / 前往 / 下一项 / 完成）→ 交给编辑器执行语义；
 * 3. 其余（含 `IME_FLAG_NO_ENTER_ACTION` 的多行框）→ `commitText("\n")`，在光标处插入换行。
 */
object ImeEnterPolicy {
    enum class Kind {
        /** 先把组合串上屏，不发回车 */
        COMMIT_COMPOSITION,

        /** `performEditorAction(actionId)` */
        PERFORM_ACTION,

        /** `commitText("\n", 1)`：保留光标 / 选区 */
        NEWLINE,
    }

    fun decide(
        hasComposition: Boolean,
        enterIsAction: Boolean,
        actionId: Int,
    ): Kind =
        when {
            hasComposition -> Kind.COMMIT_COMPOSITION
            enterIsAction && actionId != EditorInfo.IME_ACTION_NONE -> Kind.PERFORM_ACTION
            else -> Kind.NEWLINE
        }
}
