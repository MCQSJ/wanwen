/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class TypoFallbackEngineTest :
    FunSpec({
        fun engine(): TypoFallbackEngine =
            TypoFallbackEngine().apply {
                loadEntries(
                    listOf(
                        "人才" to ("rencai" to 8500),
                        "毕业后" to ("biyehou" to 4200),
                        "研究" to ("yanjiu" to 12000),
                        "电脑" to ("diannao" to 18000),
                        "答案" to ("daan" to 9600),
                        "维生素" to ("weishengsu" to 3800),
                        "一直在" to ("yizhizai" to 6500),
                    ),
                )
            }

        test("邻键/换位/非法音节/未命中高频词可正确召回 Edit-1 候选") {
            val e = engine()
            e.suggest("rencqi", "ren c qi", "人长期") shouldBe listOf("人才")
            e.suggest("biyheou", "biy he ou", "毕业后肉") shouldBe listOf("毕业后")
            e.suggest("weixhengsu", "wei xheng su", "为整肃") shouldBe listOf("维生素")
            e.suggest("hanjiu", "han jiu", "酣酒") shouldBe listOf("研究")
            e.suggest("yizhizzi", "yi zhi z zi", "一直坐姿") shouldBe listOf("一直在")
        }

        test("合法高频全拼/纯简拼/已降权词绝不误触发") {
            val e = engine()
            e.suggest("diannao", "dian nao", "电脑") shouldBe emptyList()
            e.suggest("wdsj", "w d s j", "我的世界") shouldBe emptyList()
            e.suggest("rencqi", "ren c qi", "人长期", demotedWords = setOf("人才")) shouldBe emptyList()
            e.suggest("rencqi", "ren c qi", "人长期", skipWords = setOf("人才")) shouldBe emptyList()
        }

        test("isTypoNormEligible 仅在切分异常且候选长短不一时开启") {
            TypoFallbackEngine.isTypoNormEligible(
                rawPinyin = "yizhizzi",
                preedit = "yi zhi z zi",
                topText = "一直坐姿",
                candidates = listOf("一直坐姿", "一直在", "一直"),
            ).shouldBeTrue()

            // 正常干净长句 -> 严禁开启
            TypoFallbackEngine.isTypoNormEligible(
                rawPinyin = "fanganlingdao",
                preedit = "fan gan ling dao",
                topText = "反感领导",
                candidates = listOf("反感领导", "方案领导"),
            ).shouldBeFalse()

            // 切分异常但全员同长 -> 无需均分
            TypoFallbackEngine.isTypoNormEligible(
                rawPinyin = "rencqi",
                preedit = "ren c qi",
                topText = "人才啊",
                candidates = listOf("人才啊", "人长期"),
            ).shouldBeFalse()
        }
    })
