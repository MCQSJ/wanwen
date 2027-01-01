/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 联想 v2 的候选类型。类型不是给界面看的装饰，而是**配额**：符号最多占两条，
 * 单字与词各留位置，避免一个来源把候选栏吃光。
 */
enum class PredictionKind {
    SYMBOL,
    CHAR,
    WORD,
    PHRASE,
}

/**
 * 一次联想请求的上下文。
 *
 * [lastToken] 是刚刚上屏的词（与旧版 `PredictionEngine.predict(previous)` 同义）；
 * [previousTokens] 是它之前的 1–2 个词，用来给本机三元组与云端模型更多上下文。
 * [composition] 只用于诊断，当前不参与本地排序——组合中不会调用联想。
 */
data class PredictionContext(
    val lastToken: String?,
    val previousTokens: List<String> = emptyList(),
    val composition: String = "",
) {
    /** 去掉空白后的上一个词；空串按「没有上下文」处理 */
    val normalizedLast: String?
        get() = lastToken?.trim()?.takeIf { it.isNotEmpty() }

    /** 最近 3 个词，最旧在前；空项被丢掉 */
    val recentTokens: List<String>
        get() =
            (previousTokens + listOfNotNull(normalizedLast))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .takeLast(3)

    /** 缓存 / 去重用的稳定键 */
    val key: String
        get() = recentTokens.joinToString("\u0001")
}

/**
 * 一条带来源与原始分数的联想候选。
 *
 * [rawScore] 由来源自己定义（次数、词频、规则排名都可以），**不要求跨来源可比**：
 * [SmartPredictionEngine] 会先按来源归一化，再乘来源权重。这样换数据源不会因为
 * 「词频是几十万、规则分是 1」而把规则挤没。
 */
data class RankedPrediction(
    val text: String,
    val sourceId: String,
    val kind: PredictionKind,
    val rawScore: Double,
    val deferAfterWord: Boolean = false,
)

/**
 * 联想 v2 的来源契约。
 *
 * 与旧 [PredictionSource] 的差别只有两点：
 * 1. 返回带 [PredictionKind] 与原始分数的候选，合并层才能做配额与混合排序；
 * 2. 接收完整 [PredictionContext]，给「上一个词 + 更早的词」留位置。
 *
 * 约束与旧接口一致：纯函数、可重复调用、不许抛、不许阻塞。云端来源必须自己异步，
 * 不能把网络等待放进这里（见 [AsyncPredictionSource]）。
 */
interface SmartPredictionSource {
    /** 诊断与日志用的稳定标识（`learned-symbol` / `static-word-bigram` …） */
    val id: String

    /**
     * 这一路在合并时的权重。越大越优先，但引擎仍会按类型/来源限额，
     * 不允许一个 1.4 的来源把四条全占了。
     */
    val weight: Double

    /** 这一路一次最多给几条；引擎还会再按总上限截 */
    val maxCandidates: Int
        get() = 2

    /**
     * 这一路回答的是「把**当前这个词**补完」（`们` → `我们`、`话` → `的话`），
     * 还是「下一个词」（`我` → `现在`）。
     *
     * 单字上下文里补全排在下一词前面：用户刚敲一个字，多半还在打这个词里；
     * 多字上下文两者顺序不变（学习到的下一词仍优先于静态词库）。默认 false。
     */
    val completesCurrentWord: Boolean
        get() = false

    /**
     * 当来源已经输出 0.0..1.0 校准置信度（如本机学习词对/三元组）时置为 true，
     * 合并层直接用 `rawScore.coerceIn(0, 1) * weight`，不做来源内 `rawScore / max` 畸变归一化。
     */
    val useAbsoluteScore: Boolean
        get() = false

    /** [context.lastToken] 后面最可能的候选，按原始分数降序 */
    fun predict(
        context: PredictionContext,
        limit: Int,
    ): List<RankedPrediction>
}

/**
 * 异步来源（LLM 联想 / 云端重排）的契约。
 *
 * 同步的 [SmartPredictionSource.predict] 只能返回**已有缓存**；真正的请求由
 * [SmartPredictionEngine.requestAsync] 发起，结果回来后通过 [callback] 通知服务层
 * 重算一次候选。这样按键路径永远不会等网络，也不会因为云端超时卡住输入。
 */
