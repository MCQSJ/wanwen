/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

/**
 * 双拇指快打交叠（Rollover）错序检测器（纯 Kotlin，零 Android 依赖）。
 *
 * 当左右两指几乎同时按下（物理交叠 `down2 < up1` 或两指按下差 `≤ 35ms`）时，
 * 物理接触先后常与大脑计划顺序相反（如 `nihao` 打成 `niaho`，`ha` 打成 `ah`）。
 * 本检测器只记录**高置信交叠对**并产出换位候选字符串，绝不对正常节奏点按误报。
 */
class RolloverDetector(
    /** 两指按下时间差阈值（ms） */
    private val maxDeltaDownMs: Long = MAX_DELTA_DOWN_MS,
    /** 最大交叠窗口（ms）：超过多半是刻意长按和弦，不视为快打错序 */
    private val maxOverlapMs: Long = MAX_OVERLAP_MS,
) {
    data class RolloverPair(
        val posA: Int,
        val posB: Int,
        val chA: Char,
        val chB: Char,
        val overlapMs: Long,
        val deltaDownMs: Long,
        val crossHand: Boolean,
    )

    private data class PrevTap(
        val pos: Int,
        val ch: Char,
        val downTimeMs: Long,
        val upTimeMs: Long,
        val rightHand: Boolean,
    )

    private var prev: PrevTap? = null
    private val pairs = ArrayList<RolloverPair>(4)

    fun activePairs(): List<RolloverPair> = pairs.toList()

    fun reset() {
        prev = null
        pairs.clear()
    }

    /** 退格时移除涉及末尾位置的交叠提示 */
    fun onBackspace(newLength: Int) {
        pairs.removeAll { it.posA >= newLength || it.posB >= newLength }
        prev = prev?.takeIf { it.pos < newLength }
    }

    /**
     * 记录一次 26 键字母输入并判定是否与前一键构成高置信 Rollover 交叠对。
     * @param prevStillDown 前一键按下时此键是否仍未抬手（物理交叠 `down2 < up1`）
     */
    fun onLetter(
        pos: Int,
        ch: Char,
        downTimeMs: Long,
        upTimeMs: Long,
        rightHand: Boolean,
        prevStillDown: Boolean = false,
    ): RolloverPair? {
        val c = ch.lowercaseChar()
        if (c !in 'a'..'z' || pos < 0) {
            prev = null
            return null
        }
        val p = prev
        val curr = PrevTap(pos = pos, ch = c, downTimeMs = downTimeMs, upTimeMs = upTimeMs, rightHand = rightHand)
        prev = curr
        if (p == null || pos != p.pos + 1 || p.ch == c) return null
        if (downTimeMs < p.downTimeMs) return null

        val deltaDown = downTimeMs - p.downTimeMs
        val physicalOverlap =
            prevStillDown || (p.upTimeMs > 0L && downTimeMs < p.upTimeMs)
        val overlapMs =
            when {
                p.upTimeMs > downTimeMs -> p.upTimeMs - downTimeMs
                prevStillDown -> deltaDown.coerceAtLeast(1L)
                else -> 0L
            }
        if (overlapMs > maxOverlapMs) return null
        if (!physicalOverlap && deltaDown !in 1L..maxDeltaDownMs) return null

        val pair =
            RolloverPair(
                posA = p.pos,
                posB = pos,
                chA = p.ch,
                chB = c,
                overlapMs = overlapMs,
                deltaDownMs = deltaDown,
                crossHand = p.rightHand != rightHand,
            )
        pairs.add(pair)
        return pair
    }

    /** 生成将 [pair] 位置对调后的候选拼音；越界或相同字符返回 null。 */
    fun applySwap(
        rawPinyin: String,
        pair: RolloverPair,
    ): String? {
        if (pair.posA < 0 || pair.posB >= rawPinyin.length || pair.posA >= pair.posB) return null
        if (rawPinyin[pair.posA].lowercaseChar() == rawPinyin[pair.posB].lowercaseChar()) return null
        val chars = rawPinyin.toCharArray()
        val tmp = chars[pair.posA]
        chars[pair.posA] = chars[pair.posB]
        chars[pair.posB] = tmp
        return String(chars)
    }

    companion object {
        const val MAX_DELTA_DOWN_MS = 35L
        const val MAX_OVERLAP_MS = 80L
    }
}
