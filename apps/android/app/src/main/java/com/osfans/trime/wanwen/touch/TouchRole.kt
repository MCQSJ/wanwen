/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

/** 键在触控层里的功能角色：只服务热区内缩 / 模式键防蹭锁 / 九键防火墙与滑移判定。 */
enum class TouchRole {
    /** 26 键普通字母键 */
    LETTER,
    /** 九键 2–9 数字键 */
    T9_DIGIT,
    /** 26 键 Shift */
    SHIFT,
    /** 26 键退格 */
    BACKSPACE,
    /** 空格（26 键 / 九键 / 符号层） */
    SPACE,
    /** 底排模式键：符 / 123 / 中英 / 完成 */
    BOTTOM_MODE,
    /** 九键右侧退格 */
    T9_BACK,
    /** 九键「重输」 */
    T9_CLEAR,
    /** 其他功能 / 标点 / 数字层键 */
    OTHER,
}
