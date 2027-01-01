/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import java.io.BufferedReader

/**
 * 本机学到的符号作为 v2 来源：`你好 → ！` 这种用户自己点过的收尾，比静态规则更贴身。
 *
 * 只给符号、最多两条；原始分按次数排名，次数相同由 store 的稳定排序决定。
 */
class LearnedSymbolPredictionSource(
    private val store: LocalBigramStore,
) : SmartPredictionSource {
    override val id: String = ID
    override val weight: Double = 1.35
    override val maxCandidates: Int = 2
    override val useAbsoluteScore: Boolean = true

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev = context.normalizedLast ?: return emptyList()
        val items = store.topSymbolsScored(prev, minOf(limit, maxCandidates))
        return items.map { item ->
            RankedPrediction(item.text, id, PredictionKind.SYMBOL, item.confidence)
        }
    }

    companion object {
        const val ID = "learned-symbol"
    }
}

/**
 * 静态符号规则作为 v2 来源：冷启动时「你好 → ！/，」也有内容，零延迟、可单测。
 *
 * 原始分按规则顺序递减；规则本身在 [SymbolRules]，这里不重复写表。
 */
class RuleSymbolPredictionSource : SmartPredictionSource {
    override val id: String = ID
    override val weight: Double = 1.20
    override val maxCandidates: Int = 2

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev = context.normalizedLast ?: return emptyList()
        val symbols = SymbolRules.predict(prev, minOf(limit, maxCandidates))
        val defer = SymbolRules.isContinuationWord(prev)
        return symbols.mapIndexed { index, text ->
            RankedPrediction(
                text = text,
                sourceId = id,
                kind = PredictionKind.SYMBOL,
                rawScore = (symbols.size - index).toDouble(),
                deferAfterWord = defer,
            )
        }
    }

    companion object {
        const val ID = "rule-symbol"
    }
}

/**
 * Qwen3.5-9B-Base 实测标点续写先验（随包 `shared/predict/punct-probs.tsv`）。
 *
 * 定位：补充 [SymbolRules] 未覆盖的高频长尾词（如 `然而`、`事实上`、`与此同时`、`为什么呢`、`问题`、`要求`）。
 * 仅在 [SymbolRules.predict] 为空时生效，避免重复或覆盖人工精调规则；并双重守护
 * [SymbolRules.isContinuationWord]，常续写词一律 `deferAfterWord = true` 不抢占第 0 格。
 */
class PunctProbsPredictionSource private constructor(
    private val table: Map<String, Entry>,
) : SmartPredictionSource {
    data class Entry(
        val symbols: List<String>,
        val deferAfterWord: Boolean,
    )

    override val id: String = ID
    override val weight: Double = 1.12
    override val maxCandidates: Int = 2

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev = context.normalizedLast ?: return emptyList()
        if (SymbolRules.predict(prev, 1).isNotEmpty()) return emptyList()
        val entry = table[prev] ?: return emptyList()
        val defer = entry.deferAfterWord || SymbolRules.isContinuationWord(prev)
        val cap = minOf(limit, maxCandidates, entry.symbols.size)
        return entry.symbols.take(cap).mapIndexed { index, text ->
            RankedPrediction(
                text = text,
                sourceId = id,
                kind = PredictionKind.SYMBOL,
                rawScore = (cap - index).toDouble(),
                deferAfterWord = defer,
            )
        }
    }

    val size: Int get() = table.size

    companion object {
        const val ID = "qwen-punct-probs"
        const val ASSET_PATH = "shared/predict/punct-probs.tsv"

        fun empty(): PunctProbsPredictionSource = PunctProbsPredictionSource(emptyMap())

        /** 读 `词<TAB>标点1[ 标点2]<TAB>defer(0|1)`；容忍注释、空行、坏行 */
        fun load(reader: BufferedReader): PunctProbsPredictionSource {
            val table = HashMap<String, Entry>(4096)
            reader.forEachLine { raw ->
                val line = raw.trim('\r', '\n')
                if (line.isBlank() || line.startsWith("#")) return@forEachLine
                val parts = line.split('\t')
                if (parts.size < 3) return@forEachLine
                val word = normalizeWord(parts[0]) ?: return@forEachLine
                val marks =
                    parts[1]
                        .split(' ')
                        .map { it.trim() }
                        .filter { SymbolRules.isSymbol(it) }
                        .distinct()
                        .take(SymbolRules.MAX_SYMBOLS)
                if (marks.isEmpty()) return@forEachLine
                val defer = parts[2].trim() != "0"
                table[word] = Entry(symbols = marks, deferAfterWord = defer)
            }
            return PunctProbsPredictionSource(table)
        }
    }
}

