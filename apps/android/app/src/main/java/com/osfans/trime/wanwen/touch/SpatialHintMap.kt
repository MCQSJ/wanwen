/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

/**
 * alpha75 落点亚军字母的「组合串位置 → 字母」登记表（纯 Kotlin，可 JVM 单测）。
 *
 * 位置是 26 键中文字母模式下的输入序号（从 0 开始）；每次新字母写入该位置，
 * 退格删除末尾位置，清串 / 上屏整体清空。服务层据此同步 JNI 的 nativeSetSpatialHint /
 * nativeClearSpatialHint / nativeClearSpatialHints。
 */
class SpatialHintMap {
    private val hints = HashMap<Int, Int>()

    /** 写入位置 [pos] 的亚军字母（0–25 = a–z）；非法值等价删除该位置。返回是否发生修改 */
    fun put(
        pos: Int,
        altLetter: Int,
    ): Boolean {
        if (pos < 0) return false
        if (altLetter !in 0..25) return remove(pos) != null
        return hints.put(pos, altLetter) != altLetter
    }

    /** 删除某个位置；返回被删掉的字母（没有则 null） */
    fun remove(pos: Int): Int? = hints.remove(pos)

    /** 清空全部；返回之前是否非空 */
    fun clear(): Boolean {
        if (hints.isEmpty()) return false
        hints.clear()
        return true
    }

    fun get(pos: Int): Int? = hints[pos]

    val size: Int get() = hints.size

    fun snapshot(): Map<Int, Int> = HashMap(hints)
}
