/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class T9ConfigTest :
    FunSpec({
        val base =
            """
            # sample
            schema:
              schema_id: rime_mint
              name: 薄荷拼音-全拼输入
              version: "24.11.11"
            engine:
              processors:
                - lua_processor@*kp_number_processor
                - speller
              filters:
                - lua_filter@*corrector_filter
            speller:
              alphabet: abcdefghijklmnopqrstuvwxyz
              delimiter: " '"
              algebra:
                - derive/^([zcs])h/${'$'}1/
                - abbrev/^([a-z]).+${'$'}/${'$'}1/
            translator:
              dictionary: rime_mint
              spelling_hints: 8
              always_show_comments: true
            codeLengthLimit_processor: 25
            """.trimIndent() + "\n"

        test("T9 派生方案：独立 schema_id / 万文九键 / 混合字母表 / derive+xform algebra / 禁纠错 / 码长跟主配置") {
            val cfg = WanwenConfig()
            val t9 = ConfigEngine.buildT9Schema(base, cfg)
            t9 shouldContain "schema_id: wanwen_t9"
            t9 shouldContain "name: 万文九键"
            t9 shouldContain "alphabet: \"abcdefghijklmnopqrstuvwxyz23456789'\""
            t9 shouldContain "delimiter: \" '\""
            t9 shouldContain "derive/^([a-z]+)${'$'}/${'$'}1=/"
            t9 shouldContain "xform/[abc](?=[a-z2-9]*=)/2/"
            t9 shouldContain "xform/[wxyz](?=[a-z2-9]*=)/9/"
            t9 shouldContain "xform/=${'$'}//"
            t9 shouldContain "enable_correction: false"
            t9 shouldContain "prism: wanwen_t9"
            t9 shouldContain "codeLengthLimit_processor: 50"
            t9 shouldContain "dictionary: rime_mint"
            t9 shouldContain "spelling_hints: 8"
            t9 shouldContain "always_show_comments: true"
            t9 shouldNotContain "kp_number_processor"
            t9 shouldNotContain "corrector_filter"
            t9 shouldNotContain "derive/^([zcs])h/"
            t9 shouldNotContain "abbrev/^([a-z]).+"
        }

        test("T9 default.custom 注册两个方案，主方案不丢") {
            val text = ConfigEngine.defaultCustomYaml()
            text shouldContain "- schema: rime_mint"
            text shouldContain "- schema: wanwen_t9"
        }
    })
