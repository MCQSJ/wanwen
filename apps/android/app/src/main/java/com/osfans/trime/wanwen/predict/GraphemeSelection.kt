/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import java.text.BreakIterator

/**
 * 退格左滑快删的选区换算：把「向左滑动步数」换成光标前要选中的 UTF-16 字符数，
 * 按字素簇（grapheme cluster）数步，避免把 emoji / 组合字符拆半。
 */
object GraphemeSelection {
    fun countBefore(
        textBeforeCursor: String,
        steps: Int,
    ): Int {
        if (steps <= 0 || textBeforeCursor.isEmpty()) return 0
        val bi = BreakIterator.getCharacterInstance()
        bi.setText(textBeforeCursor)
        var pos = textBeforeCursor.length
        var used = 0
        var chars = 0
        while (used < steps) {
            val prev = bi.preceding(pos)
            if (prev < 0 || prev >= pos) break
            chars += pos - prev
            pos = prev
            used++
        }
        return chars
    }
}