/** 本机三元组（`前两词 → 下一词`）作为 v2 来源：上下文更具体，权重高于普通词对 */
class LearnedTrigramPredictionSource(
    private val store: LocalBigramStore,
) : SmartPredictionSource {
    override val id: String = ID
    override val weight: Double = 1.45
    override val maxCandidates: Int = 3
    override val useAbsoluteScore: Boolean = true

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev2 = context.normalizedLast ?: return emptyList()
        val prev1 = context.previousTokens.lastOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val items = store.topNextTrigramScored(prev1, prev2, minOf(limit, maxCandidates))
        return items.map { item ->
            RankedPrediction(item.text, id, kindOf(item.text), item.confidence)
        }
    }

    companion object {
        const val ID = "learned-trigram"
    }
}

/** 本机词对（`上一个词 → 下一个词`）作为 v2 来源；长词未命中时按末 2 字自动回退 */
class LearnedNextPredictionSource(
    private val store: LocalBigramStore,
) : SmartPredictionSource {
    override val id: String = ID
    override val weight: Double = 1.35
    override val maxCandidates: Int = 4
    override val useAbsoluteScore: Boolean = true

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev = context.normalizedLast ?: return emptyList()
        val cap = minOf(limit, maxCandidates)
        val exact = store.topNextScored(prev, cap)
        val out = ArrayList<RankedPrediction>(cap)
        val seen = HashSet<String>(cap * 2)
        exact.forEach { item ->
            if (seen.add(item.text)) {
                out += RankedPrediction(item.text, id, kindOf(item.text), item.confidence)
            }
        }
        // 多字长词（≥3 字，如「今天天气」）未填满时，按末 2 字（「天气」）折价回退
        if (out.size < cap && prev.codePointCount(0, prev.length) >= 3) {
            val tail2 = suffixCodePoints(prev, 2)
            val fallback = store.topNextScored(tail2, cap)
            fallback.forEach { item ->
                if (out.size < cap && item.text != prev && seen.add(item.text)) {
                    out += RankedPrediction(item.text, id, kindOf(item.text), item.confidence * BACKOFF_DISCOUNT)
                }
            }
        }
        return out
    }

    companion object {
        const val ID = "learned-bigram"
        private const val BACKOFF_DISCOUNT = 0.72
    }
}

/** 单字补全作为 v2 来源（随包 `char-next.tsv`，只对单字上下文生效） */
class CharNextPredictionSource(
    private val charNext: CharNextSource,
) : SmartPredictionSource {
    override val id: String = ID
    // 单字略高于静态词：主人要的是「下一个字」优先，但不允许它把词全挤掉（由配额保证）
    override val weight: Double = 1.08
    override val maxCandidates: Int = 4

    /** 补的是当前这个词的下一**字**，不是下一个词 */
    override val completesCurrentWord: Boolean = true

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev = context.normalizedLast ?: return emptyList()
        val chars = charNext.predict(prev, minOf(limit, maxCandidates))
        return chars.mapIndexed { index, text ->
            RankedPrediction(text, id, PredictionKind.CHAR, (chars.size - index).toDouble())
        }
    }

    companion object {
        const val ID = "char-next"
    }
}

/**
 * 词库前缀补全：上一个**单字**后面，给以它开头的 2–3 字词。
 *
 * 与单字补全互补：`中` 既有单字「国/的/间」，也有词「中国/中心/中间」。两者都进候选，
 * 由合并层按类型配额混合，而不是让「国」把「中国」挤掉。
 *
 * 只在「上一个词恰好一个字」时生效；`中国` 后面再给「国家」会拼成「中国国家」，
 * 这是 T-173 踩过的坑，不能重犯。
 */
