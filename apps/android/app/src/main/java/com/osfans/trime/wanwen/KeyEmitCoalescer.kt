/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * P4.1：引擎队列积压时合并中间帧 UI 刷新的纯逻辑（JVM 单测直接断言）。
 *
 * 规则：
 * - 队列里还有后续按键（`pendingCount > 1`）时，默认压制中间帧 UI emit：
 *   → 退格连删（`isBackspace = true`）完全压制，直到队列只剩最后一个键；
 *   → 长串连续输入每次中间刷新至少间隔 [maxGapMs]（默认 150ms），避免无谓帧；
 * - 队列到最后一个键（`pendingCount <= 1`）→ 必须 emit，绝不丢最终帧。
 */
class KeyEmitCoalescer(
    private val maxGapMs: Long = DEFAULT_MAX_GAP_MS,
) {
    private var hasEmitted: Boolean = false
    private var lastEmitAtMs: Long = 0L

    /** 现在处理这个键（或这一批键）时要不要压制 emit */
    fun shouldSuppress(
        pendingCount: Int,
        nowMs: Long,
        isBackspace: Boolean = false,
    ): Boolean {
        if (pendingCount <= 1) return false
        if (isBackspace) return true
        if (!hasEmitted) return true
        return nowMs - lastEmitAtMs < maxGapMs
    }

    /** 本次实际 emit 完成（或 processKey 触发了非压制 emit）时登记刷新时间 */
    fun markEmitted(nowMs: Long) {
        hasEmitted = true
        lastEmitAtMs = nowMs
    }

    fun reset() {
        hasEmitted = false
        lastEmitAtMs = 0L
    }

    companion object {
        const val DEFAULT_MAX_GAP_MS = 150L
    }
}
