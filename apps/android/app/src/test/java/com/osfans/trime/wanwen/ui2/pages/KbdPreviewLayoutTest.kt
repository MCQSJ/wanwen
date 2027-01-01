/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.ui2.WanwenTheme
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.math.abs

/**
 * 外观预览的几何：四行真实键位 + 尺寸公式。
 *
 * 这几条错了不会崩，只会「预览与真键盘对不上」——键距滑到 10 预览还挤成一团、
 * 高度滑到 56 画布不跟着长，都是看不出来的静默错误，所以逐条钉住。
 */
class KbdPreviewLayoutTest :
    FunSpec({
        fun nearly(
            actual: Float,
            expected: Float,
            tolerance: Float = 0.01f,
        ): Boolean = abs(actual - expected) <= tolerance

        test("四行键位：10 / 9 / 9 / 7，合计 35 枚") {
            KbdPreviewLayout.rows.map { it.size } shouldBe listOf(10, 9, 9, 7)
            KbdPreviewLayout.rows.sumOf { it.size } shouldBe 35
            KbdPreviewLayout.rows.size shouldBe KbdPreviewMetrics.ROWS
        }

        test("键位文字与图标：字母行纯文字，功能键用真键盘那几枚矢量") {
            KbdPreviewLayout.rows[0].map { it.label } shouldBe "QWERTYUIOP".map { it.toString() }
            KbdPreviewLayout.rows[1].map { it.label } shouldBe "ASDFGHJKL".map { it.toString() }
            val third = KbdPreviewLayout.rows[2]
            third.size shouldBe 9
            (third.first().icon != 0) shouldBe true
            (third.last().icon != 0) shouldBe true
            third.subList(1, 8).map { it.label } shouldBe "ZXCVBNM".map { it.toString() }
            val bottom = KbdPreviewLayout.rows[3]
            bottom.count { it.threeLetters } shouldBe 1
            bottom.count { it.label.isEmpty() && it.icon == 0 } shouldBe 1
        }

        test("底排空格最宽、回车第二宽（余量归回车）") {
            val boxes = KbdPreviewLayout.place(331f, 13.1f, 19.7f, 28.9f, 128.6f, 31.5f)
            val bottom = boxes.filter { it.top > boxes.last().top - 0.01f }
            bottom.size shouldBe 7
            val space = bottom.first { it.key.threeLetters }
            val enter = bottom.last()
            bottom.forEach { box ->
                if (box !== space) (space.width > box.width) shouldBe true
                if (box !== space && box !== enter) (enter.width >= box.width) shouldBe true
            }
        }

        test("任何宽度 / 留白 / 键距都不横向溢出") {
            // 按 2.625 密度把 dp 折算成 px：页面内宽 280–520dp 覆盖小屏到平板
            val density = 2.625f
            var checked = 0
            for (widthDp in listOf(280f, 331f, 380f, 520f)) {
                for (sideDp in listOf(4f, 5f, 12f)) {
                    for (gapDp in listOf(4f, 7.5f, 10f)) {
                        val width = widthDp * density
                        val side = sideDp * density
                        val boxes =
                            KbdPreviewLayout.place(
                                width = width,
                                side = side,
                                gapH = gapDp * density,
                                gapV = WanwenSpec.KEY_GAP_V_DP * density,
                                keyHeight = WanwenSpec.KEYBOARD_HEIGHT_DEFAULT_DP * density,
                                top = WanwenTheme.S3 * density,
                            )
                        boxes.size shouldBe 35
                        boxes.forEach { box ->
                            (box.left >= side - 0.01f) shouldBe true
                            (box.left + box.width <= width - side + 0.01f) shouldBe true
                            (box.width > 0f) shouldBe true
                        }
                        checked++
                    }
                }
            }
            checked shouldBe 36
        }

        test("窄到放不下时返回空列表，而不是画到卡片外") {
            // 280px 画布 + 26.25px 键距：10 列的 9 条缝已经把宽度吃光
            KbdPreviewLayout.place(280f, 31.5f, 26.25f, 28.875f, 128.6f, 31.5f) shouldBe emptyList()
            // 键高为 0 也不画
            KbdPreviewLayout.place(869f, 13.1f, 19.7f, 28.875f, 0f, 31.5f) shouldBe emptyList()
        }

        test("第二行九键居中；每行键高一致（键高就是设置值）") {
            val keyHeight = 128.6f
            val boxes = KbdPreviewLayout.place(331f, 13.1f, 19.7f, 28.9f, keyHeight, 31.5f)
            boxes.forEach { nearly(it.height, keyHeight) shouldBe true }
            val rows = boxes.groupBy { it.top }
            rows.size shouldBe 4
            val second = rows.toSortedMap().values.toList()[1]
            val leftGap = second.first().left - 13.1f
            val rightGap = 331f - 13.1f - (second.last().left + second.last().width)
            nearly(leftGap, rightGap, 0.5f) shouldBe true
        }

        test("画布高度 = 4 行键高 + 3 条垂直键距 + 底部区域 + 上下 12") {
            // 默认：键高 49 / 垂直键距 11 / 底部区域 13 → 4*49 + 3*11 + 13 + 24 = 266.0
            KbdPreviewMetrics.PAD_V_DP shouldBe 12
            nearly(
                KbdPreviewMetrics.heightDp(
                    keyHeightDp = WanwenSpec.KEYBOARD_HEIGHT_DEFAULT_DP.toFloat(),
                    gapVDp = WanwenSpec.KEY_GAP_V_DP,
                    bottomAreaDp = WanwenSpec.BOTTOM_AREA_DEFAULT_DP.toFloat(),
                ),
                266.0f,
            ) shouldBe true
            // 滑到最高键高、底部区域清零
            nearly(KbdPreviewMetrics.heightDp(56f, 11f, 0f), 4 * 56f + 3 * 11f + 24f) shouldBe true
            // 滑到最低键高、底部区域最大
            nearly(KbdPreviewMetrics.heightDp(44f, 11f, 48f), 4 * 44f + 3 * 11f + 48f + 24f) shouldBe true
            // 每个入参都真的进公式：单调增
            (KbdPreviewMetrics.heightDp(50f, 11f, 13f) > KbdPreviewMetrics.heightDp(49f, 11f, 13f)) shouldBe true
            (KbdPreviewMetrics.heightDp(49f, 12f, 13f) > KbdPreviewMetrics.heightDp(49f, 11f, 13f)) shouldBe true
            (KbdPreviewMetrics.heightDp(49f, 11f, 14f) > KbdPreviewMetrics.heightDp(49f, 11f, 13f)) shouldBe true
        }

        test("键距变大 → 单键变窄（预览要跟着设置变，不是画死的）") {
            val tight = KbdPreviewLayout.place(331f, 13.1f, 4f * 2.625f, 28.875f, 128.6f, 31.5f)
            val loose = KbdPreviewLayout.place(331f, 13.1f, 10f * 2.625f, 28.875f, 128.6f, 31.5f)
            (tight.first().width > loose.first().width) shouldBe true
        }
    })
