/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** 读数格式：千分位、时长取最短可读、大数写「万」 */
class WanwenFormatTest :
    FunSpec({
        test("千分位") {
            WanwenFormat.number(0) shouldBe "0"
            WanwenFormat.number(999) shouldBe "999"
            WanwenFormat.number(12345) shouldBe "12,345"
            WanwenFormat.count(1_234_567L) shouldBe "1,234,567"
        }

        test("时长：秒 / 分 / 时") {
            WanwenFormat.duration(0) shouldBe "0 分"
            WanwenFormat.duration(-5) shouldBe "0 分"
            WanwenFormat.duration(59_000) shouldBe "59 秒"
            WanwenFormat.duration(60_000) shouldBe "1 分"
            WanwenFormat.duration(59 * 60_000L) shouldBe "59 分"
            WanwenFormat.duration(60 * 60_000L) shouldBe "1 时"
            WanwenFormat.duration(61 * 60_000L) shouldBe "1 时 1 分"
        }

        test("百分比夹在 0–100") {
            WanwenFormat.percent(-3) shouldBe "0%"
            WanwenFormat.percent(120) shouldBe "100%"
            WanwenFormat.percent(72) shouldBe "72%"
        }

        test("大数写「万」") {
            WanwenFormat.compact(9_999L) shouldBe "9,999"
            WanwenFormat.compact(12_345L) shouldBe "1.2 万"
        }
    })
