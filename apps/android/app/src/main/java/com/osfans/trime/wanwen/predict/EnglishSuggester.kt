/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import android.content.Context
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 纯本地英文即时联想：懒加载随包 `rime_ice.en` / `rime_ice.en_ext` 词表。
 *
 * - 后台线程加载，冷启动不阻塞；加载完成前 `suggest` 只保留原文首项（及缩写/单字 `I` 纠偏）；
 * - 启动时按前 2 字母建桶并预排序，按键查询从 O(N) 降为桶内检索；
 * - 支持 `i → I`、常见英文缩写（`dont → don't` / `im → I'm` 等）、3+ 字母 1 编辑距离错拼纠错（换位/误触）与个人英文词频学习；
 * - 用户原文默认保留在首项，避免误触改写专有名词 / 缩写（仅单字母 `i` 把 `I` 放首位）。
 */
object EnglishSuggester {
    const val MAX_PREFIX_CHARS = 64
    const val DEFAULT_LIMIT = 5
    private const val MAX_USER_WORDS = 512

    data class Entry(
        val word: String,
        val weight: Int,
    )

    private const val ASSET_MAIN = "shared/dicts/rime_ice.en.dict.yaml"
    private const val ASSET_EXT = "shared/dicts/rime_ice.en_ext.dict.yaml"
    private const val ASSET_MODERN = "shared/dicts/wanwen_modern_en.dict.yaml"

    private val wordPattern = Regex("^[A-Za-z]+(?:'[A-Za-z]+)*$")

    /** 常见无撇号缩写快速映射（全小写键 → 规范拼写） */
    private val CONTRACTIONS: Map<String, String> =
        mapOf(
            "im" to "I'm",
            "ive" to "I've",
            "ill" to "I'll",
            "id" to "I'd",
            "dont" to "don't",
            "cant" to "can't",
            "wont" to "won't",
            "didnt" to "didn't",
            "doesnt" to "doesn't",
            "isnt" to "isn't",
            "arent" to "aren't",
            "wasnt" to "wasn't",
            "werent" to "weren't",
            "havent" to "haven't",
            "hasnt" to "hasn't",
            "hadnt" to "hadn't",
            "wouldnt" to "wouldn't",
            "couldnt" to "couldn't",
            "shouldnt" to "shouldn't",
            "youre" to "you're",
            "youve" to "you've",
            "youll" to "you'll",
            "youd" to "you'd",
            "theyre" to "they're",
            "theyve" to "they've",
            "theyll" to "they'll",
            "weve" to "we've",
            "were" to "we're",
            "thats" to "that's",
            "whats" to "what's",
            "heres" to "here's",
            "theres" to "there's",
            "lets" to "let's",
            "its" to "it's",
            "hes" to "he's",
            "shes" to "she's",
        )

    private val entryComparator =
        compareByDescending<Entry> { it.weight }
            .thenBy { it.word.length }
            .thenBy { it.word.lowercase() }

    @Volatile
    private var table: Map<String, Entry>? = null

    /** 前 2 字母分桶索引（桶内已按权重降序预排） */
    @Volatile
    private var buckets: Map<String, List<Entry>> = emptyMap()

    /** 首字母分桶索引（供 1-编辑距离错拼检索，仅存每桶前若干高频词） */
    @Volatile
    private var firstLetterBuckets: Map<Char, List<Entry>> = emptyMap()

