/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.stats

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 速度口径的机械判据：**按键**，不是汉字数。
 *
 * 这三个数错了不会崩，只会「看起来像真的」——所以公式逐条钉死：
 * 平均 = 按键数 ÷ 有效打字时间（不足 1 秒给 0）、准确率 = 1 − 退格 ÷ 按键（没有按键给 −1）。
 */
class LocalStatsSpeedTest :
    FunSpec({
        fun day(
            keyPresses: Int,
            activeMs: Int,
            backspaces: Int,
        ) = LocalStats.Day(
            date = "2026-10-30",
            typedChars = keyPresses,
            committedWords = 0,
            words = emptyMap(),
            keyPresses = keyPresses,
            activeMs = activeMs,
            backspaces = backspaces,
        )

        test("平均速度 = 按键数 ÷ 有效打字时间，折算成键/分") {
            day(keyPresses = 200, activeMs = 60_000, backspaces = 0).avgCpm shouldBe 200
            day(keyPresses = 100, activeMs = 30_000, backspaces = 0).avgCpm shouldBe 200
            day(keyPresses = 150, activeMs = 60_000, backspaces = 0).avgCpm shouldBe 150
        }

        test("有效打字时间不足 1 秒 → 平均速度给 0（分母太小是噪音）") {
            day(keyPresses = 5, activeMs = 999, backspaces = 0).avgCpm shouldBe 0
            day(keyPresses = 9, activeMs = 0, backspaces = 0).avgCpm shouldBe 0
        }

        test("准确率 = 1 − 退格 ÷ 按键") {
            day(keyPresses = 100, activeMs = 10_000, backspaces = 0).accuracyPercent shouldBe 100
            day(keyPresses = 100, activeMs = 10_000, backspaces = 5).accuracyPercent shouldBe 95
            day(keyPresses = 3, activeMs = 10_000, backspaces = 1).accuracyPercent shouldBe 66
        }

        test("没有按键 → 准确率 −1（界面显示「—」，不拿 0 冒充 0%）") {
            day(keyPresses = 0, activeMs = 0, backspaces = 0).accuracyPercent shouldBe -1
        }

        test("退格多于按键 → 夹到 0，不出负数") {
            day(keyPresses = 2, activeMs = 10_000, backspaces = 5).accuracyPercent shouldBe 0
        }

        test("老数据没有按键数 → 退回字数；时间与退格按 0") {
            val legacy = LocalStats.Day("2026-10-30", 42, 7, emptyMap())
            legacy.keyPresses shouldBe 42
            legacy.avgCpm shouldBe 0
            legacy.backspaces shouldBe 0
            legacy.peakCpm shouldBe 0
        }
    })
