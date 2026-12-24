/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 九键（T9）输入会话纯 Kotlin 状态机（零 Android 依赖）。
 *
 * 配合 `wanwen_t9` 混合字母表（`a-z` + `2-9` + `'`）作为单一真相源，支持：
 * - 多音节引擎级硬锁（`64426` → 锁 `mi` → `mi'426` → 锁 `gao` → `mi'gao'`）；
 * - 左侧音节栏三端对齐（优先高亮首选候选 `comment` 对应段位音节，与顶部 preedit 及候选 #1 一致）；
 * - 全锁态（以 `'` 结尾）左栏仍展示末段候选音节供改选（`mi'gao'` → `mi'hao'`），绝不退化回标点；
 * - 退格落在锁边界（如 `mi'gao'`）时自动解锁末级回数字（`mi'426`）并返回 [BackspaceResult.REFEED_UNLOCKED]；
 * - 与引擎 `getRawInput()` 同步并自动裁剪失效锁定项。
 */
class T9SessionState {
    enum class BackspaceResult {
        NONE,
        SINGLE_CHAR,
        REFEED_UNLOCKED,
    }

    data class LockedEntry(
        val syllable: String,
        val prefixEnd: Int,
    )

    private val _digits = StringBuilder()
    private val _lockedEntries = ArrayList<LockedEntry>()

    /** 送给 RIME 的混合输入串（未锁为 `2-9`，已锁音节为小写拼音，如 `mi'426` / `mi'gao'`） */
    val digits: String get() = _digits.toString()

    /** 将已锁拼音与数字统一还原为纯 `2-9` 数字串（供兜底数字候选行与校验使用） */
    val rawDigitsOnly: String
        get() =
            buildString(_digits.length) {
                for (raw in _digits) {
                    val ch = if (raw == 'ü') 'v' else raw
                    when (ch) {
                        in '2'..'9' -> append(ch)
                        in 'a'..'z' -> append(T9Pinyin.codeOf(ch.toString()))
                    }
                }
            }

    val isEmpty: Boolean get() = _digits.isEmpty()
    val isNotEmpty: Boolean get() = _digits.isNotEmpty()
    val lockedEntries: List<LockedEntry> get() = _lockedEntries.toList()
    val lockedSyllables: List<String> get() = _lockedEntries.map { it.syllable }

    fun reset() {
        _digits.setLength(0)
        _lockedEntries.clear()
    }

    fun appendDigit(digit: Int) {
        if (digit !in 2..9) return
        _digits.append(digit)
        pruneInvalidLocks()
    }

    fun appendSeparator(): Boolean {
        if (_digits.isEmpty() || _digits.last() == '\'') return false
        _digits.append('\'')
        pruneInvalidLocks()
        return true
    }

    /**
     * 退格一格：
     * - 若当前末尾恰好位于末级锁定项边界（如 `mi'gao'` 或 `mi'`），将末锁还原为数字串（`mi'426` / `64`）
     *   并保留前置锁，返回 [BackspaceResult.REFEED_UNLOCKED] 提示调用方重喂引擎；
     * - 否则仅删除最后一个字符并返回 [BackspaceResult.SINGLE_CHAR]。
     */
    fun backspace(): BackspaceResult {
        if (_digits.isEmpty()) return BackspaceResult.NONE
        val last = _lockedEntries.lastOrNull()
        if (last != null && last.prefixEnd == _digits.length && _digits.last() == '\'') {
            val segStart = if (last.prefixEnd >= 2) _digits.lastIndexOf('\'', last.prefixEnd - 2) + 1 else 0
            val code = T9Pinyin.codeOf(last.syllable.replace('ü', 'v'))
            if (code.isNotEmpty() && segStart in 0 until last.prefixEnd) {
                _digits.replace(segStart, last.prefixEnd, code)
                _lockedEntries.removeAt(_lockedEntries.lastIndex)
                pruneInvalidLocks()
                return BackspaceResult.REFEED_UNLOCKED
            }
        }
        _digits.setLength(_digits.length - 1)
        pruneInvalidLocks()
        return BackspaceResult.SINGLE_CHAR
    }

    /** 从引擎真实 `getRawInput()` 对齐混合输入串（保留 `a-z` / `2-9` / `'`）并裁剪失效锁 */
    fun syncFromRawInput(rawInput: String): Boolean {
        val clean =
            buildString(rawInput.length) {
                for (raw in rawInput) {
                    val ch =
                        when (raw) {
                            in 'A'..'Z' -> raw.lowercaseChar()
                            'ü', 'Ü' -> 'v'
                            else -> raw
                        }
                    if (ch in 'a'..'z' || ch in '2'..'9' || ch == '\'') append(ch)
                }
            }
        if (clean == _digits.toString()) return false
        _digits.setLength(0)
        _digits.append(clean)
        pruneInvalidLocks()
        return true
    }

