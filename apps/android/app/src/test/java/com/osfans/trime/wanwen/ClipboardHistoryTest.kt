/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/**
 * 「最近」这一页的准入判据：敏感不收、重复上前、上限截断、关开关清空、落盘能读回。
 *
 * 这些判错不会抛异常，只会「历史看起来怪」或「隐私漏了」——所以全部钉成断言。
 */
class ClipboardHistoryTest :
    FunSpec({
        test("敏感剪贴板不进历史") {
            val history = ClipboardHistory()
            history.add("123456", sensitive = true) shouldBe false
            history.size shouldBe 0
        }

        test("空白 / 空串 / 超长不收，去重后挪到最前") {
            val history = ClipboardHistory()
            history.add("人民") shouldBe true
            history.add("政府") shouldBe true
            history.add("人民") shouldBe true
            history.snapshot() shouldContainExactly listOf("人民", "政府")

            history.add("   ") shouldBe false
            history.add("") shouldBe false
            history.add("x".repeat(ClipboardHistory.MAX_ENTRY_CHARS + 1)) shouldBe false
            history.size shouldBe 2
        }

        test("超出上限挤掉最旧的") {
            val history = ClipboardHistory(maxEntries = 3)
            for (text in listOf("一", "二", "三", "四")) history.add(text)
            history.snapshot() shouldContainExactly listOf("四", "三", "二")
        }

        test("默认上限与规格一致") {
            ClipboardHistory().let { history ->
                repeat(WanwenSpec.CLIP_HISTORY_MAX + 5) { index -> history.add("第$index 条") }
                history.size shouldBe WanwenSpec.CLIP_HISTORY_MAX
            }
        }

        test("关闭开关清空：clear 后落盘字符串为空，读回也是空") {
            val history = ClipboardHistory()
            history.add("验证码 123456")
            ClipboardHistory.encode(history.snapshot()).isEmpty() shouldBe false
            history.clear()
            history.size shouldBe 0
            ClipboardHistory.encode(history.snapshot()) shouldBe ""
            ClipboardHistory.decode(ClipboardHistory.encode(history.snapshot())) shouldContainExactly
                emptyList<String>()
        }

        test("落盘往返：换行 / 反斜杠 / 制表符原样回来") {
            val history = ClipboardHistory()
            val messy = "第一行\n第二行\\结尾\t"
            history.add(messy)
            val encoded = ClipboardHistory.encode(history.snapshot())
            encoded.contains('\n') shouldBe false
            history.load(ClipboardHistory.decode(encoded))
            history.snapshot() shouldContainExactly listOf(messy.trim())
        }

        test("读回也过一遍规则：重复去重、空白丢掉") {
            val history = ClipboardHistory()
            history.load(listOf("甲", "乙", "甲", "", "  "))
            history.snapshot() shouldContainExactly listOf("甲", "乙")
        }
    })
