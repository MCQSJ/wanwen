/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 流式解析与「单段重复」折叠的机械判据。
 *
 * 背景（T-213 实测）：主人确认**没有触发分段**，单段识别结果本身就是 `123123` / `你好你好`。
 * 所以这里分两层钉：
 * 1. [AsrStreamParser] 只负责把累计文本 / 增量文本算成「本次要追加的增量」，不许同一句写两遍；
 * 2. [TranscriptMerger.foldRepeats] 负责「整段恰好是两个相同半边」的折叠——范围收得很窄，
 *    `哈哈` / `哈哈哈哈` 这种语气重复不许动。
 *
 * ⚠️ JSON 字段抽取（`text` / `choices[].delta.content`）在本仓库的 JVM 单测里跑不了：
 * 单测拿到的是 `android.jar` 的 `org.json` 桩（方法未实现），所以这里只喂「已解出文本」
 * 的入口 [AsrStreamParser.feedText]，SSE 里只覆盖不依赖 JSON 的分支（空行 / 非 data / [DONE]）。
 */
class AsrStreamingTest :
    FunSpec({
        context("AsrStreamParser：累计 / 增量 / 重发") {
            test("累计文本：只取新增后缀") {
                val parser = AsrStreamParser()
                parser.feedText("你好") shouldBe "你好"
                parser.feedText("你好世界") shouldBe "世界"
                parser.text shouldBe "你好世界"
            }

            test("增量文本：逐段追加") {
                val parser = AsrStreamParser()
                parser.feedText("你好") shouldBe "你好"
                parser.feedText("世界") shouldBe "世界"
                parser.text shouldBe "你好世界"
            }

            test("重发中段：不重复写（整段相同 / 后缀相同都丢弃）") {
                val parser = AsrStreamParser()
                parser.feedText("你好世界") shouldBe "你好世界"
                parser.feedText("你好世界") shouldBe ""
                parser.feedText("世界") shouldBe ""
                parser.feedText("好世界") shouldBe ""
                parser.text shouldBe "你好世界"
            }

            test("带标点的 done 片段：标点算新增，不整句重写") {
                val parser = AsrStreamParser()
                parser.feedText("你好") shouldBe "你好"
                parser.feedText("你好。") shouldBe "。"
                parser.text shouldBe "你好。"
            }

            test("SSE 行：空行 / 非 data / [DONE] / 坏 JSON 一律不出字") {
                val parser = AsrStreamParser()
                parser.feedSseLine("") shouldBe ""
                parser.feedSseLine("event: message") shouldBe ""
                parser.feedSseLine("data: [DONE]") shouldBe ""
                parser.feedSseLine("data: not-json") shouldBe ""
                parser.text shouldBe ""
            }
        }

        context("SSE 空结果的退路（不重读已消费的流）") {
            test("解析器已出字：直接返回，不重试") {
                AsrSseFallback.plan("你好", "data: {\"text\":\"你好\"}\n") shouldBe AsrSseFallback.Plan.RETURN_TEXT
            }

            test("正文是普通 JSON（网关误报 SSE）：按普通响应解析，不重传") {
                AsrSseFallback.plan("", "{\"text\":\"你好\"}") shouldBe AsrSseFallback.Plan.PARSE_JSON
            }

            test("正文是纯文本：直接用，不把 SSE 帧当结果") {
                AsrSseFallback.plan("", "你好") shouldBe AsrSseFallback.Plan.PLAIN_TEXT
            }

            test("真正的 SSE 帧却一个字都没吐：回退一次普通请求") {
                AsrSseFallback.plan("", "data: {\"choices\":[]}\n\ndata: [DONE]\n") shouldBe AsrSseFallback.Plan.RETRY
            }

            test("空正文：回退一次") {
                AsrSseFallback.plan("", "  \n") shouldBe AsrSseFallback.Plan.RETRY
            }

            test("网关错误页（HTML）：不当作识别结果上屏") {
                AsrSseFallback.plan("", "<html><body>502 Bad Gateway</body></html>") shouldBe AsrSseFallback.Plan.RETRY
            }
        }

        context("单段重复折叠（foldRepeats）") {
            test("恰好两个相同半边：只留一半") {
                TranscriptMerger.foldRepeats("123123") shouldBe "123"
                TranscriptMerger.foldRepeats("你好你好") shouldBe "你好"
                TranscriptMerger.foldRepeats("好的好的") shouldBe "好的"
                TranscriptMerger.foldRepeats("中国人中国人") shouldBe "中国人"
            }

            test("相邻重复整句（带标点）：折成一句") {
                TranscriptMerger.foldRepeats("你好。你好。") shouldBe "你好。"
                TranscriptMerger.foldRepeats("今天天气不错。今天天气不错。") shouldBe "今天天气不错。"
            }

            test("四倍重复折到最小，但不折到空") {
                TranscriptMerger.foldRepeats("你好你好你好你好") shouldBe "你好"
                // 同一个字重复属于语气，不进折叠
                TranscriptMerger.foldRepeats("啊啊啊啊") shouldBe "啊啊啊啊"
            }

            test("语气重复不动：同一个字重复 / 短词重复不是识别故障") {
                TranscriptMerger.foldRepeats("哈哈") shouldBe "哈哈"
                TranscriptMerger.foldRepeats("哈哈哈哈") shouldBe "哈哈哈哈"
                TranscriptMerger.foldRepeats("呵呵呵呵") shouldBe "呵呵呵呵"
            }

            test("不是整段等分的一半就不动") {
                TranscriptMerger.foldRepeats("你好世界") shouldBe "你好世界"
                TranscriptMerger.foldRepeats("你好你好吗") shouldBe "你好你好吗"
                TranscriptMerger.foldRepeats("") shouldBe ""
            }

            test("合并入口也折叠：单段 / 多段都走同一条规则") {
                TranscriptMerger.merge(listOf("123123")) shouldBe "123"
                TranscriptMerger.merge(listOf("你好你好")) shouldBe "你好"
                TranscriptMerger.merge(listOf("你好。", "你好。")) shouldBe "你好。"
                // 多段真的各说一句时不许误折（两段不同）
                TranscriptMerger.merge(listOf("你好。", "再见。")) shouldBe "你好。再见。"
            }
        }
    })
