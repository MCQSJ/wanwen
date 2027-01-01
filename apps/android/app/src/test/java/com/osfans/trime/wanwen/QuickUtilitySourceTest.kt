/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.util.Calendar
import java.util.TimeZone

/** alpha74 快捷工具：rq 日期 / sj 时间 / 四则运算安全求值 */
class QuickUtilitySourceTest :
    FunSpec({
        val source = QuickUtilitySource()
        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        val now =
            Calendar.getInstance(tz).apply {
                set(2026, Calendar.DECEMBER, 21, 2, 20, 35)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        test("alpha76 已移除重复的 rq / sj（交给薄荷原生 shijian.lua），只保留四则运算") {
            source.evaluate("rq", null, now, tz).shouldBeNull()
            source.evaluate("r q", null, now, tz).shouldBeNull()
            source.evaluate("sj", null, now, tz).shouldBeNull()
            source.evaluate(" S J ", null, now, tz).shouldBeNull()
        }

        test("普通组合串不触发快捷工具") {
            source.evaluate("nihao", "hello", now, tz).shouldBeNull()
            source.evaluate("", "hello", now, tz).shouldBeNull()
        }

        test("四则运算：基础与优先级、括号、小数、负数、空白") {
            fun calc(before: String): String? = source.evaluate("", before, now, tz)?.items?.firstOrNull()
            calc("128*3=") shouldBe "384"
            calc("(15+25)/4=") shouldBe "10"
            calc("2+3*4=") shouldBe "14"
            calc(" 1.5 * 2 =") shouldBe "3"
            calc("5-8=") shouldBe "-3"
            calc("-2*(3+4)=") shouldBe "-14"
            calc("1/3=") shouldBe "0.333333"
            val result = source.evaluate("", "你好 128*3=", now, tz)!!
            result.kind shouldBe QuickUtilityKind.CALC
            result.items shouldBe listOf("384")
            result.expressionLength shouldBe 6
            result.expressionLength shouldBeGreaterThan 0
        }

        test("非法 / 危险表达式一律不触发：除零、坏语法、字母、超长") {
            fun calc(before: String): QuickUtilityResult? = source.evaluate("", before, now, tz)
            calc("1/0=").shouldBeNull()
            calc("1+=").shouldBeNull()
            calc("(1+2=").shouldBeNull()
            calc("1=2=").shouldBeNull()
            calc("abc128*3=").shouldBeNull()
            calc("2**3=").shouldBeNull()
            calc("1+" + "1".repeat(80) + "=").shouldBeNull()
            calc("128*3").shouldBeNull()
        }
    })
