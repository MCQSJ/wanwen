/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.wanwen.WanwenSpec

/**
 * 拼音偏置（实验）：按**当前正在打的那一段拼音**给 26 个字母各算一个 dp 偏置。
 *
 * 偏置分三档，按待续段（还没打完的那一截）的形态定：
 * 1. **完整音节**（`ni` / `hao`）：能把这个音节延长的下一字母 → [+0.8dp][WanwenSpec.TOUCH_BIAS_EXTEND_DP]；
 *    能起新音节的首字母 → 0（不惩罚）；其余 → [−0.5dp][WanwenSpec.TOUCH_BIAS_NEG_DP]。
 * 2. **单声母**（`z` / `n` / `m`）：合法韵母 / `h` → [+1.5dp][WanwenSpec.TOUCH_BIAS_POS_DP]；
 *    其他能起音节的声母 → 0（保住 `zg` 这种简拼）；其余 → −0.5。
 * 3. **≥2 字母未完成前缀**（`zh` / `sh` / `nia`）：合法下一字母 → +1.5；其余 → −0.5。
 *
 * **多切分并集**：同一个末尾字母串可能有多种切法（`fangan` = `fan` + `gan` = `fang` + `an`），
 * 枚举所有「前缀能完整切成音节 + 后缀仍是合法前缀」的待续段（DP，不做左贪心），
 * 每个字母取所有路径中的**最高**偏置——一条切分不能把另一条合法路径罚掉。
 *
 * 空串 / 完全切完且无待续：下一键就是在起新音节，用 [PinyinSyllables.START_LETTERS]，
 * 合法首字母 0、其余 −0.5；整段字母根本没有合法切分时全 0（无信号不猜）。
 *
 * 「正在打的那一段」= 组合串末尾那段连续字母；组合串里的分隔符（空格 / `'` / 任何非字母）
 * 都算断点——`ni'hao` 只看 `hao`。
 *
 * 结果按组合串缓存：同一个串只算一次，调用方拿到的数组**只读**（服务层每帧都读它，
 * 不允许改）。
 */
