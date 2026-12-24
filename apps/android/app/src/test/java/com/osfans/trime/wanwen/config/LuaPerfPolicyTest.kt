/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class LuaPerfPolicyTest :
    FunSpec({
        test("P2.2：按 schema 的 translators 下标定位 force_gc，生成 null 补丁摘除") {
            val schema =
                """
                engine:
                  translators:
                    - punct_translator
                    - script_translator
                    - lua_translator@*unicode_translator
                    - lua_translator@*shijian
                    - lua_translator@*number_translator
                    - lua_translator@*chineseLunarCalendar_translator
                    - lua_translator@*mint_calculator_translator
                    - table_translator@melt_eng
                    - table_translator@cn_en
                    - reverse_lookup_translator@radical_reverse_lookup
                    - reverse_lookup_translator@wubi98_mint
                    - reverse_lookup_translator@stroke
                    - lua_translator@*force_gc
                filters:
                    - uniquifier
                """.trimIndent()
            ConfigEngine.forceGcRemovalLine(schema) shouldBe "  \"engine/translators/@12\": null"
        }

        test("P2.2：schema 不含 force_gc / 读取失败 → 不写任何补丁（避免误删别的 translator）") {
            ConfigEngine.forceGcRemovalLine(null) shouldBe null
            ConfigEngine.forceGcRemovalLine("engine:\n  translators:\n    - script_translator\n") shouldBe null
        }

        test("P2.2：补丁经 CustomYaml 渲染成 wanwen:base 段内一行，重复渲染幂等") {
            val schema = "engine:\n  translators:\n    - script_translator\n    - lua_translator@*force_gc\n"
            val patch = ConfigEngine.forceGcRemovalLine(schema)!!
            val seg = CustomYaml.Segment(CustomYaml.BASE, listOf("  \"translator/dictionary\": rime_mint", patch))
            val out = CustomYaml.render(null, listOf(seg))!!
            out.contains("\"engine/translators/@1\": null") shouldBe true
            CustomYaml.render(out, listOf(seg)) shouldBe out
        }
    })
