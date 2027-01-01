/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class KeyLayoutAuditTest :
    FunSpec({
        test("分屏窄屏回退合并双空格为单颗宽空格") {
            val boxes = KeyLayout.lettersSplit.placeBoxes(widthPx = 360f, heightPx = 220f, density = 1f)
            boxes.count { it.key.action == KeyAction.Space } shouldBe 1
            boxes.first { it.key.action == KeyAction.Space }.key.kind shouldBe KeyKind.LETTER
        }

        test("横屏分体宽屏保持双空格并保留长按语音且不重叠文字") {
            val boxes = KeyLayout.lettersSplit.placeBoxes(widthPx = 800f, heightPx = 220f, density = 1f)
            val spaces = boxes.filter { it.key.action == KeyAction.Space }
            spaces.size shouldBe 2
            spaces.all { it.key.kind == KeyKind.LETTER && it.key.mic && it.key.longPress == KeyAction.Voice && it.key.label.isEmpty() }.shouldBeTrue()
        }

        test("悬浮候选条高度足以容纳拼音行与候选胶囊，避免裁剪重叠") {
            (FloatingKeyboardSpec.CANDIDATE_BAR_HEIGHT_DP >= WanwenSpec.PREEDIT_LINE_DP + WanwenSpec.CANDIDATE_PILL_HEIGHT_DP).shouldBeTrue()
        }

        test("纯数字与数字密码禁止 ABC 逃逸回字母层，乱序密码提供重排按钮") {
            val numLocked = KeyLayout.numbersLayout(allowBackToLetters = false)
            numLocked.rows.flatMap { it.keys }.any { it.action == KeyAction.OpenLetters }.shouldBeFalse()

            val shuffledLocked = KeyLayout.shuffledNumbers(allowBackToLetters = false)
            shuffledLocked.rows.flatMap { it.keys }.any { it.action == KeyAction.OpenLetters }.shouldBeFalse()
            shuffledLocked.rows.flatMap { it.keys }.any { it.label == "重排" && it.action == KeyAction.OpenNumbers }.shouldBeTrue()

            KeyLayout.phoneNumbers.rows.flatMap { it.keys }.any { it.action == KeyAction.OpenLetters }.shouldBeFalse()
            KeyLayout.datetimeNumbers.rows.flatMap { it.keys }.any { it.action == KeyAction.OpenLetters }.shouldBeFalse()
        }

        test("邮箱与网址底排分别提供 @ 与 / 并支持长按 .com，安全密码键盘提示安全输入") {
            KeyLayout.lettersEmail.rows.last().keys.any { it.label == "@" }.shouldBeTrue()
            KeyLayout.lettersEmail.rows.last().keys.any { it.label == "." && it.corner == ".com" }.shouldBeTrue()
            KeyLayout.lettersUrl.rows.last().keys.any { it.label == "/" }.shouldBeTrue()
            KeyLayout.passwordLetters.rows.last().keys.any { it.action == KeyAction.Space && it.label == "安全输入" }.shouldBeTrue()
        }

        test("极端窄屏与大边距下任意布局均不超出左右边界") {
            val layouts = listOf(KeyLayout.letters, KeyLayout.lettersNumberRow, KeyLayout.passwordLetters, KeyLayout.numbers, KeyLayout.t9)
            val extreme = KbdGeometry(sideDp = 24f, gapHDp = 10f, gapVDp = 8f, radiusDp = 8f)
            for (w in listOf(280f, 300f)) {
                for (layout in layouts) {
                    val boxes = layout.placeBoxes(widthPx = w, heightPx = 220f, density = 1f, geometry = extreme)
                    boxes.all { it.left >= -0.5f && it.right <= w + 0.5f }.shouldBeTrue()
                }
            }
        }

        test("字母第三排 Shift 与 Backspace 贴齐边线并在内侧保留约 1.9 倍隔离空隙") {
            val boxes = KeyLayout.letters.placeBoxes(widthPx = 411f, heightPx = 220f, density = 1f)
            val q = boxes.first { it.key.label == "q" }
            val p = boxes.first { it.key.label == "p" }
            val shift = boxes.first { it.key.action == KeyAction.Shift }
            val z = boxes.first { it.key.label == "z" }
            val x = boxes.first { it.key.label == "x" }
            val m = boxes.first { it.key.label == "m" }
            val back = boxes.first { it.key.action == KeyAction.Backspace }
            kotlin.math.abs(shift.left - q.left).let { (it < 0.5f).shouldBeTrue() }
            kotlin.math.abs(back.right - p.right).let { (it < 0.5f).shouldBeTrue() }
            val normalGap = x.left - z.right
            val innerLeftGap = z.left - shift.right
            val innerRightGap = back.left - m.right
            (innerLeftGap > normalGap * 1.7f).shouldBeTrue()
            (innerRightGap > normalGap * 1.7f).shouldBeTrue()
            kotlin.math.abs(shift.width - back.width).let { (it < 0.5f).shouldBeTrue() }
            kotlin.math.abs(z.width - q.width).let { (it < 0.5f).shouldBeTrue() }
        }
    })
