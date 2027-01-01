/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

/**
 * 击键节奏（IKI：Inter-Key Interval）自适应触控不确定度模型（纯 Kotlin，零 Android 依赖）。
 *
 * 原理：
 * - **快打（IKI ≤ 140ms）**：拇指高速连击落点离散度显著上升 → 放宽高斯带宽 σ（1.20×）、
 *   缩小亚军静默中心环（让软过渡环把更多疑似跨缝键送入语法模型裁决），并轻度放松空间罚分；
 * - **慢打（IKI ≥ 350ms）**：用户刻意点按 → 收紧 σ（0.85×）、扩大亚军静默中心环，充分信任指尖。
 *
 * 硬保护红线：主键 4.5dp `hardCore` 绝对不缩不让，本类只调节高斯竞争带宽与亚军过渡环。
 */
class AdaptiveTouchProfile(
    private val emaAlpha: Float = EMA_ALPHA,
    initialIkiMs: Float = DEFAULT_IKI_MS,
) {
    private var lastTapTimeMs: Long = 0L
    var ikiEmaMs: Float = initialIkiMs
        private set

    fun reset() {
        lastTapTimeMs = 0L
        ikiEmaMs = DEFAULT_IKI_MS
    }

    /** 记录一次 26 键字母有效击键时刻（间隔 ≤0 或 >1000ms 视为停顿，不拉高 EMA）。 */
    fun noteTap(timeMs: Long) {
        if (timeMs <= 0L) return
        val prev = lastTapTimeMs
        lastTapTimeMs = timeMs
        if (prev <= 0L) return
        val gap = timeMs - prev
        if (gap in 1L..MAX_VALID_IKI_MS) {
            ikiEmaMs = (1f - emaAlpha) * ikiEmaMs + emaAlpha * gap.toFloat()
        }
    }

    /** 高斯带宽缩放因子：快打 1.20× ↔ 慢打 0.85× */
    val sigmaScale: Float get() = sigmaScaleFor(ikiEmaMs)

    /** 亚军分差门限缩放因子：快打 1.25× ↔ 慢打 0.80× */
    val spatialGapScale: Float get() = spatialGapScaleFor(ikiEmaMs)

    /** 亚军 log-prob 置信度微调：快打 +0.25 ↔ 慢打 -0.35 */
    val credibilityBonus: Double get() = credibilityBonusFor(ikiEmaMs)

    /** 亚军采样跳过的中心半宽比例：快打 0.10（仅跳过中心 20%），慢打 0.24（跳过中心 48%） */
    val innerCenterSkipHalfRatio: Float get() = innerCenterSkipHalfRatioFor(ikiEmaMs)

    companion object {
        const val FAST_IKI_MS = 140f
        const val SLOW_IKI_MS = 350f
        const val DEFAULT_IKI_MS = 220f
        const val EMA_ALPHA = 0.25f
        const val MAX_VALID_IKI_MS = 1000L

        const val FAST_SIGMA_SCALE = 1.20f
        const val SLOW_SIGMA_SCALE = 0.85f

        const val FAST_GAP_SCALE = 1.25f
        const val SLOW_GAP_SCALE = 0.80f

        const val FAST_CRED_BONUS = 0.25
        const val SLOW_CRED_BONUS = -0.35

        const val FAST_SKIP_HALF_RATIO = 0.10f
        const val DEFAULT_SKIP_HALF_RATIO = 0.15f
        const val SLOW_SKIP_HALF_RATIO = 0.24f

        private fun progressFastToSlow(ikiMs: Float): Float {
            if (!ikiMs.isFinite()) return 0.5f
            return ((ikiMs - FAST_IKI_MS) / (SLOW_IKI_MS - FAST_IKI_MS)).coerceIn(0f, 1f)
        }

        fun sigmaScaleFor(ikiMs: Float): Float {
            val t = progressFastToSlow(ikiMs)
            return FAST_SIGMA_SCALE + (SLOW_SIGMA_SCALE - FAST_SIGMA_SCALE) * t
        }

        fun spatialGapScaleFor(ikiMs: Float): Float {
            val t = progressFastToSlow(ikiMs)
            return FAST_GAP_SCALE + (SLOW_GAP_SCALE - FAST_GAP_SCALE) * t
        }

        fun credibilityBonusFor(ikiMs: Float): Double {
            val t = progressFastToSlow(ikiMs).toDouble()
            return FAST_CRED_BONUS + (SLOW_CRED_BONUS - FAST_CRED_BONUS) * t
        }

        fun innerCenterSkipHalfRatioFor(ikiMs: Float): Float {
            val t = progressFastToSlow(ikiMs)
            return if (t <= 0.38f) {
                val u = t / 0.38f
                FAST_SKIP_HALF_RATIO + (DEFAULT_SKIP_HALF_RATIO - FAST_SKIP_HALF_RATIO) * u
            } else {
                val u = ((t - 0.38f) / 0.62f).coerceIn(0f, 1f)
                DEFAULT_SKIP_HALF_RATIO + (SLOW_SKIP_HALF_RATIO - DEFAULT_SKIP_HALF_RATIO) * u
            }
        }
    }
}
