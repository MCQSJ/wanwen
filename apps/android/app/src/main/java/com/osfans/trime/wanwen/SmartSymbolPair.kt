/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 成对符号的智能补全规则（纯数据，JVM 单测直接断言）。
 *
 * 只处理**开符号**：光标后没有对应闭符号时，一次插入开+闭并把光标放到中间；
 * 光标后已经有闭符号时不重复补，只按普通符号插入，避免「（））」。
 *
 * 全角与半角分开：中文态用全角括号/引号，英文态用 ASCII。
 */
object SmartSymbolPair {
    private val pairs: Map<String, String> =
        mapOf(
            "（" to "）",
            "【" to "】",
            "《" to "》",
            "〈" to "〉",
            "「" to "」",
            "『" to "』",
            "〔" to "〕",
            "［" to "］",
            "｛" to "｝",
            "“" to "”",
            "‘" to "’",
            "(" to ")",
            "[" to "]",
            "{" to "}",
        )

    /** 开符号对应的闭符号；不是开符号返回 null */
    fun closingFor(open: String): String? = pairs[open]

    /**
     * 已是「一整对」的符号 token（来自符号面板的成对格）：返回 (开, 闭)。
     * 例如 `（）`、`「」`、`“”`、`""`、`''`、`【】`、`《》`、`()`、`[]`、`{}`。
     */
    fun splitPair(text: String): Pair<String, String>? {
        if (text.length != 2) return null
        val open = text.substring(0, 1)
        val close = text.substring(1)
        if (pairs[open] == close) return open to close
        if ((open == "\"" && close == "\"") || (open == "'" && close == "'")) return open to close
        return null
    }

    /** 是否需要走「补全 + 光标居中」：单个开符号或一整对符号 token */
    fun isPairedToken(text: String): Boolean = closingFor(text) != null || splitPair(text) != null

    /** 成对插入后光标应落的位置：before + 开符号长度；无选区信息返回 null */
    fun cursorAfterPair(
        beforeLength: Int,
        open: String,
    ): Int? = if (beforeLength < 0) null else beforeLength + open.length

    /**
     * 当前光标后是否要补闭符号。
     *
     * @param afterCursor 光标后紧邻的一个字符（没有则空串）
     */
    fun shouldPair(
        open: String,
        afterCursor: String,
    ): Boolean {
        val close = closingFor(open) ?: return false
        return afterCursor != close
    }
}
