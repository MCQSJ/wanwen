/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 端侧神经重排器的纯 Kotlin 门控策略（零 Android 依赖，JVM 单测直接断言）。
 *
 * 与离线无偏基准（`V8_gold_42m` vs `MicroCharGPT V3`）严格对齐：
 * - 仅在中文 26 键、非 T9、非英文态生效；
 * - 仅当语法模型首选句与无模型 DP 备选句均 ≥ [MIN_SENTENCE_CHARS] 字且文本不同时触发；
 * - 用户手动长按降权永远优先：任一候选在降权表中则跳过神经干预；
 * - 仅当神经模型对备选句的对数概率优势 `logP(alt) - logP(gram) > threshold` 时才晋升至第 0 位，
 *   且将原 `.gram` 首选句紧跟保留在第 1 位方便用户随时回选；
 * - 超时 / 未加载返回 `NaN`，静默回退 `.gram` 首选，绝不卡顿或崩溃。
 */
object NeuralRerankPolicy {
    const val MIN_SENTENCE_CHARS = 4
    const val DEFAULT_MARGIN_THRESHOLD = 1.0f
    const val DEFAULT_TIMEOUT_MS = 25
    const val DEFAULT_MAX_CONTEXT_CHARS = 28
    const val SHORT_PHRASE_MIN_CHARS = 1
    const val SHORT_PHRASE_MAX_CHARS = 3
    const val SHORT_PHRASE_MIN_PREFIX_CHARS = 2
    const val SHORT_PHRASE_MARGIN_THRESHOLD = 2.0f
    const val SHORT_PHRASE_FETCH_COUNT = 24
    const val SHORT_PHRASE_MAX_CANDS = 18
    const val SHORT_PHRASE_ABBREV_FETCH_COUNT = 44
    const val SHORT_PHRASE_ABBREV_MAX_CANDS = 28
    const val SINGLE_CHAR_FETCH_COUNT = 56
    const val SINGLE_CHAR_MAX_CANDS = 48
    const val SHORT_PHRASE_IDLE_MS = 320L
    const val DEFAULT_IDLE_DELAY_MS = 200
    val IDLE_DELAY_OPTIONS = listOf(120, 200, 320, 500)

    // 联想重排（仅高稳档，宁缺毋滥；标点与个人降权词一律跳过）
    const val PREDICTION_MIN_PREFIX_CHARS = 4
    const val PREDICTION_MAX_CANDS = 12
    const val PREDICTION_HIGH_MIN_MARGIN = 2.5f
    const val PREDICTION_HIGH_MIN_PROB = 0.70f
    const val PREDICTION_HIGH_MIN_GAP12 = 1.2f
    // 联想重排绝对及格线（按 len^0.7 归一化后的真实 logP）：拦下“矮子里拔将军”把不相关历史词亮 ✦
    const val PREDICTION_HIGH_MIN_NORM_SCORE = -3.8f

    // 端侧自由续写联想（复用同一份 V7.6_40M 模型做 shared-prefix KV-cached tiny beam search，0 包体增量）
    const val FREE_PRED_BEAM_WIDTH = 6
    const val FREE_PRED_MAX_CHARS = 4
    const val FREE_PRED_TOP_EMIT = 48
    const val FREE_PRED_MAX_COUNT = 2
    // V76_blend 实测收紧：-3.8f 会放行完句祝福后的低概率复读尾巴（如 新年快乐→新春 -3.11、元旦快乐→元宵节 -3.07、生日快乐→哈哈 -3.03）；
    // -2.5f 精准拦截上述噪声，同时完整保留正常高置信续写（带伞 -1.34 / 电 -0.72 / 好 -0.78 / 灯 -1.35 / 门 -1.56 / 早点休息 -2.16）
    const val FREE_PRED_MIN_NORM_SCORE = -2.5f
    const val FREE_PRED_SINGLE_MIN_SCORE = -1.8f
    const val FREE_PRED_TIMEOUT_MS = 550
    private val FREE_PRED_BAD_PREFIX = setOf('的', '了', '着', '过')
    private val FREE_PRED_BAD_SHORT_SUFFIX = setOf('的', '了', '吗', '咯', '啊', '呢', '吧')
    private val FREE_PRED_BAD_SINGLE =
        setOf(
            '的', '了', '着', '过', '地', '得', '吗', '呢', '吧', '啊', '咯', '嘛', '哦', '嗯', '噢',
            '是', '在', '有', '和', '与', '不', '没', '就', '也', '都', '很', '太', '个', '点',
            '什', '啥', '这', '那', '你', '我', '他', '她', '它', '们', '去', '来',
        )

    /** 将用户配置的触发停顿约束到受支持的档位（120 / 200 / 320 / 500 ms） */
    fun clampIdleDelayMs(ms: Int): Int =
        IDLE_DELAY_OPTIONS.minByOrNull { kotlin.math.abs(it - ms) } ?: DEFAULT_IDLE_DELAY_MS

    // 三档置信度门限（V76_blend 2027-01-01 网格审计标定：240 强语境 + 56 中性 + T9 240/56）：
    // - 2–4 字短词 HIGH (2.0, 0.82, 1.3)：晋升至第 0 位（2char T1 208/240, bad_f=5不变; T9 2char 137->176 (+39), NEU=0）
    // - 单字声母 HIGH (3.2, 0.82, 1.3)：保留高门槛防单字误晋升（守住 无畏契约+s 不误翻「式」）
    // - MEDIUM：仅插入第 1 位（原首选稳居第 0 位，保护空格键，点一下即选）
    const val SHORT_HIGH_MIN_MARGIN = 2.0f
    const val SINGLE_CHAR_HIGH_MIN_MARGIN = 3.2f
    const val SHORT_HIGH_MIN_PROB = 0.82f
    const val SHORT_HIGH_MIN_GAP12 = 1.3f
    // 中置信次选档（第 1 位空心星 ✧，不抢第 0 位空格）：接住 (1.3, 2.0] 的双词合理备选，避免与 HIGH 2.0 重叠塌缩
    const val SHORT_MEDIUM_MIN_MARGIN = 1.3f
    const val SHORT_MEDIUM_MIN_PROB = 0.65f
    // 静默尾排融合系数：score_i = neural_lp_i - β * ln(1 + rime_rank_i)（保护第 0 位不抢空格）
    // 实测 V5_40M_SOUP：2 字纯简拼 Top-5 66.7%->92.1%，1 字声母 Top-3 54.4%->70.0%（AvgR 8.71->5.90），2 字全拼 Top-3 99.6%
    const val TAIL_RERANK_BETA = 1.0f
    // 纯简拼多字词（如 `m g r` / `h f` / `q y`）保留高概率与拉开度门槛（prob>=0.85, gap12>=1.5），
    // 拦截「健康长寿是 -> 美国人 (p=0.795)」压线误翻，同时放行强语境简拼（如「我会尽快给你 + h f -> 回复 diff=3.09, p=0.95+」）
    const val PURE_ABBREV_HIGH_MIN_MARGIN = 2.5f
    const val PURE_ABBREV_HIGH_MIN_PROB = 0.85f
    const val PURE_ABBREV_HIGH_MIN_GAP12 = 1.5f
    const val PURE_ABBREV_MEDIUM_MIN_MARGIN = 2.5f
    const val PURE_ABBREV_MEDIUM_MIN_PROB = 0.70f

