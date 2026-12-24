/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class HapticPolicyTest :
    FunSpec({
        test("H1：五档清脆时长 4/6/8/10/12ms 且兜底永不超过 12ms") {
            HapticMode.WEAK.durationMs shouldBe 4L
            HapticMode.SLIGHT.durationMs shouldBe 6L
            HapticMode.MEDIUM.durationMs shouldBe 8L
            HapticMode.STRONGER.durationMs shouldBe 10L
            HapticMode.STRONG.durationMs shouldBe 12L
            HapticRole.entries.forEach { role ->
                listOf(
                    HapticMode.WEAK,
                    HapticMode.SLIGHT,
                    HapticMode.MEDIUM,
                    HapticMode.STRONGER,
                    HapticMode.STRONG,
                ).forEach { mode ->
                    val ms = HapticPolicy.oneShotDurationMs(mode, role)
                    check(ms in 4L..12L) { "$mode/$role oneShot=$ms out of crisp range" }
                    check(HapticPolicy.oneShotDurationMs(mode, role, longPress = true) <= 12L)
                }
            }
        }

        test("H1：角色区间 CHAR 4–8 / ACTION 7–11 / TICK 4–6，且同档 CHAR ≤ ACTION") {
            listOf(
                HapticMode.WEAK,
                HapticMode.SLIGHT,
                HapticMode.MEDIUM,
                HapticMode.STRONGER,
                HapticMode.STRONG,
            ).forEach { mode ->
                val char = HapticPolicy.oneShotDurationMs(mode, HapticRole.CHAR)
                val action = HapticPolicy.oneShotDurationMs(mode, HapticRole.ACTION)
                val tick = HapticPolicy.oneShotDurationMs(mode, HapticRole.TICK)
                check(char in 4L..8L)
                check(action in 7L..11L)
                check(tick in 4L..6L)
                check(tick <= char && char <= action)
            }
        }

        test("H1：组合原语 scale 随档位递增且角色分层") {
            val modes = listOf(HapticMode.WEAK, HapticMode.SLIGHT, HapticMode.MEDIUM, HapticMode.STRONGER, HapticMode.STRONG)
            HapticRole.entries.forEach { role ->
                val scales = modes.map { HapticPolicy.compositionScale(it, role) }
                scales.zipWithNext { a, b -> check(b > a) { "$role scales not increasing: $scales" } }
                check(scales.all { it in 0.2f..1f })
            }
            modes.forEach { mode ->
                check(HapticPolicy.compositionScale(mode, HapticRole.CHAR) >= HapticPolicy.compositionScale(mode, HapticRole.TICK))
                check(HapticPolicy.compositionScale(mode, HapticRole.ACTION) >= HapticPolicy.compositionScale(mode, HapticRole.TICK))
            }
        }

        test("H1：NONE 不出时长；振幅随档位递增") {
            HapticPolicy.oneShotDurationMs(HapticMode.NONE, HapticRole.CHAR) shouldBe 0L
            HapticPolicy.compositionScale(HapticMode.SYSTEM, HapticRole.CHAR) shouldBe 0f
            (HapticPolicy.amplitude(HapticMode.STRONG, HapticRole.CHAR) >
                HapticPolicy.amplitude(HapticMode.MEDIUM, HapticRole.CHAR)) shouldBe true
        }
    })
