/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import java.io.File

class BuiltinWordPairNextSourceTest :
    FunSpec({
        fun locateAsset(relPath: String): File {
            val candidates =
                listOf(
                    File("src/main/assets/$relPath"),
                    File("apps/android/app/src/main/assets/$relPath"),
                )
            return candidates.firstOrNull { it.isFile }
                ?: error("asset not found: $relPath")
        }

        test("双词联想源解析与上下文查询正常，空或单词上下文返回空") {
            val raw =
                """
                # comment
                今天 晚上	吃饭 吃啥 出去
                不好 意思	久等 麻烦 打扰
                badline
                """.trimIndent()
            val src = BuiltinWordPairNextSource.load(raw.reader().buffered())
            src.size shouldBe 2
            src.weight shouldBe 1.15
            src.predict(PredictionContext(lastToken = "晚上", previousTokens = listOf("今天")), 3)
                .map { it.text } shouldBe listOf("吃饭", "吃啥", "出去")
            src.predict(PredictionContext(lastToken = "晚上"), 3) shouldBe emptyList()
            src.predict(PredictionContext(lastToken = "明天", previousTokens = listOf("今天")), 3) shouldBe emptyList()
        }

        test("优先级：双词联想高于单词联想与静态搭配，低于本机学习三元组") {
            val pairSrc =
                BuiltinWordPairNextSource.load(
                    "今天 晚上\t吃火锅\n".reader().buffered(),
                )
            val wordSrc =
                BuiltinWordNextSource.load(
                    "晚上\t回家 加班\n".reader().buffered(),
                )
            val bigramSrc =
                WordBigramPredictionSource.load(
                    "晚上\t休息\n".reader().buffered(),
                )
            val engine =
                SmartPredictionEngine(
                    listOf(pairSrc, bigramSrc, wordSrc),
                )
            val out = engine.predict(PredictionContext(lastToken = "晚上", previousTokens = listOf("今天")), 4)
            out.first() shouldBe "吃火锅"
            out shouldContain "回家"
            out shouldContain "休息"
        }

        test("新版随包 word-next.tsv 与 word-pair-next.tsv 规模达标、无题库病例日文脏词") {
            val nextFile = locateAsset(BuiltinWordNextSource.ASSET_PATH)
            val pairFile = locateAsset(BuiltinWordPairNextSource.ASSET_PATH)

            val wordNext = nextFile.bufferedReader(Charsets.UTF_8).use { BuiltinWordNextSource.load(it) }
            val pairNext = pairFile.bufferedReader(Charsets.UTF_8).use { BuiltinWordPairNextSource.load(it) }

            wordNext.size shouldBeGreaterThanOrEqual 30_000
            pairNext.size shouldBeGreaterThanOrEqual 12_000

            val onePerson = wordNext.predict(PredictionContext("一个人"), 6).map { it.text }
            onePerson.shouldNotContain("绳子")
            onePerson.shouldNotContain("一楼")

            val oneBig = wordNext.predict(PredictionContext("一个大"), 6).map { it.text }
            oneBig.shouldNotContain("长方形")
            oneBig.shouldNotContain("正方形")
            oneBig.shouldNotContain("正方体")

            val oneClass = wordNext.predict(PredictionContext("一位"), 6).map { it.text }
            oneClass.shouldNotContain("女性患者")
            oneClass.shouldNotContain("患者")

            val tenK = wordNext.predict(PredictionContext("一万"), 6).map { it.text }
            tenK.shouldNotContain("円")
        }

        test("60 词全场景独立盲测词（未出现在 curated 表）均有自然非空联想") {
            val nextFile = locateAsset(BuiltinWordNextSource.ASSET_PATH)
            val wordNext = nextFile.bufferedReader(Charsets.UTF_8).use { BuiltinWordNextSource.load(it) }
            val holdout =
                listOf(
                    // 生活与餐饮
                    "奶茶", "火锅", "烧烤", "早餐", "午饭", "夜宵", "零食", "面包", "水果", "买菜", "做饭", "超市", "商场", "打车", "堵车",
                    // 出行与健康
                    "旅游", "景点", "酒店", "机票", "高铁", "排队", "请假", "加班", "出差", "发烧", "感冒", "头疼", "失眠", "健身", "散步",
                    // 科技与数码
                    "耳机", "充电", "电池", "屏幕", "键盘", "鼠标", "硬盘", "内存", "网卡", "路由", "芯片", "显卡", "算力", "模型", "部署",
                    // 办公与沟通
                    "周报", "日报", "复盘", "排期", "预算", "报销", "合同", "发票", "简历", "面试", "入职", "离职", "汇报", "评审", "对齐",
                )
            holdout.size shouldBe 60
            // 零样本独立盲测命中率门禁：60 个未出现在 curated 表的全场景词至少 55 个（≥91.6%）非空命中
            val hitCount =
                holdout.count { word ->
                    wordNext.predict(PredictionContext(word), 6).isNotEmpty()
                }
            hitCount shouldBeGreaterThanOrEqual 55
        }
    })
