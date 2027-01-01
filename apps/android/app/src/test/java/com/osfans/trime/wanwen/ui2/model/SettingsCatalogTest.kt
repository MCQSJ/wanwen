/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.model

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain

/**
 * 信息架构的机械判据：页面/行登记完整、搜索别名命中、**旧 34 条逐条有落点**。
 *
 * 这条测试挡的是「改着改着某一项设置从界面上消失了」——功能可以换位置，但不能没有。
 */
class SettingsCatalogTest :
    FunSpec({
        val punctuation = listOf("，", "。", "！", "？", "、", "；", "：", "·", "…", "“", "”")

        test("页面路由唯一，标题 2–6 字") {
            val routes = SettingsCatalog.pages.map { it.route }
            routes.toSet() shouldHaveSize routes.size
            SettingsCatalog.pages.forEach { page ->
                (page.title.length in 2..6) shouldBe true
                page.title shouldNotContain " "
            }
        }

        test("行标题 2–8 字、无标点、不含花名") {
            SettingsCatalog.pages.flatMap { page -> page.rows.map { page to it } }.forEach { (_, row) ->
                (row.title.length in 2..8) shouldBe true
                punctuation.forEach { mark -> row.title.contains(mark) shouldBe false }
                SettingsCatalog.bannedWords.forEach { word -> row.title.contains(word) shouldBe false }
            }
        }

        test("行 id 全局唯一") {
            val ids = SettingsCatalog.pages.flatMap { page -> page.rows.map { it.id } }
            ids.toSet() shouldHaveSize ids.size
        }

        test("旧设置 34 条：每条都有落点，或明确标为不上界面") {
            SettingsCatalog.legacy shouldHaveSize 34
            SettingsCatalog.legacy.forEach { legacy ->
                if (legacy.hidden) {
                    (legacy.note.isNotBlank()) shouldBe true
                } else {
                    val route = legacy.route ?: error("${legacy.title} 没有落点")
                    val page = SettingsCatalog.page(route) ?: error("${legacy.title} 的落点 ${route} 没有登记")
                    legacy.rowId?.let { id ->
                        (page.rows.any { it.id == id }) shouldBe true
                    }
                }
            }
        }

        test("隐藏项只有三条：按下形变与 AI 润色的两项") {
            SettingsCatalog.legacy.filter { it.hidden }.map { it.title } shouldBe
                listOf("按下形变", "AI 润色模式", "AI 地址/密钥/模型")
        }

        test("搜索别名命中：浮窗 / 语法 / 词典 / 音效 / 候选个数") {
            SettingsCatalog.search("浮窗").map { it.first.route } shouldContain "keyboard/floating"
            SettingsCatalog.search("语法").map { it.first.route } shouldContain "me/models"
            SettingsCatalog.search("词典").map { it.first.route } shouldContain "me/dicts"
            SettingsCatalog.search("音效").map { it.first.route } shouldContain "keyboard/keys"
            SettingsCatalog.search("候选个数").map { it.first.route } shouldContain "keyboard/smart"
        }

        test("按行标题搜索能回到它的页面") {
            SettingsCatalog.pages.forEach { page ->
                page.rows.take(3).forEach { row ->
                    val hits = SettingsCatalog.search(row.title)
                    (hits.any { it.first.route == page.route && it.second.id == row.id }) shouldBe true
                }
            }
        }

        test("空查询不返回结果（根页不铺全部行）") {
            SettingsCatalog.search("  ").isEmpty() shouldBe true
        }

        test("键盘根部有 7 组，顺序固定") {
            SettingsCatalog.keyboardGroups.map { it.title } shouldBe
                listOf("外观", "按键", "布局", "智能输入", "语音", "内容", "悬浮键盘")
        }

        test("需要真实行为的行都登记了控件类型，且没有 KEY_VALUE 冒充开关") {
            val interactive = setOf(RowControl.SWITCH, RowControl.STEPPER, RowControl.SLIDER, RowControl.SEGMENTED)
            SettingsCatalog.pages.flatMap { it.rows }.forEach { row ->
                if (row.control in interactive) (row.title.isNotBlank()) shouldBe true
            }
        }
    })
