/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 随包联想表的真实读数：多来源时能不能把候选栏填到 8 格。
 *
 * 为什么要有这条：主人问「联想为什么还是固定只有 4 个」。4 是旧的总上限，不是数据不够——
 * 这里直接读打包进 APK 的那几张表（`assets/shared/predict` 下的 tsv），再模拟一份本机词对，
 * 跑一遍服务层同款的六路合并器。`中国` 这种「学到的下一词 + 词库搭配 + 符号」都有内容的
 * 上下文应当给满 8 条；只有一路来源的上下文（如 `一`）仍受该路行宽限制，这是数据本身的上限。
 *
 * 单测的工作目录是 `app/`，所以路径从 `src/main/assets` 起。
 */
class RealDataPredictionReadoutTest :
    FunSpec({
        fun asset(name: String) = File("src/main/assets/shared/predict/$name").bufferedReader()

        fun engineWith(store: LocalBigramStore): SmartPredictionEngine =
            SmartPredictionEngine(
                listOf(
                    LearnedSymbolPredictionSource(store),
                    RuleSymbolPredictionSource(),
                    LearnedNextPredictionSource(store),
                    CharNextPredictionSource(CharNextSource.load(asset("char-next.tsv"))),
                    WordPrefixPredictionSource.load(asset("word-prefix.tsv")),
                    WordBigramPredictionSource.load(File("src/main/assets/${WordBigramPredictionSource.ASSET_PATH}").bufferedReader(Charsets.UTF_8)),
                ),
            )

        test("学到的下一词 + 词库搭配都在时能填满 8 条") {
            val storeFile = File.createTempFile("wanwen-bigram", ".json").also { it.delete() }
            try {
                val store = LocalBigramStore(storeFile)
                listOf("人民", "政府", "发展", "建设").forEachIndexed { index, word ->
                    repeat(8 - index) { store.record("中国", word) }
                }
                store.recordSymbol("中国", "！")
                val out = engineWith(store).predict(PredictionContext("中国"), 8)
                println("READOUT[中国] size=${out.size} -> ${out.joinToString("/")}")
                out.size shouldBe 8
                out.first() shouldBe "！"
            } finally {
                runCatching { storeFile.delete() }
            }
        }
    })
