/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.core.CandidateProto
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class T9SessionStateTest :
    FunSpec({
        val punct = listOf("，", "。", "？", "！")

        test("混合硬锁与三端对齐：64426 锁 mi 得 mi'426、首选米糕时左栏高亮 gao、再锁 gao 得 mi'gao'") {
            val state = T9SessionState()
            "64426".forEach { state.appendDigit(it - '0') }

            val lock1 = state.lockSyllable("mi")!!
            lock1.digits shouldBe "mi'426"
            state.digits shouldBe "mi'426"
            state.rawDigitsOnly shouldBe "64426"
            state.lockedSyllables shouldBe listOf("mi")

            // 三端对齐：首选候选为「米糕 (mi gao)」时，顶部 preedit 为 mi gao，左栏把 gao 置顶第 1 格并高亮
            val (railAfterMi, selectedAfterMi) = state.railItems(punct, topCandidateComment = "mi gao")
            railAfterMi.first() shouldBe "gao"
            railAfterMi.contains("hao").shouldBeTrue()
            selectedAfterMi shouldBe "gao"
            T9PreeditFormatter.format("mi'426", "mi gao", state.lockedSyllables) shouldBe "mi gao"

            // 若收到违反锁前缀的旧帧注释 ni hao，左栏和顶部都不得被 ni hao 带偏，也保持静态词频顺序
            val (fallbackRail, fallbackSelected) = state.railItems(punct, topCandidateComment = "ni hao")
            fallbackRail.first() shouldBe "hao"
            fallbackSelected shouldBe "hao"
            T9PreeditFormatter.format("mi'426", "ni hao", state.lockedSyllables) shouldBe "mi'hao"

            val lock2 = state.lockSyllable("gao")!!
            lock2.digits shouldBe "mi'gao'"
            state.digits shouldBe "mi'gao'"
            state.rawDigitsOnly shouldBe "64426"
            state.lockedSyllables shouldBe listOf("mi", "gao")

            // 候选过滤仍作为二道防线精准保留 mi gao
            val cands =
                listOf(
                    CandidateProto("你好", "ni hao", ""),
                    CandidateProto("你敢", "ni gan", ""),
                    CandidateProto("米糕", "mi gao", ""),
                    CandidateProto("你搞", "ni gao", ""),
                    CandidateProto("密告", "mi gao", ""),
                )
            val filtered = T9RailLock.filterByLockedSyllables(cands, state.lockedSyllables) { it.comment }
            filtered.map { it.text } shouldBe listOf("米糕", "密告")

            // 顶部拼音反显在 mi'gao' 下保持 mi gao（即使注释为空或滞后）
            T9PreeditFormatter.format("mi'gao'", "ni hao", state.lockedSyllables) shouldBe "mi gao"
            T9PreeditFormatter.format("mi'gao'", "mi gao", state.lockedSyllables) shouldBe "mi gao"
            T9PreeditFormatter.format("mi'gao'", null, state.lockedSyllables) shouldBe "mi gao"

            // 左侧音节栏在全部锁定时不得退回标点，且不重排列表（保持稳态顺序防误触），仅高亮 gao
            val (railAfterGao, selectedAfterGao) = state.railItems(punct)
            (railAfterGao == punct).shouldBeFalse()
            railAfterGao.first() shouldBe "hao"
            railAfterGao.contains("gao").shouldBeTrue()
            selectedAfterGao shouldBe "gao"
        }

        test("全锁状态下改选末段音节：mi'gao' 点 hao 就地替换为 mi'hao' 且保留 mi") {
            val state = T9SessionState()
            "64426".forEach { state.appendDigit(it - '0') }
            state.lockSyllable("mi")
            state.lockSyllable("gao")

            val replaced = state.lockSyllable("hao")!!
            replaced.digits shouldBe "mi'hao'"
            state.digits shouldBe "mi'hao'"
            state.rawDigitsOnly shouldBe "64426"
            state.lockedSyllables shouldBe listOf("mi", "hao")
            val (_, selected) = state.railItems(punct)
            selected shouldBe "hao"
        }

        test("退格逐级解锁并重喂：mi'gao' 退格还原为 mi'426，再改选 hao 得 mi'hao'") {
            val state = T9SessionState()
            "64426".forEach { state.appendDigit(it - '0') }
            state.lockSyllable("mi")
            state.lockSyllable("gao")

            state.backspace() shouldBe T9SessionState.BackspaceResult.REFEED_UNLOCKED
            state.digits shouldBe "mi'426"
            state.lockedSyllables shouldBe listOf("mi")

            // 从 mi'426 再点 hao 必须得到 mi'hao'
            val repick = state.lockSyllable("hao")!!
            repick.digits shouldBe "mi'hao'"
            state.lockedSyllables shouldBe listOf("mi", "hao")

            // 退回 mi'426 后逐字符删光 426，再退格解锁 mi 回 64
            state.backspace() shouldBe T9SessionState.BackspaceResult.REFEED_UNLOCKED
            state.backspace() shouldBe T9SessionState.BackspaceResult.SINGLE_CHAR
            state.backspace() shouldBe T9SessionState.BackspaceResult.SINGLE_CHAR
            state.backspace() shouldBe T9SessionState.BackspaceResult.SINGLE_CHAR
            state.digits shouldBe "mi'"
            state.lockedSyllables shouldBe listOf("mi")

            state.backspace() shouldBe T9SessionState.BackspaceResult.REFEED_UNLOCKED
            state.digits shouldBe "64"
            state.lockedSyllables shouldBe emptyList()
        }

        test("syncFromRawInput 与引擎混合 raw input 对齐并自动裁剪失效锁") {
            val state = T9SessionState()
            "64426".forEach { state.appendDigit(it - '0') }
            state.lockSyllable("mi")
            state.lockSyllable("gao")

            // 相同混合串不触发重绘/裁剪
            state.syncFromRawInput("mi'gao'").shouldBeFalse()
            state.lockedSyllables shouldBe listOf("mi", "gao")

            // 引擎回吐纯数字则裁剪锁
            state.syncFromRawInput("64426").shouldBeTrue()
            state.digits shouldBe "64426"
            state.lockedSyllables shouldBe emptyList()

            state.syncFromRawInput("").shouldBeTrue()
            state.isEmpty.shouldBeTrue()
            state.railItems(punct).first shouldBe punct
        }

        test("filterByLockedSyllables 无完整前缀匹配时先退回最长有效前缀而非全部放行") {
            val cands =
                listOf(
                    CandidateProto("你好", "ni hao", ""),
                    CandidateProto("米饭", "mi fan", ""),
                    CandidateProto("秘书", "mi shu", ""),
                )
            val filtered = T9RailLock.filterByLockedSyllables(cands, listOf("mi", "gao")) { it.comment }
            filtered.map { it.text } shouldBe listOf("米饭", "秘书")
        }

        test("部分选词确认前缀后（米 426）仅对尾部数字应用尾锁过滤与反显") {
            T9PreeditFormatter.format("米 426", "gao", listOf("gao")) shouldBe "米 gao"
            T9PreeditFormatter.format("米 426", "hao", listOf("gao")) shouldBe "米 gao"
            val tailCands =
                listOf(
                    CandidateProto("好", "hao", ""),
                    CandidateProto("高", "gao", ""),
                )
            T9RailLock.filterByLockedSyllables(tailCands, listOf("gao")) { it.comment }
                .map { it.text } shouldBe listOf("高")
        }
    })
