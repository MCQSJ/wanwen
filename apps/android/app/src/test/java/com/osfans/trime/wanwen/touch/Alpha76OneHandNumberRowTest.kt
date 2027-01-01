/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import com.osfans.trime.wanwen.KeyLayout
import com.osfans.trime.wanwen.KbdGeometry
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class Alpha76OneHandNumberRowTest :
    FunSpec({
        test("单手几何：内容宽 84%、贴左 offset=0、贴右贴右边；操作条按钮落在留空侧") {
            val left = OneHandGeometry.frame(1000f, 800f, OneHandMode.LEFT, 1f)!!
            left.contentWidthPx shouldBe 840f
            left.offsetPx shouldBe 0f
            left.stripLeftPx shouldBe 840f
            left.containsSwitch(920f, left.switchCy) shouldBe true
            left.containsReset(920f, left.resetCy) shouldBe true
            val right = OneHandGeometry.frame(1000f, 800f, OneHandMode.RIGHT, 1f)!!
            right.offsetPx shouldBe 160f
            right.stripRightPx shouldBe 160f
            right.containsReset(80f, right.resetCy) shouldBe true
            OneHandGeometry.frame(1000f, 800f, OneHandMode.OFF, 1f) shouldBe null
        }

        test("26 键单手贴左/贴右：键框整体平移且不越出内容区，键数不变") {
            val full = KeyLayout.letters.placeBoxes(1000f, 320f, 1f, KbdGeometry(sideDp = 5f))
            val left = KeyLayout.letters.placeBoxes(1000f, 320f, 1f, KbdGeometry(sideDp = 5f, contentFraction = 0.84f, contentSide = 0))
            val right = KeyLayout.letters.placeBoxes(1000f, 320f, 1f, KbdGeometry(sideDp = 5f, contentFraction = 0.84f, contentSide = 1))
            left.size shouldBe full.size
            right.size shouldBe full.size
            (kotlin.math.abs(left.minOf { it.left } - 5f) < 0.01f) shouldBe true
            (kotlin.math.abs(right.minOf { it.left } - 165f) < 0.01f) shouldBe true
            // 贴右相对贴左整体平移 160px，所有键一致
            (left.zip(right).all { (a, b) -> kotlin.math.abs((b.left - a.left) - 160f) < 0.01f }) shouldBe true
            (left.maxOf { it.right } < 880f) shouldBe true
        }

        test("9 键单手贴右：整体平移同样生效") {
            val right = KeyLayout.t9.placeBoxes(1000f, 320f, 1f, KbdGeometry(sideDp = 5f, contentFraction = 0.84f, contentSide = 1))
            (kotlin.math.abs(right.minOf { it.left } - 165f) < 0.01f) shouldBe true
            (kotlin.math.abs(right.maxOf { it.right } - 995f) < 0.01f) shouldBe true
        }

        test("独立数字行：26 键多一行 1–0 共 10 键，总键数 +10，底部不越界") {
            KeyLayout.letters.rowCount shouldBe 4
            KeyLayout.lettersNumberRow.rowCount shouldBe 5
            KeyLayout.lettersNumberRow.rows[0].keys.size shouldBe 10
            KeyLayout.lettersNumberRow.rows[0].keys.map { it.label } shouldBe
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
            val boxes = KeyLayout.lettersNumberRow.placeBoxes(1000f, 380f, 1f, KbdGeometry(sideDp = 5f))
            boxes.size shouldBe KeyLayout.letters.placeBoxes(1000f, 380f, 1f, KbdGeometry(sideDp = 5f)).size + 10
            (boxes.maxOf { it.bottom } < 380f) shouldBe true
            val top = boxes.filter { it.top < 60f }.map { it.key.label }.filter { it.length == 1 && it[0] in '0'..'9' }
            top.size shouldBe 10
        }
    })
