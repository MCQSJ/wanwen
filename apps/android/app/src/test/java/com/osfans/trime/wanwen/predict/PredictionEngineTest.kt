/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files

/**
 * 联想合并层的机械判据。
 *
 * 这一层错了不会有异常：候选照样出，只是「哪一路排在前面」「同一个词出现两次」
 * 「一次给五条把引擎候选挤没了」这类问题。所以在这里钉死——顺序、去重、上限、容错。
 */
class PredictionEngineTest :
    FunSpec({
        /** 固定答案的来源，用来验顺序与上限 */
        fun source(
            id: String,
            vararg words: String,
        ): PredictionSource =
            object : PredictionSource {
                override val id: String = id

                override fun predict(
                    previous: String,
                    limit: Int,
                ): List<String> = words.take(limit)
            }

        test("空 prev / 空 limit 一律不给候选") {
            val engine = PredictionEngine(listOf(source("a", "人民")))
            engine.predict(null).shouldBeEmpty()
            engine.predict("").shouldBeEmpty()
            engine.predict("   ").shouldBeEmpty()
            engine.predict("中国", 0).shouldBeEmpty()
        }

        test("按注册顺序合并：先注册的排在前面") {
            val engine = PredictionEngine(listOf(source("first", "人民"), source("second", "政府")))
            engine.predict("中国") shouldContainExactly listOf("人民", "政府")
        }

        test("按文本去重：两路都说同一个词只留一条，位置取先出现的那次") {
            val engine = PredictionEngine(listOf(source("first", "人民", "政府"), source("second", "政府", "国家")))
            engine.predict("中国") shouldContainExactly listOf("人民", "政府", "国家")
        }

        test("总上限 3：请求更多也只给 3 条（候选栏只有一行）") {
            val engine = PredictionEngine(listOf(source("many", "一", "二", "三", "四", "五")))
            engine.predict("前", 10).size shouldBe 3
            engine.predict("前", 2).size shouldBe 2
            PredictionEngine.MAX_RESULTS shouldBe 3
        }

        test("某一路抛异常按「没有候选」处理，其它路照常") {
            val broken =
                object : PredictionSource {
                    override val id: String = "broken"

                    override fun predict(
                        previous: String,
                        limit: Int,
                    ): List<String> = error("云端超时")
                }
            val engine = PredictionEngine(listOf(broken, source("ok", "人民")))
            engine.predict("中国") shouldContainExactly listOf("人民")
        }

        test("空白与重复注册：同一个 id 只留第一份") {
            val engine = PredictionEngine()
            engine.register(source("local-bigram", "人民"))
            engine.register(source("local-bigram", "政府"))
            engine.sourceIds shouldContainExactly listOf("local-bigram")
            engine.predict("中国") shouldContainExactly listOf("人民")
        }

        test("本地来源：读的是 LocalBigramStore 的词对，关掉前一条链就没了") {
            val dir = Files.createTempDirectory("wanwen-predict").toFile()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                repeat(2) { store.record("中国", "人民") }
                store.record("中国", "政府")
                val engine = PredictionEngine(listOf(LocalBigramSource(store)))
                engine.sourceIds shouldContainExactly listOf("local-bigram")
                engine.predict("中国") shouldContainExactly listOf("人民", "政府")
                engine.predict("人民").shouldBeEmpty()
                engine.predict("中国", 1) shouldContainExactly listOf("人民")
            } finally {
                dir.deleteRecursively()
            }
        }

        // ---- 符号优先（T-175）----

        test("符号排在最前：本机学到的符号 → 规则符号 → 下一词，总数仍 3") {
            val dir = Files.createTempDirectory("wanwen-symbol").toFile()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                store.recordSymbol("你好", "！")
                store.record("你好", "吗")
                val engine =
                    PredictionEngine(
                        listOf(LocalSymbolSource(store), RuleSymbolSource(), LocalBigramSource(store)),
                    )
                engine.sourceIds shouldContainExactly listOf("local-symbol", "rule-symbol", "local-bigram")
                // 本机学的「！」在前，规则补「，」，再挤进一个词
                engine.predict("你好") shouldContainExactly listOf("！", "，", "吗")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("符号去重：本机与规则都给「！」时只留一条，空出的位置给后面的") {
            val dir = Files.createTempDirectory("wanwen-symbol-dedup").toFile()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                store.recordSymbol("谢谢", "！")
                store.record("谢谢", "你")
                val engine =
                    PredictionEngine(
                        listOf(LocalSymbolSource(store), RuleSymbolSource(), LocalBigramSource(store)),
                    )
                engine.predict("谢谢") shouldContainExactly listOf("！", "，", "你")
            } finally {
                dir.deleteRecursively()
            }
        }

        test("符号最多两条：学三个也只给两个，第三格留给词") {
            val dir = Files.createTempDirectory("wanwen-symbol-cap").toFile()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                repeat(3) { store.recordSymbol("你好", "！") }
                repeat(2) { store.recordSymbol("你好", "，") }
                store.recordSymbol("你好", "。")
                store.record("你好", "吗")
                LocalSymbolSource(store).predict("你好", 10).size shouldBe 2
                val engine =
                    PredictionEngine(
                        listOf(LocalSymbolSource(store), RuleSymbolSource(), LocalBigramSource(store)),
                    )
                val out = engine.predict("你好")
                out.size shouldBe 3
                out.take(2) shouldContainExactly listOf("！", "，")
                out.last() shouldBe "吗"
            } finally {
                dir.deleteRecursively()
            }
        }

        test("没有符号时就给三个词（符号规则不命中不影响词源）") {
            val dir = Files.createTempDirectory("wanwen-symbol-none").toFile()
            try {
                val store = LocalBigramStore(File(dir, LocalBigramStore.FILE_NAME))
                store.record("中国", "人民")
                store.record("中国", "政府")
                store.record("中国", "国家")
                val engine =
                    PredictionEngine(
                        listOf(LocalSymbolSource(store), RuleSymbolSource(), LocalBigramSource(store)),
                    )
                // 次数相同按文本排序：国（U+56FD）在 政（U+653F）前面
                engine.predict("中国") shouldContainExactly listOf("人民", "国家", "政府")
                // 词对里学到的符号不会冒充「下一词」
                store.recordSymbol("中国", "，")
                engine.predict("中国").take(1) shouldContainExactly listOf("，")
                engine.predict("中国").size shouldBe 3
            } finally {
                dir.deleteRecursively()
            }
        }
    })