class WordPrefixPredictionSource private constructor(
    private val table: Map<String, List<String>>,
) : SmartPredictionSource {
    override val id: String = ID
    override val weight: Double = 0.95
    override val maxCandidates: Int = 4

    /** 补的是以当前这个字开头的**词**，属于补全当前词，不是下一个词 */
    override val completesCurrentWord: Boolean = true

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev = context.normalizedLast ?: return emptyList()
        val key = singleHan(prev) ?: return emptyList()
        val row = table[key] ?: return emptyList()
        val cap = minOf(limit, maxCandidates)
        val suffixes = ArrayList<String>(cap)
        val seen = HashSet<String>(cap * 2)
        // 统一「可追加」契约：剥离已上屏的首字，只输出续写后缀（如 `不` + `不知道` → `知道`），
        // 既避免拼出「不不知道」，又盘活 word-prefix.tsv 的 2 字续词能力
        for (word in row) {
            if (suffixes.size >= cap) break
            val suffix = if (word.startsWith(key)) word.substring(key.length) else continue
            if (suffix.isEmpty() || suffix == key || !seen.add(suffix)) continue
            suffixes += suffix
        }
        return suffixes.mapIndexed { index, suffix ->
            RankedPrediction(suffix, id, kindOf(suffix), (suffixes.size - index).toDouble())
        }
    }

    val size: Int get() = table.size

    companion object {
        const val ID = "static-word-prefix"

        /** 随包资产路径（相对 `assets/`） */
        const val ASSET_PATH = "shared/predict/word-prefix.tsv"

        /** 一行最多收几个候选；生成器写 5 个，读表时按这个上限截 */
        private const val MAX_ROW = 5

        fun empty(): WordPrefixPredictionSource = WordPrefixPredictionSource(emptyMap())

        /** 读 `首字<TAB>词1 词2 …`；容忍注释、空行、坏行、重复 */
        fun load(reader: BufferedReader): WordPrefixPredictionSource {
            val table = LinkedHashMap<String, MutableList<String>>()
            reader.forEachLine { raw ->
                val line = raw.trim('\r', '\n')
                if (line.isBlank() || line.startsWith("#")) return@forEachLine
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) return@forEachLine
                val key = singleHan(line.substring(0, tab)) ?: return@forEachLine
                val row = table.getOrPut(key) { ArrayList(MAX_ROW) }
                for (token in line.substring(tab + 1).split(' ', '\t')) {
                    if (row.size >= MAX_ROW) break
                    val word = normalizeWord(token) ?: continue
                    if (word.length !in 2..3) continue
                    if (word in row) continue
                    row += word
                }
            }
            table.entries.removeAll { it.value.isEmpty() }
            return WordPrefixPredictionSource(table)
        }
    }
}

/**
 * 词库搭配（静态 bigram）：从上屏短语 / 词条里统计出来的 `前词 → 后词`。
 *
 * 数据来自随包词库的 4–9 字多词条目（例如「中国 人民」），不是外部句料，也不是
 * 「末字补全」；它只回答「这个完整词后面，词库里常见什么搭配」，不会把「中国」
 * 接成「中国家」。
 */
class WordBigramPredictionSource private constructor(
    private val table: Map<String, List<String>>,
) : SmartPredictionSource {
    override val id: String = ID
    override val weight: Double = 1.05
    override val maxCandidates: Int = 4

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev = context.normalizedLast ?: return emptyList()
        val key = normalizeWord(prev) ?: return emptyList()
        val cap = minOf(limit, maxCandidates)
        val out = ArrayList<RankedPrediction>(cap)
        val seen = HashSet<String>(cap * 2)
        if (key.length <= 3) {
            val row = table[key].orEmpty()
            row.take(cap).forEachIndexed { index, text ->
                if (seen.add(text)) {
                    out += RankedPrediction(text, id, kindOf(text), (cap - index).toDouble())
                }
            }
        }
        // 多字长词（≥3 字）未填满时，按末 2 字折价回退（如「今天天气」→ 回退查「天气」）
        if (out.size < cap && key.codePointCount(0, key.length) >= 3) {
            val tail2 = suffixCodePoints(key, 2)
            val row = table[tail2].orEmpty()
            row.forEachIndexed { index, text ->
                if (out.size < cap && text != key && seen.add(text)) {
                    out += RankedPrediction(text, id, kindOf(text), (cap - index).toDouble() * 0.72)
                }
            }
        }
        return out
    }

    val size: Int get() = table.size

    fun collectKnownWords(out: MutableSet<String>) {
        for ((k, row) in table) {
            val klen = k.codePointCount(0, k.length)
            if (klen in 2..4) out += k
            for (w in row) {
                if (w.codePointCount(0, w.length) in 2..4) out += w
            }
        }
    }

    companion object {
        const val ID = "static-word-bigram"

        const val ASSET_PATH = "word-bigram.tsv"

        private const val MAX_ROW = 5

        fun empty(): WordBigramPredictionSource = WordBigramPredictionSource(emptyMap())

        /** 读 `前词<TAB>候选1 候选2 …`；键 1–3 字，候选 1–6 字 */
        fun load(reader: BufferedReader): WordBigramPredictionSource {
            val table = LinkedHashMap<String, MutableList<String>>()
            reader.forEachLine { raw ->
                val line = raw.trim('\r', '\n')
                if (line.isBlank() || line.startsWith("#")) return@forEachLine
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) return@forEachLine
                val key = normalizeWord(line.substring(0, tab)) ?: return@forEachLine
                if (key.length > 3) return@forEachLine
                val row = table.getOrPut(key) { ArrayList(MAX_ROW) }
                for (token in line.substring(tab + 1).split(' ', '\t')) {
                    if (row.size >= MAX_ROW) break
                    val word = normalizeWord(token) ?: continue
                    if (word == key) continue
                    if (word in row) continue
                    row += word
                }
            }
            table.entries.removeAll { it.value.isEmpty() }
            return WordBigramPredictionSource(table)
        }
    }
}

