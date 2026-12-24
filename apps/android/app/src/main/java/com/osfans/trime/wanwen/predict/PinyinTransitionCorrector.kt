/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 中文 26 键「非法拼音转移自动补邻键」（长句中心误触救星，零 Android 依赖）。
 *
 * 原理：
 * - 当手指按到按键边缘时，已有 `spatialAltGap` 传入物理亚军；
 * - 当长句快打直接把旁边键**按正中心**（如 `jintian` 打成 `jintisn`、`nihao` 打成 `nihso`）时，
 *   边缘亚军不会触发，但当前字母与前序拼音构成了**非法拼音转移**；
 * - 本模块在确认 `prefixBefore + typed` 无法形成合法拼音切分后，按 QWERTY 物理邻键（同行优先）
 *   找出第一个能恢复合法拼音前缀的邻键，通过 `nativeSetSpatialHint` 注入 Rime + 万象 LTS 模型整句救回。
 */
object PinyinTransitionCorrector {
    private const val MAX_SYLLABLE_LEN = 6

    /** 标准 QWERTY 26 键物理邻键（左右同行优先，其次上下斜邻） */
    private val QWERTY_NEIGHBORS: Map<Char, List<Char>> =
        mapOf(
            'q' to listOf('w', 'a', 's'),
            'w' to listOf('q', 'e', 'a', 's', 'd'),
            'e' to listOf('w', 'r', 's', 'd', 'f'),
            'r' to listOf('e', 't', 'd', 'f', 'g'),
            't' to listOf('r', 'y', 'f', 'g', 'h'),
            'y' to listOf('t', 'u', 'g', 'h', 'j'),
            'u' to listOf('y', 'i', 'h', 'j', 'k'),
            'i' to listOf('u', 'o', 'j', 'k', 'l'),
            'o' to listOf('i', 'p', 'k', 'l'),
            'p' to listOf('o', 'l'),
            'a' to listOf('s', 'q', 'w', 'z', 'x'),
            's' to listOf('a', 'd', 'w', 'e', 'z', 'x', 'c'),
            'd' to listOf('s', 'f', 'e', 'r', 'x', 'c', 'v'),
            'f' to listOf('d', 'g', 'r', 't', 'c', 'v', 'b'),
            'g' to listOf('f', 'h', 't', 'y', 'v', 'b', 'n'),
            'h' to listOf('g', 'j', 'y', 'u', 'b', 'n', 'm'),
            'j' to listOf('h', 'k', 'u', 'i', 'n', 'm'),
            'k' to listOf('j', 'l', 'i', 'o', 'm'),
            'l' to listOf('k', 'o', 'p'),
            'z' to listOf('x', 'a', 's'),
            'x' to listOf('z', 'c', 's', 'd', 'a'),
            'c' to listOf('x', 'v', 'd', 'f', 's'),
            'v' to listOf('c', 'b', 'f', 'g', 'd'),
            'b' to listOf('v', 'n', 'g', 'h', 'f'),
            'n' to listOf('b', 'm', 'h', 'j', 'g'),
            'm' to listOf('n', 'j', 'k', 'h'),
        )

    /**
     * 若 `prefixBefore + typed` 已是合法拼音切分，返回 `-1`（绝不干扰正常输入）；
     * 若非法，按物理邻键优先顺序返回第一个能恢复合法拼音的字母索引 `0..25`，无解返回 `-1`。
     */
    fun suggestAlt(
        prefixBefore: String,
        typed: Char,
    ): Int {
        val ch = typed.lowercaseChar()
        if (ch !in 'a'..'z') return -1
        val tail = extractTailLetters(prefixBefore)
        if (isValidPinyinPrefixStream(tail + ch)) return -1
        val neighbors = QWERTY_NEIGHBORS[ch] ?: return -1
        for (alt in neighbors) {
            if (isValidPinyinPrefixStream(tail + alt)) {
                return alt - 'a'
            }
        }
        return -1
    }

    /** 判断一段连续小写拼音是否能完整切成「0..N 个合法音节 + 1 个合法音节前缀」 */
    internal fun isValidPinyinPrefixStream(stream: String): Boolean {
        val n = stream.length
        if (n == 0) return true
        val canSeg = BooleanArray(n + 1)
        canSeg[0] = true
        for (i in 0 until n) {
            if (!canSeg[i]) continue
            val maxEnd = minOf(n, i + MAX_SYLLABLE_LEN)
            for (end in (i + 1)..maxEnd) {
                if (!canSeg[end] && PinyinSyllables.isSyllable(stream.substring(i, end))) {
                    canSeg[end] = true
                }
            }
        }
        if (canSeg[n]) return true
        val minStart = (n - MAX_SYLLABLE_LEN).coerceAtLeast(0)
        for (start in minStart until n) {
            if (canSeg[start] && PinyinSyllables.isPrefix(stream.substring(start))) {
                return true
            }
        }
        return false
    }

    private fun extractTailLetters(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder()
        for (i in text.length - 1 downTo 0) {
            val c = text[i].lowercaseChar()
            if (c in 'a'..'z') {
                sb.append(c)
            } else if (c == '\'' || c == ' ') {
                break
            } else {
                break
            }
        }
        return sb.reverse().toString()
    }
}