interface AsyncPredictionSource {
    val id: String

    /**
     * 发起一次异步请求。实现方自己保证：
     * - 只保留最新一次请求（旧请求的结果要么丢弃，要么带 generation 校验）；
     * - 超时 / 无网 / 非 2xx 一律静默，回调空表；
     * - 不把用户原文、密钥写日志。
     */
    fun request(
        context: PredictionContext,
        callback: (List<RankedPrediction>) -> Unit,
    )
}

/**
 * 联想 v2 合并器。
 *
 * ## 为什么不是「按分数全排一遍」
 *
 * 用户要的是「符号 + 学到的词 + 单字 + 词」混着出现，而不是一个来源刷屏。单字来源
 * 哪怕分数最高，也不能把词全挤掉；符号再准，也只该占一两条。所以这里做**配额 +
 * 软多样性**，而不是纯加权排序：
 *
 * 1. 每一路先归一化到 0..1，再乘 [SmartPredictionSource.weight]；
 * 2. 同族先合并（`们` / `我们`、`话` / `的话`、`国` / `中国`、`中国` / `中国人`），
 *    **同族去重优先于条数**——宁可少一条，也不给同族凑两个格子；
 * 3. 再按上下文取：符号永远最前；单字上下文里「补全当前词」排在「下一词」前面
 *    （`我` → `我们` 在 `现在` 之前），多字上下文仍让学习到的下一词先走；
 * 4. 剩余位置按加权分补，但同类型、同来源默认最多两条；
 * 5. 只有**确实没有别的类型**时，才允许同类型补满（例如「中国」后没有单字和符号，
 *    三条都来自静态词对是合理的）。
 *
 * 去重按文本；同文本保留加权分最高的一条（学习来源通常赢静态来源）。
 */
