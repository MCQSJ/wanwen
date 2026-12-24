/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.wanwen.WanwenSpec

/**
 * 九键纵向轻量偏置：按当前数字串的合法拼音前缀延续集合，给下一位数字 2–9 算 ±1.2dp 偏置。
 *
 * 只在「还有合法拼音继续」时给正偏置；完整音节之后可起新音节的下一位保持 0（不罚任何
 * 合法新声母）；没有任何合法路径可接的数字给 −1.2dp。与 PinyinBiasCalculator 同一套
 * 多切分并集（DP）口径，结果按数字串缓存。
 */
class T9DigitBiasCalculator(
    private val positiveDp: Float = WanwenSpec.TOUCH_BIAS_T9_DP,
    private val negativeDp: Float = -WanwenSpec.TOUCH_BIAS_T9_DP,
) {
    private var cachedDigits: String? = null
    private var cached: FloatArray = NONE

    /**
     * @return 长度 10 的数组（下标 0–9，2–9 为数字键偏置）；只读共享，调用方不得修改。
     */
    fun computeBias(digits: String): FloatArray {
        val normalized = normalize(digits)
        if (normalized == cachedDigits) return cached
        cachedDigits = normalized
        cached = compute(normalized)
        return cached
    }

    private fun normalize(digits: String): String {
        val tail = digits.substringAfterLast('\'')
        val sb = StringBuilder(tail.length)
        for (c in tail) if (c in '2'..'9') sb.append(c)
        return if (sb.length > MAX_TAIL_DIGITS) sb.substring(sb.length - MAX_TAIL_DIGITS) else sb.toString()
    }

    private fun compute(raw: String): FloatArray {
        val n = raw.length
        if (n == 0) return NONE
        // canSeg[i] = raw[0..i) 能否切成若干合法 T9 音节编码
        val canSeg = BooleanArray(n + 1)
        canSeg[0] = true
        for (i in 0 until n) {
            if (!canSeg[i]) continue
            val maxEnd = minOf(n, i + MAX_SYLLABLE_DIGITS)
            for (end in (i + 1)..maxEnd) {
                if (!canSeg[end] && T9Codes.isSyllableCode(raw.substring(i, end))) {
                    canSeg[end] = true
                }
            }
        }
        var merged: FloatArray? = null
        val minStart = (n - MAX_SYLLABLE_DIGITS).coerceAtLeast(0)
        for (start in minStart..n) {
            if (!canSeg[start]) continue
            val suffix = raw.substring(start)
            val path =
                when {
                    suffix.isEmpty() -> startBias()
                    T9Codes.isCodePrefix(suffix) -> pendingBias(suffix)
                    else -> null
                } ?: continue
            merged = mergeMax(merged, path)
        }
        return merged ?: NONE
    }

    private fun pendingBias(suffix: String): FloatArray {
        val nextDigits = T9Codes.nextDigits(suffix)
        val complete = T9Codes.isCompleteSyllableCode(suffix)
        val bias = FloatArray(SIZE)
        for (digit in 2..9) {
            bias[digit] =
                when {
                    nextDigits.contains(('0' + digit)) -> positiveDp
                    complete -> 0f
                    else -> negativeDp
                }
        }
        return bias
    }

    private fun startBias(): FloatArray {
        val bias = FloatArray(SIZE)
        for (digit in 2..9) bias[digit] = 0f
        return bias
    }

    private fun mergeMax(
        base: FloatArray?,
        other: FloatArray,
    ): FloatArray {
        if (base == null) return if (other === NONE) other.copyOf() else other
        for (i in 2..9) if (other[i] > base[i]) base[i] = other[i]
        return base
    }

    companion object {
        const val SIZE = 10
        const val MAX_TAIL_DIGITS = 24

        /** 无信号 / 空串：全 0（下标 0–9） */
        val NONE: FloatArray = FloatArray(SIZE)

        /** 最长拼音音节的 T9 编码长度 */
        private val MAX_SYLLABLE_DIGITS: Int =
            PinyinSyllables.ALL.maxOfOrNull { T9Pinyin.codeOf(it).length } ?: 6
    }
}

/** 九键数字编码索引：只读、懒加载一次。 */
internal object T9Codes {
    val ALL: Set<String> by lazy {
        PinyinSyllables.ALL.asSequence()
            .filter { it != "n" && it != "m" && it != "ng" }
            .map { T9Pinyin.codeOf(it) }
            .filter { it.isNotEmpty() }
            .toHashSet()
    }

    private val prefixes: Set<String> by lazy {
        val out = HashSet<String>()
        for (code in ALL) {
            for (len in 1 until code.length) out += code.substring(0, len)
        }
        out
    }

    fun isSyllableCode(code: String): Boolean = code in ALL
    fun isCodePrefix(prefix: String): Boolean = prefix in prefixes || prefix in ALL
    fun isCompleteSyllableCode(code: String): Boolean = code in ALL

    /** 当前数字前缀之后，所有合法拼音音节能继续出现的下一个数字字符集合。 */
    fun nextDigits(prefix: String): String {
        val out = LinkedHashSet<Char>()
        for (code in ALL) {
            if (code.length > prefix.length && code.startsWith(prefix)) {
                out += code[prefix.length]
            }
        }
        return out.joinToString("")
    }
}