    // 神经标点预测/排序阈值（复用 generateUtf8 步 0 logits，零额外前向开销）
    const val NEURAL_PUNCT_MIN_LP = -2.6f // p >= 7.4%
    const val NEURAL_PUNCT_LEAD_MIN_LP = -1.386f // p >= 25%：完句态可置顶或改排静态首位标点
    const val NEURAL_PUNCT_STRONG_END_MIN_LP = -1.05f // p >= 35%：强句末标点（。！？）即使有续写词也可置顶
    const val NEURAL_PUNCT_TAIL_MIN_LP = -2.10f // p >= 12%：句中弱标点退居前 2 词之后兜底，不抢首格
    private val SENTENCE_END_PUNCT = setOf("。", "！", "？")

    // V5_40M_SOUP 实测标定：typo_single_500 p=1.1 为 +9/-0（p=1.2 为 +8/-0，p=1.0 出现 -1 回退），正常办公句 500 题 +0/-0
    const val TYPO_NORM_MIN_MARGIN = 1.1f

    // 长句（4+ 字 N-best，V5_40M_SOUP 实测标定）：
    // - HIGH > 1.8：vs V8 达 1059 (+5, 6 胜 / 1 负，较旧 1.0 的 7 胜 / 4 负误翻减少 75%，v8_neg +2/-0)；
    // - MEDIUM > 1.0：将 [1.0, 1.8] 区间稳妥放入第 1 位，不抢空格确定性同时保留召回。
    const val LONG_HIGH_MIN_MARGIN = 1.8f
    const val LONG_HIGH_MIN_PROB = 0.65f
    const val LONG_HIGH_MIN_GAP12 = 1.0f
    const val LONG_MEDIUM_MIN_MARGIN = 1.0f
    const val LONG_MEDIUM_MIN_PROB = 0.55f

    enum class NeuralTier {
        HIGH,
        MEDIUM,
    }

    data class NeuralDecision(
        val candidate: String,
        val tier: NeuralTier,
        val marginOverBase: Float,
        val runnerUpGap: Float,
        val probability: Float,
    )

    data class NeuralPunct(
        val symbol: String,
        val logProb: Float,
    )

