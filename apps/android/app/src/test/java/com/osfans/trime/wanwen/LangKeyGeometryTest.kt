/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue

class LangKeyGeometryTest :
    FunSpec({
        data class Box(
            val left: Float,
            val top: Float,
            val right: Float,
            val bottom: Float,
        ) {
            fun intersects(other: Box): Boolean =
                left < other.right && right > other.left && top < other.bottom && bottom > other.top

            fun inside(
                containerLeft: Float,
                containerTop: Float,
                containerRight: Float,
                containerBottom: Float,
            ): Boolean =
                left >= containerLeft - 1e-3f &&
                    top >= containerTop - 1e-3f &&
                    right <= containerRight + 1e-3f &&
                    bottom <= containerBottom + 1e-3f
        }

        val sizes =
            listOf(
                "42dp矮键" to (44f to 42f),
                "单手窄键" to (28f to 44f),
                "标准26键" to (44f to 49f),
                "九键宽键" to (96f to 49f),
                "横屏扁宽键" to (84f to 34f),
            )
        val ratios = listOf(1f, 0.5f, 0f)

        test("任意典型键帽尺寸与动画相位下中英两字零重叠且不越界") {
            for ((_, size) in sizes) {
                val (w, h) = size
                val left = 10f
                val top = 20f
                for (ratio in ratios) {
                    val layout = LangKeyGeometry.compute(left, top, w, h, ratio)
                    val zhBox =
                        Box(
                            layout.zhCx - layout.zhSizePx / 2f,
                            layout.zhCy - layout.zhSizePx / 2f,
                            layout.zhCx + layout.zhSizePx / 2f,
                            layout.zhCy + layout.zhSizePx / 2f,
                        )
                    val enBox =
                        Box(
                            layout.enCx - layout.enSizePx / 2f,
                            layout.enCy - layout.enSizePx / 2f,
                            layout.enCx + layout.enSizePx / 2f,
                            layout.enCy + layout.enSizePx / 2f,
                        )
                    zhBox.intersects(enBox).shouldBeFalse()
                    zhBox.inside(left, top, left + w, top + h).shouldBeTrue()
                    enBox.inside(left, top, left + w, top + h).shouldBeTrue()
                }
            }
        }

        test("中文态主字大于英辅字，英文态主字大于中辅字，且整体视觉重心居中不贴边") {
            for ((_, size) in sizes) {
                val (w, h) = size
                val left = 10f
                val top = 20f
                val zhActive = LangKeyGeometry.compute(left, top, w, h, zhActiveRatio = 1f)
                (zhActive.zhSizePx > zhActive.enSizePx).shouldBeTrue()

                val clusterLeft = zhActive.zhCx - zhActive.zhSizePx / 2f
                val clusterRight = zhActive.enCx + zhActive.enSizePx / 2f
                val clusterCenterX = (clusterLeft + clusterRight) / 2f
                val keyCenterX = left + w / 2f
                (kotlin.math.abs(clusterCenterX - keyCenterX) < 0.01f).shouldBeTrue()

                val clusterCenterY = (zhActive.zhCy + zhActive.enCy) / 2f
                val keyCenterY = top + h / 2f
                (kotlin.math.abs(clusterCenterY - keyCenterY) < 0.01f).shouldBeTrue()

                val enActive = LangKeyGeometry.compute(left, top, w, h, zhActiveRatio = 0f)
                (enActive.enSizePx > enActive.zhSizePx).shouldBeTrue()
            }
        }
    })
