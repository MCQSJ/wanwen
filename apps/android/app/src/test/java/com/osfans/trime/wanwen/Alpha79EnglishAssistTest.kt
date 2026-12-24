/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.predict.EnglishSpacePeriodGuard
import com.osfans.trime.wanwen.predict.EnglishTypingAssist
import com.osfans.trime.wanwen.predict.PinyinTransitionCorrector
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** alpha79.2：英文句首自动大写、候选后智能标点贴合、双击空格句号 600ms + 选词自动空格兼容、中文非法拼音转移自动补邻键 */
class Alpha79EnglishAssistTest :
    FunSpec({
        test("auto cap triggers at start of input, after newline, and after sentence punctuation plus space") {
            EnglishTypingAssist.shouldAutoCap("", eligible = true) shouldBe true
            EnglishTypingAssist.shouldAutoCap("   ", eligible = true) shouldBe true
            EnglishTypingAssist.shouldAutoCap("Hello\n", eligible = true) shouldBe true
            EnglishTypingAssist.shouldAutoCap("Hello. ", eligible = true) shouldBe true
            EnglishTypingAssist.shouldAutoCap("Great! ", eligible = true) shouldBe true
            EnglishTypingAssist.shouldAutoCap("Really?  ", eligible = true) shouldBe true
        }

        test("auto cap does not trigger mid-word, without trailing space, or when ineligible") {
            EnglishTypingAssist.shouldAutoCap("hello", eligible = true) shouldBe false
            EnglishTypingAssist.shouldAutoCap("hello ", eligible = true) shouldBe false
            EnglishTypingAssist.shouldAutoCap("Mr.", eligible = true) shouldBe false
            EnglishTypingAssist.shouldAutoCap("a.b", eligible = true) shouldBe false
            EnglishTypingAssist.shouldAutoCap("", eligible = false) shouldBe false
            EnglishTypingAssist.shouldAutoCap("Hello. ", eligible = false) shouldBe false
        }

        test("smart punctuation trim only fires right after auto-space before attaching punctuation") {
            EnglishTypingAssist.shouldTrimAutoSpaceBefore(",", "hello ", autoSpacePending = true) shouldBe true
            EnglishTypingAssist.shouldTrimAutoSpaceBefore(".", "hello ", autoSpacePending = true) shouldBe true
            EnglishTypingAssist.shouldTrimAutoSpaceBefore("?", "hello ", autoSpacePending = true) shouldBe true
            EnglishTypingAssist.shouldTrimAutoSpaceBefore("!", "hello ", autoSpacePending = true) shouldBe true
            EnglishTypingAssist.shouldTrimAutoSpaceBefore(",", "hello ", autoSpacePending = false) shouldBe false
            EnglishTypingAssist.shouldTrimAutoSpaceBefore(",", "hello", autoSpacePending = true) shouldBe false
            EnglishTypingAssist.shouldTrimAutoSpaceBefore("(", "hello ", autoSpacePending = true) shouldBe false
        }

        test("double space period works within 600ms and after candidate auto-space") {
            WanwenSpec.DOUBLE_SPACE_PERIOD_MS shouldBe 600L
            val guard = EnglishSpacePeriodGuard()
            guard.onSpace(1000L, "hello", eligible = true) shouldBe false
            guard.onSpace(1550L, "hello ", eligible = true) shouldBe true
            guard.canUndo("hello. ") shouldBe true

            guard.clear()
            guard.armAfterAutoSpace(2000L)
            guard.onSpace(2400L, "world ", eligible = true) shouldBe true
            guard.canUndo("world. ") shouldBe true
        }

        test("pinyin transition corrector suggests adjacent valid key on illegal center tap") {
            PinyinTransitionCorrector.suggestAlt("ni", 'h') shouldBe -1
            PinyinTransitionCorrector.suggestAlt("jinti", 'a') shouldBe -1
            PinyinTransitionCorrector.suggestAlt("zh", 'o') shouldBe -1

            // jinti+s 的 s 仍可作新音节前缀（不误伤）；继续打 n 构成非法转移才补邻键
            PinyinTransitionCorrector.suggestAlt("jinti", 's') shouldBe -1
            (PinyinTransitionCorrector.suggestAlt("jintis", 'n') >= 0) shouldBe true
            PinyinTransitionCorrector.suggestAlt("nih", 's') shouldBe 'a' - 'a'
            val zhAlt = PinyinTransitionCorrector.suggestAlt("zh", 'w')
            (zhAlt == 'e' - 'a' || zhAlt == 'a' - 'a') shouldBe true
        }
    })
