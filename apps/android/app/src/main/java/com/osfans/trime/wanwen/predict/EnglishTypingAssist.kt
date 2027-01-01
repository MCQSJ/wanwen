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

    /** 英文联想 / 补全是否允许开启：输入框允许、App 功能开关开启（不再依赖手动切换纯字母开关） */
    fun assistAllowed(
        allowEnglishComposing: Boolean,
        englishSuggest: Boolean,
        rawMode: Boolean = false,
    ): Boolean = allowEnglishComposing && englishSuggest && !rawMode

    /** 微信式意图自适应：仅在用户主动点选英文候选进入英文词模式后，才启用自动大写与双击空格句号 */
    fun isWordAssistActive(
        wordModeActive: Boolean,
        featureEnabled: Boolean,
    ): Boolean = wordModeActive && featureEnabled

    /** App 层是否至少开启了一项英文辅助能力（全部关闭时键盘不再显示死胶囊） */
    fun anyAssistEnabled(
        englishSuggest: Boolean,
        englishAutoCap: Boolean,
        doubleSpacePeriod: Boolean,
    ): Boolean = englishSuggest || englishAutoCap || doubleSpacePeriod

    /** 微信式零开关交互已隐藏手动「智能 / 纯字母」轻胶囊 */
    fun shouldShowModePill(
        asciiMode: Boolean,
        allowEnglishComposing: Boolean,
        anyAssistEnabled: Boolean,
    ): Boolean = false

    /** 轻胶囊文案（兼容保留） */
    fun modePillLabel(rawMode: Boolean): String = if (rawMode) "纯字母" else "智能"
}
