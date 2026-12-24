/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.WanwenConfig
import com.osfans.trime.wanwen.predict.CommitUndoGuard
import com.osfans.trime.wanwen.predict.LearnedNextPredictionSource
import com.osfans.trime.wanwen.predict.LearnedTrigramPredictionSource
import com.osfans.trime.wanwen.predict.LocalBigramStore
import com.osfans.trime.wanwen.predict.PinyinBiasCalculator
import com.osfans.trime.wanwen.predict.PredictionChain
import com.osfans.trime.wanwen.predict.PredictionContext
import com.osfans.trime.wanwen.predict.SmartPredictionEngine
import com.osfans.trime.wanwen.predict.SymbolRules
import com.osfans.trime.wanwen.predict.WordBigramPredictionSource
import com.osfans.trime.wanwen.predict.WordPrefixPredictionSource
import com.osfans.trime.wanwen.touch.Bounds
import com.osfans.trime.wanwen.touch.Cancelable
import com.osfans.trime.wanwen.touch.GestureScheduler
import com.osfans.trime.wanwen.touch.KeyboardGeometry
import com.osfans.trime.wanwen.touch.PointerTracker
import com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator
import com.osfans.trime.wanwen.touch.TouchKey
import com.osfans.trime.wanwen.touch.TouchTuning
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.io.StringReader
import java.nio.file.Files

private class NoopScheduler : GestureScheduler {
    override fun postDelayed(
        delayMs: Long,
        action: () -> Unit,
    ): Cancelable = Cancelable {}
}

/**
 * 联想、候选、智能触控、纠错与模糊音四大核心升级回归测试。
 */
