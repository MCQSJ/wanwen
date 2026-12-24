/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import com.osfans.trime.wanwen.ui2.model.SettingsCatalog
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class Alpha78ConfigTest :
    FunSpec({
        val schema =
            """
            schema:
              schema_id: demo
            engine:
              translators:
                - table_translator@melt_eng
                - lua_translator@*mint_calculator_translator
                - lua_translator@*shijian
                - table_translator@cn_en
              filters:
                - lua_filter@*corrector_filter
                - simplifier@zh_simp
            """.trimIndent()

        test("componentNullLine 按 engine 段下标把 Lua 计算器分母置 null") {
            ConfigEngine.componentNullLine(schema, "translators", "lua_translator@*mint_calculator_translator") shouldBe
                "${CustomYaml.INDENT}\"engine/translators/@1\": null"
            ConfigEngine.componentNullLine(schema, "translators", "lua_translator@*shijian") shouldBe
                "${CustomYaml.INDENT}\"engine/translators/@2\": null"
            ConfigEngine.componentNullLine(schema, "filters", "lua_filter@*corrector_filter") shouldBe
                "${CustomYaml.INDENT}\"engine/filters/@0\": null"
            ConfigEngine.componentNullLine(schema, "translators", "lua_translator@*nope") shouldBe null
        }

        test("中英混输关闭时定位 melt_eng 与 cn_en 两个分母") {
            ConfigEngine.componentNullLine(schema, "translators", "table_translator@melt_eng") shouldBe
                "${CustomYaml.INDENT}\"engine/translators/@0\": null"
            ConfigEngine.componentNullLine(schema, "translators", "table_translator@cn_en") shouldBe
                "${CustomYaml.INDENT}\"engine/translators/@3\": null"
        }

        test("alpha78 搜索索引覆盖全部新增设置关键词") {
            val queries =
                listOf(
                    "拼音方案", "小鹤双拼", "9键", "26键", "独立数字行", "单手模式",
                    "触控增强", "校准重置", "智能纠错", "模糊音", "键盘高度", "音效",
                    "剪贴板", "常用短语", "lua", "农历", "错音", "表情面板", "万象",
                    "云同步", "WebDAV", "自建服务器", "本地加密备份", "个人词库", "诊断日志",
                )
            queries.forEach { q ->
                SettingsCatalog.search(q).isNotEmpty() shouldBe true
            }
            SettingsCatalog.search("触控增强").map { it.second.id }.contains("touch.enhance") shouldBe true
            SettingsCatalog.search("webdav").map { it.second.id }.contains("sync.webdav") shouldBe true
        }

        test("新增搜索页面全部登记且路由唯一") {
            val routes = SettingsCatalog.pages.map { it.route }
            routes.size shouldBe routes.toSet().size
            SettingsCatalog.page("keyboard/touch") shouldNotBe null
            SettingsCatalog.page("extensions/lua") shouldNotBe null
            SettingsCatalog.page("me/sync") shouldNotBe null
            SettingsCatalog.page("me/backup") shouldNotBe null
            SettingsCatalog.page("keyboard/emoji") shouldNotBe null
        }
    })
