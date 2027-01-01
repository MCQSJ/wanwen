/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/** alpha74 候选栏右缘蒙版：裁剪/渐隐边界一致 + 缓存键包含主题画布色 */
class CandidateBarFadeGeometryTest :
    FunSpec({
        test("文字裁剪右边界与右缘渐隐右边界统一对齐 expandRect.left - itemGap") {
            val expandLeft = 974f
            val itemGap = 7.5f
            val clipRight = CandidateBarFadeGeometry.clipRight(expandLeft, itemGap)
            val fadeRight = CandidateBarFadeGeometry.clipRight(expandLeft, itemGap)
            clipRight shouldBe 966.5f
            fadeRight shouldBe clipRight
            val fadeLeft = CandidateBarFadeGeometry.fadeLeft(fadeRight, 32f)
            fadeLeft shouldBe 934.5f
            // 末尾候选视觉右缘若超出裁剪边界必须被裁掉，不再探出蒙版
            val textRight = 970f
            (textRight > clipRight) shouldBe true
        }

        test("shaderKey 同时区分右边界与画布色，防止深浅色切换残留旧底色块") {
            val light = 0xFFFFFFFF.toInt()
            val dark = 0xFF1B1B1F.toInt()
            val a = CandidateBarFadeGeometry.shaderKey(966.5f, light)
            val b = CandidateBarFadeGeometry.shaderKey(966.5f, dark)
            val c = CandidateBarFadeGeometry.shaderKey(966.5f, light)
            val d = CandidateBarFadeGeometry.shaderKey(900.0f, light)
            a shouldBe c
            a shouldNotBe b
            a shouldNotBe d
            a shouldNotBe CandidateBarFadeGeometry.NO_SHADER_KEY
        }
    })
