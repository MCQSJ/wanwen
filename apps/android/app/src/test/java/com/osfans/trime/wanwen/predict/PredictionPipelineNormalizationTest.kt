/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.StringReader
import java.nio.file.Files

/**
 * 规范化输入候选 / 重排 / 联想 / 遗忘管线的核心不变量测试：
 * 1. 校准置信度（不因 rawScore/max 畸变，双高频词均保持高分，单次偶发不虚高）；
 * 2. 长周期频次衰减（陈旧老习惯自然让位给新养成习惯）；
 * 3. 墓碑时间戳比较修复（旧远端墓碑不再误删本地刚重打的词对）；
 * 4. 持久化降权跨重启生效，并统一覆盖静态联想与上下文重排，重新上屏自动恢复；
 * 5. 高置信度个人习惯在符号位后抢占第 2 格，不被双符号挤到第 3 格；
 * 6. CandidateReranker 置信度门控：有语法模型时单次偶发词对不推翻 RIME 首选。
 */
class PredictionPipelineNormalizationTest :
    FunSpec({
        fun tempDir(): File = Files.createTempDirectory("wanwen-norm").toFile()

        test("校准置信度：双高频学习词均保持高置信度且压过静态词库，单次偶发词对保持低置信度") {
            val dir = tempDir()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                // 交替写入使两词均处于近因新鲜窗口内，纯粹对比双高频绝对置信度
                repeat(48) {
                    store.record("项目", "方案")
                    store.record("项目", "进度")
                }
                repeat(2) { store.record("项目", "进度") }
                store.record("测试", "误触")

                val high = store.topNextScored("项目", 4)
                high.size shouldBe 2
                high[0].text shouldBe "进度"
                high[1].text shouldBe "方案"
                high[0].confidence shouldBeGreaterThan 0.95
                high[1].confidence shouldBeGreaterThan 0.95

                val low = store.topNextScored("测试", 4)
                low.size shouldBe 1
                low[0].count shouldBe 1
                low[0].confidence shouldBeLessThan 0.60

                // 两个高频学习词在 SmartPredictionEngine 中都排在静态 bigram 之前
                val staticBigram =
                    WordBigramPredictionSource.load(
                        StringReader("项目\t管理 研发 规划\n").buffered(),
                    )
                val engine =
                    SmartPredictionEngine(
                        sources = listOf(LearnedNextPredictionSource(store), staticBigram),
                        isSuppressed = store::isDemoted,
                    )
                val out = engine.predict(PredictionContext("项目"), 4)
                out.take(2) shouldContainExactly listOf("进度", "方案")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("长周期频次衰减：久远未用的 count=5 旧习惯会被刚养成的 count=2 新习惯自然超越") {
            val dir = tempDir()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                repeat(5) { store.record("吃饭", "食堂") }
                // 模拟长时间其他输入（900 次上屏，跨越多个半衰期）
                repeat(900) { i -> store.record("甲词", if (i % 2 == 0) "乙词" else "丙词") }
                repeat(2) { store.record("吃饭", "外卖") }

                val top = store.topNext("吃饭", 2)
                top shouldContainExactly listOf("外卖", "食堂")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("墓碑时间戳修复：早于本地重打时刻的远端墓碑不再误删本地词对") {
            val dir = tempDir()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                store.record("今天", "开心")
                store.record("今天", "开心")
                val olderTombstoneMs = System.currentTimeMillis() - 60_000L
                val key = "今天\u0001开心"

                // 早于本地刚打时刻的远端墓碑不应删除本地词对
                store.mergeSynced(
                    pairs = emptyList(),
                    remoteTombstones = mapOf(key to olderTombstoneMs),
                )
                store.topNext("今天", 3) shouldContainExactly listOf("开心")

                // 晚于本地打字时刻的远端墓碑才应当删除
                val newerTombstoneMs = System.currentTimeMillis() + 60_000L
                store.mergeSynced(
                    pairs = emptyList(),
                    remoteTombstones = mapOf(key to newerTombstoneMs),
                )
                store.topNext("今天", 3) shouldContainExactly emptyList()
            } finally {
                dir.deleteRecursively()
            }
        }

        test("持久化降权跨重启生效，统一屏蔽静态联想与重排，重新上屏自动恢复") {
            val dir = tempDir()
            try {
                val file = File(dir, LocalBigramStore.FILE_NAME)
                val store = LocalBigramStore(file)
                store.demote("市场") shouldBe true
                store.flush()

                // 模拟重启重新读盘
                val reopened = LocalBigramStore(file)
                reopened.isDemoted("市场") shouldBe true

                // 静态联想表里的「市场」被统一屏蔽
                val staticBigram =
                    WordBigramPredictionSource.load(
                        StringReader("中国\t市场 大陆 古代\n").buffered(),
                    )
                val engine =
                    SmartPredictionEngine(
                        sources = listOf(staticBigram),
                        isSuppressed = reopened::isDemoted,
                    )
                engine.predict(PredictionContext("中国"), 3) shouldContainExactly listOf("大陆", "古代")

                // CandidateReranker 同步外部持久化降权，重启后仍压低「市场」
                val reranker = CandidateReranker()
                val reranked =
                    reranker.rerankScored(
                        items = listOf("市场", "时长", "诗场"),
                        textOf = { it },
                        bigramTop = emptyList(),
                        trigramTop = emptyList(),
                        hasGrammarModel = false,
                        externalDemoted = reopened.demotedSnapshot(),
                    )
                reranked.first() shouldBe "时长"

                // 用户重新主动上屏「市场」后自动解除屏蔽
                reopened.undemote("市场")
                reopened.isDemoted("市场") shouldBe false
                engine.predict(PredictionContext("中国"), 3) shouldContainExactly listOf("市场", "大陆", "古代")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("高置信度个人习惯（count>=2）在符号位后抢占第 2 格，不被双符号挤到第 3 格") {
            val dir = tempDir()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                store.recordSymbol("你好", "！")
                repeat(3) { store.record("你好", "呀") }

                val engine =
                    SmartPredictionEngine(
                        sources =
                            listOf(
                                LearnedSymbolPredictionSource(store),
                                RuleSymbolPredictionSource(),
                                LearnedNextPredictionSource(store),
                            ),
                        isSuppressed = store::isDemoted,
                    )
                val out = engine.predict(PredictionContext("你好"), 3)
                out[0] shouldBe "！"
                out[1] shouldBe "呀"
                out[2] shouldBe "，"
            } finally {
                dir.deleteRecursively()
            }
        }

        test("CandidateReranker 首位守恒与常驻降权：有语法模型时锁定未降权首选并将上下文命中推到第 2 位") {
            val reranker = CandidateReranker()
            val candidates = listOf("视力", "实力", "实例")

            // 1. 有语法模型时，单次偶发（count=1）不推翻首选
            val singleOcc =
                reranker.rerankScored(
                    items = candidates,
                    textOf = { it },
                    bigramTop = listOf(ScoredNext("实力", count = 1, confidence = 0.52, rankScore = 1.85)),
                    trigramTop = emptyList(),
                    hasGrammarModel = true,
                )
            singleOcc.first() shouldBe "视力"

            // 2. 有语法模型时，即便是高频稳定三元组（count=5）也绝不抢占未降权的 RIME 第 1 位，而是稳稳推到第 2 位
            val strongTri =
                reranker.rerankScored(
                    items = candidates,
                    textOf = { it },
                    bigramTop = emptyList(),
                    trigramTop = listOf(ScoredNext("实例", count = 5, confidence = 0.85, rankScore = 5.85)),
                    hasGrammarModel = true,
                )
            strongTri[0] shouldBe "视力"
            strongTri[1] shouldBe "实例"

            // 3. 若用户显式长按降权了 RIME 首选，则允许降权下沉
            val demotedTop =
                reranker.rerankScored(
                    items = candidates,
                    textOf = { it },
                    bigramTop = emptyList(),
                    trigramTop = listOf(ScoredNext("实例", count = 5, confidence = 0.85, rankScore = 5.85)),
                    hasGrammarModel = true,
                    externalDemoted = setOf("视力"),
                )
            demotedTop.first() shouldBe "实例"

            // 4. 无语法模型兜底时，高频三元组仍可顶到第 1 位
            val noGrammar =
                reranker.rerankScored(
                    items = candidates,
                    textOf = { it },
                    bigramTop = emptyList(),
                    trigramTop = listOf(ScoredNext("实例", count = 5, confidence = 0.85, rankScore = 5.85)),
                    hasGrammarModel = false,
                )
            noGrammar.first() shouldBe "实例"

            // 5. 关闭上下文重排后，applyDemotions 仍独立生效并保持其余候选原序
            val demotedOnly =
                reranker.applyDemotions(
                    items = candidates,
                    textOf = { it },
                    externalDemoted = setOf("视力"),
                )
            demotedOnly shouldContainExactly listOf("实力", "实例", "视力")
        }

        test("符号联想分层：常续写词让词预测居首、强句末词保持符号居首、用户个人符号可覆盖延后") {
            val dir = tempDir()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                val builtin =
                    WordBigramPredictionSource.load(
                        StringReader(
                            """
                            什么	时候 意思 情况
                            如果	可以 需要 有
                            你好	请问 很高兴 呀
                            """.trimIndent(),
                        ).buffered(),
                    )
                val engine =
                    SmartPredictionEngine(
                        sources =
                            listOf(
                                RuleSymbolPredictionSource(),
                                LearnedSymbolPredictionSource(store),
                                LearnedNextPredictionSource(store),
                                builtin,
                            ),
                    )

                // 1. 常续写词「什么」：静态规则的「？」延后，词预测占前排，「？」仍在后位兜底
                val whatPreds = engine.predict(PredictionContext("什么"), limit = 6)
                whatPreds.first() shouldBe "时候"
                whatPreds.contains("？") shouldBe true
                (whatPreds.indexOf("？") > whatPreds.indexOf("时候")) shouldBe true

                // 2. 常续写词「如果」：静态规则的「，」延后，词预测居首
                val ifPreds = engine.predict(PredictionContext("如果"), limit = 6)
                ifPreds.first() shouldBe "可以"
                ifPreds.contains("，") shouldBe true

                // 3. 强句末词「你好」与句末助词「你去吗」：静态符号照常占第 0 格
                val helloPreds = engine.predict(PredictionContext("你好"), limit = 6)
                helloPreds.first() shouldBe "！"
                val questionPreds = engine.predict(PredictionContext("你去吗"), limit = 6)
                questionPreds.first() shouldBe "？"

                // 4. 用户自己打过「什么？」，个人学习符号覆盖常续写词的静态延后
                store.recordSymbol("什么", "？")
                val learnedOverride = engine.predict(PredictionContext("什么"), limit = 6)
                learnedOverride.first() shouldBe "？"
            } finally {
                dir.deleteRecursively()
            }
        }
    })