class PinyinBiasCalculator(
    private val positiveDp: Float = WanwenSpec.TOUCH_BIAS_POS_DP,
    private val extendDp: Float = WanwenSpec.TOUCH_BIAS_EXTEND_DP,
    private val negativeDp: Float = WanwenSpec.TOUCH_BIAS_NEG_DP,
    /** 启用普通话高频声韵条件概率分级：高频合法续字满偏置，低频合法续字 0.72×，拉开相邻合法字母的区分度 */
    private val frequencyWeighted: Boolean = true,
    /** 空串首字母合法起始字母偏置（dp）；非法 i/u/v 仍走 negativeDp */
    private val startValidDp: Float = WanwenSpec.TOUCH_BIAS_START_VALID_DP,
) {
    private var cachedSource: String? = null
    private var cached: FloatArray = NONE

    /** 组合串 → 26 个字母的偏置（dp）。同一串返回同一个数组实例（只读） */
    fun computeBias(composingText: String): FloatArray {
        if (composingText == cachedSource) return cached
        val bias = compute(composingText)
        cachedSource = composingText
        cached = bias
        return bias
    }

    private fun compute(text: String): FloatArray {
        val tail = tailLetters(text)
        val n = tail.length
        // 一维布尔 DP：canSeg[i] = tail[0..i) 能否完整切成若干合法音节，O(n × MAX_SYLLABLE_LEN)
        val canSeg = BooleanArray(n + 1)
        canSeg[0] = true
        for (i in 0 until n) {
            if (!canSeg[i]) continue
            val maxEnd = minOf(n, i + MAX_SYLLABLE_LEN)
            for (end in (i + 1)..maxEnd) {
                if (!canSeg[end] && PinyinSyllables.isSyllable(tail.substring(i, end))) {
                    canSeg[end] = true
                }
            }
        }
        var merged: FloatArray? = null
        // 合法后缀最长不会超过 MAX_SYLLABLE_LEN
        val minStart = (n - MAX_SYLLABLE_LEN).coerceAtLeast(0)
        for (start in minStart..n) {
            if (!canSeg[start]) continue
            val suffix = tail.substring(start)
            val path =
                when {
                    // 只有输入尾部为空（还没开始打 / 分隔符之后）才用空串首字母偏置；
                    // 已完整切分的整段由末尾音节的 pendingBias 给出起新音节 0，避免空串 +0.7 抬高所有合法竞争者
                    suffix.isEmpty() -> if (n == 0) startBias() else null
                    PinyinSyllables.isPrefix(suffix) -> pendingBias(suffix)
                    else -> null
                } ?: continue
            merged = mergeMax(merged, path)
        }
        return merged ?: NONE
    }

    /** 单个待续段的偏置：先判形态，再逐字母给值（开启 [frequencyWeighted] 时按高频声韵转移分级） */
    private fun pendingBias(pending: String): FloatArray {
        val next = PinyinSyllables.nextLetters(pending)
        val highFreq = if (frequencyWeighted) HIGH_FREQ_NEXT[pending] else null
        val mode =
            when {
                isSingleInitial(pending) -> Mode.INITIAL
                PinyinSyllables.isSyllable(pending) -> Mode.SYLLABLE
                else -> Mode.PREFIX
            }
        val bias = FloatArray(LETTERS)
        for (index in 0 until LETTERS) {
            val letter = 'a' + index
            bias[index] =
                when (mode) {
                    Mode.INITIAL ->
                        when {
                            next.contains(letter) -> weighted(positiveDp, highFreq, letter)
                            PinyinSyllables.canStart(letter) -> 0f
                            else -> negativeDp
                        }
                    Mode.SYLLABLE ->
                        when {
                            next.contains(letter) -> weighted(extendDp, highFreq, letter)
                            PinyinSyllables.canStart(letter) -> 0f
                            else -> negativeDp
                        }
                    Mode.PREFIX ->
                        if (next.contains(letter)) weighted(positiveDp, highFreq, letter) else negativeDp
                }
        }
        return bias
    }

    private fun weighted(
        fullDp: Float,
        highFreq: String?,
        letter: Char,
    ): Float {
        if (highFreq == null) return fullDp
        return if (highFreq.indexOf(letter) >= 0) fullDp else fullDp * RARE_VALID_SCALE
    }

    /** 空串 / 完全切完：合法首字母 startValidDp（默认 +0.7），其余 −0.5；一个合法首字母都没有时全 0 */
    private fun startBias(): FloatArray {
        if (PinyinSyllables.START_LETTERS.isEmpty()) return NONE
        val bias = FloatArray(LETTERS)
        for (index in 0 until LETTERS) {
            bias[index] = if (PinyinSyllables.canStart('a' + index)) startValidDp else negativeDp
        }
        return bias
    }

    /** 两条切分路径取并集：每个字母取最高偏置；绝不原地修改共享的 [NONE] */
    private fun mergeMax(
        base: FloatArray?,
        other: FloatArray,
    ): FloatArray {
        if (base == null) return if (other === NONE) other.copyOf() else other
        val target = if (base === NONE) base.copyOf() else base
        for (index in target.indices) {
            if (other[index] > target[index]) target[index] = other[index]
        }
        return target
    }

    /**
     * 单声母：长度 1 且是声母字母。
     *
     * `n` / `m` 在音节表里同时是叹词音节，但用户敲下单个 `n` 时几乎都是在起 `na` / `ne` / `ni`；
     * 按单声母处理才能给合法韵母 +1.5（brief 点名的 `z / n / m` 一档）。
     */
    private fun isSingleInitial(pending: String): Boolean = pending.length == 1 && pending[0] in INITIALS

    /** 组合串末尾那段连续字母；碰到分隔符（空格 / `'` / 声调残留 / 任何非字母）就从零重来 */
    private fun tailLetters(text: String): String {
        var cut = text.length
        while (cut > 0) {
            val c = text[cut - 1]
            if (c in 'a'..'z' || c in 'A'..'Z') {
                cut--
            } else {
                break
            }
        }
        if (cut == text.length) return ""
        // P2.3：只保留末尾 24 个字母；50 码长句下偏置计算窗口恒定 O(1)
        val start = maxOf(cut, text.length - MAX_TAIL_LETTERS)
        val sb = StringBuilder(text.length - start)
        for (i in start until text.length) {
            val c = text[i]
            sb.append(if (c in 'A'..'Z') (c.code + 32).toChar() else c)
        }
        return sb.toString()
    }

    companion object {
        /** 字母个数（a..z） */
        const val LETTERS = 26

        /** P2.3：尾窗最多保留的字母数（50 码长句也只算最后 24 个，避免主线程 O(n) 抖动） */
        const val MAX_TAIL_LETTERS = 24

        /** 全 0：开关关着 / 场景不允许 / 没有可用信号时用它 */
        val NONE: FloatArray = FloatArray(LETTERS)

        /** 音节表里最长音节的字母数（用于限定 DP 步长与后缀窗口） */
        private val MAX_SYLLABLE_LEN: Int = PinyinSyllables.ALL.maxOfOrNull { it.length } ?: 6

        /** 声母字母（zh / ch / sh 的 `h` 由 `nextLetters` 自己带出来） */
        private const val INITIALS = "bpmfdtnlgkhjqxrzcsyw"

        /** 合法但低频的声韵转移折扣系数（仍远高于 0 与 −0.5，只在两个相邻都合法的键之间拉开区分度） */
        private const val RARE_VALID_SCALE = 0.72f

        /** 普通话高频声韵后继表：命中时给满偏置，其余合法后继给 0.72× */
        private val HIGH_FREQ_NEXT: Map<String, String> =
            mapOf(
                "b" to "uaie",
                "p" to "iaou",
                "m" to "eaio",
                "f" to "aeuo",
                "d" to "eaio",
                "t" to "aieo",
                "n" to "iaeu",
                "l" to "eiau",
                "g" to "eauo",
                "k" to "eauo",
                "h" to "aeuo",
                "j" to "iu",
                "q" to "iu",
                "x" to "iu",
                "z" to "haie",
                "c" to "haie",
                "s" to "hiua",
                "r" to "eua",
                "y" to "ioaeu",
                "w" to "oeau",
                "zh" to "eioau",
                "ch" to "eiauo",
                "sh" to "ieuao",
                "ni" to "ane",
                "ji" to "anue",
                "xi" to "aneu",
                "di" to "ane",
                "ti" to "ane",
                "li" to "aneu",
                "mi" to "ane",
                "bi" to "ane",
                "pi" to "ane",
                "qi" to "aneu",
                "an" to "g",
                "en" to "g",
                "in" to "g",
                "on" to "g",
            )

        /** 待续段的三种形态：单声母 / 完整音节 / 更长的未完成前缀 */
        private enum class Mode { INITIAL, SYLLABLE, PREFIX }
    }
}
