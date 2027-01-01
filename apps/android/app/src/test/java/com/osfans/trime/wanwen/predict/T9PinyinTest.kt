/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class T9PinyinTest :
    FunSpec({
        test("字母映射到九宫格数字") {
            T9Pinyin.codeOf("ni") shouldBe "64"
            T9Pinyin.codeOf("hao") shouldBe "426"
            T9Pinyin.codeOf("zhuang") shouldBe "948264"
            T9Pinyin.codeOf("ni1") shouldBe ""
        }

        test("常见九键数字串解成拼音") {
            T9Pinyin.decode("64") shouldBe "ni"
            T9Pinyin.decode("426") shouldBe "hao"
            T9Pinyin.decode("64426") shouldBe "nihao"
            T9Pinyin.decode("32") shouldBe "da"
            T9Pinyin.decode("53") shouldBe "le"
            T9Pinyin.decode("9426") shouldBe "xian"
            T9Pinyin.decode("7426") shouldBe "qian"
            T9Pinyin.decode("644")?.startsWith("ni") shouldBe true
            T9Pinyin.decode("6")?.length shouldBe 1
        }

        test("歧义音节列表：64 同时有 ni/mi，426 同时有 hao/gao/gan/han") {
            val s64 = T9Pinyin.syllablesFor("64")
            s64.take(2) shouldBe listOf("ni", "mi")
            val s426 = T9Pinyin.syllablesFor("426")
            s426.take(4) shouldBe listOf("hao", "gao", "gan", "han")
            T9Pinyin.syllablesFor("").isEmpty() shouldBe true
        }

        test("多字词数字串的歧义音节仍可取到开头音节") {
            T9Pinyin.syllablesFor("64426").take(2) shouldBe listOf("ni", "mi")
            val s4269464 = T9Pinyin.syllablesFor("4269464")
            (s4269464.take(4)) shouldBe listOf("hao", "gao", "gan", "han")
        }

        test("锁定音节后组合解码剩余数字") {
            val locked = T9Pinyin.lock("64426", "ni")!!
            locked.syllable shouldBe "ni"
            locked.remainingDigits shouldBe "426"
            (locked.syllable + (T9Pinyin.decode(locked.remainingDigits) ?: "")) shouldBe "nihao"
            val partial = T9Pinyin.lock("6", "ni")!!
            partial.remainingDigits shouldBe ""
            T9Pinyin.lock("77", "ni") shouldBe null
        }

        test("手动分词符与非法串") {
            T9Pinyin.decode("64'426") shouldBe "ni'hao"
            T9Pinyin.decode("64'") shouldBe null
            T9Pinyin.decode("77") shouldBe null
            T9Pinyin.decode("") shouldBe ""
        }
    })