    /** 常见英文下一词搭配（全小写前词 → 高频后续词） */
    private val NEXT_WORDS: Map<String, List<String>> =
        mapOf(
            "i" to listOf("am", "have", "will", "think", "can"),
            "i'm" to listOf("not", "so", "going", "sorry", "sure"),
            "you" to listOf("are", "can", "have", "know", "want"),
            "we" to listOf("are", "can", "will", "have", "need"),
            "they" to listOf("are", "have", "will", "were", "can"),
            "it" to listOf("is", "was", "will", "would", "seems"),
            "this" to listOf("is", "was", "one", "week", "way"),
            "that" to listOf("is", "was", "would", "sounds", "makes"),
            "is" to listOf("a", "the", "not", "it", "that"),
            "are" to listOf("you", "we", "they", "the", "not"),
            "have" to listOf("a", "to", "been", "you", "the"),
            "do" to listOf("you", "not", "it", "that", "this"),
            "can" to listOf("you", "we", "be", "do", "help"),
            "will" to listOf("be", "do", "have", "let", "check"),
            "would" to listOf("like", "be", "you", "love", "prefer"),
            "want" to listOf("to", "a", "the", "it", "me"),
            "need" to listOf("to", "a", "the", "more", "help"),
            "going" to listOf("to", "be", "on", "out", "back"),
            "let" to listOf("me", "us", "you", "them", "it"),
            "let's" to listOf("go", "do", "see", "check", "talk"),
            "please" to listOf("let", "check", "send", "help", "confirm"),
            "thank" to listOf("you", "goodness"),
            "thanks" to listOf("for", "a", "so", "again"),
            "how" to listOf("are", "to", "much", "about", "many"),
            "what" to listOf("is", "are", "do", "about", "time"),
            "where" to listOf("is", "are", "do", "can", "to"),
            "good" to listOf("morning", "night", "luck", "idea", "job"),
            "see" to listOf("you", "the", "if", "what", "it"),
            "looking" to listOf("forward", "for", "at", "good"),
            "forward" to listOf("to"),
            "sorry" to listOf("for", "about", "to", "I"),
            "happy" to listOf("birthday", "to", "new", "with"),
            "nice" to listOf("to", "work", "job", "meeting"),
            "best" to listOf("regards", "wishes", "way", "part"),
            "in" to listOf("the", "a", "my", "this", "time"),
            "on" to listOf("the", "my", "this", "time", "it"),
            "to" to listOf("be", "do", "the", "get", "see"),
            "for" to listOf("the", "you", "me", "your", "a"),
            "with" to listOf("the", "you", "me", "my", "a"),
            "of" to listOf("the", "course", "this", "my", "a"),
            "at" to listOf("the", "all", "least", "home", "work"),
            "make" to listOf("sure", "a", "it", "sense", "the"),
            "sounds" to listOf("good", "great", "like", "fair"),
            "no" to listOf("problem", "worries", "way", "need"),
        )

    private const val MAX_USER_BIGRAM_KEYS = 256
    private const val MAX_USER_BIGRAM_NEXT = 8

    /** 本机已上屏英文词频（key = lowercase, value = Entry(原大小写, 频次)） */
    private val userWords = ConcurrentHashMap<String, Entry>()

    /** 本机已学习英文词对（prevLower → (nextWord → count)） */
    private val userBigrams = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    private val loadStarted = AtomicBoolean(false)

    val loaded: Boolean get() = table != null

