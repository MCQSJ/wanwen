/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class HapticPolicyTest :
    FunSpec({
        val activeModes =
            listOf(
                HapticMode.WEAK,
                HapticMode.SLIGHT,
                HapticMode.MEDIUM,
                HapticMode.STRONGER,
                HapticMode.STRONG,
            )

        test("H1：oneShot 兜底处于全球主流马达清脆起振区间 8–22ms") {
            HapticRole.entries.forEach { role ->
                activeModes.forEach { mode ->
                    val ms = HapticPolicy.oneShotDurationMs(mode, role)
                    check(ms in 8L..22L) { "$mode/$role oneShot=$ms out of range" }
                    check(HapticPolicy.oneShotDurationMs(mode, role, longPress = true) <= 22L)
                }
            }
        }

        test("H1：角色区间 TICK 8–14 / CHAR 9–18 / ACTION 11–22 且 tick ≤ char ≤ action") {
            activeModes.forEach { mode ->
                val tick = HapticPolicy.oneShotDurationMs(mode, HapticRole.TICK)
                val char = HapticPolicy.oneShotDurationMs(mode, HapticRole.CHAR)
                val action = HapticPolicy.oneShotDurationMs(mode, HapticRole.ACTION)
                check(tick in 8L..14L)
                check(char in 9L..18L)
                check(action in 11L..22L)
                check(tick <= char && char <= action)
            }
            HapticRole.entries.forEach { role ->
                val durations = activeModes.map { HapticPolicy.oneShotDurationMs(it, role) }
                durations.zipWithNext { a, b -> check(b > a) { "$role durations not increasing: $durations" } }
            }
        }

        test("H1：组合原语 scale 与 click 降级系数均随档位递增且角色分层") {
            HapticRole.entries.forEach { role ->
                val scales = activeModes.map { HapticPolicy.compositionScale(it, role) }
                scales.zipWithNext { a, b -> check(b > a) { "$role scales not increasing: $scales" } }
                check(scales.all { it in 0.2f..1f })

                val fallback = activeModes.map { HapticPolicy.fallbackClickScale(it, role) }
                fallback.zipWithNext { a, b -> check(b > a) { "$role fallback scales not increasing: $fallback" } }
                check(fallback.all { it in 0.18f..1f })
            }
            activeModes.forEach { mode ->
                check(HapticPolicy.compositionScale(mode, HapticRole.TICK) <= HapticPolicy.compositionScale(mode, HapticRole.CHAR))
                check(HapticPolicy.compositionScale(mode, HapticRole.CHAR) <= HapticPolicy.compositionScale(mode, HapticRole.ACTION))
                check(HapticPolicy.fallbackClickScale(mode, HapticRole.TICK) < HapticPolicy.fallbackClickScale(mode, HapticRole.CHAR))
                check(HapticPolicy.fallbackClickScale(mode, HapticRole.CHAR) < HapticPolicy.fallbackClickScale(mode, HapticRole.ACTION))
            }
        }

        test("H1：NONE/SYSTEM 返回 0；振幅在 64–255 起振安全区且单调递增") {
            HapticPolicy.oneShotDurationMs(HapticMode.NONE, HapticRole.CHAR) shouldBe 0L
            HapticPolicy.compositionScale(HapticMode.SYSTEM, HapticRole.CHAR) shouldBe 0f
            HapticPolicy.fallbackClickScale(HapticMode.NONE, HapticRole.TICK) shouldBe 0f
            HapticPolicy.amplitude(HapticMode.NONE, HapticRole.CHAR) shouldBe 0
            HapticPolicy.amplitude(HapticMode.SYSTEM, HapticRole.ACTION) shouldBe 0
            HapticRole.entries.forEach { role ->
                val amps = activeModes.map { HapticPolicy.amplitude(it, role) }
                check(amps.all { it in 64..255 }) { "$role amplitudes out of range: $amps" }
                amps.zipWithNext { a, b -> check(b > a) { "$role amplitudes not increasing: $amps" } }
            }
        }

        test("vivo/iQOO、华为/荣耀、无振幅马达或兼容模式优先走 View 触感且 oneShot 兜底不低于 18ms") {
            check(HapticPolicy.shouldPreferViewFeedback("vivo", "iQOO", forceCompat = false))
            check(HapticPolicy.shouldPreferViewFeedback("vivo", "vivo", forceCompat = false))
            check(HapticPolicy.shouldPreferViewFeedback("HUAWEI", "HUAWEI", forceCompat = false))
            check(HapticPolicy.shouldPreferViewFeedback("HONOR", "HONOR", forceCompat = false))
            check(HapticPolicy.shouldPreferViewFeedback("Xiaomi", "Redmi", forceCompat = false, hasAmplitudeControl = false))
            check(HapticPolicy.shouldPreferViewFeedback("Google", "Pixel", forceCompat = true))
            check(!HapticPolicy.shouldPreferViewFeedback("Xiaomi", "Redmi", forceCompat = false, hasAmplitudeControl = true))
            check(HapticPolicy.effectiveOneShotDurationMs(HapticMode.WEAK, HapticRole.TICK, manufacturer = "vivo", brand = "iQOO") >= 18L)
            check(HapticPolicy.effectiveOneShotDurationMs(HapticMode.MEDIUM, HapticRole.TICK, manufacturer = "HUAWEI", brand = "HUAWEI", hasAmplitudeControl = false) >= 18L)
            check(HapticPolicy.effectiveOneShotDurationMs(HapticMode.WEAK, HapticRole.CHAR, forceCompat = true) >= 18L)
        }
    })
