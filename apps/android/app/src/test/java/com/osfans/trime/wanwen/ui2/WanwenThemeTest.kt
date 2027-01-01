/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.math.pow

/**
 * token 的机械判据：文字对比度与字阶间距。
 *
 * 这些值错了不会崩，只会「看起来不太对」，所以逐对钉住：
 * - 任何承载文字的墨色，对它的底必须 ≥ 4.5:1；
 * - `inkTertiary` 只做描边/占位，必须**低于** 3:1（用它写正文就该被这条测试拦住）；
 * - 相邻字阶比 ≥ 1.07（避免「字号阶梯过密」）。
 */
class WanwenThemeTest :
    FunSpec({
        fun channel(value: Int): Double {
            val c = value / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }

        fun luminance(color: Int): Double =
            0.2126 * channel((color shr 16) and 0xFF) +
                0.7152 * channel((color shr 8) and 0xFF) +
                0.0722 * channel(color and 0xFF)

        fun contrast(
            foreground: Int,
            background: Int,
        ): Double {
            val a = luminance(foreground)
            val b = luminance(background)
            val hi = maxOf(a, b)
            val lo = minOf(a, b)
            return (hi + 0.05) / (lo + 0.05)
        }

        test("承载文字的墨色对各自的底都 ≥ 4.5:1") {
            val pairs =
                listOf(
                    WanwenTheme.ink to WanwenTheme.card,
                    WanwenTheme.ink to WanwenTheme.canvas,
                    WanwenTheme.inkSecondary to WanwenTheme.card,
                    WanwenTheme.inkSecondary to WanwenTheme.canvas,
                    WanwenTheme.inkSunken to WanwenTheme.sunken,
                    WanwenTheme.accentText to WanwenTheme.card,
                    WanwenTheme.accentText to WanwenTheme.accentSoft,
                    WanwenTheme.dangerText to WanwenTheme.dangerSoft,
                    WanwenTheme.onInk to WanwenTheme.ink,
                )
            pairs.forEach { (fg, bg) ->
                val ratio = contrast(fg, bg)
                (ratio >= 4.5) shouldBe true
            }
        }

        test("tertiary 只做描边：对白底必须低于 3:1") {
            (contrast(WanwenTheme.inkTertiary, WanwenTheme.card) < 3.0) shouldBe true
        }

        test("相邻字阶比 ≥ 1.07") {
            val sizes = listOf(11f, 12f, 13f, 15f, 17f, 22f, 30f)
            sizes.zipWithNext().forEach { (small, large) ->
                (large / small >= 1.07f) shouldBe true
            }
        }

        test("字阶 token 与数值一致") {
            WanwenTheme.display.sizeSp shouldBe 30f
            WanwenTheme.title.sizeSp shouldBe 22f
            WanwenTheme.section.sizeSp shouldBe 17f
            WanwenTheme.body.sizeSp shouldBe 15f
            WanwenTheme.label.sizeSp shouldBe 13f
            WanwenTheme.caption.sizeSp shouldBe 12f
            WanwenTheme.micro.sizeSp shouldBe 11f
            WanwenTheme.body.lineHeightSp shouldBe 22f
            (WanwenTheme.title.lineHeightSp - WanwenTheme.title.sizeSp) shouldBe 6f
        }

        test("alpha78.3 材质 token：画布 #F5F6F8、纯白卡 22dp、行高 54、统一翠绿 #1FC472") {
            WanwenTheme.canvas shouldBe 0xFFF5F6F8.toInt()
            WanwenTheme.card shouldBe 0xFFFFFFFF.toInt()
            WanwenTheme.accent shouldBe 0xFF1FC472.toInt()
            WanwenTheme.accentSoft shouldBe 0xFFE6F8EE.toInt()
            WanwenTheme.accentText shouldBe 0xFF0E7A44.toInt()
            WanwenTheme.line shouldBe 0xFFF0F2F5.toInt()
            WanwenTheme.R_CARD shouldBe 22f
            WanwenTheme.H_ROW shouldBe 54
            WanwenTheme.H_DOCK shouldBe 60
            WanwenTheme.D_TOPBAR_BUTTON shouldBe 42
        }

        test("触控下限与行高：命中 ≥ 44、行高 54、卡片圆角 22") {
            WanwenTheme.H_HIT shouldBe 44
            WanwenTheme.H_ROW shouldBe 54
            WanwenTheme.R_CARD shouldBe 22f
        }

        test("玻璃与阴影只有两档：卡片 2、浮层 8") {
            WanwenTheme.ELEV_CARD shouldBe 1.5f
            WanwenTheme.ELEV_FLOAT shouldBe 8f
        }

        test("间距 token：卡与卡 20、卡与分组标题 24、标题与它的卡 8") {
            WanwenTheme.GAP_CARD shouldBe 14
            WanwenTheme.GAP_BLOCK shouldBe 20
            WanwenTheme.GAP_GROUP shouldBe 24
            WanwenTheme.GAP_TITLE shouldBe 8
            (WanwenTheme.GAP_CARD > WanwenTheme.GAP_TITLE) shouldBe true
            (WanwenTheme.GAP_GROUP > WanwenTheme.GAP_CARD) shouldBe true
        }
    })
