/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * `@` 邮箱后缀 / 网址后缀智能联想的纯规则源（零网络依赖、纯 Kotlin、JVM 单测直接断言）。
 *
 * - 刚输入 `@`：立即给出高频邮箱后缀（qq.com / 163.com / gmail.com / outlook.com / ...）；
 * - 继续输入前缀（`@g`、`@ou`、`@16`）：实时按前缀过滤；
 * - [Suggestion.insertText] 只含**尚未输入的剩余部分**，点击上屏不会重复 `@` 或已打前缀；
 * - 频次由宿主通过 [frequencyOf] / [onPicked] 注入（IME 里用 SharedPreferences 落盘），
 *   常用后缀自动排到前面；同频按内置顺序稳定排序；
 * - 网址：URI 输入态或 `www.` / `http` / 英文域名 `.` 之后给出 `.com` / `.cn` / `.org` / `.net`。
 */
class EmailDomainPredictionSource(
    private val frequencyOf: (String) -> Int = { 0 },
    private val onPicked: (String) -> Unit = {},
) {
    data class Suggestion(
        /** 候选栏展示的完整后缀（如 qq.com / gmail.com / .com） */
        val display: String,
        /** 点击后真正上屏的剩余片段（如 qq.com / mail.com / com） */
        val insertText: String,
        /** 本地频次键（邮箱用域名，网址用 url:.com） */
        val key: String,
    )

    /**
     * 根据光标前文本给出候选；不是邮箱 / 网址上下文时返回空表。
     *
     * @param textBeforeCursor 光标前文本（最多取末尾 128 字符即可）
     * @param limit 最多返回条数
     * @param urlMode 输入框是 URI 类型时为 true
     */
    fun suggest(
        textBeforeCursor: String,
        limit: Int = 8,
        urlMode: Boolean = false,
    ): List<Suggestion> {
        if (limit <= 0 || textBeforeCursor.isEmpty()) return emptyList()
        val tail = textBeforeCursor.takeLast(128)

        val at = tail.lastIndexOf('@')
        if (at >= 0) {
            val typed = tail.substring(at + 1)
            if (typed.length <= 32 && typed.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }) {
                val matched = rank(EMAIL_DOMAINS, typed, limit) { domain, typedLen ->
                    Suggestion(
                        display = domain,
                        insertText = domain.substring(typedLen),
                        key = domain,
                    )
                }
                if (matched.isNotEmpty() || typed.isEmpty()) return matched
            }
        }

        val token = tail.substringAfterLast(' ').substringAfterLast('\n').substringAfterLast('\t')
        val dot = token.lastIndexOf('.')
        if (dot <= 0) return emptyList()
        val after = token.substring(dot + 1)
        if (after.length > 5 || !after.all { it.isLetter() }) return emptyList()
        val host = token.substring(0, dot).substringAfterLast('/')
        if (host.isEmpty() || !host.all { it.isLetterOrDigit() || it == '-' || it == '.' }) return emptyList()
        val hasLetters = host.any { it.isLetter() }
        val explicitUrl = urlMode || tail.contains("www.", ignoreCase = true) || tail.contains("http", ignoreCase = true)
        if (!hasLetters && !explicitUrl) return emptyList()
        return rank(URL_TLDS, after, limit) { tld, typedLen ->
            Suggestion(
                display = ".$tld",
                insertText = tld.substring(typedLen),
                key = "url:.$tld",
            )
        }
    }

    /** 用户点了某条候选：记录频次（宿主落 SharedPreferences） */
    fun record(suggestion: Suggestion) {
        onPicked(suggestion.key)
    }

    private fun rank(
        values: List<String>,
        typed: String,
        limit: Int,
        build: (String, Int) -> Suggestion,
    ): List<Suggestion> {
        val rows =
            values.mapIndexedNotNull { index, value ->
                if (!value.startsWith(typed, ignoreCase = true)) return@mapIndexedNotNull null
                if (value.length <= typed.length) return@mapIndexedNotNull null
                val suggestion = build(value, typed.length)
                if (suggestion.insertText.isEmpty()) return@mapIndexedNotNull null
                index to suggestion
            }
        return rows
            .sortedWith(
                compareByDescending<Pair<Int, Suggestion>> { frequencyOf(it.second.key) }
                    .thenBy { it.first },
            )
            .take(limit)
            .map { it.second }
    }

    companion object {
        /** 内置高频邮箱后缀，按默认推荐顺序排列 */
        val EMAIL_DOMAINS: List<String> =
            listOf(
                "qq.com",
                "163.com",
                "gmail.com",
                "outlook.com",
                "icloud.com",
                "foxmail.com",
                "126.com",
                "sina.com",
            )

        /** 网址快捷后缀 */
        val URL_TLDS: List<String> = listOf("com", "cn", "org", "net")
    }
}
