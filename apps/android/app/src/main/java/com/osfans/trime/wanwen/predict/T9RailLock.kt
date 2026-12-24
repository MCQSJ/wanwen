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
 * 九键左侧音节栏「混合字母表引擎级硬锁」纯逻辑。
 *
 * 用户在 `64426` 下点选 `mi` 再点选 `gao`：
 * - 配合 `wanwen_t9` 混合字母表（`a-z` + `2-9` + `'`），重建输入为 **`mi'426`** → **`mi'gao'`**，
 *   直接由 RIME 引擎硬剪枝，绝不会回吐 `ni hao`；
 * - 候选过滤与前缀校验保留作二次防护与旧帧兜底。
 */
object T9RailLock {
    /** 将混合片段（`a-z` / `2-9` / `ü`）转为纯九键数字串；遇到非法字符返回空串 */
    internal fun segmentToDigits(segment: String): String {
        if (segment.isEmpty()) return ""
        val sb = StringBuilder(segment.length)
        for (raw in segment) {
            val ch =
                when (raw) {
                    in 'A'..'Z' -> raw.lowercaseChar()
                    'ü', 'Ü' -> 'v'
                    else -> raw
                }
            when (ch) {
                in '2'..'9' -> sb.append(ch)
                in 'a'..'z' -> {
                    val code = T9Pinyin.codeOf(ch.toString())
                    if (code.isEmpty()) return ""
                    sb.append(code)
                }
                else -> return ""
            }
        }
        return sb.toString()
    }

    /**
     * 在 [digits]（支持纯数字 `64426` 或已含锁定拼音的混合串 `mi'426`）的当前段里锁定 [syllable]，
     * 返回引擎级硬锁后的混合输入串。
     *
     * 例：`digits="64426", syllable="mi"` → `digits="mi'426"`，锁前缀结束于索引 3；
     * `digits="mi'426", syllable="gao"` → `digits="mi'gao'"`，锁前缀结束于索引 7。
     * 若当前段不匹配该音节（不在 `syllablesFor` 里）返回 null。
     */
    fun inputWithLockedSyllable(
        digits: String,
        syllable: String,
    ): T9LockedInput? {
        if (digits.isEmpty() || syllable.isEmpty()) return null
        val normSyllable = syllable.lowercase().replace('ü', 'v')
        val sep = digits.lastIndexOf('\'')
        val head = if (sep >= 0) digits.substring(0, sep + 1) else ""
        val segment = if (sep >= 0) digits.substring(sep + 1) else digits
        if (segment.isEmpty()) return null
        val segDigits = segmentToDigits(segment)
        if (segDigits.isEmpty()) return null
        val allowed = T9Pinyin.syllablesFor(segDigits)
        if (normSyllable !in allowed) return null
        val locked = T9Pinyin.lock(segDigits, normSyllable) ?: return null
        val rebuilt = head + locked.syllable + "'" + locked.remainingDigits
        return T9LockedInput(rebuilt, head.length + locked.syllable.length + 1)
    }

