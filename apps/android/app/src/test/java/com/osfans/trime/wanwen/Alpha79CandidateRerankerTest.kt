/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.predict.CandidateReranker
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** alpha79.3：统一上下文候选重排（无模型兜底 / 有模型协同 / 近期惯性 / 第一屏去冗余）+ 前文感知双轨纠错 */
class Alpha79CandidateRerankerTest :
    FunSpec({
        test("without grammar model, bigram and trigram context strongly promote matching candidate to top") {
            val reranker = CandidateReranker()
            val candidates = listOf("视力", "实力", "实例", "事理", "势力")
            val reranked =
                reranker.rerank(
                    items = candidates,
                    textOf = { it },
                    bigramTop = listOf("实力"),
                    trigramTop = emptyList(),
                    hasGrammarModel = false,
                )
            reranked.first() shouldBe "实力"

            val trigramReranked =
                reranker.rerank(
                    items = candidates,
                    textOf = { it },
                    bigramTop = listOf("实力"),
                    trigramTop = listOf("实例"),
                    hasGrammarModel = false,
                )
            trigramReranked.first() shouldBe "实例"
        }

        test("with grammar model, #1 sentence candidate is protected against mild bigram bias while personal habit takes #2") {
            val reranker = CandidateReranker()
            val candidates = listOf("整句首选", "普通词", "常用词", "其它词")
            val reranked =
                reranker.rerank(
                    items = candidates,
                    textOf = { it },
                    bigramTop = listOf("常用词"),
                    trigramTop = emptyList(),
                    hasGrammarModel = true,
                )
            reranked[0] shouldBe "整句首选"
            reranked[1] shouldBe "常用词"
        }

        test("with grammar model, RIME #1 (including 2-char words) is locked while recent habit promotes to #2") {
            val reranker = CandidateReranker()
            reranker.recordCommitted("这个", "zhege")
            val reranked =
                reranker.rerank(
                    items = listOf("最高", "中国", "这个"),
                    textOf = { it },
                    bigramTop = emptyList(),
                    trigramTop = emptyList(),
                    hasGrammarModel = true,
                )
            reranked[0] shouldBe "最高"
            reranked[1] shouldBe "这个"
        }

        test("LRU recency boosts recently committed multi-char words but not single characters") {
            val reranker = CandidateReranker()
            reranker.recordCommitted("万文", "wanwen")
            reranker.recordCommitted("文", "wen")

            val multi =
                reranker.rerank(
                    items = listOf("晚温", "万文", "完文"),
                    textOf = { it },
                    bigramTop = emptyList(),
                    trigramTop = emptyList(),
                    hasGrammarModel = false,
                )
            multi.first() shouldBe "万文"

            val single =
                reranker.rerank(
                    items = listOf("问", "文", "闻"),
                    textOf = { it },
                    bigramTop = emptyList(),
                    trigramTop = emptyList(),
                    hasGrammarModel = false,
                )
            single.first() shouldBe "问"
        }

        test("first-screen deduplication caps 3+ char candidates sharing same 2-char prefix to 2 slots") {
            val reranker = CandidateReranker()
            val items = listOf("中国移动", "中国联通", "中国电信", "中国银行", "中央气象", "中华文化", "中心思想")
            val reranked =
                reranker.rerank(
                    items = items,
                    textOf = { it },
                    bigramTop = emptyList(),
                    trigramTop = emptyList(),
                    hasGrammarModel = false,
                )
            val top5 = reranked.take(5)
            top5.count { it.startsWith("中国") } shouldBe 2
            top5.contains("中央气象") shouldBe true
            top5.contains("中华文化") shouldBe true
        }

        test("context-aware typo correction catches adjacent QWERTY key, transposition, and repeated key") {
            val reranker = CandidateReranker()
            reranker.recordCommitted("输入法", "shurufa")
            reranker.recordCommitted("电影", "dianying")
            reranker.recordCommitted("病", "bing")

            // 邻键误触：f -> g（shuruga -> shurufa）、b -> n（合法拼音 ning -> bing）
            reranker.findContextCorrection("shuruga", listOf("输入法"), existingTopText = "输入嘎") shouldBe "输入法"
            reranker.findContextCorrection("ning", listOf("病"), existingTopText = "宁") shouldBe "病"

            // 相邻字母换位：shuurfa -> shurufa
            reranker.findContextCorrection("shuurfa", listOf("输入法"), existingTopText = "树儿发") shouldBe "输入法"

            // 重复键多按：shuruffa -> shurufa
            reranker.findContextCorrection("shuruffa", listOf("输入法"), existingTopText = "输入发") shouldBe "输入法"

            // 漏打相邻重复字母：dianao -> diannao / kunan -> kunnan / aniu -> anniu / guangao -> guanggao
            reranker.recordCommitted("电脑", "diannao")
            reranker.recordCommitted("困难", "kunnan")
            reranker.recordCommitted("按钮", "anniu")
            reranker.recordCommitted("广告", "guanggao")
            reranker.findContextCorrection("dianao", listOf("电脑"), existingTopText = "点凹") shouldBe "电脑"
            reranker.findContextCorrection("kunan", listOf("困难"), existingTopText = "哭男") shouldBe "困难"
            reranker.findContextCorrection("aniu", listOf("按钮"), existingTopText = "阿牛") shouldBe "按钮"
            reranker.findContextCorrection("guangao", listOf("广告"), existingTopText = "官高") shouldBe "广告"

            // 非重复字母漏打不误伤（kfei -> kafei / dina -> diannao）
            reranker.recordCommitted("咖啡", "kafei")
            reranker.findContextCorrection("kfei", listOf("咖啡"), existingTopText = "咖啡厅") shouldBe null
            reranker.findContextCorrection("dima", listOf("电脑"), existingTopText = "低码") shouldBe null

            // 已经在首选或相差超过 1 处误触时不触发
            reranker.findContextCorrection("shuruga", listOf("输入法"), existingTopText = "输入法") shouldBe null
            reranker.findContextCorrection("shuruxx", listOf("输入法"), existingTopText = "输入") shouldBe null
            reranker.findContextCorrection("shurufa", listOf("输入法"), existingTopText = "输入法") shouldBe null
        }

        test("forget removes word from recency and typo map, demotes it in rerank, and re-commit restores it") {
            val reranker = CandidateReranker()
            reranker.recordCommitted("误学词", "wuxueci")
            reranker.findContextCorrection("wuxurci", listOf("误学词"), existingTopText = "无序") shouldBe "误学词"

            // 长按删除后：清除记忆、不再纠错、且在重排中降权
            reranker.forget("误学词") shouldBe true
            reranker.findContextCorrection("wuxurci", listOf("误学词"), existingTopText = "无序") shouldBe null
            val afterForget =
                reranker.rerank(
                    items = listOf("误学词", "正经词", "常用词"),
                    textOf = { it },
                    bigramTop = listOf("误学词"),
                    trigramTop = emptyList(),
                    hasGrammarModel = false,
                )
            afterForget.first() shouldBe "正经词"

            // 用户后续主动重新上屏该词时自动解除降权
            reranker.recordCommitted("误学词", "wuxueci")
            val restored =
                reranker.rerank(
                    items = listOf("正经词", "误学词", "常用词"),
                    textOf = { it },
                    bigramTop = listOf("误学词"),
                    trigramTop = emptyList(),
                    hasGrammarModel = false,
                )
            restored.first() shouldBe "误学词"
        }

        test("word-pinyin TSV persistence round-trips cleanly and skips malformed lines") {
            val writer = CandidateReranker(maxWordPinyins = 3)
            writer.consumeDirty() shouldBe false
            writer.recordCommitted("万文", "wanwen")
            writer.recordCommitted("输入法", "shurufa")
            writer.consumeDirty() shouldBe true
            writer.consumeDirty() shouldBe false

            val encoded = writer.encodeWordPinyins()
            val malformed = encoded + "\nbadline_without_tab\n\tmissingword\n单字\ta\n猫猫\tmaomao\n"

            val reader = CandidateReranker(maxWordPinyins = 3)
            reader.decodeWordPinyins(malformed)
            reader.consumeDirty() shouldBe false
            reader.findContextCorrection("wanwrn", listOf("万文"), existingTopText = "完") shouldBe "万文"
            reader.findContextCorrection("maomsp", listOf("猫猫"), existingTopText = "毛") shouldBe null
            reader.findContextCorrection("maomso", listOf("猫猫"), existingTopText = "毛") shouldBe "猫猫"
        }
    })