    /**
     * 锁定当前段（或末尾已完成段）的音节 [syllable]：
     * - 若存在未锁定尾部数字（如 `64426` 或 `mi'426`），直接输出混合硬锁串（`mi'426` / `mi'gao'`）；
     * - 若以 `'` 结尾（如 `mi'gao'`）且用户点了末段替代音节（如 `hao`），
     *   就地替换末锁并保留前置锁（`mi'hao'` + `["mi", "hao"]`）。
     */
    fun lockSyllable(syllable: String): T9LockedInput? {
        if (_digits.isEmpty() || syllable.isEmpty()) return null
        val normSyllable = syllable.lowercase().replace('ü', 'v')
        val current = _digits.toString()
        if (current.endsWith("'")) {
            val withoutTrailing = current.dropLast(1)
            val prevSep = withoutTrailing.lastIndexOf('\'')
            val prevHead = if (prevSep >= 0) withoutTrailing.substring(0, prevSep + 1) else ""
            val lastSeg = if (prevSep >= 0) withoutTrailing.substring(prevSep + 1) else withoutTrailing
            val lastSegDigits = T9RailLock.segmentToDigits(lastSeg)
            if (lastSegDigits.isNotEmpty() && normSyllable in T9Pinyin.syllablesFor(lastSegDigits)) {
                val keptEntries = _lockedEntries.filter { it.prefixEnd <= prevHead.length }
                val locked = T9RailLock.inputWithLockedSyllable(prevHead + lastSegDigits, normSyllable) ?: return null
                _digits.setLength(0)
                _digits.append(locked.digits)
                _lockedEntries.clear()
                _lockedEntries.addAll(keptEntries)
                _lockedEntries += LockedEntry(normSyllable, locked.lockedPrefixEnd)
                pruneInvalidLocks()
                return locked
            }
            return null
        }
        val locked = T9RailLock.inputWithLockedSyllable(current, normSyllable) ?: return null
        _digits.setLength(0)
        _digits.append(locked.digits)
        _lockedEntries += LockedEntry(normSyllable, locked.lockedPrefixEnd)
        pruneInvalidLocks()
        return locked
    }

    /**
     * 左侧音节栏展示内容与高亮项：
     * - 全部锁定（以 `'` 结尾）时保持显示末段候选音节供改选，绝不回退标点；
     * - 存在未锁尾部数字段时，优先采用 [topCandidateComment] 对应段位音节（实现与顶部 preedit 及候选 #1 的三端对齐），
     *   仅在无匹配或注释违反已锁前缀时回退 `T9Pinyin.decode`。
     */
    fun railItems(
        punctuation: List<String>,
        topCandidateComment: String? = null,
    ): Pair<List<String>, String?> {
        val raw = _digits.toString()
        if (raw.isEmpty()) return punctuation to null
        if (raw.endsWith("'")) {
            val withoutTrailing = raw.dropLast(1)
            val lastSeg = withoutTrailing.substringAfterLast('\'')
            val lastSegDigits = T9RailLock.segmentToDigits(lastSeg)
            if (lastSegDigits.isNotEmpty()) {
                val items = T9Pinyin.syllablesFor(lastSegDigits).ifEmpty { listOf("…") }
                val lastLocked = _lockedEntries.lastOrNull()?.syllable?.takeIf { it in items }
                val normalizedLast = lastSeg.lowercase().replace('ü', 'v')
                val selected =
                    lastLocked
                        ?: normalizedLast.takeIf { it in items }
                        ?: T9Pinyin.decode(lastSegDigits)?.let { d -> items.firstOrNull { d.startsWith(it) } }
                return items to selected
            }
            return punctuation to null
        }
        val segment = raw.substringAfterLast('\'')
        val segDigits = T9RailLock.segmentToDigits(segment)
        if (segDigits.isEmpty()) return punctuation to null
        val items = T9Pinyin.syllablesFor(segDigits).ifEmpty { listOf("…") }
        val segIndex = raw.split('\'').dropLast(1).count { it.isNotEmpty() }
        val commentSylls = T9RailLock.commentSyllables(topCandidateComment)
        val locked = lockedSyllables
        val lockOk =
            locked.isEmpty() ||
                (commentSylls.size >= locked.size && locked.indices.all { commentSylls[it] == locked[it] })
        val alignedByTop =
            if (lockOk && segIndex < commentSylls.size) {
                commentSylls[segIndex].takeIf { it in items }
            } else {
                null
            }
        val orderedItems =
            if (alignedByTop != null && items.firstOrNull() != alignedByTop) {
                listOf(alignedByTop) + items.filter { it != alignedByTop }
            } else {
                items
            }
        val selected =
            alignedByTop
                ?: T9Pinyin.decode(segDigits)?.let { d -> items.firstOrNull { d.startsWith(it) } }
        return orderedItems to selected
    }

    /** 当 [digits] 与锁定项的音节/编码或边界不再一致时，裁掉失配的后缀锁定项 */
    private fun pruneInvalidLocks() {
        val cur = _digits.toString()
        val kept = ArrayList<LockedEntry>(_lockedEntries.size)
        var consumed = 0
        for (entry in _lockedEntries) {
            if (entry.prefixEnd > cur.length || entry.prefixEnd <= consumed) break
            if (cur[entry.prefixEnd - 1] != '\'') break
            val normSyllable = entry.syllable.lowercase().replace('ü', 'v')
            val expectedCode = T9Pinyin.codeOf(normSyllable)
            if (expectedCode.isEmpty()) break
            val segStart = if (entry.prefixEnd >= 2) cur.lastIndexOf('\'', entry.prefixEnd - 2) + 1 else 0
            if (segStart < consumed || segStart >= entry.prefixEnd - 1) break
            val body = cur.substring(segStart, entry.prefixEnd - 1)
            if (body != normSyllable && body != expectedCode) break
            kept += entry
            consumed = entry.prefixEnd
        }
        _lockedEntries.clear()
        _lockedEntries.addAll(kept)
    }
}
