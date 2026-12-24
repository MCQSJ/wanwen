/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 九键（T9）顶部组合串（preedit）拼音反显格式化器（纯 Kotlin，可直接 JVM 单测）。
 *
 * 优先级：
 * 1. 首选候选的引擎拼音 `comment`（必须与当前数字码一致，且在存在锁定音节时必须满足锁定前缀）；
 * 2. 左侧音节栏已锁定的多音节前缀 [lockedSyllables] + 余下数字本地解码；
 * 3. `T9Pinyin.decode` 本地最优切分（本地即时回显时即刻生效，不闪数字）；
 * 4. 无法解码的非法数字段优雅回退原样显示，绝不显示空白。
 */
object T9PreeditFormatter {
    fun format(
        rawPreedit: String,
        topCandidateComment: String? = null,
        lockedSyllable: String? = null,
    ): String = format(rawPreedit, topCandidateComment, listOfNotNull(lockedSyllable))

    fun format(
        rawPreedit: String,
        topCandidateComment: String? = null,
        lockedSyllables: List<String>,
    ): String {
        if (rawPreedit.isEmpty()) return ""
        val hasDigit = rawPreedit.any { it in '2'..'9' }
        val hasSep = rawPreedit.indexOf('\'') >= 0
        if (!hasDigit && !hasSep) return rawPreedit

        val firstCodeIdx =
            rawPreedit.indexOfFirst { it in '2'..'9' || it in 'a'..'z' || it in 'A'..'Z' || it == 'ü' || it == 'Ü' }
        if (firstCodeIdx < 0) return rawPreedit

        val prefix = rawPreedit.substring(0, firstCodeIdx)
        val tail = rawPreedit.substring(firstCodeIdx)
        val digitsOnly = toDigitsOnly(tail)
        if (digitsOnly.isEmpty()) return rawPreedit

        val normalizedLocked = lockedSyllables.map { it.lowercase().replace('ü', 'v') }.filter { it.isNotEmpty() }

        // 1. 优先用首选候选的引擎拼音 comment（与数字串码位对齐，且若有锁则必须匹配锁定前缀，防 ni hao 盖掉 mi gao）
        val commentSyllables = parsePinyinSyllables(topCandidateComment)
        if (commentSyllables.isNotEmpty()) {
            val normalizedComment = commentSyllables.map { it.lowercase().replace('ü', 'v') }
            val lockOk =
                normalizedLocked.isEmpty() ||
                    (normalizedComment.size >= normalizedLocked.size &&
                        normalizedLocked.indices.all { normalizedComment[it] == normalizedLocked[it] })
            val commentCode = T9Pinyin.codeOf(commentSyllables.joinToString("").replace('ü', 'v'))
            if (lockOk && commentCode.isNotEmpty() && digitsOnly.startsWith(commentCode)) {
                val headPinyin = commentSyllables.joinToString(" ")
                if (commentCode.length == digitsOnly.length) {
                    return prefix + headPinyin
                }
                val restDigits = digitsOnly.substring(commentCode.length)
                val restPinyin = decodeDigitsWithFallback(restDigits)
                return "$prefix$headPinyin $restPinyin"
            }
        }

        // 2. 左侧音节栏锁定了一个或多个音节时，固定已锁定音节串并解码余下数字
        if (normalizedLocked.isNotEmpty()) {
            val lockedCode = normalizedLocked.joinToString("") { T9Pinyin.codeOf(it) }
            if (lockedCode.isNotEmpty() && digitsOnly.startsWith(lockedCode)) {
                val headLocked = normalizedLocked.joinToString(" ")
                val restDigits = digitsOnly.substring(lockedCode.length)
                return if (restDigits.isEmpty()) {
                    prefix + headLocked
                } else {
                    "$prefix$headLocked'${decodeDigitsWithFallback(restDigits)}"
                }
            }
        }

        // 3. 回退本地 T9Pinyin 解码（混合串保留已锁拼音并把无数字尾串的撇号转为空格）
        if (!hasDigit) {
            return prefix + tail.trim('\'').replace('\'', ' ').trim()
        }
        return prefix + decodeTailPreservingSeparators(tail)
    }

    private fun toDigitsOnly(text: String): String =
        buildString(text.length) {
            for (raw in text) {
                val ch =
                    when (raw) {
                        in 'A'..'Z' -> raw.lowercaseChar()
                        'ü', 'Ü' -> 'v'
                        else -> raw
                    }
                when (ch) {
                    in '2'..'9' -> append(ch)
                    in 'a'..'z' -> append(T9Pinyin.codeOf(ch.toString()))
                }
            }
        }

    private fun decodeTailPreservingSeparators(tail: String): String {
        val out = StringBuilder(tail.length)
        var i = 0
        while (i < tail.length) {
            val ch = tail[i]
            if (ch in '2'..'9') {
                val start = i
                while (i < tail.length && tail[i] in '2'..'9') i++
                val seg = tail.substring(start, i)
                out.append(decodeDigitsWithFallback(seg))
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    private fun decodeDigitsWithFallback(digits: String): String {
        if (digits.isEmpty()) return ""
        return T9Pinyin.decode(digits) ?: digits
    }

    private fun parsePinyinSyllables(comment: String?): List<String> {
        val raw = comment?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val tokens = raw.split(' ', '\t', '\'', ',', '/', '|').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val result = ArrayList<String>(tokens.size)
        for (token in tokens) {
            val sb = StringBuilder(token.length)
            for (ch in token) {
                val mapped = stripPinyinTone(ch)
                if (mapped == '\u0000') {
                    // 包含非拼音字符（例如“数字”、中文注释等），整条 comment 放弃
                    return emptyList()
                }
                sb.append(mapped)
            }
            if (sb.isNotEmpty()) result += sb.toString()
        }
        return result
    }

    private fun stripPinyinTone(ch: Char): Char =
        when (ch) {
            in 'a'..'z' -> ch
            in 'A'..'Z' -> ch.lowercaseChar()
            'ā', 'á', 'ǎ', 'à', 'Ā', 'Á', 'Ǎ', 'À' -> 'a'
            'ē', 'é', 'ě', 'è', 'Ē', 'É', 'Ě', 'È' -> 'e'
            'ī', 'í', 'ǐ', 'ì', 'Ī', 'Í', 'Ǐ', 'Ì' -> 'i'
            'ō', 'ó', 'ǒ', 'ò', 'Ō', 'Ó', 'Ǒ', 'Ò' -> 'o'
            'ū', 'ú', 'ǔ', 'ù', 'Ū', 'Ú', 'Ǔ', 'Ù' -> 'u'
            'ü', 'ǖ', 'ǘ', 'ǚ', 'ǜ', 'Ü', 'Ǖ', 'Ǘ', 'Ǚ', 'Ǜ' -> 'ü'
            'ń', 'ň', 'ǹ', 'Ń', 'Ň', 'Ǹ' -> 'n'
            'ḿ', 'Ḿ' -> 'm'
            else -> '\u0000'
        }
}
