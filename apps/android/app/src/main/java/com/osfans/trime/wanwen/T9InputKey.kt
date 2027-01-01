/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 九键数字键的键值口径：UI 的 `T9Digit.digit` 是语义数字 2..9，
 * 送进 RIME（及本地回显）的必须是 ASCII 字符键位 `'2'..'9'`（50..57）。
 * 两者混用会把 2..9 当控制字符送进引擎，导致无候选且不上屏。
 */
object T9InputKey {
    fun rimeKeyCodeOf(digit: Int): Int = '0'.code + digit
}
