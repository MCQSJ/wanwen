/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 本机词对学习的机械判据。
 *
 * 这类存储错了**不会报错**：候选照出、开关照显示，只是推荐的词不是用户打过的。
 * 所以这里钉死五件事——只收中文、配对口径、上限淘汰、原子落盘、并发不丢。
 */
class LocalBigramStoreTest :
    FunSpec({
        fun tempDir(): File = Files.createTempDirectory("wanwen-bigram").toFile()

        fun storeIn(
            dir: File,
            maxPairs: Int = LocalBigramStore.MAX_PAIRS,
            maxPrev: Int = LocalBigramStore.MAX_PREV,
            maxNextPerPrev: Int = LocalBigramStore.MAX_NEXT_PER_PREV,
        ): LocalBigramStore = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME), maxPairs, maxPrev, maxNextPerPrev)

        test("record / topNext：按次数降序，同次数按词排序（结果稳定）") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                repeat(3) { store.record("中国", "人民") }
                store.record("中国", "政府")
                store.topNext("中国", 3) shouldContainExactly listOf("人民", "政府")
                store.topNext("中国", 1) shouldContainExactly listOf("人民")
                store.topNext("没有这个词", 3).shouldBeEmpty()
            } finally {
                dir.deleteRecursively()
            }
        }

        test("只收中文词或 2–16 位常规英文词：标点 / 表情 / 数字 / URL / 邮箱 / 混排一律丢掉") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                store.record("中国", "123")
                store.record("中国", "1")
                store.record("中国", "a")
                store.record("中国", "http://example.com")
                store.record("中国", "a@b.com")
                store.record("中国", "https://x.cn/a")
                store.record("中国", "人民👍")
                store.record("中国", "中国，人民")
                store.record("中国", "")
                store.pairCount shouldBe 0
                store.topNext("中国").shouldBeEmpty()
            } finally {
                dir.deleteRecursively()
            }
        }

        test("alpha75 中英混排短英文词学习：中文→英文 / 英文→中文 / 英文→英文，并可落盘读回") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                store.record("发个", "PR")
                store.record("跑一下", "Gradle")
                store.record("PR", "发个")
                store.record("Gradle", "构建")
                store.record("GitHub", "Actions")
                store.topNext("发个", 3) shouldContainExactly listOf("PR")
                store.topNext("跑一下", 3) shouldContainExactly listOf("Gradle")
                store.topNext("PR", 3) shouldContainExactly listOf("发个")
                store.topNext("Gradle", 3) shouldContainExactly listOf("构建")
                store.topNext("GitHub", 3) shouldContainExactly listOf("Actions")
                store.flush()
                val reopened = storeIn(dir)
                reopened.topNext("发个", 3) shouldContainExactly listOf("PR")
                reopened.topNext("PR", 3) shouldContainExactly listOf("发个")
                reopened.topNext("GitHub", 3) shouldContainExactly listOf("Actions")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("LearnableWord：长度 2–16、字母开头、允许数字/下划线/连字符，拒绝纯数字与 URL/邮箱") {
            LearnableWord.normalize("PR") shouldBe "PR"
            LearnableWord.normalize("Gradle") shouldBe "Gradle"
            LearnableWord.normalize("C++") shouldBe null
            LearnableWord.normalize("a") shouldBe null
            LearnableWord.normalize("a".repeat(16)) shouldBe "a".repeat(16)
            LearnableWord.normalize("a".repeat(17)) shouldBe null
            LearnableWord.normalize("test_1-a") shouldBe "test_1-a"
            LearnableWord.normalize("123abc") shouldBe null
            LearnableWord.normalize("a.b") shouldBe null
            LearnableWord.normalize("a@b") shouldBe null
            LearnableWord.isShortEnglish("PR") shouldBe true
            LearnableWord.isShortEnglish("中国") shouldBe false
        }

        test("首词只当 prev；上屏标点后链断掉（不跨句学）") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                store.record("中国", "人民") // 调用方只在「两次中文上屏」时配对，这里直接验存储行为
                store.record("人民", "政府")
                store.topNext("中国") shouldContainExactly listOf("人民")
                store.topNext("人民") shouldContainExactly listOf("政府")
                // 同一个词重复上屏不算词对，不制造「A 后面一定是 A」的假上下文
                store.record("中国", "中国")
                store.topNext("中国") shouldContainExactly listOf("人民")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("落盘是原子的：flush 后没有 .tmp 残留，重新打开能读回") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                store.record("中国", "人民")
                store.record("中国", "人民")
                store.flush()
                val file = File(dir, LocalBigramStore.FILE_NAME)
                file.isFile shouldBe true
                file.readText(Charsets.UTF_8) shouldContain "\"pairs\""
                dir.listFiles()!!.map { it.name } shouldContainExactly listOf(LocalBigramStore.FILE_NAME)

                val reopened = storeIn(dir)
                reopened.topNext("中国") shouldContainExactly listOf("人民")
                reopened.pairCount shouldBe 1
            } finally {
                dir.deleteRecursively()
            }
        }

        test("全表有上限：超了按次数淘汰，只留高频道对") {
            val dir = tempDir()
            try {
                // 上限 6 对：记 4 个 prev × 3 个 next = 12 对，落盘时砍掉一半
                val store = storeIn(dir, maxPairs = 6)
                repeat(9) { store.record("中国", "人民") } // 最高频，必须活下来
                store.record("中国", "政府")
                store.record("中国", "国家")
                store.record("我们", "今天")
                store.record("我们", "明天")
                store.record("我们", "一起")
                store.record("天气", "很好")
                store.record("天气", "不错")
                store.record("天气", "晴朗")
                store.record("今天", "下午")
                store.record("今天", "晚上")
                store.record("今天", "早上")
                store.pairCount shouldBe 12
                store.flush()
                store.pairCount shouldBe 6
                store.topNext("中国") shouldContain "人民"
            } finally {
                dir.deleteRecursively()
            }
        }

        test("prev 数量有上限：整体最少用的那个 prev 连同它的词对一起走") {
            val dir = tempDir()
            try {
                val store = storeIn(dir, maxPairs = 1_000, maxPrev = 2)
                repeat(5) { store.record("中国", "人民") }
                repeat(3) { store.record("我们", "今天") }
                store.record("天气", "很好") // 只出现一次的 prev，最先被淘汰
                store.flush()
                store.prevCount shouldBe 2
                store.topNext("天气").shouldBeEmpty()
                store.topNext("中国") shouldContainExactly listOf("人民")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("同一个 prev 名下的 next 有上限：超了丢最少用的那条") {
            val dir = tempDir()
            try {
                val store = storeIn(dir, maxNextPerPrev = 2)
                store.record("中国", "人民")
                store.record("中国", "政府")
                store.record("中国", "人民")
                store.record("中国", "国家")
                store.topNext("中国", 5) shouldContainExactly listOf("人民", "国家")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("clear() 之后内存与磁盘都空") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                store.record("中国", "人民")
                store.flush()
                store.clear()
                store.pairCount shouldBe 0
                store.topNext("中国").shouldBeEmpty()
                storeIn(dir).topNext("中国").shouldBeEmpty()
            } finally {
                dir.deleteRecursively()
            }
        }

        test("并发 record 不丢不炸：每个词对的次数都对得上") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                val words =
                    listOf("中国", "我们", "今天", "天气", "工作", "学习", "时间", "朋友")
                val threads = 8
                val rounds = 50
                val pool = Executors.newFixedThreadPool(threads)
                val start = CountDownLatch(1)
                repeat(threads) {
                    pool.execute {
                        start.await()
                        repeat(rounds) {
                            // 每个线程都把 8 个词两两配一遍（跳过同一个词）
                            for (prev in words) {
                                for (next in words) {
                                    if (prev != next) store.record(prev, next)
                                }
                            }
                        }
                    }
                }
                start.countDown()
                pool.shutdown()
                pool.awaitTermination(30, TimeUnit.SECONDS) shouldBe true
                // 8 个词两两配对 = 8 × 7 = 56 对（每对次数相同，顺序由词条兜底，这里只验不丢）
                store.pairCount shouldBe 56
                val top = store.topNext("中国", 2)
                top.size shouldBe 2
                words.containsAll(top) shouldBe true
                top.contains("中国") shouldBe false
                store.flush()
                storeIn(dir).pairCount shouldBe 56
            } finally {
                dir.deleteRecursively()
            }
        }

        test("坏文件不会让输入法崩：读不出来就当空的，下一次落盘把它覆盖掉") {
            val dir = tempDir()
            try {
                val file = File(dir, LocalBigramStore.FILE_NAME)
                file.writeText("这不是 json{{{", Charsets.UTF_8)
                val store = storeIn(dir)
                store.topNext("中国").shouldBeEmpty()
                store.record("中国", "人民")
                store.flush()
                storeIn(dir).topNext("中国") shouldContainExactly listOf("人民")
            } finally {
                dir.deleteRecursively()
            }
        }

        // ---- 符号（T-175）：与词共用一张表，但读的口径分开 ----

        test("recordSymbol / topSymbols：符号按次数降序，不进 topNext") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                repeat(2) { store.recordSymbol("你好", "！") }
                store.recordSymbol("你好", "，")
                store.topSymbols("你好") shouldContainExactly listOf("！", "，")
                store.topSymbols("你好", 1) shouldContainExactly listOf("！")
                store.topSymbols("别的词", 3).shouldBeEmpty()
                // 符号不许污染「下一词」
                store.topNext("你好").shouldBeEmpty()
            } finally {
                dir.deleteRecursively()
            }
        }

        test("recordSymbol 的判据：prev 必须是中文词、symbol 必须是全角中文标点") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                store.recordSymbol("hello", "！") // prev 不是中文词
                store.recordSymbol("", "！")
                store.recordSymbol("你好", "!") // ASCII 感叹号
                store.recordSymbol("你好", "😀")
                store.recordSymbol("你好", "！a")
                store.pairCount shouldBe 0
                store.topSymbols("你好").shouldBeEmpty()
            } finally {
                dir.deleteRecursively()
            }
        }

        test("词与符号共用一张表：各自只读到自己那一类") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                repeat(3) { store.record("中国", "人民") }
                store.recordSymbol("中国", "，")
                store.topNext("中国", 5) shouldContainExactly listOf("人民")
                store.topSymbols("中国", 5) shouldContainExactly listOf("，")
                store.pairCount shouldBe 2
            } finally {
                dir.deleteRecursively()
            }
        }

        test("旧 JSON 能直接读：只有词的旧文件照旧，混着符号的新文件也读得回") {
            val dir = tempDir()
            try {
                val file = File(dir, LocalBigramStore.FILE_NAME)
                // 旧版（只有词）——结构没变，必须原样读回
                file.writeText("""{"version":1,"pairs":{"中国":{"人民":2,"政府":1}}}""", Charsets.UTF_8)
                storeIn(dir).topNext("中国", 3) shouldContainExactly listOf("人民", "政府")

                // 新版（词 + 符号）——符号不能再被「只收中文」的读盘逻辑丢掉
                file.writeText("""{"version":1,"pairs":{"中国":{"人民":2},"你好":{"！":1,"，":1}}}""", Charsets.UTF_8)
                val reopened = storeIn(dir)
                reopened.topNext("中国") shouldContainExactly listOf("人民")
                reopened.topSymbols("你好", 3) shouldContainExactly listOf("！", "，")
                reopened.pairCount shouldBe 3
            } finally {
                dir.deleteRecursively()
            }
        }

        test("符号也要落盘：flush 后重新打开，学到的符号还在") {
            val dir = tempDir()
            try {
                val store = storeIn(dir)
                store.recordSymbol("谢谢", "！")
                store.flush()
                File(dir, LocalBigramStore.FILE_NAME).readText(Charsets.UTF_8) shouldContain "\"！\""
                storeIn(dir).topSymbols("谢谢") shouldContainExactly listOf("！")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("同一个 prev 名下符号也受上限约束：超了丢最少用的那条") {
            val dir = tempDir()
            try {
                val store = storeIn(dir, maxNextPerPrev = 2)
                repeat(2) { store.recordSymbol("你好", "！") }
                store.recordSymbol("你好", "，") // 只出现过一次
                store.recordSymbol("你好", "。") // 满员 → 丢最少的「，」，收下「。」
                store.topSymbols("你好", 5) shouldContainExactly listOf("！", "。")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("ChineseWord：汉字范围与长度边界") {
            ChineseWord.normalize("中国") shouldBe "中国"
            ChineseWord.normalize("  中国  ") shouldBe "中国"
            ChineseWord.normalize("〇") shouldBe "〇"
            ChineseWord.normalize("一".repeat(ChineseWord.MAX_CHARS)) shouldBe "一".repeat(ChineseWord.MAX_CHARS)
            ChineseWord.normalize("一".repeat(ChineseWord.MAX_CHARS + 1)) shouldBe null
            ChineseWord.normalize("中国a") shouldBe null
            ChineseWord.normalize("中国，人民") shouldBe null
            ChineseWord.normalize("😀") shouldBe null
            ChineseWord.normalize(" ") shouldBe null
            ChineseWord.normalize(null) shouldBe null
        }
    })
