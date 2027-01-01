/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 「什么算一个符号」——「最近」这一页的准入判据。
 *
 * 判错的两个方向都很难看：太严 → 货币 / 箭头 / 数学永远进不了「最近」（功能像坏了）；
 * 太松 → 打一个词也进「最近」（那一页就成了半本输入历史）。所以两边都钉住。
 */
class SymbolHistoryTest :
    FunSpec({
        test("面板里的符号都算：中文标点 / 货币 / 数学 / 箭头 / 图形") {
            for (symbol in listOf("，", "。", "！", "¥", "$", "€", "£", "￥", "+", "−", "→", "❤", "℃", "№")) {
                SymbolHistory.isPureSymbol(symbol) shouldBe true
            }
        }

        test("不是符号：词 / 字母 / 数字 / 空白 / 空串 / 超长") {
            for (text in listOf("你好", "a", "A1", "1", " ", "", "！，。")) {
                SymbolHistory.isPureSymbol(text) shouldBe false
            }
        }

        test("null 与全空格都不算") {
            SymbolHistory.isPureSymbol(null) shouldBe false
            SymbolHistory.isPureSymbol("   ") shouldBe false
        }

        test("最多留 24 条") {
            SymbolHistory.MAX shouldBe 24
        }
    })
