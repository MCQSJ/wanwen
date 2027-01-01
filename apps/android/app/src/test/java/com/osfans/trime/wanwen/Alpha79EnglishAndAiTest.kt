/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.net.LlmClient
import com.osfans.trime.wanwen.net.LlmConfig
import com.osfans.trime.wanwen.net.LlmErrorText
import com.osfans.trime.wanwen.net.LlmException
import com.osfans.trime.wanwen.net.LlmPrompt
import com.osfans.trime.wanwen.net.LlmSseParser
import com.osfans.trime.wanwen.net.RewriteStyle
import com.osfans.trime.wanwen.net.TranslateLanguage
import com.osfans.trime.wanwen.predict.EnglishSuggester
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/** alpha79：纯本地英文即时联想 + 统一 AI 服务（LLM 客户端 / Prompt / 熔断） */
class Alpha79EnglishAndAiTest :
    FunSpec({
        context("EnglishSuggester") {
            val lines =
                listOf(
                    "# header",
                    "---",
                    "name: rime_ice.en",
                    "version: \"2026-09-01\"",
                    "...",
                    "hello\thello\t2",
                    "help\thelp\t1",
                    "he'll\the'll\t4",
                    "helicopter\thelicopter\t1",
                    "README.md\tREADME.md\t9",
                    "&nbsp;\t&nbsp;\t9",
                    "# hello\tcomment",
                )
            val entries = HashMap<String, EnglishSuggester.Entry>()
            EnglishSuggester.parseInto(lines.asSequence(), entries)

            test("解析：只收字母/撇号词、忽略表头注释与非法符号、同名取最大权重") {
                entries.keys.containsAll(listOf("hello", "help", "he'll", "helicopter")) shouldBe true
                entries.size shouldBe 4
                entries["he'll"]?.weight shouldBe 4
                entries.containsKey("readme.md") shouldBe false
                entries.containsKey("&nbsp;") shouldBe false
            }

            test("前缀过滤 + 权重降序 + 原文首项保留") {
                val result = EnglishSuggester.suggestFrom(entries.values, "hel", 5)
                result.first() shouldBe "hel"
                result shouldBe listOf("hel", "hello", "help", "helicopter")
            }

            test("大小写继承：Hel→Hello / HEL→HELLO / 全小写→小写") {
                val title = EnglishSuggester.suggestFrom(entries.values, "Hel", 5)
                title.first() shouldBe "Hel"
                title shouldBe listOf("Hel", "Hello", "Help", "Helicopter")
                val caps = EnglishSuggester.suggestFrom(entries.values, "HEL", 5)
                caps.first() shouldBe "HEL"
                caps shouldBe listOf("HEL", "HELLO", "HELP", "HELICOPTER")
                val lower = EnglishSuggester.suggestFrom(entries.values, "he", 5)
                lower shouldBe listOf("he", "he'll", "hello", "help", "helicopter")
                EnglishSuggester.inheritCase("Hel", "hello") shouldBe "Hello"
                EnglishSuggester.inheritCase("HEL", "he'll") shouldBe "HE'LL"
            }

            test("短前缀空返回、上限截断、无匹配仍保留原文首项") {
                EnglishSuggester.suggestFrom(entries.values, "h", 5) shouldBe emptyList()
                EnglishSuggester.suggestFrom(entries.values, "hel", 3) shouldBe listOf("hel", "hello", "help")
                EnglishSuggester.suggestFrom(entries.values, "hel", 1) shouldBe listOf("hel")
                EnglishSuggester.suggestFrom(entries.values, "zz", 5) shouldBe listOf("zz")
            }

            test("loadFromLines 走同一查询路径") {
                try {
                    EnglishSuggester.loadFromLines(lines)
                    EnglishSuggester.suggest("Hel", 3) shouldBe listOf("Hel", "Hello", "Help")
                } finally {
                    EnglishSuggester.resetForTest()
                }
            }

            test("单字母 i 自动推荐 I，常见缩写与 1 编辑距离错拼纠错及个人词学习") {
                try {
                    EnglishSuggester.loadFromLines(lines)
                    EnglishSuggester.suggest("i", 5) shouldBe listOf("I", "i")
                    EnglishSuggester.suggest("dont", 5) shouldBe listOf("dont", "don't")
                    EnglishSuggester.suggest("im", 5) shouldBe listOf("im", "I'm")
                    // 相邻换位 helol → hello、单字母误触 helpp → 长度不同不匹配，helo → 长度不同，hxllo → hello
                    EnglishSuggester.suggest("helol", 5).contains("hello") shouldBe true
                    EnglishSuggester.suggest("hxllo", 5).contains("hello") shouldBe true
                    // 个人常打词优先提升
                    EnglishSuggester.recordCommitted("helpdesk")
                    EnglishSuggester.suggest("hel", 5)[1] shouldBe "helpdesk"
                } finally {
                    EnglishSuggester.resetForTest()
                }
            }
        }

        context("LlmClient 纯函数") {
            test("端点归一化") {
                LlmClient.endpoint("http://h:8000") shouldBe "http://h:8000/v1/chat/completions"
                LlmClient.endpoint("http://h:8000/v1") shouldBe "http://h:8000/v1/chat/completions"
                LlmClient.endpoint("https://api.example.com/v1/chat/completions") shouldBe
                    "https://api.example.com/v1/chat/completions"
                LlmClient.endpoint("  ") shouldBe ""
            }

            test("SSE 增量解析与 [DONE] 终止") {
                val first =
                    LlmSseParser.parseLine(
                        """data: {"choices":[{"delta":{"content":"你"}}]}""",
                    )
                first.delta shouldBe "你"
                first.done shouldBe false
                val second =
                    LlmSseParser.parseLine(
                        """data: {"choices":[{"delta":{"content":"好"}}]}""",
                    )
                second.delta shouldBe "好"
                LlmSseParser.parseLine("data: [DONE]").done shouldBe true
                LlmSseParser.parseLine(": keep-alive").delta shouldBe ""
                val collected = StringBuilder()
                val done =
                    LlmSseParser.feedLine("""data: {"choices":[{"delta":{"content":"world"}}]}""") {
                        collected.append(it)
                    }
                done shouldBe false
                collected.toString() shouldBe "world"
            }

            test("非流式 JSON 解析与错误体") {
                val body =
                    """{"choices":[{"message":{"role":"assistant","content":"Hello world"}}]}"""
                LlmClient.parseCompletion(body) shouldBe "Hello world"
                LlmException(401, "bad key").httpStatus shouldBe 401
                shouldThrowLlm {
                    LlmClient.parseCompletion("""{"error":{"message":"invalid api key"}}""")
                }
            }

            test("Prompt 强制纯文本与参数请求体") {
                val rewrite = LlmPrompt.rewritePrompt(RewriteStyle.CONCISE, "这是一段很长的话")
                rewrite.contains("只输出") shouldBe true
                rewrite.contains("更精简") shouldBe true
                val translate = LlmPrompt.translatePrompt(TranslateLanguage.JAPANESE, "你好")
                translate.contains("Japanese") shouldBe true
                translate.contains("只输出译文") shouldBe true
                val cfg = LlmConfig("http://h:8000", "sk-secret-123456", "gpt-4o-mini")
                cfg.ready shouldBe true
                val request =
                    LlmClient.buildRequestBody(
                        cfg = cfg,
                        systemPrompt = LlmPrompt.SYSTEM_PROMPT,
                        userPrompt = translate,
                        temperature = 0.2,
                        maxTokens = 512,
                        stream = true,
                    )
                request.contains("\"stream\":true") shouldBe true
                request.contains("\"temperature\":0.2") shouldBe true
                request.contains("gpt-4o-mini") shouldBe true
                request.contains("\"role\":\"system\"") shouldBe true
            }

            test("异常脱敏：不包含 API Key") {
                val msg = LlmErrorText.describe(LlmException(400, "bad request sk-supersecret123456 Bearer abcdef"))
                msg.contains("sk-supersecret") shouldBe false
                msg.contains("abcdef") shouldBe false
                val generic = LlmErrorText.describe(RuntimeException("Authorization: Bearer topsecret"))
                generic.contains("topsecret") shouldBe false
            }
        }

        context("InputProfile 熔断") {
            test("密码 / 邮箱 / 网址禁用英文 composing 与在线 AI") {
                val password = InputProfile.of(0x00000001 or 0x00000080, 0)
                password.sensitive shouldBe true
                password.allowEnglishComposing shouldBe false
                password.allowOnlineAi shouldBe false
                val email = InputProfile.of(0x00000001 or 0x00000020, 0)
                email.email shouldBe true
                email.allowEnglishComposing shouldBe false
                email.allowOnlineAi shouldBe false
                val uri = InputProfile.of(0x00000001 or 0x00000010, 0)
                uri.url shouldBe true
                uri.allowEnglishComposing shouldBe false
                uri.allowOnlineAi shouldBe false
            }

            test("普通框允许；NO_PERSONALIZED_LEARNING 关闭联想") {
                val normal = InputProfile.normal()
                normal.allowEnglishComposing shouldBe true
                normal.allowOnlineAi shouldBe true
                val noLearn = InputProfile.of(0x00000001, 0x01000000)
                noLearn.predict shouldBe false
                noLearn.allowEnglishComposing shouldBe false
                noLearn.allowOnlineAi shouldBe true
            }
        }
    })

private suspend fun shouldThrowLlm(block: suspend () -> Unit) {
    var thrown: Throwable? = null
    try {
        block()
    } catch (t: Throwable) {
        thrown = t
    }
    thrown shouldNotBe null
    (thrown is LlmException) shouldBe true
}