class SmartPredictionEngine(
    sources: List<SmartPredictionSource> = emptyList(),
    /** 统一屏蔽/降权谓词（接入 LocalBigramStore.isDemoted 后，对所有静态/学习来源一致生效） */
    private val isSuppressed: (String) -> Boolean = { false },
) {
    private val sources = ArrayList<SmartPredictionSource>(sources)
    private val asyncSources = ArrayList<AsyncPredictionSource>()

    /** 追加一路来源（同 id 只留第一次注册的那个） */
    fun register(source: SmartPredictionSource) {
        if (sources.any { it.id == source.id }) return
        sources += source
    }

    fun registerAsync(source: AsyncPredictionSource) {
        if (asyncSources.any { it.id == source.id }) return
        asyncSources += source
    }

    /** 兼容旧调用：只有上一个词时等价于 [predict] 的单项上下文 */
    fun predict(
        previous: String?,
        limit: Int = MAX_RESULTS,
    ): List<String> = predict(PredictionContext(previous), limit)

    /** 含来源归属的联想结果：便于上层在融合神经自由续写与标点时保护个人学习词与个人学习标点 */
    data class PredictionResult(
        val words: List<String>,
        val learnedWords: Set<String>,
        val learnedSymbols: Set<String> = emptySet(),
    )

    /**
     * 合并后的候选文本，顺序即候选栏顺序。
     *
     * [limit] 是调用方要几条；再大也只给 [MAX_RESULTS] 条。空上下文 / 空 limit → 空表。
     */
    fun predict(
        context: PredictionContext,
        limit: Int = MAX_RESULTS,
    ): List<String> = predictDetailed(context, limit).words

    /** 返回候选文本、个人学习词集合及个人学习标点集合 */
    fun predictDetailed(
        context: PredictionContext,
        limit: Int = MAX_RESULTS,
    ): PredictionResult {
        if (context.normalizedLast == null || limit <= 0) return PredictionResult(emptyList(), emptySet(), emptySet())
        val cap = minOf(limit, MAX_RESULTS)
        val all = collect(context, cap)
        if (all.isEmpty()) return PredictionResult(emptyList(), emptySet(), emptySet())
        val selected = select(all, cap, context.normalizedLast)
        val lastIsSingleHan = isSingleHan(context.normalizedLast)
        val learned =
            selected
                .filter {
                    it.kind != PredictionKind.SYMBOL &&
                        (
                            it.sourceId == LearnedTrigramPredictionSource.ID ||
                                (
                                    it.sourceId == LearnedNextPredictionSource.ID &&
                                        !lastIsSingleHan &&
                                        it.score >= HIGH_CONFIDENCE_LEARNED_THRESHOLD
                                )
                        )
                }.mapTo(HashSet(selected.size)) { it.text }
        val learnedSymbols =
            selected
                .filter {
                    it.kind == PredictionKind.SYMBOL &&
                        it.sourceId == LearnedSymbolPredictionSource.ID
                }.mapTo(HashSet(2)) { it.text }
        return PredictionResult(selected.map { it.text }, learned, learnedSymbols)
    }

    /** 诊断：当前注册了哪几路（不含异步） */
    val sourceIds: List<String> get() = sources.map { it.id }

    /** 诊断：当前注册了哪几路异步来源 */
    val asyncSourceIds: List<String> get() = asyncSources.map { it.id }

    /**
     * 发起异步来源请求；结果通过 [callback] 回主线程（由调用方保证线程）。
     *
     * 同步引擎不缓存异步结果——缓存属于服务层（它知道当前输入框、会话与是否还该显示），
     * 这里只做「把请求分发出去」这一件事，避免引擎变成第二个状态机。
     */
    fun requestAsync(
        context: PredictionContext,
        callback: (sourceId: String, candidates: List<RankedPrediction>) -> Unit,
    ) {
        if (context.normalizedLast == null) return
        for (source in asyncSources) {
            runCatching {
                source.request(context) { candidates -> callback(source.id, candidates) }
            }
        }
    }

    // ---- 合并 ----

    private data class Scored(
        val text: String,
        val sourceId: String,
        val kind: PredictionKind,
        val score: Double,
        val sourceOrder: Int,
        val rank: Int,
        val completesCurrentWord: Boolean = false,
        val isAbsolute: Boolean = false,
        val deferAfterWord: Boolean = false,
    )

    private fun collect(
        context: PredictionContext,
        cap: Int,
    ): List<Scored> {
        val out = ArrayList<Scored>(cap * 4)
        val seen = HashMap<String, Scored>(cap * 6)
        sources.forEachIndexed { order, source ->
            if (source.maxCandidates <= 0) return@forEachIndexed
            val raw =
                runCatching { source.predict(context, minOf(cap, source.maxCandidates)) }
                    .getOrDefault(emptyList())
            if (raw.isEmpty()) return@forEachIndexed
            // 校准置信度来源直接保留绝对分；静态/规则来源按来源内 max 归一化
            val max = if (source.useAbsoluteScore) 1.0 else (raw.maxOfOrNull { it.rawScore } ?: 0.0)
            raw.forEachIndexed { rank, candidate ->
                val text = candidate.text.trim()
                if (!accept(text, context.normalizedLast)) return@forEachIndexed
                if (isSuppressed(text)) return@forEachIndexed
                val local =
                    if (source.useAbsoluteScore) {
                        candidate.rawScore.coerceIn(0.0, 1.0)
                    } else if (max > 0.0) {
                        (candidate.rawScore / max).coerceIn(0.0, 1.0)
                    } else {
                        1.0
                    }
                val scored =
                    Scored(
                        text = text,
                        sourceId = source.id,
                        kind = candidate.kind,
                        score = local * source.weight,
                        sourceOrder = order,
                        rank = rank,
                        completesCurrentWord = source.completesCurrentWord,
                        isAbsolute = source.useAbsoluteScore,
                        deferAfterWord = candidate.deferAfterWord,
                    )
                val previous = seen[text]
                if (previous == null || scored.score > previous.score) {
                    seen[text] =
                        if (previous != null && !previous.deferAfterWord && scored.deferAfterWord) {
                            scored.copy(deferAfterWord = false)
                        } else {
                            scored
                        }
                } else if (!scored.deferAfterWord && previous.deferAfterWord) {
                    seen[text] = previous.copy(deferAfterWord = false)
                }
            }
        }
        out += seen.values
        return out
    }

    private fun accept(
        text: String,
        lastToken: String?,
    ): Boolean {
        if (text.isEmpty() || text.length > MAX_TEXT_CHARS) return false
        if (text == lastToken) return false
        if (text.any { it == '\n' || it == '\r' || it == '\t' }) return false
        // 只允许中文词 / 全角符号 / 常见 ASCII 符号；不让来源塞进整句或控制字符
        if (SymbolRules.isSymbol(text)) return true
        return ChineseWord.normalize(text) != null
    }

    private fun select(
        pool: List<Scored>,
        cap: Int,
        lastToken: String?,
    ): List<Scored> {
        if (pool.isEmpty()) return emptyList()
        // 同族的先合并成一条，再谈配额：`们` + `我们` 这种重复不该各占一个格子
        val distinct = dedupeFamilies(pool, lastToken)
        // 单字上文是「下一字」预测：整词如果只是「上文 + 这个字」，它会重复上文，
        // 不能进入候选池（`我` 后不能再给 `我们`，`中` 后不能再给 `中国`）。
        val usable =
            if (isSingleHan(lastToken)) {
                distinct.filterNot { isWordLike(it.kind) && startsWithLastToken(it, lastToken) }
            } else {
                distinct
            }
        val picked = ArrayList<Scored>(cap)
        val kinds = usable.map { it.kind }.toSet()
        val sourceIds = usable.map { it.sourceId }.toSet()
        // 有别的类型 / 来源时，同类型与同来源最多 2 条；只有单一类型时才允许补满
        val kindLimit = if (kinds.size > 1) 2 else cap
        val sourceLimit = if (sourceIds.size > 1) 2 else cap
        val kindCount = HashMap<PredictionKind, Int>()
        val sourceCount = HashMap<String, Int>()

        fun canTake(candidate: Scored): Boolean {
            if (picked.size >= cap) return false
            if (picked.any { it.text == candidate.text }) return false
            if (kindCount.getOrDefault(candidate.kind, 0) >= kindLimit) return false
            if (sourceCount.getOrDefault(candidate.sourceId, 0) >= sourceLimit) return false
            return true
        }

        fun take(candidate: Scored?): Boolean {
            if (candidate == null || !canTake(candidate)) return false
            picked += candidate
            kindCount[candidate.kind] = kindCount.getOrDefault(candidate.kind, 0) + 1
            sourceCount[candidate.sourceId] = sourceCount.getOrDefault(candidate.sourceId, 0) + 1
            return true
        }

        fun best(predicate: (Scored) -> Boolean): Scored? =
            usable.asSequence()
                .filter(predicate)
                .filter { candidate -> picked.none { it.text == candidate.text } }
                .filter { canTake(it) }
                .maxWithOrNull(
                    compareBy<Scored> { it.score }
                        .thenByDescending { it.sourceOrder }
                        .thenByDescending { it.rank },
                )

        fun takeLearnedNext(): Boolean =
            take(best { it.sourceId.startsWith("learned-") && it.kind != PredictionKind.SYMBOL })

        fun takeWord(): Boolean = take(best { isWordLike(it.kind) })

        // 1) 强句末符号优先收尾：常续写词（如「什么」「如果」「怎么」）的静态规则符号标记为 deferAfterWord，
        //    不抢占第 0 格，延后到词/字之后补入；但用户自己学到的个人符号（deferAfterWord=false）照常优先。
        //    存在高置信度个人习惯下一词（count>=2）时先留 1 个符号位把第 2 格让给高频个人词，否则给 2 个符号位。
        val hasStrongLearnedWord =
            usable.any {
                it.isAbsolute && it.sourceId.startsWith("learned-") && it.kind != PredictionKind.SYMBOL &&
                    it.score >= HIGH_CONFIDENCE_LEARNED_THRESHOLD
            }
        val leadingSymbols = if (hasStrongLearnedWord) 1 else 2
        repeat(leadingSymbols) { take(best { it.kind == PredictionKind.SYMBOL && !it.deferAfterWord }) }
        if (isSingleHan(lastToken)) {
            // 单字上下文是**下一字预测**，不是「当前词补全」：
            // 上文 `我` 已经上屏，候选只能是 `们`（拼成 `我们`），
            // 不能再给整词 `我们`（会变成 `我我们`）；`的`/`话`、`中`/`国` 同理。
            // 2) 补全字优先（`我` → `们`、`的` → `话`、`中` → `国`）
            take(best { it.completesCurrentWord && it.kind == PredictionKind.CHAR })
            // 3) 学习到的下一词（用户自己的词对）
            takeLearnedNext()
            // 4) 其余单字
            take(best { it.kind == PredictionKind.CHAR })
            // 5) 词 / 短语：排除「上文 + 字」的整词（`我们`/`的话`/`中国` 不能作为下一词）
            take(
                best {
                    isWordLike(it.kind) &&
                        !startsWithLastToken(it, lastToken)
                },
            )
        } else {
            // 多字上下文：学习到的下一词优先于静态词库（v2 原口径）
            takeLearnedNext()
            // 仅专属单字来源（char-next）在静态词之前保留槽位；
            // 静态词表里的低排名单字尾（如「工作 -> 票」「如果 -> 有」）不许反超同表高排名多字词。
            take(best { it.kind == PredictionKind.CHAR && it.sourceId == CharNextPredictionSource.ID })
            // 按真实得分取最佳非符号续写（若最高分本身是单字如「明天 -> 见」照常居首，随后再保底一条多字词）
            take(best { isWordLike(it.kind) || it.kind == PredictionKind.CHAR })
            // 词 / 短语：静态 bigram、词库前缀等
            takeWord()
        }
        // 6) 剩余位置：优先没出现过的类型，避免同一类刷屏
        while (picked.size < cap) {
            val before = picked.size
            val unusedKind =
                usable.asSequence()
                    .filter { kindCount.getOrDefault(it.kind, 0) == 0 }
                    .filter { canTake(it) }
                    .maxWithOrNull(
                        compareBy<Scored> { it.score }
                            .thenByDescending { it.sourceOrder }
                            .thenByDescending { it.rank },
                    )
            if (take(unusedKind)) continue
            take(best { true })
            if (picked.size == before) break
        }
        // 7) 补位第二轮：把「同来源最多两条」的上限放开，让权重高的来源把空位填满。
        //    为什么需要它：第一轮按来源各取 1–2 条，双来源各给两条就满四格没问题；
        //    但只要有一路只给得出一条（`char-next` 表尾 / 本机词对只有一条），
        //    剩下那格就会被「同来源 2 条」挡死 —— 候选栏永远差一条（T-213 的「只有 3 条」）。
        //    第二轮只放来源，不放**符号**：符号仍最多两条，那是「句子收尾」不是「补词」。
        //    同类型（单字 / 词）在确实没有别的东西时允许连出三条：宁可给满，也不空一格。
        if (picked.size < cap) {
            val symbolCap = minOf(SYMBOL_LIMIT, cap)
            while (picked.size < cap) {
                val candidate =
                    usable.asSequence()
                        .filter { next -> picked.none { it.text == next.text } }
                        .filter {
                            kindCount.getOrDefault(it.kind, 0) <
                                if (it.kind == PredictionKind.SYMBOL) symbolCap else cap
                        }
                        .maxWithOrNull(
                            compareBy<Scored> { it.score }
                                .thenByDescending { it.sourceOrder }
                                .thenByDescending { it.rank },
                        ) ?: break
                picked += candidate
                kindCount[candidate.kind] = kindCount.getOrDefault(candidate.kind, 0) + 1
            }
        }
        return picked
    }

    /**
     * 同一「前缀家族」只留一条：`们` / `我们`、`话` / `的话`、`国` / `中国`、`中国` / `中国人`。
     *
     * 家族的判定见 [sameFamily]，谁留下见 [familyWinner]。这一步放在配额之前：
     * 同族去重优先于条数——宁可只给两条不重复的，也不给 `们` + `我们` 凑数。
     */
    private fun dedupeFamilies(
        pool: List<Scored>,
        lastToken: String?,
    ): List<Scored> {
        if (pool.size < 2) return pool
        val ordered =
            pool.sortedWith(
                compareByDescending<Scored> { it.score }
                    .thenBy { it.sourceOrder }
                    .thenBy { it.rank },
            )
        val kept = ArrayList<Scored>(ordered.size)
        for (candidate in ordered) {
            val conflicts = kept.filter { sameFamily(it, candidate, lastToken) }
            if (conflicts.isEmpty()) {
                kept += candidate
                continue
            }
            if (conflicts.any { familyWinner(it, candidate, lastToken) !== candidate }) continue
            kept.removeAll(conflicts)
            kept += candidate
        }
        return kept
    }

    /**
     * 同族两条谁留下。
     *
     * - **上文单字 + 字 = 词**（`我` + `们` = `我们`）时，词是**已经包含上文**的整词，
     *   不能作为下一词候选（点它会变成 `我我们`）；必须留补全字。
     * - 其余单字 vs 词：词更具体，默认留词；词分数明显低于单字（< [WEAK_WORD_RATIO]）
     *   时才算低质词，留单字。
     * - 词 vs 词：留分数高（更常用、更短）的那条。
     */
    private fun familyWinner(
        a: Scored,
        b: Scored,
        lastToken: String?,
    ): Scored {
        val aWord = isWordLike(a.kind)
        val bWord = isWordLike(b.kind)
        if (aWord == bWord) return if (a.score >= b.score) a else b
        val word = if (aWord) a else b
        val char = if (aWord) b else a
        if (lastToken != null && isSingleHan(lastToken)) {
            if (word.text == lastToken + char.text) return char
            // 单字上文时，高频单字续写（如 `中`→`国`）不被低频多字后缀（如 `国人`）顶掉
            return if (char.score >= word.score) char else word
        }
        return if (word.score < char.score * WEAK_WORD_RATIO) char else word
    }

    /** 这个词是不是「上文单字 + 当前字」拼成的整词（`我` + `们` = `我们`） */
    private fun startsWithLastToken(
        candidate: Scored,
        lastToken: String?,
    ): Boolean =
        lastToken != null &&
            isSingleHan(lastToken) &&
            candidate.text.length > lastToken.length &&
            candidate.text.startsWith(lastToken)

    /**
     * 同一个「前缀家族」：两条其实是同一个词的不同长度版本。
     *
     * - 词 ↔ 词：互为前缀（`中国` / `中国人`）；
     * - 单字 ↔ 词：单字是词的首字（`们` / `我们`、`话` / `的话`），或者单字接在上文
     *   单字后面正好补成那个词（上文「中」，`国` 与 `中国`）。
     *
     * 两个单字之间、符号与其它类型之间不算同族。
     */
    private fun sameFamily(
        a: Scored,
        b: Scored,
        lastToken: String?,
    ): Boolean {
        if (a.text == b.text) return true
        val aWord = isWordLike(a.kind)
        val bWord = isWordLike(b.kind)
        if (aWord && bWord) return a.text.startsWith(b.text) || b.text.startsWith(a.text)
        if (aWord == bWord) return false
        val char = if (aWord) b else a
        val word = if (aWord) a else b
        if (char.kind != PredictionKind.CHAR) return false
        if (word.text.startsWith(char.text)) return true
        return lastToken != null && isSingleHan(lastToken) && word.text == lastToken + char.text
    }

    /** 词类：2–3 字是 WORD，4 字以上是 PHRASE；单字（CHAR）与符号不算 */
    private fun isWordLike(kind: PredictionKind): Boolean =
        kind == PredictionKind.WORD || kind == PredictionKind.PHRASE

    /** 上文是不是「恰好一个汉字」——单字补全（词库前缀 / 单字后继）只在此时有意义 */
    private fun isSingleHan(text: String?): Boolean {
        val value = text?.trim().orEmpty()
        if (value.isEmpty() || value.codePointCount(0, value.length) != 1) return false
        return ChineseWord.isHan(value.codePointAt(0))
    }

    companion object {
        /**
         * 联想最多给几条。
         *
         * 从 4 提到 8：候选条本来就能横滑，槽位也固定常驻，4 条不是结构上限；
         * 用户问「为什么固定只有 4 个」问的就是这个数字。放开的是**总上限**，
         * 单来源的 `maxCandidates` 与跨源配额不变——不会变成一路来源刷屏。
         */
        const val MAX_RESULTS = 8

        /** 单条候选最长几个字；超过就不是「联想」而是整句了 */
        const val MAX_TEXT_CHARS = 16

        /** 符号最多占两格（补位第二轮也不许超过）：它是句子收尾，不是「再补一个词」 */
        const val SYMBOL_LIMIT = 2

        /** 高置信度个人习惯下一词阈值（count>=2 的本机二元/三元组加权分 ≥ 0.90 时优先抢占第 2 格） */
        private const val HIGH_CONFIDENCE_LEARNED_THRESHOLD = 0.90

        /** 词的分数低于同族单字的这个比例时算「明显低质」，才允许单字留下（见 [familyWinner]） */
        private const val WEAK_WORD_RATIO = 0.6
    }
}