/**
 * 双词上下文通用联想表（内置只读，支持在线静默更新）：`前词1 前词2<TAB>后词1 后词2 …`。
 *
 * 定位：高于单词级 [BuiltinWordNextSource]（`0.85`）与静态搭配 [WordBigramPredictionSource]（`1.05`），
 * 低于本机学习三元组（`1.45`）与本机词对（`1.35`）。数据优先读 `filesDir/predict/word-pair-next.tsv`，
 * 缺省回退随包 `assets/shared/predict/word-pair-next.tsv`。
 */
class BuiltinWordPairNextSource private constructor(
    private val table: Map<String, List<String>>,
) : SmartPredictionSource {
    override val id: String = ID
    override val weight: Double = 1.15
    override val maxCandidates: Int = 4

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev1 = normalizeWord(context.previousTokens.lastOrNull()) ?: return emptyList()
        val prev2 = normalizeWord(context.normalizedLast) ?: return emptyList()
        val row = table["$prev1\u0001$prev2"] ?: return emptyList()
        val cap = minOf(limit, maxCandidates)
        return row.take(cap).mapIndexed { index, text ->
            RankedPrediction(text, id, kindOf(text), (cap - index).toDouble())
        }
    }

    val size: Int get() = table.size

    fun collectKnownWords(out: MutableSet<String>) {
        for ((k, row) in table) {
            val sep = k.indexOf('\u0001')
            if (sep > 0) {
                val w1 = k.substring(0, sep)
                val w2 = k.substring(sep + 1)
                if (w1.codePointCount(0, w1.length) in 2..4) out += w1
                if (w2.codePointCount(0, w2.length) in 2..4) out += w2
            }
            for (w in row) {
                if (w.codePointCount(0, w.length) in 2..4) out += w
            }
        }
    }

    companion object {
        const val ID = "static-word-pair-next"
        const val ASSET_PATH = "shared/predict/word-pair-next.tsv"
        const val OTA_REL_PATH = "predict/word-pair-next.tsv"
        private const val MAX_ROW = 5

        fun empty(): BuiltinWordPairNextSource = BuiltinWordPairNextSource(emptyMap())

        /** 读 `前词1 前词2<TAB>候选1 候选2 …`；每词 1–3 字，候选 1–4 字 */
        fun load(reader: BufferedReader): BuiltinWordPairNextSource {
            val table = HashMap<String, List<String>>(4096)
            reader.forEachLine { raw ->
                val line = raw.trim('\r', '\n')
                if (line.isBlank() || line.startsWith("#")) return@forEachLine
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) return@forEachLine
                val keyParts = line.substring(0, tab).trim().split(' ')
                if (keyParts.size != 2) return@forEachLine
                val w1 = normalizeWord(keyParts[0]) ?: return@forEachLine
                val w2 = normalizeWord(keyParts[1]) ?: return@forEachLine
                val key = "$w1\u0001$w2"
                val row = ArrayList<String>(MAX_ROW)
                for (token in line.substring(tab + 1).split(' ', '\t')) {
                    if (row.size >= MAX_ROW) break
                    val word = normalizeWord(token) ?: continue
                    if (word == w2 || word in row) continue
                    row += word
                }
                if (row.isNotEmpty()) {
                    table[key] = row
                }
            }
            return BuiltinWordPairNextSource(table)
        }
    }
}

