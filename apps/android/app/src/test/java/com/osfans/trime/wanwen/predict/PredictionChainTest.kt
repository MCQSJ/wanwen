/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 联想链的作废时机（T-214）。
 *
 * 覆盖主人报的「退格后候选还挂着」：无组合退格要立刻清、组合中退格要等组合排空再清、
 * 组合仍有内容时不许清（用户只是删了个字母）。
 */
class PredictionChainTest :
    FunSpec({
        test("上屏后给上下文：最近一个词 + 之前两个") {
            val chain = PredictionChain()
            chain.push("你好")
            chain.push("世界")
            chain.context()?.lastToken shouldBe "世界"
            chain.context()?.previousTokens shouldBe listOf("你好")
            chain.push("再见")
            chain.push("以后")
            // 只留最近 3 个：你好被挤掉
            chain.history() shouldBe listOf("世界", "再见", "以后")
            chain.context()?.previousTokens shouldBe listOf("世界", "再见")
        }

        test("无组合退格：删的是已上屏的字，链立刻作废") {
            val chain = PredictionChain()
            chain.push("你好")
            chain.onBackspace(hasComposition = false) shouldBe true
            chain.last shouldBe null
            chain.context() shouldBe null
        }

        test("组合中退格：先不动，等组合排空才作废（引擎回包是异步的）") {
            val chain = PredictionChain()
            chain.push("你好")
            chain.onBackspace(hasComposition = true) shouldBe false
            chain.last shouldBe "你好"
            // 组合仍有内容：用户只是删了一个字母
            chain.onComposition("ni") shouldBe false
            chain.last shouldBe "你好"
            // 再退格一次，组合被删空
            chain.onBackspace(hasComposition = true) shouldBe false
            chain.onComposition("") shouldBe true
            chain.last shouldBe null
        }

        test("没按过退格时组合排空不作废：那是正常上屏") {
            val chain = PredictionChain()
            chain.push("你好")
            chain.onComposition("") shouldBe false
            chain.last shouldBe "你好"
        }

        test("排空后晚到的引擎消息不会复活旧候选：链已空，上下文为 null") {
            val chain = PredictionChain()
            chain.push("你好")
            chain.onBackspace(hasComposition = false)
            // 引擎随后回了组合 / 候选，但链空 ⇒ 候选只能是空
            chain.context() shouldBe null
            chain.onComposition("") shouldBe false
            chain.context() shouldBe null
        }

        test("清空编辑框 / 符号收尾 / ASCII 都走 clear") {
            val chain = PredictionChain()
            chain.push("你好")
            chain.clear()
            chain.last shouldBe null
            chain.history() shouldBe emptyList()
        }

        test("重复 push 同一个词：只留一条，长度不涨") {
            val chain = PredictionChain()
            chain.push("你好")
            chain.push("你好")
            chain.history() shouldBe listOf("你好")
            chain.context()?.lastToken shouldBe "你好"
        }
    })
