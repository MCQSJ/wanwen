/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 端侧神经语义模型的硬件能力评估与开启建议（纯 Kotlin，零 Android 依赖）。
 */
object NeuralHardwarePolicy {
    // 基于 V7.6_40M (37.6 MiB) 实测重标（旧 50/90ms 为 20MB V3 时代阈值，易在中端机误判关闭）
    const val LOW_RAM_THRESHOLD_MB = 3072L
    const val COMFORT_RAM_THRESHOLD_MB = 4096L
    const val FAST_LATENCY_MS = 90L
    const val ACCEPTABLE_LATENCY_MS = 220L

    enum class Recommendation(
        val badge: String,
        val detail: String,
        val defaultEnabled: Boolean,
    ) {
        RECOMMEND_ON("推荐开启", "支持硬件加速，响应快", true),
        RECOMMEND_OPTIONAL("可选开启", "后台异步计算，偶有延迟", true),
        RECOMMEND_OFF("建议关闭", "设备性能较弱，仅用词级模型更省电流畅", false),
    }

    data class HardwareReport(
        val isArm64: Boolean,
        val hasSdot: Boolean,
        val totalRamMb: Long,
        val loaded: Boolean,
        val latencyMs: Long,
        val recommendation: Recommendation,
        val accelLabel: String,
        val hasI8mm: Boolean = false,
    )

    /** 基于 ABI / 指令集 / 内存 / 实测耗时给出明确推荐 */
    fun recommend(
        isArm64: Boolean,
        hasSdot: Boolean,
        totalRamMb: Long,
        loaded: Boolean,
        latencyMs: Long,
        hasI8mm: Boolean = false,
    ): Recommendation {
        if (!loaded || !isArm64) return Recommendation.RECOMMEND_OFF
        if (totalRamMb in 1 until LOW_RAM_THRESHOLD_MB) return Recommendation.RECOMMEND_OFF
        if (latencyMs > ACCEPTABLE_LATENCY_MS) return Recommendation.RECOMMEND_OFF
        if ((hasI8mm || hasSdot) && totalRamMb >= COMFORT_RAM_THRESHOLD_MB && latencyMs in 0..FAST_LATENCY_MS) {
            return Recommendation.RECOMMEND_ON
        }
        return Recommendation.RECOMMEND_OPTIONAL
    }

    fun accelLabel(
        isArm64: Boolean,
        hasSdot: Boolean,
        loaded: Boolean,
        hasI8mm: Boolean = false,
    ): String =
        when {
            !isArm64 -> "不支持"
            !loaded -> "待加载"
            hasI8mm -> "I8MM"
            hasSdot -> "SDOT"
            else -> "NEON"
        }
}
