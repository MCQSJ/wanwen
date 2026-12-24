/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

/** 模式键防蹭锁的裁决。 */
sealed interface GuardDecision {
    /** 不是快打误蹭，按原键处理 */
    data object Pass : GuardDecision

    /** 命中边缘且邻近无字可转交：直接忽略，不切模式 */
    data object Ignore : GuardDecision

    /** 命中模式键边缘但紧邻字符键：顺滑转交给最近字符键 */
    data class Retarget(val key: TouchKey) : GuardDecision
}

/**
 * 模式键与退格键快打防蹭锁（纯几何、纯 Kotlin）。
 *
 * 距上次字母 / 九键数字 < 160ms 时，手指惯性蹭到 Shift / 26 键退格 / 中英 / 123 / 符 / 语音等键的
 * 靠字母区 30% 边带：若邻近 20dp 内有普通字母 / 九键数字键，转交给最近那枚；否则整下忽略，
 * 绝不误切模式或误删字。键面中心 70% 核心区任何时刻都原样通过，保留正常点按手感。
 */
internal object AccidentalTapGuard {
    internal fun evaluate(
        key: TouchKey,
        visible: Bounds,
        x: Float,
        y: Float,
        timeMs: Long,
        lastLetterTapMs: Long,
        areas: List<HitArea>,
        edgeRatio: Float,
        radiusPx: Float,
        windowMs: Long,
    ): GuardDecision {
        if (lastLetterTapMs <= 0L) return GuardDecision.Pass
        val elapsed = timeMs - lastLetterTapMs
        if (elapsed < 0L || elapsed >= windowMs) return GuardDecision.Pass
        if (!isEdgeBand(key.role, visible, x, y, edgeRatio)) return GuardDecision.Pass

        var best: HitArea? = null
        var bestDistance = Float.MAX_VALUE
        val radiusSq = radiusPx * radiusPx
        for (area in areas) {
            if (area.key.id == key.id) continue
            if (!isCharKey(area.key)) continue
            val d = area.distanceSquared(x, y)
            if (d <= radiusSq && d < bestDistance) {
                bestDistance = d
                best = area
            }
        }
        return if (best != null) GuardDecision.Retarget(best.key) else GuardDecision.Ignore
    }

    /** 模式键 / 26 键退格靠字母区的边缘 30% 边带（只覆盖有相邻字母区的那几侧）。 */
    internal fun isEdgeBand(
        role: TouchRole,
        b: Bounds,
        x: Float,
        y: Float,
        edgeRatio: Float,
    ): Boolean {
        if (b.width <= 0f || b.height <= 0f) return false
        val bandX = b.width * edgeRatio
        val bandY = b.height * edgeRatio
        return when (role) {
            TouchRole.SHIFT -> x >= b.right - bandX || y <= b.top + bandY
            TouchRole.BACKSPACE -> x <= b.left + bandX || y <= b.top + bandY
            TouchRole.BOTTOM_MODE -> y <= b.top + bandY
            TouchRole.T9_BACK, TouchRole.T9_CLEAR -> x <= b.left + bandX
            else -> false
        }
    }

    private fun isCharKey(key: TouchKey): Boolean =
        key.letterIndex >= 0 || key.role == TouchRole.T9_DIGIT
}