    /**
     * 从 RIME 预编辑串中拆分“自造词/部分选词已选定的非 ASCII 汉字前缀”与“剩余未选编码”。
     * 例如 `"我们tian qi"` → `("我们", "tian qi")`，`"我们484 38"` → `("我们", "484 38")`，
     * 普通纯编码 `"wo men"` → `("", "wo men")`。
     */
    fun splitConfirmedPreedit(preedit: String): Pair<String, String> {
        if (preedit.isEmpty()) return "" to ""
        var splitAt = 0
        var hasNonAscii = false
        while (splitAt < preedit.length) {
            val ch = preedit[splitAt]
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '\'') break
            if (ch.code > 0x7F) hasNonAscii = true
            splitAt++
        }
        if (!hasNonAscii) return "" to preedit
        val confirmed = preedit.substring(0, splitAt).trim()
        val remaining = preedit.substring(splitAt).trimStart()
        return confirmed to remaining
    }

    /** 将输入框已上屏前文与组合串内已选定的汉字前缀合并清洗，供部分选词/自造词神经重排使用。 */
    fun mergeContextWithConfirmed(
        editorPrefix: String,
        confirmedPrefix: String,
    ): String {
        if (confirmedPrefix.isEmpty()) return editorPrefix
        return sanitizeContextPrefix(editorPrefix + confirmedPrefix)
    }

    /** 判断当前预编辑是否含单字母简拼段（如 `q y`、`m f`、`j i d`、`d u o y`） */
    fun hasAbbrevSegment(preedit: String): Boolean {
        if (preedit.isEmpty()) return false
        var start = 0
        for (i in preedit.indices) {
            val c = preedit[i]
            if (c == ' ' || c == '\'' || c == '\u00A0') {
                if (i - start == 1 && preedit[start].lowercaseChar() in 'a'..'z') return true
                start = i + 1
            }
        }
        return preedit.length - start == 1 && preedit[start].lowercaseChar() in 'a'..'z'
    }

    /** 判断是否为多字纯首字母简拼（如 `m g r`、`q y`，所有段均为单个 ASCII 字母且至少 2 段） */
    fun isPureAbbrev(preedit: String): Boolean {
        if (preedit.isEmpty()) return false
        var count = 0
        var start = 0
        fun checkSeg(s: Int, e: Int): Boolean {
            if (e <= s) return true
            if (e - s != 1) return false
            val c = preedit[s].lowercaseChar()
            if (c !in 'a'..'z') return false
            count++
            return true
        }
        for (i in preedit.indices) {
            val c = preedit[i]
            if (c == ' ' || c == '\'' || c == '\u00A0') {
                if (!checkSeg(start, i)) return false
                start = i + 1
            }
        }
        if (!checkSeg(start, preedit.length)) return false
        return count >= 2
    }
    fun shortPhraseFetchCountFor(
        preedit: String,
        topText: String = "",
    ): Int =
        when {
            topText.trim().length == 1 -> SINGLE_CHAR_FETCH_COUNT
            hasAbbrevSegment(preedit) -> SHORT_PHRASE_ABBREV_FETCH_COUNT
            else -> SHORT_PHRASE_FETCH_COUNT
        }

    fun shortPhraseMaxCandsFor(
        preedit: String,
        topText: String = "",
    ): Int =
        when {
            topText.trim().length == 1 -> SINGLE_CHAR_MAX_CANDS
            hasAbbrevSegment(preedit) -> SHORT_PHRASE_ABBREV_MAX_CANDS
            else -> SHORT_PHRASE_MAX_CANDS
        }

    /** 是否为纯常用汉字词（用于 2–3 字同码词安全筛选，排除英文/标点/Emoji/数字） */
    fun isAllCjk(text: String): Boolean = text.isNotEmpty() && text.all { it in '\u4E00'..'\u9FFF' }

    /**
     * 从前 K 条候选中筛选用于 2–3 字前文重排的同码纯汉字候选池（首位固定为原首选 [topText]）。
     * 若原首选或任一候选在降权表中则跳过对应项；返回少于 2 条时表示无需调用神经模型。
     */
    fun selectShortPhraseCandidates(
        topText: String,
        rawCandidates: List<String>,
        demotedWords: Set<String> = emptySet(),
        maxCount: Int = SHORT_PHRASE_MAX_CANDS,
        excludedTexts: Set<String> = emptySet(),
        maxWordLen: Int = SHORT_PHRASE_MAX_CHARS,
    ): List<String> {
        val top = topText.trim()
        if (top.length !in SHORT_PHRASE_MIN_CHARS..maxWordLen) return emptyList()
        if (!isAllCjk(top) || top in demotedWords || maxCount < 2) return emptyList()
        val out = ArrayList<String>(maxCount)
        val seen = HashSet<String>(maxCount * 2)
        out += top
        seen += top
        for (raw in rawCandidates) {
            if (out.size >= maxCount) break
            val c = raw.trim()
            if (c.length != top.length || !isAllCjk(c) || c in demotedWords || c in excludedTexts) continue
            if (seen.add(c)) out += c
        }
        return if (out.size >= 2) out else emptyList()
    }

    /**
     * 从本地联想列表中挑出纯常用汉字候选（首位固定为原首选 `rawPredictions[0]`），
     * 若首位是标点/符号或已降权词则直接跳过，避免神经模型覆盖句末标点或用户偏好。
     */
    fun selectPredictionCandidates(
        rawPredictions: List<String>,
        demotedWords: Set<String> = emptySet(),
        maxCount: Int = PREDICTION_MAX_CANDS,
    ): List<String> {
        if (rawPredictions.size < 2 || maxCount < 2) return emptyList()
        val first = rawPredictions[0].trim()
        if (!isAllCjk(first) || first in demotedWords) return emptyList()
        val out = ArrayList<String>(maxCount)
        val seen = HashSet<String>(maxCount * 2)
        out += first
        seen += first
        for (i in 1 until rawPredictions.size) {
            if (out.size >= maxCount) break
            val w = rawPredictions[i].trim()
            if (!isAllCjk(w) || w in demotedWords) continue
            if (seen.add(w)) out += w
        }
        return if (out.size >= 2) out else emptyList()
    }

    /**
     * 当联想首位是标点/符号时，跳过首位仅提取后续纯汉字词用于静默尾排（绝不覆盖第 0 位标点）。
     */
    fun selectPredictionTailPool(
        rawPredictions: List<String>,
        demotedWords: Set<String> = emptySet(),
        maxCount: Int = PREDICTION_MAX_CANDS,
    ): List<String> {
        if (rawPredictions.size < 3 || maxCount < 2) return emptyList()
        val first = rawPredictions[0].trim()
        if (isAllCjk(first)) return emptyList()
        val out = ArrayList<String>(maxCount)
        val seen = HashSet<String>(maxCount * 2)
        for (i in 1 until rawPredictions.size) {
            if (out.size >= maxCount) break
            val w = rawPredictions[i].trim()
            if (!isAllCjk(w) || w in demotedWords) continue
            if (seen.add(w)) out += w
        }
        return if (out.size >= 2) out else emptyList()
    }

    /**
     * 联想重排仅使用高稳档（宁缺毋滥）：
     * 1. 按 `len^0.7` 对不同长度候选做温和长度归一化，避免短词仅凭字数少碾压长短语；
     * 2. 胜出词归一化真实 logP 必须过绝对及格线（`>= -3.8`），防止两个都不搭边的历史词“矮子里拔将军”误亮 ✦；
     * 3. 相对优势满足 `margin > 2.5 && prob >= 0.70 && gap12 >= 1.2`；胜出词置 #0，原 #0 紧跟在 #1。
     */
    fun decidePredictionAlternative(
        candidates: List<String>,
        scores: FloatArray?,
    ): NeuralDecision? {
        if (scores == null || candidates.size < 2 || scores.size != candidates.size) return null
        val norm = FloatArray(scores.size) { Float.NaN }
        for (i in scores.indices) {
            val s = scores[i]
            if (s.isNaN() || !s.isFinite()) continue
            val len = candidates[i].length.coerceAtLeast(1)
            val denom = if (len == 1) 1.0 else Math.pow(len.toDouble(), 0.7)
            norm[i] = (s.toDouble() / denom).toFloat()
        }
        val base = norm[0]
        if (base.isNaN() || !base.isFinite()) return null
        var bestIdx = 0
        var maxScore = base
        var secondScore = Float.NEGATIVE_INFINITY
        for (i in 1 until norm.size) {
            val s = norm[i]
            if (s.isNaN() || !s.isFinite()) continue
            if (s > maxScore) {
                secondScore = maxScore
                maxScore = s
                bestIdx = i
            } else if (s > secondScore) {
                secondScore = s
            }
        }
        if (bestIdx == 0 || !secondScore.isFinite()) return null
        if (maxScore < PREDICTION_HIGH_MIN_NORM_SCORE) return null
        var expSum = 0.0
        var winExp = 0.0
        for (i in norm.indices) {
            val s = norm[i]
            if (s.isNaN() || !s.isFinite()) continue
            val e = kotlin.math.exp((s - maxScore).toDouble())
            expSum += e
            if (i == bestIdx) winExp = e
        }
        if (expSum <= 0.0 || !expSum.isFinite()) return null
        val prob = (winExp / expSum).toFloat()
        val margin0 = maxScore - base
        val gap12 = maxScore - secondScore
        return if (margin0 > PREDICTION_HIGH_MIN_MARGIN &&
            prob >= PREDICTION_HIGH_MIN_PROB &&
            gap12 >= PREDICTION_HIGH_MIN_GAP12
        ) {
            NeuralDecision(candidates[bestIdx], NeuralTier.HIGH, margin0, gap12, prob)
        } else {
            null
        }
    }

    /**
     * 从批量共享前缀打分结果中挑出显著胜出的备选（索引 `> 0`）。
     * 仅当最高分较原首选（索引 `0`）严格超过 [threshold] 且分数有限时返回 `Pair(winner, margin)`。
     */
    fun pickWinningAlternative(
        candidates: List<String>,
        scores: FloatArray?,
        threshold: Float,
    ): Pair<String, Float>? {
        if (scores == null || candidates.size < 2 || scores.size != candidates.size) return null
        val base = scores[0]
        if (base.isNaN() || !base.isFinite()) return null
        var bestIdx = 0
        var bestScore = base
        for (i in 1 until scores.size) {
            val s = scores[i]
            if (s.isNaN() || !s.isFinite()) continue
            if (s > bestScore) {
                bestScore = s
                bestIdx = i
            }
        }
        val margin = bestScore - base
        return if (bestIdx > 0 && margin > threshold) candidates[bestIdx] to margin else null
    }

    /**
     * 三档置信度决策（高稳放 #0 / 中可信放 #1 / 低置信跳过）：
     * 仅考虑最高分备选（索引 `> 0` 且严格高于原首选 `scores[0]`），计算池内 softmax 概率 `p`
     * 与整体第一、二名分差 `gap12`。非有限分数安全忽略；任何异常返回 `null`。
     */
    fun decideAlternative(
        candidates: List<String>,
        scores: FloatArray?,
        isLongMode: Boolean,
        allowMedium: Boolean = true,
        isPureAbbrev: Boolean = false,
    ): NeuralDecision? {
        if (scores == null || candidates.size < 2 || scores.size != candidates.size) return null
        val base = scores[0]
        if (base.isNaN() || !base.isFinite()) return null
        var bestIdx = 0
        var maxScore = base
        var secondScore = Float.NEGATIVE_INFINITY
        for (i in 1 until scores.size) {
            val s = scores[i]
            if (s.isNaN() || !s.isFinite()) continue
            if (s > maxScore) {
                secondScore = maxScore
                maxScore = s
                bestIdx = i
            } else if (s > secondScore) {
                secondScore = s
            }
        }
        if (bestIdx == 0 || !secondScore.isFinite()) return null
        var expSum = 0.0
        var winExp = 0.0
        for (i in scores.indices) {
            val s = scores[i]
            if (s.isNaN() || !s.isFinite()) continue
            val e = kotlin.math.exp((s - maxScore).toDouble())
            expSum += e
            if (i == bestIdx) winExp = e
        }
        if (expSum <= 0.0 || !expSum.isFinite()) return null
        val prob = (winExp / expSum).toFloat()
        val margin0 = maxScore - base
        val gap12 = maxScore - secondScore
        val tier =
            when {
                isLongMode ->
                    when {
                        margin0 > LONG_HIGH_MIN_MARGIN && prob >= LONG_HIGH_MIN_PROB && gap12 >= LONG_HIGH_MIN_GAP12 ->
                            NeuralTier.HIGH
                        allowMedium && margin0 > LONG_MEDIUM_MIN_MARGIN && prob >= LONG_MEDIUM_MIN_PROB ->
                            NeuralTier.MEDIUM
                        else -> null
                    }
                isPureAbbrev ->
                    when {
                        margin0 > PURE_ABBREV_HIGH_MIN_MARGIN &&
                            prob >= PURE_ABBREV_HIGH_MIN_PROB &&
                            gap12 >= PURE_ABBREV_HIGH_MIN_GAP12 ->
                            NeuralTier.HIGH
                        allowMedium &&
                            margin0 > PURE_ABBREV_MEDIUM_MIN_MARGIN &&
                            prob >= PURE_ABBREV_MEDIUM_MIN_PROB ->
                            NeuralTier.MEDIUM
                        else -> null
                    }
                else -> {
                    val highMargin = if (candidates[0].length == 1) SINGLE_CHAR_HIGH_MIN_MARGIN else SHORT_HIGH_MIN_MARGIN
                    when {
                        margin0 > highMargin && prob >= SHORT_HIGH_MIN_PROB && gap12 >= SHORT_HIGH_MIN_GAP12 ->
                            NeuralTier.HIGH
                        allowMedium && margin0 > SHORT_MEDIUM_MIN_MARGIN && prob >= SHORT_MEDIUM_MIN_PROB ->
                            NeuralTier.MEDIUM
                        else -> null
                    }
                }
            }
        return tier?.let { NeuralDecision(candidates[bestIdx], it, margin0, gap12, prob) }
    }

    /**
     * 错拼态专用「均分防过切」决策（仅在 `TypoFallbackEngine.isTypoNormEligible == true` 时调用）：
     * 对候选计算每字均分 `logP / (len + 1)`，仅当最高分较原首选高出 [TYPO_NORM_MIN_MARGIN]（实测
     * 500 题错拼 `+14 / 0 回退`、500 题正常办公句受门控保护 `0 误伤`）才返回 `HIGH`。
     */
    fun decideTypoNormAlternative(
        candidates: List<String>,
        scores: FloatArray?,
        threshold: Float = TYPO_NORM_MIN_MARGIN,
    ): NeuralDecision? {
        if (scores == null || candidates.size < 2 || scores.size != candidates.size) return null
        val baseRaw = scores[0]
        if (baseRaw.isNaN() || !baseRaw.isFinite()) return null
        val baseMean = baseRaw / (candidates[0].length + 1).coerceAtLeast(1)
        var bestIdx = 0
        var bestMean = baseMean
        var secondMean = Float.NEGATIVE_INFINITY
        for (i in 1 until scores.size) {
            val raw = scores[i]
            if (raw.isNaN() || !raw.isFinite()) continue
            // 仅允许等长或更短的候选替换过切长句，避免 RIME 自动补全（如 国家安全 -> 国家安全委员会）被均分误提拔
            if (candidates[i].length > candidates[0].length) continue
            val mean = raw / (candidates[i].length + 1).coerceAtLeast(1)
            if (mean > bestMean) {
                secondMean = bestMean
                bestMean = mean
                bestIdx = i
            } else if (mean > secondMean) {
                secondMean = mean
            }
        }
        val margin = bestMean - baseMean
        if (bestIdx == 0 || margin <= threshold) return null
        val gap12 = if (secondMean.isFinite()) bestMean - secondMean else margin
        return NeuralDecision(candidates[bestIdx], NeuralTier.HIGH, margin, gap12, 1.0f)
    }

    /**
     * 中可信档放置：原第 0 位（`.gram` 首选）纹丝不动保护空格键，
     * 将 [altRow] 放入第 1 位（若第 1 位已有「纠错」提示则顺延至第 2 位），并去重其余位置的相同词。
     */
    fun <T> placeAtSecond(
        rows: List<T>,
        altRow: T,
        textOf: (T) -> String,
        isCorrectionRow: (T) -> Boolean = { false },
    ): List<T> {
        if (rows.isEmpty()) return listOf(altRow)
        val altText = textOf(altRow)
        if (textOf(rows[0]) == altText) return rows
        val insertAt =
            if (rows.size >= 2 && isCorrectionRow(rows[1])) {
                2
            } else {
                1
            }
        val out = ArrayList<T>(rows.size + 1)
        out += rows[0]
        var inserted = false
        for (i in 1 until rows.size) {
            if (!inserted && out.size == insertAt) {
                out += altRow
                inserted = true
            }
            if (textOf(rows[i]) != altText) out += rows[i]
        }
        if (!inserted) out += altRow
        return out
    }

    /**
     * 计算除原第 0 位外其余已打分候选的静默尾排顺序（零额外推理开销）：
     * `blended = neural_lp - beta * ln(1 + rimeRank)`，按融合分降序排列，平分保留原引擎顺序。
     * 候选数 `< 3` 或分数非法时返回空列表。
     */
    fun computeTailOrder(
        candidates: List<String>,
        scores: FloatArray?,
        beta: Float = TAIL_RERANK_BETA,
    ): List<String> {
        if (scores == null || candidates.size < 3 || scores.size != candidates.size) return emptyList()
        data class Entry(
            val text: String,
            val rimeIndex: Int,
            val blended: Double,
        )
        val entries = ArrayList<Entry>(candidates.size - 1)
        for (i in 1 until candidates.size) {
            val s = scores[i]
            if (s.isNaN() || !s.isFinite()) continue
            val b = s.toDouble() - beta.toDouble() * kotlin.math.ln(1.0 + i.toDouble())
            entries += Entry(candidates[i], i, b)
        }
        if (entries.size < 2) return emptyList()
        entries.sortWith(compareByDescending<Entry> { it.blended }.thenBy { it.rimeIndex })
        return entries.map { it.text }
    }

    /**
     * 对不含第 0 位基线的纯尾排池（如首位为标点后的中文联想词）按 `neural_lp - beta * ln(1 + rank)` 排序。
     */
    fun computeRankedOrder(
        candidates: List<String>,
        scores: FloatArray?,
        beta: Float = TAIL_RERANK_BETA,
        rankOffset: Int = 1,
    ): List<String> {
        if (scores == null || candidates.size < 2 || scores.size != candidates.size) return emptyList()
        data class Entry(
            val text: String,
            val origIndex: Int,
            val blended: Double,
        )
        val entries = ArrayList<Entry>(candidates.size)
        for (i in candidates.indices) {
            val s = scores[i]
            if (s.isNaN() || !s.isFinite()) continue
            val rank = (i + rankOffset).coerceAtLeast(1)
            val b = s.toDouble() - beta.toDouble() * kotlin.math.ln(1.0 + rank.toDouble())
            entries += Entry(candidates[i], i, b)
        }
        if (entries.size < 2) return emptyList()
        entries.sortWith(compareByDescending<Entry> { it.blended }.thenBy { it.origIndex })
        return entries.map { it.text }
    }

    /**
     * 按 [tailOrder] 原地重排池内候选的槽位，绝不改变：
     * - 前 [protectedTopCount] 位（保住空格首选及晋升/回选位）；
     * - 紧随其后的「纠错」槽位；
     * - 不在 [tailOrder] 内的其它行（如长词补全、Emoji）的原始槽位；
     * - 每一行自带的 `engineIndex` 与注释字段。
     */
    fun <T> applyTailOrder(
        rows: List<T>,
        tailOrder: List<String>,
        textOf: (T) -> String,
        protectedTopCount: Int = 1,
        isCorrectionRow: (T) -> Boolean = { false },
    ): List<T> {
        if (tailOrder.size < 2 || rows.size <= protectedTopCount + 1) return rows
        var start = protectedTopCount.coerceAtLeast(0)
        if (start < rows.size && isCorrectionRow(rows[start])) start++
        if (start >= rows.size - 1) return rows
        val rankMap = HashMap<String, Int>(tailOrder.size * 2)
        tailOrder.forEachIndexed { idx, text -> rankMap[text] = idx }
        val slotIndices = ArrayList<Int>(tailOrder.size)
        val slotItems = ArrayList<T>(tailOrder.size)
        for (i in start until rows.size) {
            val item = rows[i]
            if (textOf(item) in rankMap) {
                slotIndices += i
                slotItems += item
            }
        }
        if (slotIndices.size < 2) return rows
        val sorted = slotItems.sortedBy { rankMap[textOf(it)] ?: Int.MAX_VALUE }
        var changed = false
        for (k in slotIndices.indices) {
            if (sorted[k] !== slotItems[k]) {
                changed = true
                break
            }
        }
        if (!changed) return rows
        val out = ArrayList(rows)
        for (k in slotIndices.indices) {
            out[slotIndices[k]] = sorted[k]
        }
        return out
    }

    /**
     * 统一在主候选栏与展开面板上叠加神经晋升（`HIGH`/`MEDIUM`）与静默尾排：
     * - 保证主栏与展开层顺序严格一致；
     * - 当 `MEDIUM` 因 `"纠错"` 槽位顺延至 `#2` 时，自动将尾排保护窗扩至 `altPos + 1`，
     *   防止 `applyTailOrder` 把刚放置的神经候选排走。
     */
    fun <T> applyNeuralOverlay(
        rows: List<T>,
        promotedGram: String?,
        promotedAltRow: T?,
        promotedTier: NeuralTier,
        tailGram: String?,
        tailOrder: List<String>,
        demotedWords: Set<String>,
        textOf: (T) -> String,
        isAltRow: (T) -> Boolean,
        isCorrectionRow: (T) -> Boolean,
    ): Pair<List<T>, Boolean> {
        var out = rows
        var promotedApplied = false
        if (promotedGram != null && promotedAltRow != null &&
            out.firstOrNull()?.let(textOf) == promotedGram &&
            promotedGram !in demotedWords && textOf(promotedAltRow) !in demotedWords
        ) {
            out =
                if (promotedTier == NeuralTier.HIGH) {
                    promoteToTop(out, promotedAltRow, textOf)
                } else {
                    placeAtSecond(out, promotedAltRow, textOf, isCorrectionRow)
                }
            promotedApplied = true
        }
        if (tailGram != null && tailOrder.size >= 2 &&
            (out.firstOrNull()?.let(textOf) == tailGram || promotedApplied) &&
            tailGram !in demotedWords
        ) {
            val protectedCount =
                if (promotedApplied) {
                    val altPos = out.indexOfFirst(isAltRow)
                    if (altPos >= 0) maxOf(2, altPos + 1) else 2
                } else {
                    1
                }
            out = applyTailOrder(out, tailOrder, textOf, protectedCount, isCorrectionRow)
        }
        return out to promotedApplied
    }

    /** 与 MicroCharGPT V3 词表严格对齐的 7 个核心中文标点 */
    private val CORE_CONTEXT_PUNCT = setOf('，', '。', '！', '？', '；', '：', '、')

    /**
     * 清洗光标前文（供 V3 带标点跨子句重排使用，严格隐私与抗噪边界）：
     * - 遇到换行符截断，不跨段拼接历史消息；
     * - 仅保留尾部连续的常用汉字与 7 个核心中文标点，遇到 ASCII/空格/URL/数字/emoji 立即截断；
     * - 若尾部仅剩标点（不含任何汉字）则返回空串；
     * - 最多保留最后 [maxChars] 个字符，配合共享前缀 KV 缓存几乎零额外 `lm_head` 开销。
     */
    fun sanitizeContextPrefix(
        raw: String?,
        maxChars: Int = DEFAULT_MAX_CONTEXT_CHARS,
    ): String {
        if (raw.isNullOrEmpty() || maxChars <= 0) return ""
        val afterNewline = raw.substringAfterLast('\n').substringAfterLast('\r')
        if (afterNewline.isEmpty()) return ""
        var start = afterNewline.length
        var hasCjk = false
        while (start > 0) {
            val ch = afterNewline[start - 1]
            val isCjk = ch in '\u4E00'..'\u9FFF'
            if (!isCjk && ch !in CORE_CONTEXT_PUNCT) break
            if (isCjk) hasCjk = true
            start--
        }
        if (!hasCjk) return ""
        val slice = afterNewline.substring(start)
        val trimmed = if (slice.length > maxChars) slice.substring(slice.length - maxChars) else slice
        return if (trimmed.any { it in '\u4E00'..'\u9FFF' }) trimmed else ""
    }

    /**
     * 从已清洗的统一光标前文派生给 RIME `.gram` 的 `preceding_text`：
     * 截去最后一个核心标点之前的子句（避免逗号断词匹配），并限长至 [maxChars]（对齐 `collocation_max_length = 8`）。
     */
    fun toRimePreceding(
        sanitizedPrefix: String,
        maxChars: Int = 8,
    ): String {
        if (sanitizedPrefix.isEmpty() || maxChars <= 0) return ""
        val lastPunct = sanitizedPrefix.indexOfLast { it in CORE_CONTEXT_PUNCT }
        val clause = if (lastPunct >= 0) sanitizedPrefix.substring(lastPunct + 1) else sanitizedPrefix
        if (clause.isEmpty()) return ""
        return if (clause.length > maxChars) clause.substring(clause.length - maxChars) else clause
    }

    /** 判断当前帧是否允许调用神经重排器（前置轻量门控，短路避免无谓 JNI 调用） */
    fun shouldAttempt(
        enabled: Boolean,
        asciiMode: Boolean,
        t9Active: Boolean,
        hasLocalPredictions: Boolean,
        topEngineText: String?,
        gramSentence: String?,
        altSentence: String?,
        demotedWords: Set<String> = emptySet(),
    ): Boolean {
        if (!enabled || asciiMode || t9Active || hasLocalPredictions) return false
        val top = topEngineText?.trim().orEmpty()
        val gram = gramSentence?.trim().orEmpty()
        val alt = altSentence?.trim().orEmpty()
        if (gram.length < MIN_SENTENCE_CHARS || alt.length < MIN_SENTENCE_CHARS) return false
        if (gram == alt || top != gram) return false
        if (gram in demotedWords || alt in demotedWords) return false
        return true
    }

    /** 根据 `diff = logP(alt) - logP(gram)` 判断是否晋升备选句至首位 */
    fun shouldPromoteAlt(
        diffAltMinusGram: Float,
        threshold: Float = DEFAULT_MARGIN_THRESHOLD,
    ): Boolean = !diffAltMinusGram.isNaN() && diffAltMinusGram.isFinite() && diffAltMinusGram > threshold

    /**
     * 安全晋升备选句至首位：原列表第 0 位（`.gram` 首选）顺延至第 1 位，
     * 去除列表内可能重复出现的 `altText`，绝不破坏其余引擎行索引。
     */
    fun <T> promoteToTop(
        rows: List<T>,
        altRow: T,
        textOf: (T) -> String,
    ): List<T> {
        val altText = textOf(altRow)
        val out = ArrayList<T>(rows.size + 1)
        out += altRow
        for (row in rows) {
            if (textOf(row) != altText) out += row
        }
        return out
    }

    /**
     * 过滤 C++ `generateUtf8()` 返回的 `"word\tscore"` 自由续写候选：
     * - 仅保留 2–4 字纯汉字、命中本机已加载干净词表（零额外资产，杜绝生造怪词）；
     * - 拦截个人降权词、单字紧邻复读（`prefix.endsWith`）与多字词 16 字窗口复读、黏连残片；
     * - 消除「单字 + 以该字开头的多字词」前缀撞车（如 `安全/安`、`支持/支`）；
     * - 超过 2 条时对同 2 字前缀去重保持多样性。
     */
    fun parseAndFilterFreePredictions(
        prefix: String,
        rawEntries: List<String>,
        knownWords: Set<String>,
        demotedWords: Set<String> = emptySet(),
        maxCount: Int = FREE_PRED_MAX_COUNT,
        minNormScore: Float = FREE_PRED_MIN_NORM_SCORE,
    ): List<String> {
        if (rawEntries.isEmpty() || knownWords.isEmpty() || maxCount <= 0) return emptyList()
        val multiTailWin = if (prefix.length > 16) prefix.substring(prefix.length - 16) else prefix
        val out = ArrayList<String>(maxCount)
        val seen = HashSet<String>(maxCount * 2)
        val seen2 = HashSet<String>(maxCount * 2)
        for (entry in rawEntries) {
            val tab = entry.indexOf('\t')
            if (tab <= 0 || tab >= entry.length - 1) continue
            val word = entry.substring(0, tab)
            val score = entry.substring(tab + 1).toFloatOrNull() ?: continue
            if (!score.isFinite() || !isAllCjk(word)) continue
            if (word in demotedWords) continue
            if (word.length == 1) {
                if (prefix.endsWith(word)) continue
                if (score < FREE_PRED_SINGLE_MIN_SCORE || word[0] in FREE_PRED_BAD_SINGLE) continue
                if (out.any { it.length >= 2 && it[0] == word[0] }) continue
                if (!seen.add(word)) continue
                out += word
                if (out.size >= maxCount) break
                continue
            }
            if (multiTailWin.isNotEmpty() && word in multiTailWin) continue
            if (score < minNormScore || word.length !in 2..4) continue
            if (word !in knownWords) continue
            if (word[0] in FREE_PRED_BAD_PREFIX) continue
            if (word.length <= 2 && word.last() in FREE_PRED_BAD_SHORT_SUFFIX) continue
            if (!seen.add(word)) continue
            val p2 = word.substring(0, 2)
            if (out.size >= 2 && p2 in seen2) continue
            val singleIdx = out.indexOfFirst { it.length == 1 && it[0] == word[0] }
            if (singleIdx >= 0) {
                out[singleIdx] = word
                seen2.add(p2)
                continue
            }
            seen2.add(p2)
            out += word
            if (out.size >= maxCount) break
        }
        return out
    }

    /**
     * 将自由续写词融合进联想列表（主栏槽位严格分层）：
     * 1. 保留首位强句末标点；
     * 2. 保护最多 [maxProtectedLearned] 个用户个人学习词（`LearnedTrigram` / `LearnedNext`），不被通用模型挤出主栏；
     * 3. 紧接着放入精简后的神经自由续写词（默认上限 2 条）；
     * 4. 其余静态联想词去重顺延兜底。
     */
    fun mergeFreePredictions(
        staticPredictions: List<String>,
        freePredictions: List<String>,
        learnedWords: Set<String> = emptySet(),
        maxProtectedLearned: Int = 2,
    ): List<String> {
        if (freePredictions.isEmpty()) return staticPredictions
        val out = ArrayList<String>(staticPredictions.size + freePredictions.size)
        val seen = HashSet<String>((staticPredictions.size + freePredictions.size) * 2)
        val startIdx =
            if (staticPredictions.isNotEmpty() && SymbolRules.isSymbol(staticPredictions[0])) {
                if (seen.add(staticPredictions[0])) out += staticPredictions[0]
                1
            } else {
                0
            }
        if (learnedWords.isNotEmpty() && maxProtectedLearned > 0) {
            var kept = 0
            for (i in startIdx until staticPredictions.size) {
                val w = staticPredictions[i]
                if (w in learnedWords && seen.add(w)) {
                    out += w
                    kept++
                    if (kept >= maxProtectedLearned) break
                }
            }
        }
        for (w in freePredictions) {
            if (seen.add(w)) out += w
        }
        for (i in startIdx until staticPredictions.size) {
            val w = staticPredictions[i]
            if (seen.add(w)) out += w
        }
        return out
    }

    /**
     * 从 C++ `generateUtf8()` 返回的 `"token\tscore"` 条目中提取步 0 核心中文标点分布。
     * 仅保留 7 个核心中文全角标点、合法有限分值、达到 [minLogProb] 且不在个人降权表中的标点，按分数降序。
     */
    fun parseNeuralPunctuation(
        rawEntries: List<String>,
        demotedWords: Set<String> = emptySet(),
        maxCount: Int = 3,
        minLogProb: Float = NEURAL_PUNCT_MIN_LP,
    ): List<NeuralPunct> {
        if (rawEntries.isEmpty() || maxCount <= 0) return emptyList()
        val bestBySym = LinkedHashMap<String, Float>(4)
        for (entry in rawEntries) {
            val tab = entry.indexOf('\t')
            if (tab != 1 || tab >= entry.length - 1) continue
            val ch = entry[0]
            if (ch !in CORE_CONTEXT_PUNCT) continue
            val sym = ch.toString()
            if (sym in demotedWords) continue
            val lp = entry.substring(tab + 1).toFloatOrNull() ?: continue
            if (!lp.isFinite() || lp < minLogProb) continue
            val prev = bestBySym[sym]
            if (prev == null || lp > prev) bestBySym[sym] = lp
        }
        if (bestBySym.isEmpty()) return emptyList()
        return bestBySym.entries
            .sortedByDescending { it.value }
            .take(maxCount)
            .map { NeuralPunct(it.key, it.value) }
    }

    /**
     * 将神经模型步 0 标点预测/排序融合进空闲联想列表，返回 `(融合后列表, 是否由神经标点更新了第 0 格)`：
     * 1. **个人习惯绝对优先**：若第 0 格是用户自己学到的标点（`learned-symbol`），永不顶替第 0 格；
     * 2. **静态首位标点神经重排**：若第 0 格起为静态规则标点，按神经分数重排并可在强置信时置入更准的神经标点；
     * 3. **完句 / 强句末自动补标点**：无首位标点时，完句态（`!hasFreeWords` 且 `lp >= -1.386`）或强句末（`。！？` 且 `lp >= -1.05`）
     *    将首选标点置入第 0 格并标 `✦`；
     * 4. **句中克制兜底**：句中逗号等中等置信标点（`lp >= -2.10`）绝不抢首格，仅在符号未满配额时插入前 2 个词之后；
     * 5. 严格遵守全局符号配额上限 [symbolLimit]（默认 2 条）。
     */
    fun applyNeuralPunctuation(
        orderedLocal: List<String>,
        neuralPuncts: List<NeuralPunct>,
        learnedSymbols: Set<String> = emptySet(),
        hasFreeWords: Boolean = false,
        symbolLimit: Int = SmartPredictionEngine.SYMBOL_LIMIT,
    ): Pair<List<String>, String?> {
        if (neuralPuncts.isEmpty() || symbolLimit <= 0) return orderedLocal to null
        val scoreMap = HashMap<String, Float>(neuralPuncts.size * 2)
        for (p in neuralPuncts) scoreMap[p.symbol] = p.logProb
        val topPunct = neuralPuncts.first()
        val origFirst = orderedLocal.firstOrNull()
        val firstIsSymbol = origFirst != null && SymbolRules.isSymbol(origFirst)
        val firstIsLearnedSymbol = firstIsSymbol && origFirst in learnedSymbols

        var working: List<String> = orderedLocal
        var allowLeadBadge = false
        if (firstIsLearnedSymbol) {
            // 保护第 0 格个人学习标点；若其余非学习标点被神经打分，可在其后按分数重排
            val headSym = orderedLocal[0]
            val rest = orderedLocal.drop(1)
            val restWords = rest.filterNot { SymbolRules.isSymbol(it) }
            val restSyms = rest.filter { SymbolRules.isSymbol(it) }
            if (restSyms.size >= 2) {
                val sortedRestSyms =
                    restSyms.sortedWith(
                        compareByDescending<String> { scoreMap[it] ?: Float.NEGATIVE_INFINITY },
                    )
                working = listOf(headSym) + sortedRestSyms + restWords
            }
        } else if (firstIsSymbol) {
            // 静态规则给出的首位标点：用神经分数直接重排（必要时把更强神经标点放到第 0 格）
            val leadSymCount = orderedLocal.takeWhile { SymbolRules.isSymbol(it) }.size
            val leadSyms = orderedLocal.take(leadSymCount)
            val tail = orderedLocal.drop(leadSymCount)
            val mergedSyms = ArrayList<String>(leadSyms.size + 1)
            if (topPunct.logProb >= NEURAL_PUNCT_LEAD_MIN_LP && topPunct.symbol !in leadSyms) {
                mergedSyms += topPunct.symbol
            }
            mergedSyms += leadSyms
            val rerankedSyms =
                mergedSyms
                    .distinct()
                    .sortedWith(
                        compareByDescending<String> { scoreMap[it] ?: Float.NEGATIVE_INFINITY }
                            .thenBy { leadSyms.indexOf(it).let { idx -> if (idx >= 0) idx else Int.MAX_VALUE } },
                    )
                    .take(minOf(symbolLimit, maxOf(leadSymCount, 1)))
            val dedupTail = tail.filterNot { it in rerankedSyms }
            working = rerankedSyms + dedupTail
            allowLeadBadge = true
        } else {
            val strongLead =
                (!hasFreeWords && topPunct.logProb >= NEURAL_PUNCT_LEAD_MIN_LP) ||
                    (topPunct.symbol in SENTENCE_END_PUNCT && topPunct.logProb >= NEURAL_PUNCT_STRONG_END_MIN_LP)
            if (strongLead) {
                working = listOf(topPunct.symbol) + orderedLocal.filterNot { it == topPunct.symbol }
                allowLeadBadge = true
            } else if (topPunct.logProb >= NEURAL_PUNCT_TAIL_MIN_LP) {
                // 句中弱标点：若已有退让标点则按神经分重排；否则插入前 2 词之后兜底，不抢第 0 格（也不亮 ✦）
                val existingSyms = orderedLocal.filter { SymbolRules.isSymbol(it) }
                if (existingSyms.isNotEmpty()) {
                    val mergedSyms =
                        (existingSyms + topPunct.symbol)
                            .distinct()
                            .sortedWith(
                                compareByDescending<String> { scoreMap[it] ?: Float.NEGATIVE_INFINITY }
                                    .thenBy { existingSyms.indexOf(it).let { idx -> if (idx >= 0) idx else Int.MAX_VALUE } },
                            )
                            .take(symbolLimit)
                    val wordsOnly = orderedLocal.filterNot { SymbolRules.isSymbol(it) }
                    val insertAt = minOf(2, wordsOnly.size)
                    working = wordsOnly.take(insertAt) + mergedSyms + wordsOnly.drop(insertAt)
                } else {
                    val insertAt = minOf(2, orderedLocal.size)
                    working = orderedLocal.take(insertAt) + topPunct.symbol + orderedLocal.drop(insertAt)
                }
            }
        }

        // 全局符号配额守卫（<= symbolLimit）
        val capped = ArrayList<String>(working.size)
        var symCount = 0
        for (item in working) {
            if (SymbolRules.isSymbol(item)) {
                if (symCount >= symbolLimit) continue
                symCount++
            }
            capped += item
        }
        val newFirst = capped.firstOrNull()
        val promotedPunct =
            if (allowLeadBadge && newFirst != null && newFirst != origFirst && SymbolRules.isSymbol(newFirst) && newFirst in scoreMap) {
                newFirst
            } else {
                null
            }
        return capped to promotedPunct
    }
}
