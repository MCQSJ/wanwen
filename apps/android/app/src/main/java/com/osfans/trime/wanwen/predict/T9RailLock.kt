/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/** 锁定后的输入串 + 锁前缀（到锁定音节的分隔符为止，用于退格校验） */
data class T9LockedInput(
    val digits: String,
    val lockedPrefixEnd: Int,
)

/**
 * 九键左侧音节栏「原生锁定」纯逻辑（alpha75）。
 *
 * 用户在 `64426` 下点选 `mi`：不是退化为本地静态单音节匹配，而是把锁定音节
 * `mi` 的数字码 `64` 放在分隔符前，后接剩余数字 `426`（得到 `64'426`），
 * 重新喂给原生 `wanwen_t9` 引擎解码；候选层再按引擎返回的拼音 comment
 * 过滤首音节，实现「精准锁定首音节 + 后续多路径继续解码」。
 */
object T9RailLock {
    /**
     * 在 [digits] 的当前数字段里锁定 [syllable]，返回重建后的整串输入。
     *
     * 例：`digits="64426", syllable="mi"` → `digits="64'426"`，锁前缀结束于索引 3。
     * 若数字段不匹配该音节（不在 `syllablesFor` 里）返回 null。
     */
    fun inputWithLockedSyllable(
        digits: String,
        syllable: String,
    ): T9LockedInput? {
        if (digits.isEmpty() || syllable.isEmpty()) return null
        val sep = digits.lastIndexOf('\'')
        val head = if (sep >= 0) digits.substring(0, sep + 1) else ""
        val segment = if (sep >= 0) digits.substring(sep + 1) else digits
        if (segment.isEmpty()) return null
        val allowed = T9Pinyin.syllablesFor(segment)
        if (syllable !in allowed) return null
        val locked = T9Pinyin.lock(segment, syllable) ?: return null
        val code = T9Pinyin.codeOf(locked.syllable)
        if (code.isEmpty()) return null
        val rebuilt = head + code + "'" + locked.remainingDigits
        return T9LockedInput(rebuilt, head.length + code.length + 1)
    }

    /** comment 的首音节（如 `mi gao` → `mi`）；空 comment 或无音节返回 null */
    fun firstCommentSyllable(comment: String?): String? {
        val raw = comment?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val token =
            raw.split(' ', '\t', '\'', ',', '/', '|')
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?: return null
        val sb = StringBuilder(token.length)
        for (ch in token) {
            val mapped = stripPinyinTone(ch)
            if (mapped != '\u0000') {
                sb.append(mapped)
            } else {
                break
            }
        }
        return sb.toString().takeIf { it.isNotEmpty() }
    }

    /** 将带声调拼音字母归一化为小写基础字母（保留 ü），非拼音字母返回 NUL */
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

    /**
     * 过滤候选：首音节 comment 与锁定音节不符的候选被隐藏。
     * 若没有一条候选带可解析 comment（表示引擎没给拼音提示），原样返回，绝不误杀。
     */
    fun <T> filterByLockedSyllable(
        candidates: List<T>,
        lockedSyllable: String?,
        commentOf: (T) -> String,
    ): List<T> {
        if (lockedSyllable.isNullOrEmpty()) return candidates
        val parsed = candidates.map { firstCommentSyllable(commentOf(it)) }
        if (parsed.none { it != null }) return candidates
        val matched = candidates.filterIndexed { index, _ -> parsed[index] == lockedSyllable }
        return if (matched.isNotEmpty()) matched else candidates
    }
}
