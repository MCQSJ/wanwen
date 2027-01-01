/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.collections.shouldContainAll

class Alpha75PinyinSchemeTest :
    FunSpec({
        test("三个拼音方案枚举：FULL 默认 / 小鹤 / 自然码") {
            PinyinScheme.entries.map { it.id } shouldBe listOf("full", "xiaohe", "ziranma")
            WanwenConfig().pinyinScheme shouldBe PinyinScheme.FULL
        }

        test("WanwenConfig 只把非默认方案写入 config.json 并可读回") {
            val cfg = WanwenConfig()
            cfg.pinyinScheme = PinyinScheme.XIAOHE
            val json = cfg.toJson()
            json shouldContain "\"pinyin_scheme\""
            json shouldContain "xiaohe"
            WanwenConfig.fromJson(json).pinyinScheme shouldBe PinyinScheme.XIAOHE
            cfg.pinyinScheme = PinyinScheme.FULL
            cfg.toJson() shouldNotContain "pinyin_scheme"
        }

        test("小鹤 / 自然码 algebra 来自官方规则：差异键位存在、FULL 不生成") {
            ConfigEngine.doublePinyinAlgebra(PinyinScheme.FULL) shouldBe null
            val xh = ConfigEngine.doublePinyinAlgebra(PinyinScheme.XIAOHE)!!
            val zrm = ConfigEngine.doublePinyinAlgebra(PinyinScheme.ZIRANMA)!!
            xh shouldContainAll listOf("xform/^zh/V/", "xform/(.)ei\$/\$1W/", "xform/(.)ao\$/\$1C/", "xform/in\$/B/")
            zrm shouldContainAll listOf("xform/^zh/V/", "xform/(.)ei\$/\$1Z/", "xform/(.)ao\$/\$1K/", "xform/in\$/N/")
            xh.any { it.contains("xform/(.)ao\$/\$1K/") } shouldBe false
        }

        test("双拼补丁段覆盖 speller/algebra 且带段标记 owner") {
            val lines = ConfigEngine.doublePinyinLines(PinyinScheme.XIAOHE)!!
            val text = lines.joinToString("\n")
            text shouldContain "speller/algebra:"
            text shouldContain "xform/^zh/V/"
            val rendered = CustomYaml.render(null, listOf(CustomYaml.Segment(ConfigEngine.DOUBLE_PINYIN_OWNER, lines)))!!
            rendered shouldContain "# >>> wanwen:insert:double_pinyin >>>"
            val back =
                CustomYaml.render(
                    rendered,
                    listOf(CustomYaml.Segment(CustomYaml.BASE, listOf("  \"translator/dictionary\": rime_mint"))),
                )!!
            back shouldNotContain "insert:double_pinyin"
            back shouldNotContain "speller/algebra"
        }

        test("melt_eng 英文混排权重上限写进 base 段（0.8 < 中文 1.2，防 tm→TM 劫持）") {
            val base = ConfigEngine.baseLines("rime_mint").joinToString("\n")
            base shouldContain "\"melt_eng/initial_quality\": 0.8"
            (ConfigEngine.MELT_ENG_INITIAL_QUALITY.toDouble() < 1.2) shouldBe true
        }
    })
