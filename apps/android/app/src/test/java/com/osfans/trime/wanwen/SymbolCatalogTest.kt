/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * 符号面板数据的机械判据。
 *
 * 这一页错了不会崩：面板照开，只是某类只剩三五个符号、或者两个页签重名。
 * 主人要的是「和成品输入法一样，不要不全」，所以把「类目齐、每类够两行、页签唯一」钉成断言。
 */
class SymbolCatalogTest :
    FunSpec({
        test("17 类符号都在，顺序与分类栏一一对应") {
            SymbolCatalog.pageCount shouldBe 17
            SymbolCatalog.CATEGORIES.map { it.title } shouldBe
                listOf(
                    "常用", "中文", "英文", "数字", "数学", "箭头", "括号", "单位",
                    "特殊", "希腊", "俄文", "日文", "韩文", "框线", "图形", "星座", "序号",
                )
        }

        test("页签键唯一（面板按 key 认页，重了就会串页）") {
            val keys = SymbolCatalog.CATEGORIES.map { it.key }
            keys.distinct().size shouldBe keys.size
        }

        test("页签文字简短直白：非空、不超过三字") {
            for (category in SymbolCatalog.CATEGORIES) {
                category.title.isNotBlank() shouldBe true
                (category.title.length <= 3) shouldBe true
            }
        }

        test("每一类都至少两行（4 列 × 2 = 8 个，按最多的行数口径取 16 个），没有空页") {
            for (category in SymbolCatalog.CATEGORIES) {
                category.symbols.size shouldBeGreaterThanOrEqual 16
                category.rows shouldBeGreaterThanOrEqual 2
            }
        }

        test("符号本身非空、没有空白项（点一下必须真的能上屏一个字符）") {
            for (category in SymbolCatalog.CATEGORIES) {
                for (symbol in category.symbols) {
                    symbol.isNotBlank() shouldBe true
                }
            }
        }

        test("类内不重复：同一个符号在同一页只出现一次") {
            for (category in SymbolCatalog.CATEGORIES) {
                category.symbols.distinct().size shouldBe category.symbols.size
            }
        }

        test("常用页覆盖中文标点与常见半角符号（90% 场景一页解决）") {
            val common = SymbolCatalog.page(0).symbols
            listOf("，", "。", "！", "？", "、", "…", "\"", "'", "@", "#", "%", "&", "+", "=")
                .forEach { common.contains(it) shouldBe true }
        }

        test("S1：常用页前部提供常用成对符号，点击可一次补全并居中光标") {
            val common = SymbolCatalog.page(0).symbols
            listOf("（）", "「」", "“”", "【】", "()").forEach { pair ->
                common.contains(pair) shouldBe true
                (common.indexOf(pair) < 12) shouldBe true
            }
        }

        test("英文页有完整的 32 个 ASCII 可打印标点") {
            val latin = SymbolCatalog.page(2).symbols
            listOf(
                "!", "\"", "#", "$", "%", "&", "'", "(", ")", "*", "+", ",",
                "-", ".", "/", ":", ";", "<", "=", ">", "?", "@", "[",
                "\\", "]", "^", "_", "`", "{", "|", "}", "~",
            ).forEach { latin.contains(it) shouldBe true }
        }

        test("越界页号夹到最后一页，不抛异常") {
            SymbolCatalog.page(-5).key shouldBe SymbolCatalog.CATEGORIES.first().key
            SymbolCatalog.page(999).key shouldBe SymbolCatalog.CATEGORIES.last().key
        }

        test("总量：整本符号表远多于旧版（旧版 10 页约 400 个）") {
            SymbolCatalog.totalSymbols shouldBeGreaterThanOrEqual 600
            SymbolCatalog.RECENT_MAX shouldBe 24
            SymbolCatalog.pageCount shouldNotBe 0
        }
    })