class InputCoreUpgradeTest :
    FunSpec({
        context("批次 1：联想内核升级") {
            test("WordPrefix 剥离首字产出 2 字续词，不再拼出重复首字") {
                val prefix =
                    WordPrefixPredictionSource.load(
                        StringReader("不\t不知道 不一样 不同\n").buffered(),
                    )
                val engine = SmartPredictionEngine(listOf(prefix))
                val out = engine.predict(PredictionContext("不"), 4)
                out shouldContain "知道"
                out shouldContain "一样"
                out shouldNotContain "不知道"
            }

            test("LocalBigramStore 三元组学习、v2 持久化与单条删除") {
                val dir = Files.createTempDirectory("wanwen-trigram").toFile()
                try {
                    val file = File(dir, LocalBigramStore.FILE_NAME)
                    val store = LocalBigramStore(file)
                    store.record("天气", "不错")
                    store.record("天气", "预报")
                    store.recordTrigram("今天", "天气", "真好")
                    store.trigramCount shouldBe 1
                    store.flush()

                    val reopened = LocalBigramStore(file)
                    reopened.topNextTrigram("今天", "天气", 3) shouldContainExactly listOf("真好")

                    val engine =
                        SmartPredictionEngine(
                            listOf(
                                LearnedTrigramPredictionSource(reopened),
                                LearnedNextPredictionSource(reopened),
                            ),
                        )
                    val out = engine.predict(PredictionContext("天气", previousTokens = listOf("今天")), 3)
                    out.first() shouldBe "真好"

                    // 删除后 bigram 与 trigram 同步移除
                    reopened.remove("天气", "真好") shouldBe true
                    reopened.topNextTrigram("今天", "天气", 3) shouldBe emptyList()
                } finally {
                    dir.deleteRecursively()
                }
            }

            test("LocalBigramStore 近因衰减：相隔足够久后，同频新词排在旧词前面") {
                val dir = Files.createTempDirectory("wanwen-recency").toFile()
                try {
                    val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                    store.record("今天", "早安") // 字典序靠前但较旧
                    repeat(25) { store.record("测试", "天气") }
                    store.record("今天", "晚安") // 字典序靠后但刚用过
                    store.topNext("今天", 2).first() shouldBe "晚安"
                } finally {
                    dir.deleteRecursively()
                }
            }

            test("多字长词自动末 2 字回退：今天天气 → 回退查「天气」") {
                val dir = Files.createTempDirectory("wanwen-backoff").toFile()
                try {
                    val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                    store.record("天气", "真好")
                    val staticBigram = WordBigramPredictionSource.load(StringReader("天气\t预报 晴朗\n").buffered())
                    val engine =
                        SmartPredictionEngine(
                            listOf(
                                LearnedNextPredictionSource(store),
                                staticBigram,
                            ),
                        )
                    val out = engine.predict(PredictionContext("今天天气"), 3)
                    out shouldContain "真好"
                    out shouldContain "预报"
                } finally {
                    dir.deleteRecursively()
                }
            }

            test("PredictionChain 支持从光标前正文补种，标点/英文结尾不误种，popLast 恢复前一词") {
                val chain = PredictionChain()
                chain.seedFromEditor("刚刚说完：今天天气") shouldBe true
                chain.last shouldBe "天气"

                chain.clear()
                chain.seedFromEditor("你好！") shouldBe false
                chain.last shouldBe null

                chain.push("今天")
                chain.push("误选词")
                chain.popLast() shouldBe "误选词"
                chain.last shouldBe "今天"
            }

            test("SymbolRules 覆盖新增高频回应与转折词") {
                SymbolRules.predict("好的") shouldContainExactly listOf("，", "。")
                SymbolRules.predict("但是") shouldContainExactly listOf("，")
                SymbolRules.predict("哈哈") shouldContainExactly listOf("！", "，")
            }
        }

        context("批次 2：候选布局增强") {
            test("CandidateRowLayout 尊重 minWidth 与 comment 额外宽度") {
                val row =
                    CandidateRowLayout.place(
                        texts = listOf("一", "给予"),
                        budget = 400f,
                        itemPadding = 8f,
                        gap = 8f,
                        measure = { it.length * 16f },
                        ellipsize = { t, _ -> t },
                        minWidth = 44f,
                        extraWidths = listOf(0f, 36f),
                    )
                row.items[0].width shouldBe 44f
                row.items[1].width shouldBe (32f + 36f + 16f)
            }
        }

        context("批次 3：智能触控升级") {
            test("ThumbOffsetCalibrator snapshot/restore 无损往返") {
                val cal = ThumbOffsetCalibrator(maxOffsetPx = 2.5f)
                repeat(10) { cal.record(38f, 26f, Bounds(0f, 0f, 60f, 49f), 425f) }
                val snap = cal.snapshot()

                val restored = ThumbOffsetCalibrator(maxOffsetPx = 2.5f)
                restored.restore(snap)
                restored.leftSamples shouldBe 10
                val out = FloatArray(2)
                restored.correct(30f, 24.5f, 425f, out) shouldBe true
                (30f - out[0]) shouldBeGreaterThan 1.5f
            }

            test("快打两指轮指（短暂交叠 ≤45ms 且先按先抬）允许记录校准样本") {
                val keys =
                    listOf(
                        TouchKey(id = 0, rect = Bounds(60f, 6f, 120f, 55f), letterIndex = 0),
                        TouchKey(id = 1, rect = Bounds(120f, 6f, 180f, 55f), letterIndex = 1),
                    )
                val tracker = PointerTracker(TouchTuning.of(1f), NoopScheduler()) {}
                tracker.setGeometry(
                    object : KeyboardGeometry {
                        override val viewport = Bounds(0f, 0f, 425f, 240f)
                        override val gapX = 7.5f
                        override val gapY = 11f
                        override val keys = keys
                    },
                )
                tracker.biasEnabled = true
                tracker.biasSceneAllowed = true

                // 快打轮指：pointer 1 先按，pointer 0 20ms 后按，pointer 1 仅交叠 15ms 后先抬，pointer 0 随后正常抬
                tracker.down(1, 150f, 30.5f, 0L)
                tracker.down(0, 96f, 30.5f, 20L)
                tracker.up(1, 150f, 30.5f, 35L)
                tracker.up(0, 96f, 30.5f, 70L)
                // 下一键落下提交 pointer 0 的样本
                tracker.down(2, 150f, 30.5f, 150L)
                tracker.up(2, 150f, 30.5f, 190L)

                tracker.calibrationSamples shouldBe 1
            }

            test("PinyinBiasCalculator 开启条件概率分级：高频转移严格高于低频合法转移") {
                val calc = PinyinBiasCalculator(frequencyWeighted = true)
                val nBias = calc.computeBias("n")
                // n -> i（ni）比 n -> v（nv）更高频；两者都远高于非法字母（-0.5）
                nBias['i' - 'a'] shouldBeGreaterThan nBias['v' - 'a']
                nBias['v' - 'a'] shouldBeGreaterThan 0f

                val zBias = calc.computeBias("z")
                zBias['h' - 'a'] shouldBeGreaterThan zBias['o' - 'a']
                zBias['v' - 'a'] shouldBe WanwenSpec.TOUCH_BIAS_NEG_DP
            }
        }

        context("批次 4：模糊音分组与退格整词撤回") {
            test("模糊音正则已修正：不派生 zhh / ung，支持按组生成 f/h 与 r/l") {
                ConfigEngine.FUZZY_RULES shouldContain "derive/^([zcs])([^h])/\$1h\$2/"
                ConfigEngine.FUZZY_RULES shouldContain "derive/([aei])n\$/\$1ng/"
                ConfigEngine.FUZZY_RULES shouldNotContain "derive/^([zcs])/\$1h/"
                ConfigEngine.FUZZY_RULES shouldNotContain "derive/([aeiou])n\$/\$1ng/"

                val custom = ConfigEngine.fuzzyRulesFor(setOf("zcs", "fh", "rl"))
                custom shouldContain "derive/^f/h/"
                custom shouldContain "derive/^r/l/"
                custom shouldNotContain "derive/^n/l/"

                val cfg = WanwenConfig()
                cfg.toJson() shouldNotContain "fuzzy_groups" // 默认态不写偏离字段
                cfg.fuzzyGroups.clear()
                cfg.fuzzyGroups.addAll(listOf("zcs", "fh"))
                val roundTrip = WanwenConfig.fromJson(cfg.toJson())
                roundTrip.fuzzyGroups shouldBe setOf("zcs", "fh")
            }

            test("CommitUndoGuard：时间窗内且光标吻合一次性撤回，超窗/单字/光标移动均拒绝") {
                val guard = CommitUndoGuard(windowMs = 2_500L)
                guard.record("我", 1000L)
                guard.consumeIfValid(1100L, "我") shouldBe null // 单字不整词撤回

                guard.record("今天天气", 1000L)
                guard.consumeIfValid(1500L, "刚刚打的今天天气") shouldBe "今天天气"
                // 一次性消费后再次按退格走普通单字删除
                guard.consumeIfValid(1600L, "今天天气") shouldBe null

                // 超出时间窗拒绝
                guard.record("明天见", 1000L)
                guard.consumeIfValid(4000L, "明天见") shouldBe null

                // 光标前文本不匹配拒绝
                guard.record("明天见", 1000L)
                guard.consumeIfValid(1200L, "别的文字") shouldBe null
            }
        }
    })
