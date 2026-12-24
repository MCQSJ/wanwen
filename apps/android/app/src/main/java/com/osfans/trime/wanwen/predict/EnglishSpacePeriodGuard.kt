/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import com.osfans.trime.wanwen.WanwenSpec

/**
 * 英文智能空格：400ms 内双击空格把前一个空格替换成 `. `，并支持紧接一次退格撤回成空格。
 *
 * 纯状态机：光标前文本与时间由宿主传入，可在 JVM 上完整单测。
 * - 第二次空格必须紧跟在「ASCII 字母 / 数字 + 一个空格」之后；
 * - 替换后若下一次操作是退格且光标前确实是 `. `，撤回为单个空格；
 * - 任何其他输入、失焦或显式 [clear] 都清空状态。
 */
class EnglishSpacePeriodGuard(
    private val windowMs: Long = WanwenSpec.DOUBLE_SPACE_PERIOD_MS,
) {
    private var firstSpaceAt: Long = -1L
    private var undoReady: Boolean = false

    /**
     * 空格键按下。返回 `true` 表示这次应把前一个空格替换成 `. `。
     *
     * @param beforeCursor 当前光标前文本（至少末尾 2 个字符）
     * @param eligible 英文态且非密码 / URL / 邮箱 / 数字框
     */
    fun onSpace(
        nowMs: Long,
        beforeCursor: String,
        eligible: Boolean,
    ): Boolean {
        if (!eligible) {
            clear()
            return false
        }
        val doubleTap =
            firstSpaceAt >= 0L &&
                nowMs >= firstSpaceAt &&
                nowMs - firstSpaceAt in 0..windowMs &&
                endsWithAsciiAlnumSpace(beforeCursor)
        if (doubleTap) {
            firstSpaceAt = -1L
            undoReady = true
            return true
        }
        firstSpaceAt = nowMs
        undoReady = false
        return false
    }

    /** 点选英文候选词已自动补空格时挂起一次空格态，使紧接按一次空格即可转为 `. ` */
    fun armAfterAutoSpace(nowMs: Long) {
        firstSpaceAt = nowMs
        undoReady = false
    }

    /** 这次退格是否应当撤回刚生成的 `. `。 */
    fun canUndo(beforeCursor: String): Boolean = undoReady && beforeCursor.endsWith(". ")

    fun consumeUndo() {
        undoReady = false
        firstSpaceAt = -1L
    }

    fun clear() {
        firstSpaceAt = -1L
        undoReady = false
    }

    private fun endsWithAsciiAlnumSpace(text: String): Boolean {
        if (text.length < 2) return false
        if (text[text.length - 1] != ' ') return false
        val c = text[text.length - 2]
        return c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
    }
}