/**
 * 通用词级联想表（内置只读，支持在线静默更新）：`前词<TAB>后词1 后词2 …`。
 *
 * 相比 [WordBigramPredictionSource]（仅来自随包静态多词条目），本表面向日常高频通用衔接
 * （例如「今天 → 天气/晚上/下午/怎么」「谢谢 → 大家/你的/老板」），权重低于本机学习与静态多词搭配，
 * 高于单字补全，避免抢占用户个人习惯。数据文件优先读取在线更新目录 `filesDir/predict/word-next.tsv`，
 * 缺省回退随包 `assets/shared/predict/word-next.tsv`。
 */
class BuiltinWordNextSource private constructor(
    private val table: Map<String, List<String>>,
) : SmartPredictionSource {
    override val id: String = ID
    override val weight: Double = 0.85
    override val maxCandidates: Int = 4

    override fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction> {
        val prev = context.normalizedLast ?: return emptyList()
        val key = normalizeWord(prev) ?: return emptyList()
        val cap = minOf(limit, maxCandidates)
        val out = ArrayList<RankedPrediction>(cap)
        val seen = HashSet<String>(cap * 2)
        if (key.codePointCount(0, key.length) <= 4) {
            table[key].orEmpty().take(cap).forEachIndexed { index, text ->
                if (seen.add(text)) {
                    out += RankedPrediction(text, id, kindOf(text), (cap - index).toDouble())
                }
            }
        }
        if (out.size < cap && key.codePointCount(0, key.length) >= 3) {
            val tail2 = suffixCodePoints(key, 2)
            table[tail2].orEmpty().forEachIndexed { index, text ->
                if (out.size < cap && text != key && seen.add(text)) {
                    out += RankedPrediction(text, id, kindOf(text), (cap - index).toDouble() * 0.75)
                }
            }
        }
        return out
    }

    val size: Int get() = table.size

    fun collectKnownWords(out: MutableSet<String>) {
        for ((k, row) in table) {
            val klen = k.codePointCount(0, k.length)
            if (klen in 2..4) out += k
            for (w in row) {
                if (w.codePointCount(0, w.length) in 2..4) out += w
            }
        }
    }

    companion object {
        const val ID = "static-word-next"
        const val ASSET_PATH = "shared/predict/word-next.tsv"
        const val OTA_REL_PATH = "predict/word-next.tsv"
        private const val MAX_ROW = 6

        fun empty(): BuiltinWordNextSource = BuiltinWordNextSource(emptyMap())

        /** 读 `前词<TAB>候选1 候选2 …`；键 1–4 字，候选 1–6 字 */
        fun load(reader: BufferedReader): BuiltinWordNextSource {
            val table = LinkedHashMap<String, MutableList<String>>()
            reader.forEachLine { raw ->
                val line = raw.trim('\r', '\n')
                if (line.isBlank() || line.startsWith("#")) return@forEachLine
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) return@forEachLine
                val key = normalizeWord(line.substring(0, tab)) ?: return@forEachLine
                if (key.codePointCount(0, key.length) > 4) return@forEachLine
                val row = table.getOrPut(key) { ArrayList(MAX_ROW) }
                for (token in line.substring(tab + 1).split(' ', '\t')) {
                    if (row.size >= MAX_ROW) break
                    val word = normalizeWord(token) ?: continue
                    if (word == key) continue
                    if (word in row) continue
                    row += word
                }
            }
            table.entries.removeAll { it.value.isEmpty() }
            return BuiltinWordNextSource(table)
        }
    }
}

/** 纯中文词 → 去掉首尾空白后的词；否则 null（与 [ChineseWord] 同口径） */
private fun normalizeWord(raw: String?): String? = ChineseWord.normalize(raw)

/** 恰好一个汉字 → 它本身；否则 null */
private fun singleHan(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty() || text.codePointCount(0, text.length) != 1) return null
    return if (ChineseWord.isHan(text.codePointAt(0))) text else null
}

/** 取末尾 [count] 个码位（按 Unicode 码位切，避免截断增补平面汉字） */
private fun suffixCodePoints(
    text: String,
    count: Int,
): String {
    var end = text.length
    var remaining = count
    while (end > 0 && remaining > 0) {
        end = text.offsetByCodePoints(end, -1)
        remaining--
    }
    return text.substring(end)
}

/** 词的长度决定类型：1 字 = CHAR，2–3 字 = WORD，4+ = PHRASE */
private fun kindOf(text: String): PredictionKind {
    val length = text.codePointCount(0, text.length)
    return when {
        length <= 1 -> PredictionKind.CHAR
        length <= 3 -> PredictionKind.WORD
        else -> PredictionKind.PHRASE
    }
}
