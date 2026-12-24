/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.model

import com.osfans.trime.wanwen.HapticMode

/**
 * 触感的界面档位：**只显示 4 档**（关 / 轻 / 中 / 强），内部 7 档保留。
 *
 * 旧页面把 7 档一字排开（无 / 跟随系统 / 弱 / 较弱 / 适中 / 较强 / 强），
 * 用户根本分不出「弱」和「较弱」。这里按强度归并，写回时落到最近的一档：
 * - 关 → NONE（跟随系统也读作关：它不产生万文自己的振动参数）
 * - 轻 → SLIGHT（旧 WEAK 归到这里）
 * - 中 → MEDIUM
 * - 强 → STRONG（旧 STRONGER 归到这里）
 */
object HapticBuckets {
    val labels: List<String> = listOf("关", "轻", "中", "强")

    fun bucket(mode: HapticMode): Int =
        when (mode) {
            HapticMode.NONE, HapticMode.SYSTEM -> 0
            HapticMode.WEAK, HapticMode.SLIGHT -> 1
            HapticMode.MEDIUM -> 2
            HapticMode.STRONGER, HapticMode.STRONG -> 3
        }

    fun mode(bucket: Int): HapticMode =
        when (bucket.coerceIn(0, 3)) {
            0 -> HapticMode.NONE
            1 -> HapticMode.SLIGHT
            2 -> HapticMode.MEDIUM
            else -> HapticMode.STRONG
        }
}
