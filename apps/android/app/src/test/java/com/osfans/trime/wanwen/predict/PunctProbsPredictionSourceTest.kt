/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File

class PunctProbsPredictionSourceTest :
    FunSpec({
        val asset = File("src/main/assets/shared/predict/punct-probs.tsv")

        test("加载随包 punct-probs.tsv：强转折居首、名词延后、SymbolRules 优先、常续写保护") {
            asset.isFile shouldBe true
            val source = asset.bufferedReader(Charsets.UTF_8).use { PunctProbsPredictionSource.load(it) }
            (source.size > 1000) shouldBe true

            // SymbolRules 未覆盖的强转折 / 强疑问词：deferAfterWord == false
            val raner = source.predict(PredictionContext("然而"), 2)
            raner.first().text shouldBe "，"
            raner.first().deferAfterWord shouldBe false

            val fact = source.predict(PredictionContext("事实上"), 2)
            fact.first().text shouldBe "，"
            fact.first().deferAfterWord shouldBe false

            val jueLe = source.predict(PredictionContext("绝了"), 2)
            jueLe.first().text shouldBe "！"
            jueLe.first().deferAfterWord shouldBe false

            // SymbolRules 后缀已覆盖「呢」时也不重复发射
            source.predict(PredictionContext("为什么呢"), 2).shouldBeEmpty()

            // 普通高频名词：deferAfterWord == true，不抢占词联想第 0 格
            val wenti = source.predict(PredictionContext("问题"), 2)
            wenti.first().text shouldBe "："
            wenti.first().deferAfterWord shouldBe true

            // SymbolRules 已覆盖的词不重复发射
            source.predict(PredictionContext("你好"), 2).shouldBeEmpty()
            source.predict(PredictionContext("谢谢"), 2).shouldBeEmpty()

            // 常续写词（均已由 SymbolRules 接管并置 deferAfterWord=true）不从本表重复发射；普通未覆盖词按 TSV defer 位
            val custom =
                PunctProbsPredictionSource.load(
                    "但是\t，\t0\n如果\t，\t0\n奇怪词\t。\t0\n延后词\t：\t1\n".reader().buffered(),
                )
            custom.predict(PredictionContext("但是"), 2).shouldBeEmpty()
            custom.predict(PredictionContext("如果"), 2).shouldBeEmpty()
            custom.predict(PredictionContext("奇怪词"), 2).first().deferAfterWord shouldBe false
            custom.predict(PredictionContext("延后词"), 2).first().deferAfterWord shouldBe true
        }
    })
