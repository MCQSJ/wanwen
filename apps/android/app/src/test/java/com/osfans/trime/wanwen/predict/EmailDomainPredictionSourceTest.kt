/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class EmailDomainPredictionSourceTest :
    FunSpec({
        test("P1：@ 触发默认高频邮箱后缀，@g / @ou / @16 实时过滤且只补剩余部分") {
            val source = EmailDomainPredictionSource()
            val all = source.suggest("@")
            all.map { it.display } shouldContainExactly
                listOf("qq.com", "163.com", "gmail.com", "outlook.com", "icloud.com", "foxmail.com", "126.com", "sina.com")
            all.first().insertText shouldBe "qq.com"

            val g = source.suggest("me@g")
            g.map { it.display } shouldContainExactly listOf("gmail.com")
            g.first().insertText shouldBe "mail.com"

            val ou = source.suggest("me@ou")
            ou.map { it.display } shouldContainExactly listOf("outlook.com")
            ou.first().insertText shouldBe "tlook.com"

            val n16 = source.suggest("me@16")
            n16.map { it.display } shouldContainExactly listOf("163.com")
            n16.first().insertText shouldBe "3.com"
        }

        test("P1：点击后本地频次置顶；下次 @ 自动把常用后缀排最前") {
            val freq = mutableMapOf<String, Int>()
            val source = EmailDomainPredictionSource(
                frequencyOf = { freq[it] ?: 0 },
                onPicked = { key -> freq[key] = (freq[key] ?: 0) + 1 },
            )
            val outlook = source.suggest("me@ou").first()
            source.record(outlook)
            source.record(outlook)
            val next = source.suggest("me@")
            next.first().display shouldBe "outlook.com"
            next.first().insertText shouldBe "outlook.com"
        }

        test("P1：网址后缀 .com/.cn/.org/.net，点击只补剩余且不重复点号或前缀") {
            val source = EmailDomainPredictionSource()
            val url = source.suggest("www.", urlMode = true)
            url.map { it.display } shouldContainExactly listOf(".com", ".cn", ".org", ".net")
            url.first().insertText shouldBe "com"
            val partial = source.suggest("www.c", urlMode = true)
            partial.map { it.display } shouldContainExactly listOf(".com", ".cn")
            partial.first().insertText shouldBe "om"
            source.suggest("hello world").isEmpty() shouldBe true
            source.suggest("https://example.").first().display shouldBe ".com"
        }
    })
