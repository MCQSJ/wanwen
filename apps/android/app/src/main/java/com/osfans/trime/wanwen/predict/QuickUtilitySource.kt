/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** 快捷工具类型：日期 / 时间 / 四则运算结果 */
enum class QuickUtilityKind {
    DATE,
    TIME,
    CALC,
}

/**
 * 快捷工具结果。
 *
 * - [items]：日期两个格式 / 时间两个格式 / 计算结果一条；
 * - [expressionLength]：四则运算时，光标前要整体替换掉的算式（含末尾 `=`）字符数。
 */
data class QuickUtilityResult(
    val kind: QuickUtilityKind,
    val items: List<String>,
    val expressionLength: Int = 0,
)

/**
 * 轻量高频工具：`rq` 日期、`sj` 时间、四则算式 `=` 求值。
 *
 * 纯 Kotlin、零脚本执行：表达式只接受数字 + 小数点 + `+ - * / ( )` 和空白，
 * 自写递归下降解析器（先乘除后加减、支持括号与一元正负号）；非法字符、除零、
 * 非有限数、超长表达式一律返回 null，绝不干扰正常词排序。
 */
class QuickUtilitySource {
    fun evaluate(
        preedit: String,
        textBeforeCursor: String?,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): QuickUtilityResult? {
        // alpha76：rq / sj 与薄荷原生 shijian.lua 重复，已移除；只保留互补的四则运算后缀。
        if (!textBeforeCursor.isNullOrEmpty()) {
            return calculateTrailing(textBeforeCursor)
        }
        return null
    }

    private fun dateResult(
        nowMillis: Long,
        timeZone: TimeZone,
    ): QuickUtilityResult {
        val cal = Calendar.getInstance(timeZone, Locale.US).apply { timeInMillis = nowMillis }
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        val iso = String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
        return QuickUtilityResult(QuickUtilityKind.DATE, listOf(iso, "${y}年${m}月${d}日"))
    }

    private fun timeResult(
        nowMillis: Long,
        timeZone: TimeZone,
    ): QuickUtilityResult {
        val cal = Calendar.getInstance(timeZone, Locale.US).apply { timeInMillis = nowMillis }
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val s = cal.get(Calendar.SECOND)
        val hm = String.format(Locale.US, "%02d:%02d", h, m)
        val hms = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
        return QuickUtilityResult(QuickUtilityKind.TIME, listOf(hm, hms))
    }

    /** 从光标前文本尾部提取「... 数字与运算符组成的算式 =」并求值 */
    private fun calculateTrailing(raw: String): QuickUtilityResult? {
        var end = raw.length
        while (end > 0 && raw[end - 1].isWhitespace()) end--
        if (end == 0 || raw[end - 1] != '=') return null
        val eqIndex = end - 1
        var start = eqIndex
        while (start > 0 && isExpressionChar(raw[start - 1])) start--
        while (start < eqIndex && raw[start].isWhitespace()) start++
        if (start >= eqIndex) return null
        // 避免把英文单词 / 数字标识符后半段误当算式（中文等分隔字符不受限）
        if (start > 0 && (isAsciiIdentifierChar(raw[start - 1]) || raw[start - 1] == '=')) return null
        val expr = raw.substring(start, eqIndex).trim()
        if (expr.isEmpty() || expr.length > MAX_EXPR_CHARS) return null
        val value = ExpressionParser(expr).parse() ?: return null
        val formatted = formatResult(value) ?: return null
        return QuickUtilityResult(
            kind = QuickUtilityKind.CALC,
            items = listOf(formatted),
            expressionLength = end - start,
        )
    }

    private fun isExpressionChar(ch: Char): Boolean =
        ch in '0'..'9' || ch == '.' || ch == '+' || ch == '-' || ch == '*' || ch == '/' || ch == '(' || ch == ')' || ch.isWhitespace()

    private fun isAsciiIdentifierChar(ch: Char): Boolean =
        ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '_' || ch == '.'

    private fun formatResult(value: Double): String? {
        if (!value.isFinite() || kotlin.math.abs(value) >= 1e12) return null
        var out =
            BigDecimal.valueOf(value)
                .setScale(MAX_RESULT_SCALE, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString()
        if (out == "-0") out = "0"
        return if (out.length <= MAX_RESULT_CHARS) out else null
    }

    /** 递归下降四则运算解析器（只认数字 / 运算符 / 括号 / 空白） */
    private class ExpressionParser(
        private val source: String,
    ) {
        private var pos = 0

        fun parse(): Double? {
            val value = parseExpression() ?: return null
            skipSpaces()
            if (pos != source.length || !value.isFinite()) return null
            return value
        }

        private fun parseExpression(): Double? {
            var value = parseTerm() ?: return null
            while (true) {
                skipSpaces()
                val ch = peek() ?: break
                if (ch != '+' && ch != '-') break
                pos++
                val rhs = parseTerm() ?: return null
                value = if (ch == '+') value + rhs else value - rhs
                if (!value.isFinite()) return null
            }
            return value
        }

        private fun parseTerm(): Double? {
            var value = parseFactor() ?: return null
            while (true) {
                skipSpaces()
                val ch = peek() ?: break
                if (ch != '*' && ch != '/') break
                pos++
                val rhs = parseFactor() ?: return null
                if (ch == '/') {
                    if (rhs == 0.0) return null
                    value /= rhs
                } else {
                    value *= rhs
                }
                if (!value.isFinite()) return null
            }
            return value
        }

        private fun parseFactor(): Double? {
            skipSpaces()
            val ch = peek() ?: return null
            when (ch) {
                '+' -> {
                    pos++
                    return parseFactor()
                }
                '-' -> {
                    pos++
                    val v = parseFactor() ?: return null
                    return -v
                }
                '(' -> {
                    pos++
                    val v = parseExpression() ?: return null
                    skipSpaces()
                    if (peek() != ')') return null
                    pos++
                    return v
                }
                else -> return parseNumber()
            }
        }

        private fun parseNumber(): Double? {
            val start = pos
            var hasDigit = false
            while (peek()?.let { it in '0'..'9' } == true) {
                hasDigit = true
                pos++
            }
            if (peek() == '.') {
                pos++
                while (peek()?.let { it in '0'..'9' } == true) {
                    hasDigit = true
                    pos++
                }
            }
            if (!hasDigit) return null
            return source.substring(start, pos).toDoubleOrNull()?.takeIf { it.isFinite() }
        }

        private fun skipSpaces() {
            while (pos < source.length && source[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? = if (pos < source.length) source[pos] else null
    }

    companion object {
        const val MAX_EXPR_CHARS = 64
        private const val MAX_RESULT_SCALE = 6
        private const val MAX_RESULT_CHARS = 32
    }
}
