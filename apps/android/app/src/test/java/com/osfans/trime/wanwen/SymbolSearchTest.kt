/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe

/**
 * 符号搜索的判据：中文叫法能直达、分类名能给整类、符号本身精确命中、结果不重复。
 */
class SymbolSearchTest :
    FunSpec({
        test("按中文叫法直达：逗号给全角与半角") {
            val hits = SymbolSearch.search("逗号")
            hits.take(2).map { it.symbol } shouldBe listOf("，", ",")
        }

        test("按符号本身精确命中") {
            val hits = SymbolSearch.search("，")
            hits.first().symbol shouldBe "，"
            hits.first().score shouldBe 100
        }

        test("分类名给整类：箭头首条是左箭头") {
            val hits = SymbolSearch.search("箭头", limit = 8)
            hits.first().symbol shouldBe "←"
            hits.map { it.symbol } shouldContain "→"
        }

        test("货币叫法能找到全角/半角人民币符号") {
            val hits = SymbolSearch.search("人民币")
            hits.map { it.symbol } shouldContain "￥"
            hits.map { it.symbol } shouldContain "¥"
        }

        test("结果不重复且受上限约束") {
            val hits = SymbolSearch.search("括号", limit = 24)
            hits.size shouldBeLessThanOrEqual 24
            hits.map { it.symbol }.distinct().size shouldBe hits.size
        }

        test("空查询返回空表") {
            SymbolSearch.search("").shouldBeEmpty()
            SymbolSearch.search("   ").shouldBeEmpty()
        }

        test("分类归属稳定：逗号属于中文") {
            SymbolSearch.categoryOf("，") shouldBe "中文"
            SymbolSearch.categoryOf("→") shouldBe "箭头"
        }
    })
