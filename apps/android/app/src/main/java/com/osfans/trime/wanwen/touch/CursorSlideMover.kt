/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

/** 纯数据快照：编辑器文本 + 当前选区（UTF-16 下标）。 */
data class CursorTextSnapshot(
    val text: CharSequence,
    val selectionStart: Int,
    val selectionEnd: Int,
)

/**
 * 光标滑移最小编辑器接口（纯 Kotlin，不依赖 `android.*`，便于 JVM 单测）。
 *
 * `extractedText()` 返回 `null` 表示该输入框不提供 ExtractText，走前后字符兜底。
 */
interface CursorSlideEditor {
    fun extractedText(): CursorTextSnapshot?

    fun textBeforeCursor(count: Int): CharSequence?

    fun textAfterCursor(count: Int): CharSequence?

    fun setSelection(start: Int, end: Int)

    /** -1 = 左移一格（DPAD_LEFT），+1 = 右移一格（DPAD_RIGHT） */
    fun sendDpad(direction: Int)
}

/**
 * 空格横向滑移光标的硬夹紧算法（alpha73 P0）。
 *
 * 旧实现无条件发 `KEYCODE_DPAD_LEFT/RIGHT`：光标到边界后 EditText 不消费，系统
 * ViewRootImpl 会把 DPAD 变成焦点搜索，把焦点踢到 App 外部按钮上。
 * 这里改成分两条路径：
 * 1. 优先 `ExtractedText`：直接在文本内算目标，选区塌缩 / 代理对跳过 / 硬夹紧；
 *    到边界（target == current）返回 `false`，不调用 `setSelection`、绝不发 DPAD；
 * 2. 无 ExtractedText 时：只在对应方向确有字符时才发 DPAD；无字符直接 `false`，不发事件。
 */
object CursorSlideMover {
    fun move(
        editor: CursorSlideEditor,
        delta: Int,
    ): Boolean {
        if (delta == 0) return false
        val dir = if (delta < 0) -1 else 1
        val steps = kotlin.math.abs(delta)

        val extracted = editor.extractedText()
        if (extracted != null) {
            val text = extracted.text
            val start = extracted.selectionStart
            val end = extracted.selectionEnd
            if (start in 0..text.length && end in 0..text.length) {
                if (start != end) {
                    val target = if (dir < 0) minOf(start, end) else maxOf(start, end)
                    editor.setSelection(target, target)
                    return true
                }
                val target = advance(text, start, dir, steps)
                if (target == start) return false
                editor.setSelection(target, target)
                return true
            }
        }

        // 兜底：不返回 ExtractedText 的特殊输入框 / WebView。逐格确认确有字符才发 DPAD。
        var moved = false
        repeat(steps) {
            if (dir < 0) {
                val before = editor.textBeforeCursor(1)
                if (before.isNullOrEmpty()) return moved
                editor.sendDpad(-1)
            } else {
                val after = editor.textAfterCursor(1)
                if (after.isNullOrEmpty()) return moved
                editor.sendDpad(1)
            }
            moved = true
        }
        return moved
    }

    /** 无选区时按步进推进；遇到 UTF-16 代理对中间（会劈开 emoji）时整对跳过；硬夹紧 [0, len]。 */
    internal fun advance(
        text: CharSequence,
        start: Int,
        dir: Int,
        steps: Int,
    ): Int {
        val length = text.length
        var pos = start.coerceIn(0, length)
        repeat(steps) {
            var next = (pos + dir).coerceIn(0, length)
            if (next in 1 until length &&
                Character.isLowSurrogate(text[next]) &&
                Character.isHighSurrogate(text[next - 1])
            ) {
                next = (next + dir).coerceIn(0, length)
            }
            if (next == pos) return pos
            pos = next
        }
        return pos
    }
}
