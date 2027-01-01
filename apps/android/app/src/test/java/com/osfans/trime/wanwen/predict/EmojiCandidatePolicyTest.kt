/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class EmojiCandidatePolicyTest :
    FunSpec({
        test("isPureEmoji 准确识别纯 Emoji 与 ZWJ 表情且排除汉字英文标点") {
            EmojiCandidatePolicy.isPureEmoji("🔪").shouldBeTrue()
            EmojiCandidatePolicy.isPureEmoji("😂").shouldBeTrue()
            EmojiCandidatePolicy.isPureEmoji("😮\u200d💨").shouldBeTrue()
            EmojiCandidatePolicy.isPureEmoji("❄️").shouldBeTrue()
            EmojiCandidatePolicy.isPureEmoji("刀").shouldBeFalse()
            EmojiCandidatePolicy.isPureEmoji("fan").shouldBeFalse()
            EmojiCandidatePolicy.isPureEmoji("123").shouldBeFalse()
            EmojiCandidatePolicy.isPureEmoji("，").shouldBeFalse()
            EmojiCandidatePolicy.isPureEmoji("笑😂").shouldBeFalse()
            EmojiCandidatePolicy.isPureEmoji("").shouldBeFalse()
        }

        test("deferAndLimit 保护前 3 位不被 Emoji 抢占且首屏最多保留 1 个") {
            val rows = listOf("刀", "🔪", "到", "道", "倒", "岛")
            EmojiCandidatePolicy.deferAndLimit(rows, { it }) shouldBe
                listOf("刀", "到", "道", "🔪", "倒", "岛")

            val multi = listOf("吃惊", "😮", "😯", "😲", "惊讶", "吃", "出")
            EmojiCandidatePolicy.deferAndLimit(multi, { it }) shouldBe
                listOf("吃惊", "惊讶", "吃", "😮", "出", "😯", "😲")
        }

        test("无 Emoji 时零改动返回原列表，中文不足 3 个时安全排在中文之后") {
            val clean = listOf("饭", "反", "翻", "犯")
            EmojiCandidatePolicy.deferAndLimit(clean, { it }) shouldBe clean

            val short = listOf("哈哈", "😂", "😄")
            EmojiCandidatePolicy.deferAndLimit(short, { it }) shouldBe listOf("哈哈", "😂", "😄")
        }
    })
