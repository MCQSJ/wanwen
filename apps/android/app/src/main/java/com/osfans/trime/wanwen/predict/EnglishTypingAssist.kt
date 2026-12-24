/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 英文输入辅助纯逻辑（零 Android 依赖，可在 JVM 上完整单测）：
 * 1. 句首自动大写：输入框开头、换行后、或句末标点 + 空格后自动触发单次 Shift；
 * 2. 英文候选尾随空格后的智能标点贴合：点选英文候选自动补空格后，紧接输入 `, . ? ! : ; ) ]` 时吞掉前置多余空格。
 */
object EnglishTypingAssist {
    private val SENTENCE_END_CHARS = setOf('.', '!', '?', '。', '！', '？', '…')
    private val ATTACH_PUNCTUATION = setOf(",", ".", "?", "!", ":", ";", ")", "]")

    /**
     * 判断当前光标位置是否应自动切为单次大写（ShiftState.ONCE）。
     *
     * @param beforeCursor 光标前文本（建议取末尾 16 个字符即可）
     * @param eligible 英文态（非临时英文）、开启自动大写、且非密码 / 邮箱 / URL / 数字框
     */
    fun shouldAutoCap(
        beforeCursor: String,
        eligible: Boolean,
    ): Boolean {
        if (!eligible) return false
        if (beforeCursor.isEmpty()) return true
        val last = beforeCursor[beforeCursor.length - 1]
        if (last == '\n' || last == '\r') return true

        var i = beforeCursor.length - 1
        var trailingSpaces = 0
        while (i >= 0 && (beforeCursor[i] == ' ' || beforeCursor[i] == '\t')) {
            trailingSpaces++
            i--
        }
        // 全是空白（或刚换行后带了缩进空格）：视为句首
        if (i < 0) return true
        val prev = beforeCursor[i]
        if (prev == '\n' || prev == '\r') return true
        // 句末标点 + 至少一个空格（如 "Hello. " / "What?! "）
        return trailingSpaces > 0 && prev in SENTENCE_END_CHARS
    }

    /**
     * 点选英文候选词自动补空格后，紧接着输入紧贴标点时是否应先删掉 1 个前置空格。
     */
    fun shouldTrimAutoSpaceBefore(
        symbol: String,
        beforeCursor: String,
        autoSpacePending: Boolean,
    ): Boolean =
        autoSpacePending &&
            symbol in ATTACH_PUNCTUATION &&
            beforeCursor.endsWith(" ")
}
