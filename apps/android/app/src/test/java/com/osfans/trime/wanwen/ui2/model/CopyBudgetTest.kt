/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.model

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 主面文案预算（规范 §9）：≤40 条、≤200 汉字、解释性长句 0、花名 0。
 *
 * 「主面」＝三个根页上用户一眼看到的字符串。二级页与关于区不计入，但主面上的每一条
 * 都必须回答一个决定（现在是什么 / 选哪个 / 开还是关），所以单条不超过 6 个字。
 */
class CopyBudgetTest :
    FunSpec({
        val copy = SettingsCatalog.mainFaceCopy

        fun chineseCount(text: String): Int = text.count { it.code in 0x4E00..0x9FFF }

        test("条数 ≤ 40") {
            (copy.size <= 40) shouldBe true
        }

        test("汉字总数 ≤ 200") {
            (copy.sumOf { chineseCount(it) } <= 200) shouldBe true
        }

        test("没有解释性长句：单条 ≤ 6 字") {
            copy.forEach { item -> (item.length <= 6) shouldBe true }
        }

        test("没有标点：主面不写句子") {
            val marks = listOf("，", "。", "！", "？", "、", "；", "：", "·", "…", "“", "”", "（", "）")
            copy.forEach { item -> marks.forEach { mark -> item.contains(mark) shouldBe false } }
        }

        test("没有花名") {
            SettingsCatalog.bannedWords.forEach { word -> copy.any { it.contains(word) } shouldBe false }
        }

        test("每一条都在页面登记里出现过（避免测试与界面各自维护一份）") {
            val known =
                SettingsCatalog.pages.flatMap { page -> listOf(page.title) + page.rows.map { it.title } }.toSet() +
                    setOf(
                        "万文", "今日", "快捷", "已启用", "未启用", "去启用",
                        "输入法设置", "未登录", "登录", "退出登录",
                    )
            copy.forEach { item -> (item in known) shouldBe true }
        }
    })
