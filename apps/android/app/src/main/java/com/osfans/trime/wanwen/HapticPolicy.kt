/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * H1 触感纯算术口径（JVM 单测直接断言）：
 * - 全球主流 ERM/LRA 马达通用清脆起振区间（8–22ms，振幅 64–255），防止旧版 4–6ms / amp 32 被硬件吞掉；
 * - 角色分层严格满足 TICK ≤ CHAR ≤ ACTION 且随档位递增；
 * - 支持仅暴露 `PRIMITIVE_CLICK` 的机型（如三星 One UI / 早期 Android 11）按 [fallbackClickScale] 分级复用。
 */
object HapticPolicy {
    /**
     * vivo / iQOO（OriginOS）定制 Vibrator HAL 常静默吞掉第三方 IME 的 `VibrationEffect.Composition`
     * （不抛异常但无体感），因此直接跳过原语通道走 `createOneShot`。
     */
    fun shouldSkipComposition(
        manufacturer: String?,
        brand: String?,
    ): Boolean {
        val m = manufacturer.orEmpty().lowercase()
        val b = brand.orEmpty().lowercase()
        return "vivo" in m || "iqoo" in m || "vivo" in b || "iqoo" in b
    }

    /** 厂商自适应 oneShot 时长：vivo / iQOO 或兼容模式保证最低 12ms 清脆起振 */
    fun effectiveOneShotDurationMs(
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean = false,
        manufacturer: String? = null,
        brand: String? = null,
        forceCompat: Boolean = false,
    ): Long {
        val base = oneShotDurationMs(mode, role, longPress)
        if (base <= 0L) return 0L
        return if (forceCompat || shouldSkipComposition(manufacturer, brand)) base.coerceAtLeast(12L) else base
    }

    fun oneShotDurationMs(
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean = false,
    ): Long {
        if (mode == HapticMode.NONE || mode == HapticMode.SYSTEM) return 0L
        val (roleMs, maxMs) =
            when (role) {
                HapticRole.TICK ->
                    when (mode) {
                        HapticMode.WEAK -> 8L
                        HapticMode.SLIGHT -> 9L
                        HapticMode.MEDIUM -> 11L
                        HapticMode.STRONGER -> 12L
                        else -> 14L
                    } to 15L
                HapticRole.CHAR ->
                    when (mode) {
                        HapticMode.WEAK -> 9L
                        HapticMode.SLIGHT -> 11L
                        HapticMode.MEDIUM -> 13L
                        HapticMode.STRONGER -> 15L
                        else -> 18L
                    } to 19L
                HapticRole.ACTION ->
                    when (mode) {
                        HapticMode.WEAK -> 11L
                        HapticMode.SLIGHT -> 13L
                        HapticMode.MEDIUM -> 16L
                        HapticMode.STRONGER -> 19L
                        else -> 22L
                    } to 22L
            }
        return if (longPress) {
            (roleMs + if (role == HapticRole.ACTION) 0L else 1L).coerceAtMost(maxMs)
        } else {
            roleMs
        }
    }

    fun compositionScale(
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean = false,
    ): Float {
        val table =
            when (role) {
                HapticRole.TICK -> floatArrayOf(0.26f, 0.36f, 0.50f, 0.64f, 0.78f)
                HapticRole.CHAR -> floatArrayOf(0.32f, 0.45f, 0.62f, 0.80f, 0.96f)
                HapticRole.ACTION -> floatArrayOf(0.36f, 0.50f, 0.68f, 0.84f, 1.00f)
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
        return if (longPress) (base * 1.12f).coerceAtMost(1.0f) else base
    }

    /** 仅支持 PRIMITIVE_CLICK（无 LOW_TICK / TICK）机型上的分层降级系数 */
    fun fallbackClickScale(
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean = false,
    ): Float {
        val clickBase = compositionScale(mode, HapticRole.ACTION, longPress)
        if (clickBase <= 0f) return 0f
        val factor =
            when (role) {
                HapticRole.ACTION -> 1.00f
                HapticRole.CHAR -> 0.80f
                HapticRole.TICK -> 0.62f
            }
        return (clickBase * factor).coerceIn(0.18f, 1.0f)
    }

    fun amplitude(
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean = false,
    ): Int {
        val base =
            when (mode) {
                HapticMode.WEAK -> 72
                HapticMode.SLIGHT -> 112
                HapticMode.MEDIUM -> 160
                HapticMode.STRONGER -> 208
                HapticMode.STRONG -> 255
                else -> 0
            }
        if (base <= 0) return 0
        val roleScale =
            when (role) {
                HapticRole.TICK -> 0.85f
                HapticRole.CHAR -> 1.00f
                HapticRole.ACTION -> 1.00f
            }
        val boosted = if (longPress) 1.10f else 1f
        return (base * roleScale * boosted).toInt().coerceIn(64, 255)
    }
}