    /** 后台懒加载两份英文词库；重复调用安全，永不阻塞调用线程 */
    fun ensureLoaded(context: Context) {
        if (table != null) return
        if (!loadStarted.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        val thread =
            Thread(
                {
                    val merged = HashMap<String, Entry>(32768)
                    for (path in listOf(ASSET_MAIN, ASSET_EXT, ASSET_MODERN)) {
                        try {
                            appCtx.assets.open(path).bufferedReader(Charsets.UTF_8).use { reader ->
                                parseInto(reader.lineSequence(), merged)
                            }
                        } catch (error: Throwable) {
                            Timber.w(error, "english dict load failed: %s", path)
                        }
                    }
                    installTable(merged)
                    Timber.d("english dict loaded: %d words", merged.size)
                },
                "wanwen-en-dict",
            )
        thread.isDaemon = true
        thread.start()
    }

    /** 记录用户实际提交的英文词（≥2 字母），用于后续前缀补全加权 */
    fun recordCommitted(word: String) {
        val clean = word.trim()
        if (clean.length < 2 || clean.length > MAX_PREFIX_CHARS) return
        if (!wordPattern.matches(clean)) return
        val key = clean.lowercase()
        if (userWords.size >= MAX_USER_WORDS && !userWords.containsKey(key)) {
            val victim = userWords.entries.minByOrNull { it.value.weight }?.key
            if (victim != null) userWords.remove(victim)
        }
        userWords.compute(key) { _, old ->
            val nextCount = ((old?.weight ?: 0) + 1).coerceAtMost(10000)
            Entry(word = clean, weight = nextCount)
        }
    }

    /** 记录用户连续输入的英文词对（用于空格后下一词联想） */
    fun recordPair(
        prevWord: String,
        nextWord: String,
    ) {
        val prev = prevWord.trim()
        val next = nextWord.trim()
        if (prev.isEmpty() || next.isEmpty()) return
        if (prev.length > MAX_PREFIX_CHARS || next.length > MAX_PREFIX_CHARS) return
        if (!wordPattern.matches(prev) || !wordPattern.matches(next)) return
        val prevKey = prev.lowercase()
        if (userBigrams.size >= MAX_USER_BIGRAM_KEYS && !userBigrams.containsKey(prevKey)) {
            val victim = userBigrams.keys.firstOrNull()
            if (victim != null) userBigrams.remove(victim)
        }
        val map = userBigrams.computeIfAbsent(prevKey) { ConcurrentHashMap() }
        if (map.size >= MAX_USER_BIGRAM_NEXT && !map.containsKey(next)) {
            val victim = map.entries.minByOrNull { it.value }?.key
            if (victim != null) map.remove(victim)
        }
        map.compute(next) { _, old -> ((old ?: 0) + 1).coerceAtMost(10000) }
    }

    /** 英文空格后下一词预测：优先本机高频词对，再补内置常见搭配 */
    fun predictNext(
        prevWord: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<String> {
        if (limit <= 0) return emptyList()
        val clean = prevWord.trim()
        if (clean.isEmpty() || !wordPattern.matches(clean)) return emptyList()
        val key = clean.lowercase()
        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)
        userBigrams[key]
            ?.entries
            ?.sortedByDescending { it.value }
            ?.forEach { (word, _) ->
                if (out.size < limit && seen.add(word.lowercase())) {
                    out += word
                }
            }
        NEXT_WORDS[key]?.forEach { word ->
            if (out.size < limit && seen.add(word.lowercase())) {
                out += word
            }
        }
        return out
    }

    /** JVM 单测用：直接灌入词表并通过同一排序/大小写逻辑查询 */
    internal fun loadFromLines(
        lines: List<String>,
        replace: Boolean = true,
    ) {
        val map = if (replace) HashMap() else HashMap(table ?: emptyMap())
        parseInto(lines.asSequence(), map)
        installTable(map)
    }

    internal fun resetForTest() {
        table = null
        buckets = emptyMap()
        firstLetterBuckets = emptyMap()
        userWords.clear()
        userBigrams.clear()
        loadStarted.set(false)
    }

    private fun installTable(merged: Map<String, Entry>) {
        val by2 = HashMap<String, MutableList<Entry>>(700)
        val by1 = HashMap<Char, MutableList<Entry>>(32)
        for ((key, entry) in merged) {
            if (key.length >= 2) {
                by2.getOrPut(key.substring(0, 2)) { ArrayList() }.add(entry)
            }
            if (key.length >= 3) {
                by1.getOrPut(key[0]) { ArrayList() }.add(entry)
            }
        }
        val sorted2 = HashMap<String, List<Entry>>(by2.size * 2)
        for ((k, list) in by2) {
            list.sortWith(entryComparator)
            sorted2[k] = list
        }
        val sorted1 = HashMap<Char, List<Entry>>(by1.size * 2)
        for ((k, list) in by1) {
            list.sortWith(entryComparator)
            // 错拼兜底只扫每首字母前 2000 高频词，保证 <0.3ms
            sorted1[k] = if (list.size > 2000) list.subList(0, 2000) else list
        }
        buckets = sorted2
        firstLetterBuckets = sorted1
        table = merged
    }

    /** 解析 Rime 英文词典行：忽略注释/表头，仅收纯字母与撇号词，`word code [weight]`，同名取最大权重 */
    fun parseInto(
        lines: Sequence<String>,
        into: MutableMap<String, Entry>,
    ) {
        var headerMode: Boolean? = null // null = 还没见到第一条内容；true = 跳过 --- 到 ...；false = 直接解析
        for (raw in lines) {
            val line = raw.removeSuffix("\r").trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (headerMode == null) {
                headerMode = line == "---"
                if (headerMode) continue
            }
            if (headerMode == true) {
                if (line == "...") headerMode = false
                continue
            }
            if (line == "---" || line == "...") continue
            val parts = line.split(Regex("[ \\t]+"))
            if (parts.size < 2) continue
            val word = parts[0]
            if (!wordPattern.matches(word)) continue
            val weight = parts.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val key = word.lowercase()
            val old = into[key]
            if (old == null || weight > old.weight) {
                into[key] = Entry(word = word, weight = weight)
            }
        }
    }

    /**
     * 查询补全：原文排第一（单字母 `i` 除外，把 `I` 放首位），其后是缩写/个人词/词典高频补全及 1 编辑距离纠错。
     * 前缀 < 2（非 `i`）或 limit <= 0 返回空。
     */
    fun suggest(
        prefix: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<String> {
        if (limit <= 0 || prefix.length > MAX_PREFIX_CHARS) return emptyList()
        if (prefix == "i") return listOf("I", "i").take(limit)
        if (prefix.length < 2) return emptyList()
        val lower = prefix.lowercase()
        if (!lower.first().isLetter()) return emptyList()
        val bucket = buckets[lower.substring(0, 2)].orEmpty()
        val userMatches =
            if (userWords.isEmpty()) {
                emptyList()
            } else {
                userWords.values
                    .filter { it.word.lowercase().startsWith(lower) && it.word.lowercase() != lower }
                    .sortedWith(entryComparator)
            }
        val typoPool =
            if (lower.length >= 3) firstLetterBuckets[lower[0]].orEmpty() else emptyList()
        return buildSuggestions(
            prefix = prefix,
            lower = lower,
            prefixPool = bucket,
            userPool = userMatches,
            typoPool = typoPool,
            limit = limit,
        )
    }

    /** 纯函数版本（单测直接喂词表） */
    fun suggestFrom(
        entries: Collection<Entry>,
        prefix: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<String> {
        if (limit <= 0 || prefix.length > MAX_PREFIX_CHARS) return emptyList()
        if (prefix == "i") return listOf("I", "i").take(limit)
        if (prefix.length < 2) return emptyList()
        val lower = prefix.lowercase()
        if (!lower.first().isLetter()) return emptyList()
        val sorted = entries.sortedWith(entryComparator)
        return buildSuggestions(
            prefix = prefix,
            lower = lower,
            prefixPool = sorted,
            userPool = emptyList(),
            typoPool = if (lower.length >= 3) sorted else emptyList(),
            limit = limit,
        )
    }

    private fun buildSuggestions(
        prefix: String,
        lower: String,
        prefixPool: List<Entry>,
        userPool: List<Entry>,
        typoPool: List<Entry>,
        limit: Int,
    ): List<String> {
        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)
        out += prefix
        seen += lower
        if (limit == 1) return out

        // 1) 常见缩写直出（如 dont → don't / im → I'm）
        val contraction = CONTRACTIONS[lower]
        if (contraction != null && out.size < limit) {
            val cased = applyContractionCase(prefix, contraction)
            if (seen.add(cased.lowercase())) {
                out += cased
            }
        }

        // 2) 个人常打英文词优先于通用词典补全
        for (entry in userPool) {
            if (out.size >= limit) break
            val cased = inheritCase(prefix, entry.word)
            if (seen.add(cased.lowercase())) {
                out += cased
            }
        }

        // 3) 通用词典前缀精确匹配（桶内已按权重降序预排）
        for (entry in prefixPool) {
            if (out.size >= limit) break
            val entryLower = entry.word.lowercase()
            if (entryLower.startsWith(lower) && entryLower != lower) {
                val cased = inheritCase(prefix, entry.word)
                if (seen.add(cased.lowercase())) {
                    out += cased
                }
            }
        }

        // 4) 1 编辑距离错拼纠错（仅 ≥3 字母且前缀未填满时触发：相邻换位 / 单字母误触替换）
        if (out.size < limit && lower.length >= 3 && typoPool.isNotEmpty()) {
            for (entry in typoPool) {
                if (out.size >= limit) break
                val entryLower = entry.word.lowercase()
                if (entryLower == lower || seen.contains(entryLower)) continue
                if (isOneEditTypo(lower, entryLower)) {
                    val cased = inheritCase(prefix, entry.word)
                    if (seen.add(cased.lowercase())) {
                        out += cased
                    }
                }
            }
        }
        return out
    }

    /** 判断 [typed] 与 [candidate] 是否为 1 处相邻字母换位或同长单字母误触（首字母相同） */
    internal fun isOneEditTypo(
        typed: String,
        candidate: String,
    ): Boolean {
        val len = typed.length
        if (len < 3 || candidate.length != len) return false
        if (typed[0] != candidate[0]) return false
        var firstDiff = -1
        var secondDiff = -1
        var diffCount = 0
        for (i in 1 until len) {
            if (typed[i] != candidate[i]) {
                diffCount++
                if (diffCount == 1) {
                    firstDiff = i
                } else if (diffCount == 2) {
                    secondDiff = i
                } else {
                    return false
                }
            }
        }
        if (diffCount == 1) return true
        return diffCount == 2 &&
            secondDiff == firstDiff + 1 &&
            typed[firstDiff] == candidate[secondDiff] &&
            typed[secondDiff] == candidate[firstDiff]
    }

    private fun applyContractionCase(
        prefix: String,
        contraction: String,
    ): String {
        val letters = prefix.filter { it.isLetter() }
        if (letters.isEmpty()) return contraction
        if (letters.all { it.isUpperCase() }) return contraction.uppercase()
        // I'm / I've / I'll / I'd 保留大写的 I
        if (contraction.startsWith("I'")) return contraction
        return inheritCase(prefix, contraction)
    }

    /** 大小写继承：全大写→全大写；词典自带大写的专名/品牌/缩写保留原样；普通小写词跟随前缀大小写 */
    fun inheritCase(
        prefix: String,
        candidate: String,
    ): String {
        val letters = prefix.filter { it.isLetter() }
        if (letters.isEmpty()) return candidate
        val lower = candidate.lowercase()
        return when {
            letters.all { it.isUpperCase() } -> candidate.uppercase()
            candidate.any { it.isUpperCase() } -> candidate
            letters.first().isUpperCase() && letters.drop(1).all { it.isLowerCase() } ->
                lower.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            letters.all { it.isLowerCase() } -> lower
            else -> candidate
        }
    }
}
