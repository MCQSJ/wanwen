/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 候选栏的「剪贴板有新内容」提示。
 *
 * 语义（与主人要求一致）：
 * - 打开输入法时，剪贴板与上次见过的不一样 → 出现；
 * - 键盘打开期间剪贴板更新 → 出现；
 * - 同一条内容只提示一次；粘贴 / 忽略 / 关闭键盘后都不再重复；
 * - 密码框、应用声明不学习、剪贴板被系统标记为敏感 → 一次都不读、不显示；
 * - 有撤销内容时，撤销优先占候选栏，剪贴板排在其后（排序由服务层决定）。
 *
 * 本文件是纯策略，不碰 Android；读取剪贴板、持久化 [seenHash] 由服务层做，
 * 这样单测能直接覆盖「同一条不重复 / 敏感不读 / 太长不提示」。
 */
data class ClipboardSuggestion(
    val text: String,
    val hash: Int,
    val preview: String,
    val charCount: Int,
    val isOtp: Boolean = false,
) {
    val label: String get() = if (isOtp) "验证码" else "粘贴"
}

class ClipboardSuggestionPolicy(
    private val maxChars: Int = DEFAULT_MAX_CHARS,
    initialSeenHash: Int? = null,
) {
    /** 上次提示过 / 用户处理过的内容指纹；服务层负责持久化 */
    var seenHash: Int? = initialSeenHash
        private set

    /**
     * 判断当前剪贴板要不要提示。
     *
     * @param text 剪贴板文本（调用方只在非密码框读取）
     * @param sensitive 系统标记 `ClipDescription.EXTRA_IS_SENSITIVE`
     * @param passwordField 当前输入框是密码框
     * @param currentInput 当前编辑框已有文本（用于跳过「已经在了」的内容）
     */
    fun evaluate(
        text: String?,
        sensitive: Boolean,
        passwordField: Boolean,
        currentInput: String?,
        clipTimestampMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ClipboardSuggestion? {
        if (sensitive || passwordField) return null
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value.length > maxChars) return null
        if (currentInput?.contains(value) == true) return null
        // 旧剪贴板（超过 3 分钟）不再自动弹顶栏提示条；系统未返回有效时间戳时保持兼容
        if (!isFresh(clipTimestampMs, nowMs)) return null
        val hash = fingerprint(value)
        if (hash == seenHash) return null
        return ClipboardSuggestion(
            text = value,
            hash = hash,
            preview = preview(value),
            charCount = value.length,
            isOtp = isVerificationCode(value),
        )
    }

    /** 用户粘贴了 / 点了忽略 / 收起了键盘：同一条以后不再提示 */
    fun markSeen(suggestion: ClipboardSuggestion) {
        seenHash = suggestion.hash
    }

    /** 服务层从 SharedPreferences 恢复上次指纹 */
    fun restoreSeen(hash: Int?) {
        seenHash = hash
    }

    /** 清空记录（设置页「清空剪贴板提示」用） */
    fun clearSeen() {
        seenHash = null
    }

    companion object {
        /** 超过这个长度不提示：候选栏只放摘要，粘贴整篇长文不是「顺手」场景 */
        const val DEFAULT_MAX_CHARS = 4_000

        /** 预览最多显示几个字符（含省略号） */
        const val PREVIEW_CHARS = 12

        /** 压缩空白为单个空格的正则（复用到每次预览，不重复编译） */
        private val WHITESPACE_REGEX = Regex("\\s+")

        /** 剪贴板新鲜度窗口：3 分钟；超时的旧剪贴板不再自动弹顶栏提示条 */
        const val FRESH_WINDOW_MS = 180_000L

        /**
         * 新鲜度判断：`null` / ≤0 视为系统未返回有效时间戳 → 兼容放行；
         * 有效时间戳且距 now 超过 [FRESH_WINDOW_MS] → 过期（仍保留在历史面板里）。
         */
        fun isFresh(clipTimestampMs: Long?, nowMs: Long): Boolean {
            if (clipTimestampMs == null || clipTimestampMs <= 0L) return true
            if (nowMs <= clipTimestampMs) return true
            return nowMs - clipTimestampMs <= FRESH_WINDOW_MS
        }

        /** 4–8 位纯数字验证码 */
        private val OTP_REGEX = Regex("^\\d{4,8}$")

        fun isVerificationCode(text: String): Boolean = OTP_REGEX.matches(text.trim())

        /**
         * 稳定指纹：内容 + 长度。只用 `String.hashCode` 会碰撞，但这里不是安全用途，
         * 碰撞最多导致「少提示一次」，不会把内容发出去。
         */
        fun fingerprint(text: String): Int {
            var hash = 17
            for (ch in text) hash = hash * 31 + ch.code
            return hash * 31 + text.length
        }

        fun preview(text: String): String {
            val oneLine = text.replace(WHITESPACE_REGEX, " ").trim()
            if (oneLine.codePointCount(0, oneLine.length) <= PREVIEW_CHARS) return oneLine
            val endIndex = oneLine.offsetByCodePoints(0, PREVIEW_CHARS)
            return oneLine.substring(0, endIndex) + "…"
        }
    }
}
