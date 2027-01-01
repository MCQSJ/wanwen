/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private class FakeEditor(
    private var snapshot: CursorTextSnapshot? = null,
    private var before: String? = null,
    private var after: String? = null,
) : CursorSlideEditor {
    val selections = mutableListOf<Pair<Int, Int>>()
    val dpads = mutableListOf<Int>()

    override fun extractedText(): CursorTextSnapshot? = snapshot

    override fun textBeforeCursor(count: Int): CharSequence? = before

    override fun textAfterCursor(count: Int): CharSequence? = after

    override fun setSelection(
        start: Int,
        end: Int,
    ) {
        selections += start to end
        snapshot = snapshot?.copy(selectionStart = start, selectionEnd = end)
    }

    override fun sendDpad(direction: Int) {
        dpads += direction
        if (direction < 0) {
            before = before?.dropLast(1)
            after = (after ?: "") + "x"
        } else {
            after = after?.drop(1)
            before = "x" + (before ?: "")
        }
    }
}

class CursorSlideMoverTest :
    FunSpec({
        test("ExtractedText 开头左滑：返回 false，不 setSelection、不发 DPAD") {
            val ed = FakeEditor(CursorTextSnapshot("你好", 0, 0))
            CursorSlideMover.move(ed, -1) shouldBe false
            CursorSlideMover.move(ed, -3) shouldBe false
            ed.selections.size shouldBe 0
            ed.dpads.size shouldBe 0
        }

        test("ExtractedText 末尾右滑：返回 false，不 setSelection、不发 DPAD") {
            val ed = FakeEditor(CursorTextSnapshot("hello", 5, 5))
            CursorSlideMover.move(ed, 1) shouldBe false
            CursorSlideMover.move(ed, 2) shouldBe false
            ed.selections.size shouldBe 0
            ed.dpads.size shouldBe 0
        }

        test("ExtractedText 正常左右步进：setSelection(target,target) 并返回 true") {
            val ed = FakeEditor(CursorTextSnapshot("nihao", 2, 2))
            CursorSlideMover.move(ed, 1) shouldBe true
            ed.selections.last() shouldBe (3 to 3)
            CursorSlideMover.move(ed, -2) shouldBe true
            ed.selections.last() shouldBe (1 to 1)
            ed.dpads.size shouldBe 0
        }

        test("有选区时 delta<0 塌缩到 start、delta>0 塌缩到 end") {
            val left = FakeEditor(CursorTextSnapshot("abcdef", 1, 4))
            CursorSlideMover.move(left, -1) shouldBe true
            left.selections.last() shouldBe (1 to 1)
            val right = FakeEditor(CursorTextSnapshot("abcdef", 1, 4))
            CursorSlideMover.move(right, 1) shouldBe true
            right.selections.last() shouldBe (4 to 4)
            left.dpads.size shouldBe 0
            right.dpads.size shouldBe 0
        }

        test("emoji 代理对不劈半：右移跳过 low surrogate，左移跳过 high surrogate，绝不落中间") {
            // 下标：0=a 1=high 2=low 3=b；合法光标位 0,1,3,4，绝不到 2
            val text = "a\uD83D\uDE00b"
            val from1 = FakeEditor(CursorTextSnapshot(text, 1, 1))
            CursorSlideMover.move(from1, 1) shouldBe true
            from1.selections.last() shouldBe (3 to 3)
            val from3 = FakeEditor(CursorTextSnapshot(text, 3, 3))
            CursorSlideMover.move(from3, -1) shouldBe true
            from3.selections.last() shouldBe (1 to 1)
            // 再多步也绝不出现 2
            val from0 = FakeEditor(CursorTextSnapshot(text, 0, 0))
            repeat(4) { CursorSlideMover.move(from0, 1) }
            from0.selections.any { it.first == 2 || it.second == 2 } shouldBe false
            // 前移一位到代理对之前是合法边界 1
            val at0 = FakeEditor(CursorTextSnapshot(text, 0, 0))
            CursorSlideMover.move(at0, 1) shouldBe true
            at0.selections.last() shouldBe (1 to 1)
        }

        test("无 ExtractedText 兜底：对应方向有字符才发 DPAD，边界为空绝不发事件") {
            val leftOk = FakeEditor(snapshot = null, before = "好", after = "")
            CursorSlideMover.move(leftOk, -1) shouldBe true
            leftOk.dpads shouldBe listOf(-1)

            val leftEdge = FakeEditor(snapshot = null, before = null, after = "好")
            CursorSlideMover.move(leftEdge, -1) shouldBe false
            leftEdge.dpads shouldBe emptyList()

            val rightEdge = FakeEditor(snapshot = null, before = "好", after = "")
            CursorSlideMover.move(rightEdge, 1) shouldBe false
            rightEdge.dpads shouldBe emptyList()

            val rightNull = FakeEditor(snapshot = null, before = "", after = null)
            CursorSlideMover.move(rightNull, 1) shouldBe false
            rightNull.dpads shouldBe emptyList()

            val rightOk = FakeEditor(snapshot = null, before = "", after = "a")
            CursorSlideMover.move(rightOk, 1) shouldBe true
            rightOk.dpads shouldBe listOf(1)
            rightOk.selections.size shouldBe 0
        }
    })
