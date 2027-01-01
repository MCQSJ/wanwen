/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * 剪贴板提示的状态机判据：新内容出现、同一条不重复、敏感/密码框不读、长文不提示。
 */
class ClipboardSuggestionPolicyTest :
    FunSpec({
        test("第一次出现：给出可粘贴摘要") {
            val policy = ClipboardSuggestionPolicy()
            val suggestion =
                policy.evaluate(
                    text = "  这是一段从别处复制来的文字  ",
                    sensitive = false,
                    passwordField = false,
                    currentInput = "",
                )
            suggestion shouldNotBe null
            suggestion!!.text shouldBe "这是一段从别处复制来的文字"
            suggestion.preview shouldBe "这是一段从别处复制来的文…"
            suggestion.label shouldBe "粘贴"
        }

        test("同一条只提示一次：markSeen 后再读同一内容不出现") {
            val policy = ClipboardSuggestionPolicy()
            val suggestion = policy.evaluate("人民", false, false, null)!!
            policy.markSeen(suggestion)
            policy.evaluate("人民", false, false, null).shouldBeNull()
        }

        test("内容变了会重新出现") {
            val policy = ClipboardSuggestionPolicy()
            policy.markSeen(policy.evaluate("人民", false, false, null)!!)
            policy.evaluate("政府", false, false, null) shouldNotBe null
        }

        test("敏感标记 / 密码框：一次都不提示") {
            ClipboardSuggestionPolicy().evaluate("秘密", true, false, null).shouldBeNull()
            ClipboardSuggestionPolicy().evaluate("秘密", false, true, null).shouldBeNull()
        }

        test("输入框里已经有这段文字：不重复提示") {
            ClipboardSuggestionPolicy().evaluate("人民", false, false, "中国人民万岁").shouldBeNull()
        }

        test("空内容 / 超长内容：不提示") {
            ClipboardSuggestionPolicy().evaluate("   ", false, false, null).shouldBeNull()
            ClipboardSuggestionPolicy(maxChars = 5).evaluate("123456", false, false, null).shouldBeNull()
        }

        test("预览压成一行，长文截断") {
            ClipboardSuggestionPolicy.preview("第一行\n第二行 很长很长很长很长") shouldBe "第一行 第二行 很长很长…"
            ClipboardSuggestionPolicy.preview("短") shouldBe "短"
        }

        test("清空记录后同一条可以再次提示") {
            val policy = ClipboardSuggestionPolicy()
            policy.markSeen(policy.evaluate("人民", false, false, null)!!)
            policy.clearSeen()
            policy.evaluate("人民", false, false, null) shouldNotBe null
        }

        test("恢复上次指纹：进程重启也不重复提示") {
            val first = ClipboardSuggestionPolicy()
            val suggestion = first.evaluate("人民", false, false, null)!!
            val restored = ClipboardSuggestionPolicy(initialSeenHash = suggestion.hash)
            restored.evaluate("人民", false, false, null).shouldBeNull()
        }

        test("剪贴板时间戳新鲜度：超过 3 分钟不再自动弹提示，边界与无效时间戳兼容放行") {
            val policy = ClipboardSuggestionPolicy()
            val now = 1_800_000_000_000L
            val window = ClipboardSuggestionPolicy.FRESH_WINDOW_MS
            window shouldBe 180_000L
            policy.evaluate("验证码", false, false, null, clipTimestampMs = now, nowMs = now) shouldNotBe null
            policy.evaluate("验证码", false, false, null, clipTimestampMs = now - window, nowMs = now) shouldNotBe null
            policy.evaluate("验证码", false, false, null, clipTimestampMs = now - window - 1, nowMs = now).shouldBeNull()
            // 系统未返回有效时间戳（null / 0）保持旧兼容行为
            policy.evaluate("验证码", false, false, null, clipTimestampMs = null, nowMs = now) shouldNotBe null
            policy.evaluate("其他验证码", false, false, null, clipTimestampMs = 0L, nowMs = now) shouldNotBe null
        }
    })