    /** 将 comment 解析为规范化的拼音音节序列（ü 统一为 v）；遇到非拼音字符返回空列表 */
    fun commentSyllables(comment: String?): List<String> {
        val raw = comment?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val tokens = raw.split(' ', '\t', '\'', ',', '/', '|').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val result = ArrayList<String>(tokens.size)
        for (token in tokens) {
            val sb = StringBuilder(token.length)
            for (ch in token) {
                val mapped = stripPinyinTone(ch)
                if (mapped == '\u0000') return emptyList()
                sb.append(mapped)
            }
            if (sb.isNotEmpty()) result += sb.toString()
        }
        return result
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

    /** 将带声调拼音字母归一化为小写基础字母（ü 统一归一为 v，与 PinyinSyllables/T9Pinyin 对齐），非拼音字母返回 NUL */
    private fun stripPinyinTone(ch: Char): Char =
        when (ch) {
            in 'a'..'z' -> ch
            in 'A'..'Z' -> ch.lowercaseChar()
            'ā', 'á', 'ǎ', 'à', 'Ā', 'Á', 'Ǎ', 'À' -> 'a'
            'ē', 'é', 'ě', 'è', 'Ē', 'É', 'Ě', 'È' -> 'e'
            'ī', 'í', 'ǐ', 'ì', 'Ī', 'Í', 'Ǐ', 'Ì' -> 'i'
            'ō', 'ó', 'ǒ', 'ò', 'Ō', 'Ó', 'Ǒ', 'Ò' -> 'o'
            'ū', 'ú', 'ǔ', 'ù', 'Ū', 'Ú', 'Ǔ', 'Ù' -> 'u'
            'ü', 'ǖ', 'ǘ', 'ǚ', 'ǜ', 'Ü', 'Ǖ', 'Ǘ', 'Ǚ', 'Ǜ' -> 'v'
            'ń', 'ň', 'ǹ', 'Ń', 'Ň', 'Ǹ' -> 'n'
            'ḿ', 'Ḿ' -> 'm'
            else -> '\u0000'
        }

    /** 判断 [comment] 的音节序列是否完整匹配 [lockedSyllables] 前缀 */
    fun matchesLockedPrefix(
        comment: String?,
        lockedSyllables: List<String>,
    ): Boolean {
        if (lockedSyllables.isEmpty()) return true
        val normalized = lockedSyllables.map { it.lowercase().replace('ü', 'v') }
        val parsed = commentSyllables(comment)
        return parsed.size >= normalized.size && normalized.indices.all { parsed[it] == normalized[it] }
    }

    /**
     * 多音节前缀过滤候选：
     * - 优先返回完整匹配 [lockedSyllables] 前缀的候选；
     * - 若当前页无完整匹配，依次退回匹配最长有效前缀（例如先保住首音节 `mi`）；
     * - 若整批候选均无任何可解析拼音 comment，原样返回防误杀。
     */
    fun <T> filterByLockedSyllables(
        candidates: List<T>,
        lockedSyllables: List<String>,
        commentOf: (T) -> String,
    ): List<T> {
        if (lockedSyllables.isEmpty()) return candidates
        val normalized = lockedSyllables.map { it.lowercase().replace('ü', 'v') }.filter { it.isNotEmpty() }
        if (normalized.isEmpty()) return candidates
        val parsed = candidates.map { commentSyllables(commentOf(it)) }
        if (parsed.none { it.isNotEmpty() }) return candidates
        for (len in normalized.size downTo 1) {
            val matched =
                candidates.filterIndexed { idx, _ ->
                    val p = parsed[idx]
                    p.size >= len && (0 until len).all { p[it] == normalized[it] }
                }
            if (matched.isNotEmpty()) return matched
        }
        return candidates
    }

    /** 兼容单音节调用：委托给 [filterByLockedSyllables] */
    fun <T> filterByLockedSyllable(
        candidates: List<T>,
        lockedSyllable: String?,
        commentOf: (T) -> String,
    ): List<T> = filterByLockedSyllables(candidates, listOfNotNull(lockedSyllable), commentOf)

    /**
     * 九键 UI 展示用 comment 过滤：隐藏纯拼音注释（保留内部供 [filterByLockedSyllables] 和
     * [T9PreeditFormatter] 使用），仅保留功能注释（如 `"数字"` 或 `"[zhǔ jué]"`）。
     */
    fun uiCommentForT9(rawComment: String): String {
        val trimmed = rawComment.trim()
        if (trimmed.isEmpty()) return ""
        val tokens = trimmed.split(' ', '\t', '\'', ',', '/', '|').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return ""
        val allPinyin =
            tokens.all { token ->
                token.all { ch -> stripPinyinTone(ch) != '\u0000' }
            }
        return if (allPinyin) "" else trimmed
    }
}
