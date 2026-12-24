/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * H1 触感纯算术口径（JVM 单测直接断言）：
 * - 五档清脆时长 4 / 6 / 8 / 10 / 12 ms，另按按键角色压进 CHAR 4–8、ACTION 7–11、TICK 4–6；
 * - 组合原语 scale 与模式、角色单调（同角色越强越大，同档位 CHAR > ACTION > TICK 的轻脆层）；
 * - 任何兜底 oneShot 都不超过 12 ms，杜绝 15ms+ 发闷长脉冲。
 */
object HapticPolicy {
    fun oneShotDurationMs(
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean = false,
    ): Long {
        val base =
            when (mode) {
                HapticMode.NONE, HapticMode.SYSTEM -> 0L
                HapticMode.WEAK -> 4L
                HapticMode.SLIGHT -> 6L
                HapticMode.MEDIUM -> 8L
                HapticMode.STRONGER -> 10L
                HapticMode.STRONG -> 12L
            }
        if (base == 0L) return 0L
        val roleMs =
            when (role) {
                HapticRole.CHAR -> base.coerceIn(4L, 8L)
                HapticRole.ACTION ->
                    when (mode) {
                        HapticMode.WEAK -> 7L
                        HapticMode.SLIGHT -> 8L
                        HapticMode.MEDIUM -> 9L
                        HapticMode.STRONGER -> 10L
                        else -> 11L
                    }
                HapticRole.TICK ->
                    when (mode) {
                        HapticMode.WEAK -> 4L
                        HapticMode.SLIGHT -> 4L
                        HapticMode.MEDIUM -> 5L
                        HapticMode.STRONGER -> 5L
                        else -> 6L
                    }
            }
        return if (longPress) (roleMs + if (role == HapticRole.ACTION) 0L else 1L).coerceAtMost(11L) else roleMs
    }

    fun compositionScale(
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean = false,
    ): Float {
        val table =
            when (role) {
                HapticRole.CHAR -> floatArrayOf(0.30f, 0.40f, 0.58f, 0.76f, 0.92f)
                HapticRole.ACTION -> floatArrayOf(0.28f, 0.38f, 0.56f, 0.78f, 0.96f)
                HapticRole.TICK -> floatArrayOf(0.22f, 0.30f, 0.44f, 0.58f, 0.72f)
            }
        val index =
            when (mode) {
                HapticMode.WEAK -> 0
                HapticMode.SLIGHT -> 1
                HapticMode.MEDIUM -> 2
                HapticMode.STRONGER -> 3
                HapticMode.STRONG -> 4
                else -> -1
            }
        if (index < 0) return 0f
        val base = table[index]
        return if (longPress) (base * 1.15f).coerceAtMost(1f) else base
    }

    fun amplitude(
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean = false,
    ): Int {
        val base =
            when (mode) {
                HapticMode.WEAK -> 32
                HapticMode.SLIGHT -> 72
                HapticMode.MEDIUM -> 128
                HapticMode.STRONGER -> 192
                HapticMode.STRONG -> 255
                else -> 0
            }
        if (base <= 0) return 0
        val roleScale =
            when (role) {
                HapticRole.CHAR -> 1.00f
                HapticRole.ACTION -> 1.00f
                HapticRole.TICK -> 0.82f
            }
        val boosted = if (longPress) 1.12f else 1f
        return (base * roleScale * boosted).toInt().coerceIn(1, 255)
    }
}
