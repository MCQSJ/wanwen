/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.wanwen.LOCAL_PREDICT_LIMIT
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File
import java.io.StringReader
import java.nio.file.Files

/**
 * 联想 v2 的机械判据：顺序、配额、去重、来源权重、静态表解析。
 *
 * 这一层错了不会抛异常，只会「候选看起来怪」：符号被词挤掉、三条全是同一来源、
 * 或者「中国」后面又给「国家」。所以全部钉成可重复的断言。
 */
class SmartPredictionEngineTest :
    FunSpec({
        fun fixed(
            id: String,
            weight: Double,
            kind: PredictionKind,
            vararg texts: String,
        ): SmartPredictionSource =
            object : SmartPredictionSource {
                override val id: String = id
                override val weight: Double = weight
                override val maxCandidates: Int = texts.size

                override fun predict(
                    context: PredictionContext,
                    limit: Int,
                ): List<RankedPrediction> =
                    texts.take(limit).mapIndexed { index, text ->
                        RankedPrediction(text, id, kind, (texts.size - index).toDouble())
                    }
            }

        test("四条混排：符号 → 学习 → 单字 → 词") {
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("learned-symbol", 1.35, PredictionKind.SYMBOL, "！"),
                        fixed("learned-bigram", 1.15, PredictionKind.WORD, "人民"),
                        fixed("char-next", 1.0, PredictionKind.CHAR, "国"),
                        fixed("static-word-bigram", 1.05, PredictionKind.WORD, "市场"),
                    ),
                )
            engine.predict(PredictionContext("中国")) shouldContainExactly listOf("！", "人民", "国", "市场")
        }

        test("同一来源不刷屏：有别的类型时同类型最多两条") {
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("static-word-bigram", 1.05, PredictionKind.WORD, "一", "二", "三", "四"),
                        fixed("char-next", 1.0, PredictionKind.CHAR, "甲", "乙"),
                    ),
                )
            val out = engine.predict(PredictionContext("前"), 4)
            out.size shouldBe 4
            out.count { it in setOf("一", "二", "三", "四") } shouldBe 2
            out.count { it in setOf("甲", "乙") } shouldBe 2
        }

        test("只有一种类型时允许补满：静态词对可以给三条") {
            val engine =
                SmartPredictionEngine(
                    listOf(fixed("static-word-bigram", 1.05, PredictionKind.WORD, "一", "二", "三", "四")),
                )
            engine.predict(PredictionContext("前"), 3) shouldContainExactly listOf("一", "二", "三")
        }

        test("同文本按加权分去重：学习来源赢静态来源") {
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("static-word-bigram", 1.05, PredictionKind.WORD, "人民", "政府"),
                        fixed("learned-bigram", 1.15, PredictionKind.WORD, "人民"),
                    ),
                )
            val out = engine.predict(PredictionContext("中国"), 3)
            out shouldContainExactly listOf("人民", "政府")
        }

        test("整词前缀不进入单字下一字候选：中 后不能再给 中国 / 中心") {
            val engine =
                SmartPredictionEngine(
                    listOf(fixed("static-word-prefix", 0.95, PredictionKind.WORD, "中国", "中国人", "中心")),
                )
            engine.predict(PredictionContext("中"), 3).shouldBeEmpty()
        }

        test("空上下文 / 空 limit 一律不给") {
            val engine = SmartPredictionEngine(listOf(fixed("s", 1.0, PredictionKind.WORD, "人民")))
            engine.predict(PredictionContext(null)).shouldBeEmpty()
            engine.predict(PredictionContext(" ")).shouldBeEmpty()
            engine.predict(PredictionContext("中国"), 0).shouldBeEmpty()
        }

        test("整词前缀表剥离首字作为续写后缀：中 → 国 / 间 / 国人 / 文，不再出现「中国」") {
            val table =
                WordPrefixPredictionSource.load(
                    StringReader(
                        "中\t中国 中间 中国人 中文\n" +
                            "你\t你的 你们\n" +
                            "坏\t坏 坏掉 坏蛋\n" +
                            "中国\t不该出现\n",
                    ).buffered(),
                )
            table.size shouldBe 3
            val engine = SmartPredictionEngine(listOf(table))
            val out = engine.predict(PredictionContext("中"), 4)
            out.contains("中国") shouldBe false
            out.contains("国") shouldBe true
            out.contains("间") shouldBe true
            engine.predict(PredictionContext("中国")).shouldBeEmpty()
            engine.predict(PredictionContext("中"), 1) shouldContainExactly listOf("国")
        }

        test("词库搭配表：中国后面给市场，而不是中国家") {
            val table =
                WordBigramPredictionSource.load(
                    StringReader(
                        "中国\t市场 大陆 古代\n" +
                            "问题\t在于 描述\n" +
                            "坏\t坏掉\n",
                    ).buffered(),
                )
            table.size shouldBe 3
            val engine = SmartPredictionEngine(listOf(table))
            engine.predict(PredictionContext("中国"), 2) shouldContainExactly listOf("市场", "大陆")
            engine.predict(PredictionContext("中国家")).shouldBeEmpty()
        }

        test("单字补全只认单字：多字上下文不给") {
            val charNext =
                CharNextSource.load(
                    StringReader("中\t国 的 间\n").buffered(),
                )
            val source = CharNextPredictionSource(charNext)
            source.predict(PredictionContext("中"), 5).map { it.text } shouldBe listOf("国", "的", "间")
            source.predict(PredictionContext("中国"), 5).shouldBeEmpty()
        }

        test("本机学习：符号先出，词对随后") {
            val dir = Files.createTempDirectory("wanwen-smart").toFile()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                store.recordSymbol("你好", "！")
                store.record("你好", "呀")
                val engine =
                    SmartPredictionEngine(
                        listOf(
                            LearnedSymbolPredictionSource(store),
                            RuleSymbolPredictionSource(),
                            LearnedNextPredictionSource(store),
                        ),
                    )
                engine.predict(PredictionContext("你好")) shouldContainExactly listOf("！", "，", "呀")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("权重不是唯一判据：符号来源权重最高，但同类型限额仍生效") {
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("learned-symbol", 1.35, PredictionKind.SYMBOL, "！", "，"),
                        fixed("rule-symbol", 1.20, PredictionKind.SYMBOL, "。", "？"),
                        fixed("char-next", 1.0, PredictionKind.CHAR, "国"),
                    ),
                )
            engine.predict(PredictionContext("中"), 3) shouldContainExactly listOf("！", "。", "国")
        }

        // ---- 单字上下文的补全优先与同族去重（T-201） ----

        /** 我：词库前缀 `我们`、单字后继 `们 / 的`、学习下一词 `现在` */
        fun woEngine(store: LocalBigramStore): SmartPredictionEngine {
            val charNext = CharNextSource.load(StringReader("我\t们 的 就 是\n").buffered())
            val prefix =
                WordPrefixPredictionSource.load(
                    StringReader("我\t我们 我觉得 我们的 我想 我认为\n").buffered(),
                )
            return SmartPredictionEngine(
                listOf(
                    LearnedSymbolPredictionSource(store),
                    RuleSymbolPredictionSource(),
                    LearnedNextPredictionSource(store),
                    CharNextPredictionSource(charNext),
                    prefix,
                ),
            )
        }

        test("我：下一字是 们，不是已经包含上文的整词 我们") {
            val dir = Files.createTempDirectory("wanwen-predict-wo").toFile()
            val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
            try {
                store.record("我", "现在")
                val out = woEngine(store).predict(PredictionContext("我"), 3)
                out shouldContainExactly listOf("们", "现在", "的")
                out.contains("我们") shouldBe false
                out.indexOf("们") shouldBe 0
                out.indexOf("现在") shouldBe 1
                // 混合仍在：补全字（们）+ 学习下一词（现在）+ 其余单字（的）
                out.count { it == "们" } shouldBe 1
                out.count { it == "现在" } shouldBe 1
                out.count { it == "的" } shouldBe 1
            } finally {
                store.close()
                dir.deleteRecursively()
            }
        }

        test("的：下一字是 话，不是已经包含上文的整词 的话") {
            val dir = Files.createTempDirectory("wanwen-predict-de").toFile()
            val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
            try {
                store.record("的", "指示灯")
                val charNext = CharNextSource.load(StringReader("的\t话 确 说 地\n").buffered())
                val prefix =
                    WordPrefixPredictionSource.load(
                        StringReader("的\t的话 的确 的确是 的说 的人了\n").buffered(),
                    )
                val engine =
                    SmartPredictionEngine(
                        listOf(
                            LearnedNextPredictionSource(store),
                            CharNextPredictionSource(charNext),
                            prefix,
                        ),
                    )
                val out = engine.predict(PredictionContext("的"), 3)
                out shouldContainExactly listOf("话", "指示灯", "确")
                out.contains("的话") shouldBe false
                out.indexOf("话") shouldBe 0
            } finally {
                store.close()
                dir.deleteRecursively()
            }
        }

        test("中：下一字是 国，不是已经包含上文的整词 中国") {
            val charNext = CharNextSource.load(StringReader("中\t国 的 间 心\n").buffered())
            val prefix =
                WordPrefixPredictionSource.load(
                    StringReader("中\t中国 中间 中国人 中文 中心\n").buffered(),
                )
            val engine = SmartPredictionEngine(listOf(CharNextPredictionSource(charNext), prefix))
            val out = engine.predict(PredictionContext("中"), 3)
            out shouldContainExactly listOf("国", "的", "间")
            out.contains("中国") shouldBe false
            out.indexOf("国") shouldBe 0
        }

        test("单字上下文：符号最前，补全字排在补全整词前") {
            val charNext = CharNextSource.load(StringReader("祝\t福 你 大 愿\n").buffered())
            val prefix =
                WordPrefixPredictionSource.load(
                    StringReader("祝\t祝福 祝大家 祝你 祝愿 祝君\n").buffered(),
                )
            val engine =
                SmartPredictionEngine(
                    listOf(RuleSymbolPredictionSource(), CharNextPredictionSource(charNext), prefix),
                )
            val out = engine.predict(PredictionContext("祝"), 4)
            out shouldContainExactly listOf("！", "，", "福", "你")
            out.contains("祝福") shouldBe false
        }

        test("多字上下文：学习下一词仍排在静态词对前") {
            val dir = Files.createTempDirectory("wanwen-predict-next").toFile()
            val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
            try {
                store.record("中国", "人民")
                val bigram = WordBigramPredictionSource.load(StringReader("中国\t市场 大陆\n").buffered())
                val prefix = WordPrefixPredictionSource.load(StringReader("中\t中国 中间\n").buffered())
                val engine =
                    SmartPredictionEngine(
                        listOf(LearnedNextPredictionSource(store), prefix, bigram),
                    )
                engine.predict(PredictionContext("中国"), 2) shouldContainExactly listOf("人民", "市场")
            } finally {
                store.close()
                dir.deleteRecursively()
            }
        }

        test("同族的词明显低质时让位给单字") {
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("static-word-prefix", 0.3, PredictionKind.WORD, "我们"),
                        fixed("char-next", 1.0, PredictionKind.CHAR, "们"),
                    ),
                )
            engine.predict(PredictionContext("我"), 2) shouldContainExactly listOf("们")
        }

        // ---- T-214：候选条数 = 4，按来源优先级填满，不硬砍在同一来源 ----

        test("单字上下文只有字级来源时补满四条：同来源限额只在「有别的来源」时才生效") {
            val charNext = CharNextSource.load(StringReader("我\t们 的 就 是 想\n").buffered())
            val engine = SmartPredictionEngine(listOf(CharNextPredictionSource(charNext)))
            val out = engine.predict(PredictionContext("我"), 4)
            out shouldContainExactly listOf("们", "的", "就", "是")
        }

        test("一条单字 + 四条词：补位把第四格给词，不再被「同来源两条」挡死") {
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("static-word-bigram", 1.05, PredictionKind.WORD, "一", "二", "三", "四"),
                        fixed("char-next", 1.0, PredictionKind.CHAR, "甲"),
                    ),
                )
            val out = engine.predict(PredictionContext("前"), 4)
            out.size shouldBe 4
            out.count { it in setOf("一", "二", "三", "四") } shouldBe 3
            out.count { it == "甲" } shouldBe 1
        }

        test("补位第二轮不放符号：符号仍最多两条") {
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("learned-symbol", 1.35, PredictionKind.SYMBOL, "！", "，"),
                        fixed("rule-symbol", 1.20, PredictionKind.SYMBOL, "。", "？"),
                        fixed("char-next", 1.0, PredictionKind.CHAR, "甲"),
                    ),
                )
            val out = engine.predict(PredictionContext("中国"), 4)
            out.count { it in setOf("！", "，", "。", "？") } shouldBe 2
            out.contains("甲") shouldBe true
        }

        test("总上限是 8：limit 再大也只给八条") {
            SmartPredictionEngine.MAX_RESULTS shouldBe 8
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("char-next", 1.0, PredictionKind.CHAR, "甲", "乙", "丙", "丁", "戊"),
                        fixed("static-word-bigram", 1.0, PredictionKind.WORD, "一", "二", "三", "四"),
                    ),
                )
            val out = engine.predict(PredictionContext("前"), 20)
            out.size shouldBe 8
            out.distinct().size shouldBe 8
        }

        test("服务层联想条数与引擎上限是同一个常量") {
            LOCAL_PREDICT_LIMIT shouldBe SmartPredictionEngine.MAX_RESULTS
        }

        test("predictDetailed 仅将非标点个人学习来源记入 learnedWords") {
            val engine =
                SmartPredictionEngine(
                    listOf(
                        fixed("learned-symbol", 1.35, PredictionKind.SYMBOL, "！"),
                        fixed("learned-bigram", 1.35, PredictionKind.WORD, "鸡爪"),
                        fixed("static-word-bigram", 1.05, PredictionKind.WORD, "牛肉"),
                    ),
                )
            val res = engine.predictDetailed(PredictionContext("红烧"), 4)
            res.words shouldContainExactly listOf("！", "鸡爪", "牛肉")
            res.learnedWords shouldBe setOf("鸡爪")
        }

        test("predictDetailed 方案 A：排除单字键或低置信 bigram，保留 trigram 与高置信多字 bigram") {
            fun absSource(
                id: String,
                weight: Double,
                vararg items: Pair<String, Double>,
            ): SmartPredictionSource =
                object : SmartPredictionSource {
                    override val id: String = id
                    override val weight: Double = weight
                    override val maxCandidates: Int = items.size
                    override val useAbsoluteScore: Boolean = true

                    override fun predict(
                        context: PredictionContext,
                        limit: Int,
                    ): List<RankedPrediction> =
                        items.take(limit).map { (text, conf) -> RankedPrediction(text, id, PredictionKind.WORD, conf) }
                }

            // 1) 单字键 `真` 即使高置信 bigram 也不进保护集；同上下文 trigram 照常保护
            val singleKeyEngine =
                SmartPredictionEngine(
                    listOf(
                        absSource(LearnedNextPredictionSource.ID, 1.35, "好玩" to 0.90),
                        absSource(LearnedTrigramPredictionSource.ID, 1.45, "不错" to 0.55),
                    ),
                )
            val singleRes = singleKeyEngine.predictDetailed(PredictionContext("真", listOf("天气")), 4)
            singleRes.learnedWords shouldBe setOf("不错")

            // 2) 多字键 `红烧`：count=2 (conf≈0.69 → score≈0.93 ≥ 0.90) 受保护；count=1 (conf≈0.53 → score≈0.72 < 0.90) 不受保护
            val multiKeyEngine =
                SmartPredictionEngine(
                    listOf(
                        absSource(LearnedNextPredictionSource.ID, 1.35, "鸡爪" to 0.69, "排骨" to 0.53),
                    ),
                )
            val multiRes = multiKeyEngine.predictDetailed(PredictionContext("红烧"), 4)
            multiRes.learnedWords shouldBe setOf("鸡爪")
        }
    })
