/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/**
 * 符号先验的机械判据。
 *
 * 这类规则错了**不会报错**：候选照出，只是出来的标点不对（问句给感叹号、道歉给感叹号）。
 * 所以逐类钉死：类别命中、后缀覆盖、整词压前缀、无规则不给默认、白名单拒绝 ASCII / emoji。
 */
class SymbolRulesTest :
    FunSpec({
        fun predict(word: String): List<String> = SymbolRules.predict(word)

        test("问候 / 告别 → ！ ，") {
            for (word in listOf("你好", "您好", "大家好", "早上好", "晚上好", "晚安", "再见")) {
                predict(word) shouldContainExactly listOf("！", "，")
            }
        }

        test("感谢 → ！ ，") {
            for (word in listOf("谢谢", "多谢", "感谢", "辛苦了")) {
                predict(word) shouldContainExactly listOf("！", "，")
            }
        }

        test("道歉 → ， ！（逗号在前）") {
            for (word in listOf("对不起", "抱歉", "不好意思")) {
                predict(word) shouldContainExactly listOf("，", "！")
            }
        }

        test("疑问词 → ？ ！（含单字「哪」与后缀「去哪 / 在哪」）") {
            for (word in listOf("什么", "为什么", "怎么", "怎么样", "哪", "哪里", "哪儿", "哪个", "哪些", "谁", "什么时候", "多少", "干嘛", "是不是", "去哪", "在哪", "到哪")) {
                predict(word) shouldContainExactly listOf("？", "！")
            }
            // 前缀也算：疑问词的派生词（「怎么办」「为什么这样」「咋办」）仍是问句
            predict("怎么办") shouldContainExactly listOf("？", "！")
            predict("为什么这样") shouldContainExactly listOf("？", "！")
            predict("咋了") shouldContainExactly listOf("？", "！")
            // 「哪」不当前缀：哪怕是转折逗号，哪吒是专名给空，天哪是感叹
            predict("哪怕") shouldContainExactly listOf("，")
            predict("哪吒").shouldBeEmpty()
            predict("天哪") shouldContainExactly listOf("！", "，")
            // 「哪」为常续写词：符号延后到字词联想之后
            SymbolRules.isContinuationWord("哪") shouldBe true
            SymbolRules.isContinuationWord("在哪") shouldBe false
        }

        test("以「吗 / 呢」结尾 → ？ ！（后缀优先于一切前缀）") {
            predict("你去吗") shouldContainExactly listOf("？", "！")
            predict("在呢") shouldContainExactly listOf("？", "！")
        }

        test("「吧」不一律问句：走吧 / 好吧是收尾，是吧 / 对吧才是问句") {
            predict("走吧") shouldContainExactly listOf("！", "，")
            predict("好吧") shouldContainExactly listOf("！", "，")
            predict("是吧") shouldContainExactly listOf("？", "！")
            predict("对吧") shouldContainExactly listOf("？", "！")
            predict("随便吧").shouldBeEmpty()
        }

        test("祝贺 / 打气 → ！ ，（含前缀：祝你… / 恭喜…）") {
            for (word in listOf("祝", "恭喜", "生日快乐", "新年快乐", "加油")) {
                predict(word) shouldContainExactly listOf("！", "，")
            }
            predict("祝你生日快乐") shouldContainExactly listOf("！", "，")
            predict("恭喜发财") shouldContainExactly listOf("！", "，")
        }

        test("列举 → 、 ： ，（默认只给前两条，要三条得显式要）") {
            for (word in listOf("第一", "第二", "首先", "其次", "最后", "比如", "例如")) {
                predict(word) shouldContainExactly listOf("、", "：")
                SymbolRules.predict(word, 3) shouldContainExactly listOf("、", "：", "，")
            }
        }

        test("称呼 → ， ：") {
            for (word in listOf("各位", "大家", "老师", "亲")) {
                predict(word) shouldContainExactly listOf("，", "：")
            }
            // 前缀：老师你好 / 各位同学
            predict("老师你好") shouldContainExactly listOf("，", "：")
            predict("各位同学") shouldContainExactly listOf("，", "：")
        }

        test("整词优先于前缀：「大家好」是问候，不被前缀「大家」抢成称呼") {
            predict("大家好") shouldContainExactly listOf("！", "，")
            predict("大家") shouldContainExactly listOf("，", "：")
        }

        test("「亲」只认整词：亲切 / 亲自 是普通词，不该给逗号") {
            predict("亲切").shouldBeEmpty()
            predict("亲自").shouldBeEmpty()
        }

        test("没有规则就不给：不写「所有词都加 ！」这种默认") {
            predict("中国").shouldBeEmpty()
            predict("人民").shouldBeEmpty()
            predict("").shouldBeEmpty()
            predict("   ").shouldBeEmpty()
        }

        test("limit：1 只给最优先的一条，0 / 负数不给") {
            SymbolRules.predict("你好", 1) shouldContainExactly listOf("！")
            SymbolRules.predict("你好", 0).shouldBeEmpty()
            SymbolRules.predict("你好", -1).shouldBeEmpty()
        }

        test("isSymbol：只认全角中文标点，拒绝 ASCII / emoji / 混排 / 超长") {
            SymbolRules.isSymbol("！") shouldBe true
            SymbolRules.isSymbol("，") shouldBe true
            SymbolRules.isSymbol("；") shouldBe true
            SymbolRules.isSymbol("……") shouldBe true
            SymbolRules.isSymbol(" ！ ") shouldBe true
            SymbolRules.isSymbol("!") shouldBe false
            SymbolRules.isSymbol(",") shouldBe false
            SymbolRules.isSymbol(".") shouldBe false
            SymbolRules.isSymbol("?") shouldBe false
            SymbolRules.isSymbol("！a") shouldBe false
            SymbolRules.isSymbol("😀") shouldBe false
            SymbolRules.isSymbol("，。！") shouldBe false
            SymbolRules.isSymbol("") shouldBe false
            SymbolRules.isSymbol("   ") shouldBe false
            SymbolRules.isSymbol(null) shouldBe false
        }

        test("规则规模：整词 114 条 + 后缀 3 条 + 前缀 17 条") {
            SymbolRules.ruleCount shouldBe 134
        }
    })
