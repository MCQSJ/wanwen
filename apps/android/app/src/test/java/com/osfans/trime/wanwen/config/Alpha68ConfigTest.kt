/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class Alpha68ConfigTest :
    FunSpec({
        test("ConfigEngine base 显式写出长串减负开关，可随 L2 变体切换") {
            val on =
                ConfigEngine.baseLines(
                    primary = "rime_mint",
                    extraLines = emptyList(),
                    enableWordCompletion = true,
                    alwaysShowComments = true,
                ).joinToString("\n")
            on shouldContain "\"translator/enable_word_completion\": true"
            on shouldContain "\"translator/always_show_comments\": true"

            val off =
                ConfigEngine.baseLines(
                    primary = "rime_mint",
                    extraLines = emptyList(),
                    enableWordCompletion = false,
                    alwaysShowComments = false,
                ).joinToString("\n")
            off shouldContain "\"translator/enable_word_completion\": false"
            off shouldContain "\"translator/always_show_comments\": false"
        }

        test("WanwenConfig 默认保持 alpha67 语义，内部开关不落用户 config.json") {
            val cfg = WanwenConfig()
            cfg.enableWordCompletion shouldBe true
            cfg.alwaysShowComments shouldBe true
            cfg.toJson() shouldNotContain "enableWordCompletion"
            cfg.toJson() shouldNotContain "alwaysShowComments"
        }
    })
