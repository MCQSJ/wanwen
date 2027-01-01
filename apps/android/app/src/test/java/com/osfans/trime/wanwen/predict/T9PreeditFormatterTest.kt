/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.wanwen.ImeMetrics
import com.osfans.trime.wanwen.WanwenSpec
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class T9PreeditFormatterTest :
    FunSpec({
        test("uses top candidate pinyin comment when digits match") {
            T9PreeditFormatter.format("64 426", topCandidateComment = "ni hao") shouldBe "ni hao"
            T9PreeditFormatter.format("64426", topCandidateComment = "nǐ hǎo") shouldBe "ni hao"
        }

        test("decodes remaining digits when top candidate comment only covers a prefix") {
            val formatted = T9PreeditFormatter.format("6442662", topCandidateComment = "ni hao")
            formatted.startsWith("ni hao ") shouldBe true
            formatted.length shouldBe "ni hao ma".length
        }

        test("ignores non-pinyin or mismatched comment and falls back to T9Pinyin decode") {
            T9PreeditFormatter.format("64426", topCandidateComment = "数字") shouldBe "nihao"
            T9PreeditFormatter.format("64426", topCandidateComment = "wo men") shouldBe "nihao"
        }

        test("respects locked syllable when no matching engine comment is available") {
            T9PreeditFormatter.format("64'426", topCandidateComment = null, lockedSyllable = "mi") shouldBe "mi'hao"
        }

        test("preserves committed Chinese prefix before trailing T9 digits") {
            T9PreeditFormatter.format("我们 64 426", topCandidateComment = "ni hao") shouldBe "我们 ni hao"
        }

        test("returns non-digit preedit unchanged and falls back gracefully on undecodable digits") {
            T9PreeditFormatter.format("ni hao") shouldBe "ni hao"
            T9PreeditFormatter.format("9999999") shouldBe "9999999"
        }

        test("portraitKeyArea clamps oversized keyboard height against screen height ratio") {
            WanwenSpec.KEYBOARD_HEIGHT_MAX_DP shouldBe 70
            // 常规大屏不误裁
            ImeMetrics.portraitKeyArea(nominalPx = 900, screenHeightPx = 2400, maxRatio = 0.46f) shouldBe 900
            // 小屏高键高触发安全封顶
            ImeMetrics.portraitKeyArea(nominalPx = 1200, screenHeightPx = 2000, maxRatio = 0.46f) shouldBe 920
        }
    })
