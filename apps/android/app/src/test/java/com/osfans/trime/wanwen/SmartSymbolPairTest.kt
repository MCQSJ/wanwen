/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SmartSymbolPairTest :
    FunSpec({
        context("开符号配对表") {
            test("全角括号 / 引号 / 半角括号都有闭符号") {
                SmartSymbolPair.closingFor("（") shouldBe "）"
                SmartSymbolPair.closingFor("【") shouldBe "】"
                SmartSymbolPair.closingFor("《") shouldBe "》"
                SmartSymbolPair.closingFor("「") shouldBe "」"
                SmartSymbolPair.closingFor("“") shouldBe "”"
                SmartSymbolPair.closingFor("(") shouldBe ")"
                SmartSymbolPair.closingFor("[") shouldBe "]"
                SmartSymbolPair.closingFor("{") shouldBe "}"
            }

            test("闭符号 / 普通字 / 空串不是开符号") {
                SmartSymbolPair.closingFor("）") shouldBe null
                SmartSymbolPair.closingFor("。") shouldBe null
                SmartSymbolPair.closingFor("") shouldBe null
            }
        }

        context("成对符号 token（符号面板整对的格子）") {
            test("常见中英文成对符号都能拆成开 / 闭") {
                listOf("（）", "「」", "『』", "“”", "\"\"", "''", "【】", "《》", "()", "[]", "{}").forEach {
                    val expected = it.substring(0, 1) to it.substring(1)
                    SmartSymbolPair.splitPair(it) shouldBe expected
                    SmartSymbolPair.isPairedToken(it) shouldBe true
                }
                SmartSymbolPair.splitPair("（") shouldBe null
                SmartSymbolPair.splitPair("，") shouldBe null
                SmartSymbolPair.isPairedToken("（") shouldBe true
            }

            test("光标居中位置 = 插入前长度 + 开符号长度；无选区信息安全返回 null") {
                SmartSymbolPair.cursorAfterPair(10, "（") shouldBe 11
                SmartSymbolPair.cursorAfterPair(10, "(") shouldBe 11
                SmartSymbolPair.cursorAfterPair(-1, "（") shouldBe null
            }
        }

        context("是否补闭符号") {
            test("全新光标后为空 / 其他字符 → 补") {
                SmartSymbolPair.shouldPair("（", "") shouldBe true
                SmartSymbolPair.shouldPair("（", "你") shouldBe true
                SmartSymbolPair.shouldPair("“", "你") shouldBe true
            }

            test("光标后已经是同一个闭符号 → 不重复补") {
                SmartSymbolPair.shouldPair("（", "）") shouldBe false
                SmartSymbolPair.shouldPair("“", "”") shouldBe false
                SmartSymbolPair.shouldPair("(", ")") shouldBe false
            }

            test("不是开符号 → 永远不补") {
                SmartSymbolPair.shouldPair("，", "") shouldBe false
                SmartSymbolPair.shouldPair("）", "") shouldBe false
            }
        }
    })
