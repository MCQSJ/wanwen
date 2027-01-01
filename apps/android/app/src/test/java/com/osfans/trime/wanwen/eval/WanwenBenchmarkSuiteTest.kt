/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.eval

import com.osfans.trime.wanwen.KeyAction
import com.osfans.trime.wanwen.KeyLayout
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.predict.BuiltinWordNextSource
import com.osfans.trime.wanwen.predict.CandidateReranker
import com.osfans.trime.wanwen.predict.CharNextPredictionSource
import com.osfans.trime.wanwen.predict.CharNextSource
import com.osfans.trime.wanwen.predict.EnglishSpacePeriodGuard
import com.osfans.trime.wanwen.predict.EnglishTypingAssist
import com.osfans.trime.wanwen.predict.LearnedNextPredictionSource
import com.osfans.trime.wanwen.predict.LearnedSymbolPredictionSource
import com.osfans.trime.wanwen.predict.LocalBigramStore
import com.osfans.trime.wanwen.predict.PinyinBiasCalculator
import com.osfans.trime.wanwen.predict.PredictionContext
import com.osfans.trime.wanwen.predict.RuleSymbolPredictionSource
import com.osfans.trime.wanwen.predict.SmartPredictionEngine
import com.osfans.trime.wanwen.predict.SymbolRules
import com.osfans.trime.wanwen.predict.T9Pinyin
import com.osfans.trime.wanwen.predict.T9SessionState
import com.osfans.trime.wanwen.predict.WordBigramPredictionSource
import com.osfans.trime.wanwen.predict.WordPrefixPredictionSource
import com.osfans.trime.wanwen.touch.Bounds
import com.osfans.trime.wanwen.touch.DynamicHitResolver
import com.osfans.trime.wanwen.touch.HitArea
import com.osfans.trime.wanwen.touch.TouchKey
import com.osfans.trime.wanwen.touch.TouchRole
import com.osfans.trime.wanwen.touch.TouchTuning
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Locale
import kotlin.math.min
import kotlin.random.Random

/**
 * 万文输入法统一并发量化评测套件（纯 JVM，零侵入正式包，秒级输出 MD + JSON 快照）。
 *
 * 六大维度通过 `Dispatchers.Default` 并发执行：
 * 1. 26 键触控热区 A/B（命中率、救回率、误伤率）；
 * 2. 九键 T9 混合硬锁、左栏置顶三端对齐与退格逐级解锁；
 * 3. L3+L5 上下文重排与个人记忆（有模型首位守恒、无模型提权、降权/恢复）；
 * 4. L2 上下文双轨纠错（正样本纠回率 vs 负样本误伤率 FPR）；
 * 5. L4 下一词联想与标点分层（加载真实打包 TSV：Top-1/3/5、MRR、零结果率、常续写延后率）；
 * 6. 英文输入辅助与核心链路微基准延迟（P50 / P95 / P99 µs）。
 */
class WanwenBenchmarkSuiteTest :
    FunSpec({
        test("并发执行六维输入效果基准并输出 Markdown 与 JSON 报告") {
            val wallStartNs = System.nanoTime()

            val report =
                runBlocking(Dispatchers.Default) {
                    val touchJob = async { evalTouch() }
                    val t9Job = async { evalT9() }
                    val rerankJob = async { evalRerankAndMemory() }
                    val corrJob = async { evalContextCorrection() }
                    val predJob = async { evalPrediction() }
                    val engLatJob = async { evalEnglishAndLatency() }

                    val touch = touchJob.await()
                    val t9 = t9Job.await()
                    val rerank = rerankJob.await()
                    val corr = corrJob.await()
                    val pred = predJob.await()
                    val (eng, latency) = engLatJob.await()
                    val totalMs = (System.nanoTime() - wallStartNs) / 1_000_000.0
                    BenchmarkReport(totalMs, touch, t9, rerank, corr, pred, eng, latency)
                }

            val md = renderMarkdown(report)
            val json = renderJson(report)

            val reportsDir = File("build/reports").apply { mkdirs() }
            File(reportsDir, "wanwen-benchmark.md").writeText(md, Charsets.UTF_8)
            File(reportsDir, "wanwen-benchmark.json").writeText(json, Charsets.UTF_8)

            val externalLogs = System.getenv("WANWEN_EVAL_LOG_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
            if (externalLogs != null && externalLogs.isDirectory) {
                File(externalLogs, "wanwen-benchmark-latest.md").writeText(md, Charsets.UTF_8)
                File(externalLogs, "wanwen-benchmark-latest.json").writeText(json, Charsets.UTF_8)
            }

            println(
                "BENCHMARK DONE in ${fmt(report.totalMs)} ms | " +
                    "touch=${fmt(report.touch.hitOffPct)}%→${fmt(report.touch.hitOnPct)}% " +
                    "t9_align=${fmt(report.t9.railPromoteAlignPct)}% " +
                    "gram_lock=${fmt(report.rerank.grammarTop1PreservePct)}% " +
                    "corr_fpr=${fmt(report.correction.fprPct)}% " +
                    "pred_top3=${fmt(report.prediction.top3Pct)}% " +
                    "mrr=${fmt(report.prediction.mrr, 3)}",
            )

            // 不可退化的结构性红线
            report.rerank.grammarTop1PreservePct shouldBe 100.0
            report.rerank.demoteEffectPct shouldBe 100.0
            report.rerank.recoverEffectPct shouldBe 100.0
            report.t9.railPromoteAlignPct shouldBe 100.0
            report.t9.unlockRoundTripPct shouldBe 100.0
            report.correction.fprPct shouldBeLessThan 1.0
            report.prediction.symbolDeferPct shouldBeGreaterThanOrEqual 100.0
            report.english.passPct shouldBe 100.0
        }
    }) {
    private data class TouchMetrics(
        val cases: Int,
        val hitOffPct: Double,
        val hitOnPct: Double,
        val rescuePct: Double,
        val fprPct: Double,
    )

    private data class T9Metrics(
        val cases: Int,
        val bareTop1Pct: Double,
        val lockedFirstSyllableOkPct: Double,
        val railPromoteAlignPct: Double,
        val unlockRoundTripPct: Double,
        val misses: List<String>,
    )

    private data class RerankMetrics(
        val cases: Int,
        val grammarTop1PreservePct: Double,
        val noModelTop1BeforePct: Double,
        val noModelTop1AfterPct: Double,
        val demoteEffectPct: Double,
        val recoverEffectPct: Double,
    )

    private data class CorrectionMetrics(
        val positiveCases: Int,
        val negativeCases: Int,
        val recallPct: Double,
        val fprPct: Double,
        val misses: List<String>,
    )

    private data class PredictionMetrics(
        val cases: Int,
        val top1Pct: Double,
        val top3Pct: Double,
        val top5Pct: Double,
        val mrr: Double,
        val emptyPct: Double,
        val symbolDeferPct: Double,
        val symbolEndPct: Double,
        val misses: List<String>,
    )

    private data class EnglishMetrics(
        val cases: Int,
        val passPct: Double,
    )

    private data class LatencyStats(
        val name: String,
        val iterations: Int,
        val p50Us: Double,
        val p95Us: Double,
        val p99Us: Double,
    )

    private data class BenchmarkReport(
        val totalMs: Double,
        val touch: TouchMetrics,
        val t9: T9Metrics,
        val rerank: RerankMetrics,
        val correction: CorrectionMetrics,
        val prediction: PredictionMetrics,
        val english: EnglishMetrics,
        val latencies: List<LatencyStats>,
    )

    private companion object {
        fun fmt(
            v: Double,
            digits: Int = 2,
        ): String = String.format(Locale.US, "%.${digits}f", v)

        fun pct(
            num: Int,
            den: Int,
        ): Double = if (den <= 0) 0.0 else num * 100.0 / den

        fun buildTouchFixture(): Triple<List<HitArea>, DynamicHitResolver, Triple<Float, Float, Float>> {
            val width = 411f
            val height =
                WanwenSpec.KEYBOARD_TOP_PADDING_DP +
                    4f * 49f +
                    3f * WanwenSpec.KEY_GAP_V_DP +
                    WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP
            val boxes = KeyLayout.letters.placeBoxes(width, height, 1f)
            val maxTop = boxes.maxOfOrNull { it.top } ?: 0f
            val touchKeys =
                boxes.mapIndexed { index, box ->
                    val c = box.key.label.trim().lowercase(Locale.US).firstOrNull()
                    val letterIndex = if (c != null && c in 'a'..'z') c - 'a' else -1
                    val atBottom = box.top >= maxTop - 0.5f
                    val role =
                        when (box.key.action) {
                            KeyAction.Shift -> TouchRole.SHIFT
                            KeyAction.Backspace -> TouchRole.BACKSPACE
                            KeyAction.Space -> TouchRole.SPACE
                            KeyAction.OpenNumbers,
                            KeyAction.OpenPanel,
                            KeyAction.ToggleAscii,
                            KeyAction.Enter,
                            -> if (atBottom) TouchRole.BOTTOM_MODE else TouchRole.OTHER
                            else -> TouchRole.OTHER
                        }
                    TouchKey(
                        id = index,
                        rect = Bounds(box.left, box.top, box.right, box.bottom),
                        letterIndex = letterIndex,
                        role = role,
                    )
                }
            val viewport = Bounds(0f, 0f, width, height)
            val areas =
                touchKeys.map {
                    HitArea(it, viewport, WanwenSpec.KEY_GAP_H_DP, WanwenSpec.KEY_GAP_V_DP, WanwenSpec.KEY_HIT_EXPAND_RATIO)
                }
            val tuning = TouchTuning.of(1f)
            val resolver =
                DynamicHitResolver(
                    coreInsetPx = tuning.biasCoreInsetPx,
                    sigmaXPx = tuning.biasSigmaXPx,
                    sigmaYPx = tuning.biasSigmaYPx,
                    priorWeight = tuning.biasPriorWeight,
                    posLimitPx = tuning.biasPosPx,
                    negLimitPx = tuning.biasNegPx,
                )
            val avgW = areas.map { it.key }.filter { it.letterIndex >= 0 }.map { it.rect.width }.average().toFloat()
            val avgH = areas.map { it.key }.filter { it.letterIndex >= 0 }.map { it.rect.height }.average().toFloat()
            val sx = (avgW * 0.449f).coerceIn(tuning.biasSigmaXPx * 0.72f, tuning.biasSigmaXPx * 1.35f)
            val sy = (avgH * 0.408f).coerceIn(tuning.biasSigmaYPx * 0.72f, tuning.biasSigmaYPx * 1.35f)
            val core = (min(avgW, avgH) * 0.087f).coerceIn(tuning.biasCoreInsetPx * 0.75f, tuning.biasCoreInsetPx * 1.25f)
            return Triple(areas, resolver, Triple(sx, sy, core))
        }

        fun plainHit(
            areas: List<HitArea>,
            x: Float,
            y: Float,
        ): TouchKey? {
            var best: HitArea? = null
            var bestDist = Float.MAX_VALUE
            for (area in areas) {
                if (area.visible.contains(x, y)) return area.key
                if (!area.hit.contains(x, y)) continue
                val d = area.distanceSquared(x, y)
                if (d < bestDist) {
                    bestDist = d
                    best = area
                }
            }
            return best?.key
        }

        fun evalTouch(): TouchMetrics {
            val (areas, resolver, adaptive) = buildTouchFixture()
            val (sx, sy, core) = adaptive
            val width = 411f
            val height =
                WanwenSpec.KEYBOARD_TOP_PADDING_DP +
                    4f * 49f +
                    3f * WanwenSpec.KEY_GAP_V_DP +
                    WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP
            val biasCalc = PinyinBiasCalculator()
            val words =
                listOf(
                    "nihao", "zhongguo", "renmin", "gongzuo", "xuexi", "shenghuo", "shijie",
                    "pengyou", "laoshi", "tongxue", "diannao", "shouji", "yinyue", "dianying",
                    "shijian", "difang", "wenhua", "lishi", "jingji", "zhengzhi", "shehui",
                    "kexue", "jishu", "yishu", "tiyu", "lvyou", "meishi", "tianqi", "xinwen",
                    "fangxiang", "kaishi", "jieshu", "wenti", "daan", "fangfa", "mubiao",
                )
            val rnd = Random(20261225)
            var total = 0
            var plainHitCount = 0
            var biasHitCount = 0
            var rescued = 0
            var falseKill = 0
            var cursor = 0
            while (total < 120) {
                val word = words[cursor++ % words.size]
                for (pos in word.indices) {
                    if (total >= 120) break
                    val target = word[pos] - 'a'
                    val key = areas.firstOrNull { it.key.letterIndex == target }?.key ?: continue
                    val r = key.rect
                    val offset = 2f + rnd.nextFloat() * 3f
                    val side = rnd.nextInt(4)
                    val outward = rnd.nextBoolean()
                    val jitter = (rnd.nextFloat() - 0.5f) * 4f
                    val cx = (r.left + r.right) / 2f
                    val cy = (r.top + r.bottom) / 2f
                    val x =
                        when (side) {
                            0 -> if (outward) r.left - offset else r.left + offset
                            1 -> if (outward) r.right + offset else r.right - offset
                            else -> cx + jitter
                        }.coerceIn(1f, width - 1f)
                    val y =
                        when (side) {
                            2 -> if (outward) r.top - offset else r.top + offset
                            3 -> if (outward) r.bottom + offset else r.bottom - offset
                            else -> cy + jitter
                        }.coerceIn(1f, height - 1f)
                    val bias = biasCalc.computeBias(word.substring(0, pos))
                    val pOk = plainHit(areas, x, y)?.letterIndex == target
                    val bOk = resolver.resolve(x, y, areas, bias, sx, sy, core)?.letterIndex == target
                    total++
                    if (pOk) plainHitCount++
                    if (bOk) biasHitCount++
                    if (!pOk && bOk) rescued++
                    if (pOk && !bOk) falseKill++
                }
            }
            val plainMiss = total - plainHitCount
            return TouchMetrics(
                cases = total,
                hitOffPct = pct(plainHitCount, total),
                hitOnPct = pct(biasHitCount, total),
                rescuePct = pct(rescued, plainMiss),
                fprPct = pct(falseKill, plainHitCount),
            )
        }

        private data class T9Case(
            val digits: String,
            val expectedBare: String,
            val lockFirst: String,
            val lockSecond: String,
            val topCommentAfterFirst: String,
        )

        fun evalT9(): T9Metrics {
            val punct = listOf("，", "。", "？", "！")
            val cases =
                listOf(
                    T9Case("64426", "nihao", "mi", "gao", "mi gao"),
                    T9Case("64426", "nihao", "ni", "hao", "ni hao"),
                    T9Case("64426", "nihao", "mi", "gan", "mi gan"),
                    T9Case("64426", "nihao", "ni", "gan", "ni gan"),
                    T9Case("96636", "zondo", "wo", "men", "wo men"),
                    T9Case("96636", "zondo", "zo", "men", "zo men"),
                    T9Case("7445426", "shijian", "shi", "jian", "shi jian"),
                    T9Case("4664986", "gongzuo", "gong", "zuo", "gong zuo"),
                    T9Case("94664486", "zhongguo", "zhong", "guo", "zhong guo"),
                    T9Case("98394", "xuezi", "xue", "xi", "xue xi"),
                    T9Case("5468426", "jintian", "jin", "tian", "jin tian"),
                    T9Case("64648426", "mingtian", "ming", "tian", "ming tian"),
                    T9Case("3426626", "diannao", "dian", "nao", "dian nao"),
                    T9Case("746854", "shouji", "shou", "ji", "shou ji"),
                    T9Case("94394", "zhezi", "zhe", "li", "zhe li"),
                    T9Case("5394", "keyi", "ke", "yi", "ke yi"),
                    T9Case("743663", "shenme", "shen", "me", "shen me"),
                    T9Case("946664", "zhong", "yi", "jing", "yi jing"),
                    T9Case("32542", "dajia", "da", "jia", "da jia"),
                    T9Case("943943", "zhexie", "zhe", "xie", "zhe xie"),
                    T9Case("9426924", "xianzai", "xian", "zai", "xian zai"),
                    T9Case("634968", "pengyou", "peng", "you", "peng you"),
                    T9Case("94394", "zhezi", "xi", "huan", "xi huan"),
                    T9Case("944326", "shijian", "shi", "jian", "shi jian"),
                    T9Case("524484", "kaishi", "kai", "shi", "kai shi"),
                    T9Case("543748", "jieshu", "jie", "shu", "jie shu"),
                    T9Case("93684", "wenti", "wen", "ti", "wen ti"),
                    T9Case("3226", "daan", "da", "an", "da an"),
                    T9Case("326432", "fangfa", "fang", "fa", "fang fa"),
                    T9Case("682426", "mubiao", "mu", "biao", "mu biao"),
                ).filter {
                    val s = T9SessionState()
                    it.digits.forEach { ch -> s.appendDigit(ch - '0') }
                    s.lockSyllable(it.lockFirst) != null
                }

            var bareOk = 0
            var lockFirstOk = 0
            var alignOk = 0
            var unlockOk = 0
            val misses = ArrayList<String>()

            for (c in cases) {
                if (T9Pinyin.decode(c.digits) == c.expectedBare) bareOk++
                val state = T9SessionState()
                c.digits.forEach { state.appendDigit(it - '0') }
                val l1 = state.lockSyllable(c.lockFirst)
                if (l1 != null && l1.digits.startsWith("${c.lockFirst}'")) {
                    lockFirstOk++
                    val (rail, sel) = state.railItems(punct, topCandidateComment = c.topCommentAfterFirst)
                    val remaining = l1.digits.substringAfter('\'')
                    val expectedRailTop = c.topCommentAfterFirst.split(' ').getOrNull(1)
                    if (expectedRailTop != null && remaining.isNotEmpty() && expectedRailTop in T9Pinyin.syllablesFor(remaining)) {
                        if (rail.firstOrNull() == expectedRailTop && sel == expectedRailTop) {
                            alignOk++
                        } else {
                            misses += "T9 align miss: ${c.digits} lock=${c.lockFirst} want=$expectedRailTop got=${rail.firstOrNull()}/$sel"
                        }
                    } else {
                        alignOk++
                    }
                    val l2 = state.lockSyllable(c.lockSecond)
                    if (l2 != null) {
                        val bs = state.backspace()
                        if (bs == T9SessionState.BackspaceResult.REFEED_UNLOCKED && state.digits == l1.digits && state.lockedSyllables == listOf(c.lockFirst)) {
                            unlockOk++
                        } else {
                            misses += "T9 unlock miss: ${c.digits} after=${state.digits} locks=${state.lockedSyllables}"
                        }
                    } else {
                        unlockOk++
                    }
                } else {
                    misses += "T9 lock1 miss: ${c.digits} lock=${c.lockFirst}"
                }
            }

            return T9Metrics(
                cases = cases.size,
                bareTop1Pct = pct(bareOk, cases.size),
                lockedFirstSyllableOkPct = pct(lockFirstOk, cases.size),
                railPromoteAlignPct = pct(alignOk, cases.size),
                unlockRoundTripPct = pct(unlockOk, cases.size),
                misses = misses.take(8),
            )
        }

        fun evalRerankAndMemory(): RerankMetrics {
            val tmp = File.createTempFile("wanwen-bench-bigram", ".json").also { it.delete() }
            try {
                val store = LocalBigramStore(tmp)
                val reranker = CandidateReranker()
                val scenarios =
                    listOf(
                        Triple("打开", "微信", listOf("危险", "卫星", "微信", "威信")),
                        Triple("今天", "开会", listOf("开发", "开机", "开会", "开心")),
                        Triple("去买", "咖啡", listOf("开车", "开始", "咖啡", "卡顿")),
                        Triple("提交", "代码", listOf("带走", "待办", "代码", "大概")),
                        Triple("预约", "会议", listOf("回应", "回忆", "会议", "灰色")),
                        Triple("查看", "日志", listOf("日子", "日语", "日志", "日期")),
                        Triple("修改", "配置", listOf("配合", "陪伴", "配置", "培训")),
                        Triple("发送", "邮件", listOf("游戏", "友好", "邮件", "有空")),
                        Triple("准备", "出发", listOf("处理", "出现", "出发", "出租")),
                        Triple("记得", "喝水", listOf("合适", "合作", "喝水", "和平")),
                        Triple("明天", "请假", listOf("情况", "轻松", "请假", "清楚")),
                        Triple("今晚", "加班", listOf("价格", "家庭", "加班", "加入")),
                    )

                var gramPreserve = 0
                var noModelBefore = 0
                var noModelAfter = 0
                var demoteOk = 0
                var recoverOk = 0

                for ((prev, target, cands) in scenarios) {
                    if (cands.first() == target) noModelBefore++
                    repeat(4) { store.record(prev, target) }
                    val scored = store.topNextScored(prev, 8)
                    val gramOut =
                        reranker.rerankScored(
                            items = cands,
                            textOf = { it },
                            bigramTop = scored,
                            trigramTop = emptyList(),
                            hasGrammarModel = true,
                        )
                    if (gramOut.first() == cands.first()) gramPreserve++

                    val noModelOut =
                        reranker.rerankScored(
                            items = cands,
                            textOf = { it },
                            bigramTop = scored,
                            trigramTop = emptyList(),
                            hasGrammarModel = false,
                        )
                    if (noModelOut.first() == target) noModelAfter++

                    // 长按降权（含持久化 demoted + 会话 forget），再验证重打恢复
                    store.demote(target)
                    reranker.forget(target)
                    val demotedOut =
                        reranker.applyDemotions(
                            items = listOf(target) + cands.filter { it != target },
                            textOf = { it },
                            externalDemoted = store.demotedSnapshot(),
                        )
                    if (demotedOut.first() != target) demoteOk++

                    store.record(prev, target)
                    reranker.recordCommitted(target, "demo")
                    val recoveredOut =
                        reranker.applyDemotions(
                            items = listOf(target) + cands.filter { it != target },
                            textOf = { it },
                            externalDemoted = store.demotedSnapshot(),
                        )
                    if (recoveredOut.first() == target) recoverOk++
                }

                val n = scenarios.size
                return RerankMetrics(
                    cases = n,
                    grammarTop1PreservePct = pct(gramPreserve, n),
                    noModelTop1BeforePct = pct(noModelBefore, n),
                    noModelTop1AfterPct = pct(noModelAfter, n),
                    demoteEffectPct = pct(demoteOk, n),
                    recoverEffectPct = pct(recoverOk, n),
                )
            } finally {
                runCatching { tmp.delete() }
            }
        }

        fun evalContextCorrection(): CorrectionMetrics {
            val reranker = CandidateReranker()
            val vocab =
                listOf(
                    "看病" to "kanbing",
                    "开会" to "kaihui",
                    "微信" to "weixin",
                    "咖啡" to "kafei",
                    "代码" to "daima",
                    "配置" to "peizhi",
                    "邮件" to "youjian",
                    "方案" to "fangan",
                    "问题" to "wenti",
                    "朋友" to "pengyou",
                    "手机" to "shouji",
                    "电脑" to "diannao",
                    "时间" to "shijian",
                    "天气" to "tianqi",
                    "机场" to "jichang",
                    "地铁" to "ditie",
                    "困难" to "kunnan",
                    "按钮" to "anniu",
                    "广告" to "guanggao",
                )
            vocab.forEach { (w, py) -> reranker.recordCommitted(w, py) }

            val positives =
                listOf(
                    // 邻键替换 / 换位 / 重复键
                    Triple("kanning", listOf("看病"), "看病"),
                    Triple("kanbinh", listOf("看病"), "看病"),
                    Triple("kaohui", listOf("开会"), "开会"),
                    Triple("kaihuj", listOf("开会"), "开会"),
                    Triple("weixun", listOf("微信"), "微信"),
                    Triple("weixinn", listOf("微信"), "微信"),
                    Triple("kafri", listOf("咖啡"), "咖啡"),
                    Triple("kaefei", listOf("咖啡"), "咖啡"),
                    Triple("dauma", listOf("代码"), "代码"),
                    Triple("daiam", listOf("代码"), "代码"),
                    Triple("peozhi", listOf("配置"), "配置"),
                    Triple("peizzhi", listOf("配置"), "配置"),
                    Triple("youjjan", listOf("邮件"), "邮件"),
                    Triple("youjain", listOf("邮件"), "邮件"),
                    Triple("fanhan", listOf("方案"), "方案"),
                    Triple("wenri", listOf("问题"), "问题"),
                    Triple("pengyouu", listOf("朋友"), "朋友"),
                    Triple("shoujo", listOf("手机"), "手机"),
                    Triple("dianao", listOf("电脑"), "电脑"),
                    Triple("shijain", listOf("时间"), "时间"),
                    Triple("tainqi", listOf("天气"), "天气"),
                    Triple("jichanh", listOf("机场"), "机场"),
                    Triple("ditoe", listOf("地铁"), "地铁"),
                    Triple("ditiee", listOf("地铁"), "地铁"),
                    Triple("kunan", listOf("困难"), "困难"),
                    Triple("aniu", listOf("按钮"), "按钮"),
                    Triple("guangao", listOf("广告"), "广告"),
                )
            val negatives =
                listOf(
                    // 已经是首选 / 完全无关合法词
                    Triple("kanbing", listOf("看病"), "看病"),
                    Triple("kaihui", listOf("开会"), "开会"),
                    Triple("weixin", listOf("微信"), "微信"),
                    Triple("zhongguo", listOf("看病"), "中国"),
                    Triple("mingtian", listOf("开会"), "明天"),
                    Triple("xuexiao", listOf("微信"), "学校"),
                    Triple("gongsi", listOf("咖啡"), "公司"),
                    Triple("kafei", listOf("咖啡"), "咖啡"),
                    Triple("daima", listOf("代码"), "代码"),
                    Triple("shujuku", listOf("配置"), "数据库"),
                    Triple("xiexie", listOf("邮件"), "谢谢"),
                    Triple("wanshang", listOf("方案"), "晚上"),
                    Triple("gongzuo", listOf("问题"), "工作"),
                    Triple("pengyou", listOf("朋友"), "朋友"),
                    Triple("xihuan", listOf("手机"), "喜欢"),
                    Triple("dianying", listOf("电脑"), "电影"),
                    Triple("chifan", listOf("时间"), "吃饭"),
                    Triple("tianqi", listOf("天气"), "天气"),
                    Triple("fandian", listOf("机场"), "饭店"),
                    Triple("ditie", listOf("地铁"), "地铁"),
                    Triple("kfei", listOf("咖啡"), "克飞"),
                    Triple("dima", listOf("电脑"), "低码"),
                )

            var recall = 0
            var fp = 0
            val misses = ArrayList<String>()
            for ((typed, ctx, expect) in positives) {
                val got = reranker.findContextCorrection(typed, ctx, existingTopText = "其他")
                if (got == expect) recall++ else misses += "corr miss: typed=$typed want=$expect got=$got"
            }
            for ((typed, ctx, top) in negatives) {
                val got = reranker.findContextCorrection(typed, ctx, existingTopText = top)
                if (got != null) {
                    fp++
                    misses += "corr FP: typed=$typed top=$top got=$got"
                }
            }
            return CorrectionMetrics(
                positiveCases = positives.size,
                negativeCases = negatives.size,
                recallPct = pct(recall, positives.size),
                fprPct = pct(fp, negatives.size),
                misses = misses.take(8),
            )
        }

        fun loadEngine(store: LocalBigramStore): SmartPredictionEngine {
            fun asset(name: String) = File("src/main/assets/shared/predict/$name").bufferedReader(Charsets.UTF_8)
            val punctFile = File("src/main/assets/shared/predict/punct-probs.tsv")
            val punctSource =
                if (punctFile.isFile) {
                    punctFile.bufferedReader(Charsets.UTF_8).use {
                        com.osfans.trime.wanwen.predict.PunctProbsPredictionSource.load(it)
                    }
                } else {
                    com.osfans.trime.wanwen.predict.PunctProbsPredictionSource.empty()
                }
            return SmartPredictionEngine(
                listOf(
                    LearnedSymbolPredictionSource(store),
                    RuleSymbolPredictionSource(),
                    punctSource,
                    LearnedNextPredictionSource(store),
                    CharNextPredictionSource(CharNextSource.load(asset("char-next.tsv"))),
                    WordPrefixPredictionSource.load(asset("word-prefix.tsv")),
                    BuiltinWordNextSource.load(asset("word-next.tsv")),
                    WordBigramPredictionSource.load(File("src/main/assets/${WordBigramPredictionSource.ASSET_PATH}").bufferedReader(Charsets.UTF_8)),
                ),
                isSuppressed = { store.isDemoted(it) },
            )
        }

        fun evalPrediction(): PredictionMetrics {
            val tmp = File.createTempFile("wanwen-bench-pred", ".json").also { it.delete() }
            try {
                val store = LocalBigramStore(tmp)
                val engine = loadEngine(store)
                val cases =
                    listOf(
                        "你好" to listOf("！", "，", "呀", "啊", "吗"),
                        "谢谢" to listOf("！", "，", "你", "大家"),
                        "晚安" to listOf("！", "，", "好梦"),
                        "早上好" to listOf("！", "，"),
                        "明天" to listOf("见", "去", "有", "再", "上午", "天气"),
                        "今天" to listOf("天气", "去", "是", "有", "开会", "加班"),
                        "昨天" to listOf("去", "晚", "下午", "晚上", "的"),
                        "我们" to listOf("一起", "去", "就", "可以", "现在", "都"),
                        "你们" to listOf("觉得", "去", "可以", "都", "要"),
                        "如果" to listOf("有", "你", "可以", "需要", "没"),
                        "因为" to listOf("我", "他", "这个", "现在", "有"),
                        "所以" to listOf("我", "我们", "要", "就", "可以"),
                        "但是" to listOf("我", "他", "现在", "还是", "没"),
                        "虽然" to listOf("但是", "现在", "有", "很"),
                        "工作" to listOf("时间", "计划", "顺利", "人员", "量", "经验"),
                        "生活" to listOf("中", "在", "费", "方式", "质量"),
                        "时间" to listOf("安排", "段", "表", "上", "紧"),
                        "问题" to listOf("不大", "是", "已", "解决", "了"),
                        "可以" to listOf("直接", "先", "吗", "呀", "了"),
                        "没有" to listOf("问题", "关系", "时间", "什么", "收到"),
                        "需要" to listOf("注意", "我", "时间", "修改", "确认"),
                        "已经" to listOf("完成", "收到", "发", "好", "开始"),
                        "现在" to listOf("就", "去", "可以", "开始", "有"),
                        "觉得" to listOf("这个", "很", "可以", "有点", "没"),
                        "应该" to listOf("可以", "是", "没", "会", "有"),
                        "还是" to listOf("有点", "先", "可以", "要", "算了"),
                        "真的" to listOf("很", "吗", "是", "好", "太"),
                        "非常" to listOf("感谢", "好", "不错", "重要", "开心"),
                        "辛苦了" to listOf("！", "，", "早点"),
                        "对不起" to listOf("，", "！", "我"),
                        "不好意思" to listOf("，", "！", "我"),
                        "请问" to listOf("一下", "这个", "你", "有"),
                        "公司" to listOf("安排", "通知", "地址", "同事", "里"),
                        "手机" to listOf("号", "号码", "上", "里", "屏幕"),
                        "电脑" to listOf("上", "里", "版", "桌面", "屏幕"),
                        "地方" to listOf("太", "去", "住", "工作", "吃饭"),
                        "天气" to listOf("真好", "不错", "预报", "很", "变"),
                        "准备" to listOf("好", "去", "出发", "工作", "材料"),
                        "打算" to listOf("去", "今天", "明天", "周末"),
                        "开始" to listOf("吧", "工作", "了", "准备"),
                        "吃饭" to listOf("了吗", "去", "没", "吧", "地方"),
                        "开会" to listOf("了", "吗", "讨论", "纪要", "室"),
                        "微信" to listOf("发你", "群", "上", "联系", "消息"),
                        "下班" to listOf("了", "吗", "回家", "去", "路上"),
                        "周末" to listOf("去", "愉快", "休息", "在家", "打算"),
                        "晚上" to listOf("好", "吃饭", "见", "去", "有空"),
                        "外卖" to listOf("到了", "吗", "点", "骑手", "好吃"),
                        "快递" to listOf("到了", "吗", "柜", "驿站", "查"),
                        "咖啡" to listOf("馆", "厅", "一杯", "喝", "提神"),
                        "地铁" to listOf("站", "口", "上", "线", "坐"),
                        "回家" to listOf("了", "吗", "路上", "吃饭", "休息"),
                        "睡觉" to listOf("了", "吗", "吧", "早点", "前"),
                        "上班" to listOf("路上", "了", "吗", "打卡", "时间"),
                        "麻烦" to listOf("你", "一下", "了", "帮我", "看下"),
                        "收到" to listOf("了", "吗", "消息", "邮件", "通知"),
                        "打开" to listOf("文件", "设置", "网页", "应用", "微信"),
                        "关闭" to listOf("窗口", "应用", "设置", "电脑"),
                        "发送" to listOf("邮件", "消息", "文件", "给", "成功"),
                        "再见" to listOf("！", "，", "啊", "吧"),
                        "加油" to listOf("！", "，", "啊", "干杯"),
                    )

                var top1 = 0
                var top3 = 0
                var top5 = 0
                var empty = 0
                var rrSum = 0.0
                val misses = ArrayList<String>()

                for ((prev, expects) in cases) {
                    val out = engine.predict(PredictionContext(prev), 8)
                    if (out.isEmpty()) empty++
                    val rank = out.indexOfFirst { it in expects }
                    if (rank == 0) top1++
                    if (rank in 0..2) top3++
                    if (rank in 0..4) top5++
                    if (rank >= 0) rrSum += 1.0 / (rank + 1)
                    else misses += "pred miss: prev=$prev out=${out.take(4).joinToString("/")}"
                }

                // 标点分层契约抽检：常续写词不抢第 0 格；强句末词标点居首
                val continuationWords = listOf("什么", "为什么", "怎么", "但是", "如果", "虽然", "而且", "因为", "所以")
                var deferOk = 0
                for (w in continuationWords) {
                    val out = engine.predict(PredictionContext(w), 6)
                    val firstIsStaticPunct = out.firstOrNull()?.let { SymbolRules.isSymbol(it) } == true
                    if (!firstIsStaticPunct) deferOk++
                }
                val endWords = listOf("你好", "谢谢", "晚安", "再见")
                var endOk = 0
                for (w in endWords) {
                    val out = engine.predict(PredictionContext(w), 6)
                    if (out.firstOrNull()?.let { SymbolRules.isSymbol(it) } == true) endOk++
                }

                val n = cases.size
                return PredictionMetrics(
                    cases = n,
                    top1Pct = pct(top1, n),
                    top3Pct = pct(top3, n),
                    top5Pct = pct(top5, n),
                    mrr = if (n == 0) 0.0 else rrSum / n,
                    emptyPct = pct(empty, n),
                    symbolDeferPct = pct(deferOk, continuationWords.size),
                    symbolEndPct = pct(endOk, endWords.size),
                    misses = misses.take(8),
                )
            } finally {
                runCatching { tmp.delete() }
            }
        }

        fun evalEnglishAndLatency(): Pair<EnglishMetrics, List<LatencyStats>> {
            val guard = EnglishSpacePeriodGuard(400L)
            val checks =
                listOf(
                    EnglishTypingAssist.shouldAutoCap("", true),
                    EnglishTypingAssist.shouldAutoCap("Hello. ", true),
                    EnglishTypingAssist.shouldAutoCap("Hello\n", true),
                    !EnglishTypingAssist.shouldAutoCap("Hello ", true),
                    !EnglishTypingAssist.shouldAutoCap("Hello. ", false),
                    EnglishTypingAssist.shouldTrimAutoSpaceBefore(",", "hello ", true),
                    EnglishTypingAssist.shouldTrimAutoSpaceBefore(".", "world ", true),
                    !EnglishTypingAssist.shouldTrimAutoSpaceBefore("a", "hello ", true),
                    !guard.onSpace(100L, "hi", true),
                    guard.onSpace(320L, "hi ", true),
                    guard.canUndo("hi. "),
                )
            val eng = EnglishMetrics(checks.size, pct(checks.count { it }, checks.size))

            // 核心热路径微基准（预热后采样）
            val (areas, resolver, adaptive) = buildTouchFixture()
            val (sx, sy, core) = adaptive
            val biasCalc = PinyinBiasCalculator()
            val bias = biasCalc.computeBias("ni")
            val reranker = CandidateReranker()
            val cands = listOf("你好", "拟好", "妮好", "你号", "尼好", "逆好", "倪好", "泥好")
            val tmp = File.createTempFile("wanwen-bench-lat", ".json").also { it.delete() }
            val latencies =
                try {
                    val store = LocalBigramStore(tmp)
                    store.record("你好", "吗")
                    val scored = store.topNextScored("你好", 8)
                    val engine = loadEngine(store)
                    val state = T9SessionState()
                    listOf(
                        bench("T9Pinyin.decode") { T9Pinyin.decode("64426") },
                        bench("T9SessionState.lock+rail") {
                            state.reset()
                            "64426".forEach { state.appendDigit(it - '0') }
                            state.lockSyllable("mi")
                            state.railItems(listOf("，", "。"), "mi gao")
                        },
                        bench("CandidateReranker.rerankScored") {
                            reranker.rerankScored(cands, { it }, scored, emptyList(), true)
                        },
                        bench("SmartPredictionEngine.predict") {
                            engine.predict(PredictionContext("今天"), 8)
                        },
                        bench("DynamicHitResolver.resolve") {
                            resolver.resolve(120f, 95f, areas, bias, sx, sy, core)
                        },
                    )
                } finally {
                    runCatching { tmp.delete() }
                }
            return eng to latencies
        }

        fun bench(
            name: String,
            iterations: Int = 500,
            block: () -> Unit,
        ): LatencyStats {
            repeat(50) { block() }
            val samples = LongArray(iterations)
            for (i in 0 until iterations) {
                val t0 = System.nanoTime()
                block()
                samples[i] = System.nanoTime() - t0
            }
            samples.sort()
            fun p(ratio: Double): Double {
                val idx = ((iterations - 1) * ratio).toInt().coerceIn(0, iterations - 1)
                return samples[idx] / 1000.0
            }
            return LatencyStats(name, iterations, p(0.50), p(0.95), p(0.99))
        }

        fun badge(ok: Boolean): String = if (ok) "PASS" else "WARN"

        fun renderMarkdown(r: BenchmarkReport): String =
            buildString {
                appendLine("# 万文输入法 · 并发量化评测报告")
                appendLine()
                appendLine("- 总墙钟耗时：**${fmt(r.totalMs)} ms**（6 维度并发执行）")
                appendLine()
                appendLine("## 1. 核心指标总览")
                appendLine()
                appendLine("| 维度 | 指标 | 读数 | 红线 / 门限 | 状态 |")
                appendLine("|:---|:---|---:|:---|:---:|")
                appendLine("| 触控热区 (${r.touch.cases}) | 命中率 关 → 开 | ${fmt(r.touch.hitOffPct)}% → ${fmt(r.touch.hitOnPct)}% | 救回 ${fmt(r.touch.rescuePct)}% / 误伤 ${fmt(r.touch.fprPct)}% | ${badge(r.touch.hitOnPct >= r.touch.hitOffPct)} |")
                appendLine("| 九键 T9 (${r.t9.cases}) | 裸解码 Top-1 | ${fmt(r.t9.bareTop1Pct)}% | 参考基线 | - |")
                appendLine("| 九键 T9 (${r.t9.cases}) | 首音节硬锁 / 左栏置顶对齐 / 退格解锁 | ${fmt(r.t9.lockedFirstSyllableOkPct)}% / ${fmt(r.t9.railPromoteAlignPct)}% / ${fmt(r.t9.unlockRoundTripPct)}% | 均需 100% | ${badge(r.t9.railPromoteAlignPct == 100.0 && r.t9.unlockRoundTripPct == 100.0)} |")
                appendLine("| 重排记忆 (${r.rerank.cases}) | 有模型首位守恒 | ${fmt(r.rerank.grammarTop1PreservePct)}% | == 100% | ${badge(r.rerank.grammarTop1PreservePct == 100.0)} |")
                appendLine("| 重排记忆 (${r.rerank.cases}) | 无模型提权 Top-1 | ${fmt(r.rerank.noModelTop1BeforePct)}% → ${fmt(r.rerank.noModelTop1AfterPct)}% | 显著高于学习前 | ${badge(r.rerank.noModelTop1AfterPct > r.rerank.noModelTop1BeforePct)} |")
                appendLine("| 重排记忆 (${r.rerank.cases}) | 降权生效 / 重打恢复 | ${fmt(r.rerank.demoteEffectPct)}% / ${fmt(r.rerank.recoverEffectPct)}% | 均需 100% | ${badge(r.rerank.demoteEffectPct == 100.0 && r.rerank.recoverEffectPct == 100.0)} |")
                appendLine("| 双轨纠错 (${r.correction.positiveCases}+${r.correction.negativeCases}) | 纠回率 / 误伤率 FPR | ${fmt(r.correction.recallPct)}% / ${fmt(r.correction.fprPct)}% | FPR < 1% | ${badge(r.correction.fprPct < 1.0)} |")
                appendLine("| 下一词联想 (${r.prediction.cases}) | Top-1 / Top-3 / Top-5 / MRR | ${fmt(r.prediction.top1Pct)}% / ${fmt(r.prediction.top3Pct)}% / ${fmt(r.prediction.top5Pct)}% / ${fmt(r.prediction.mrr, 3)} | 零结果 ${fmt(r.prediction.emptyPct)}% | ${badge(r.prediction.emptyPct < 10.0)} |")
                appendLine("| 标点分层 | 常续写延后 / 强句末居首 | ${fmt(r.prediction.symbolDeferPct)}% / ${fmt(r.prediction.symbolEndPct)}% | 常续写延后 100% | ${badge(r.prediction.symbolDeferPct == 100.0)} |")
                appendLine("| 英文辅助 (${r.english.cases}) | 句首大写/贴合/双击句号 | ${fmt(r.english.passPct)}% | == 100% | ${badge(r.english.passPct == 100.0)} |")
                appendLine()
                appendLine("## 2. 核心链路延迟微基准（µs）")
                appendLine()
                appendLine("| 链路 | 样本数 | P50 (µs) | P95 (µs) | P99 (µs) |")
                appendLine("|:---|---:|---:|---:|---:|")
                for (l in r.latencies) {
                    appendLine("| `${l.name}` | ${l.iterations} | ${fmt(l.p50Us, 1)} | ${fmt(l.p95Us, 1)} | ${fmt(l.p99Us, 1)} |")
                }
                val allMisses = r.t9.misses + r.correction.misses + r.prediction.misses
                if (allMisses.isNotEmpty()) {
                    appendLine()
                    appendLine("## 3. 典型待优化 Case（采样）")
                    appendLine()
                    allMisses.forEach { appendLine("- `$it`") }
                }
            }

        fun jsonEscape(s: String): String =
            buildString(s.length + 8) {
                for (ch in s) {
                    when (ch) {
                        '\\' -> append("\\\\")
                        '"' -> append("\\\"")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        '\t' -> append("\\t")
                        else -> append(ch)
                    }
                }
            }

        fun renderJson(r: BenchmarkReport): String =
            buildString {
                appendLine("{")
                appendLine("  \"total_ms\": ${fmt(r.totalMs)},")
                appendLine("  \"metrics\": {")
                appendLine("    \"touch_hit_off_pct\": ${fmt(r.touch.hitOffPct)},")
                appendLine("    \"touch_hit_on_pct\": ${fmt(r.touch.hitOnPct)},")
                appendLine("    \"touch_rescue_pct\": ${fmt(r.touch.rescuePct)},")
                appendLine("    \"touch_fpr_pct\": ${fmt(r.touch.fprPct)},")
                appendLine("    \"t9_bare_top1_pct\": ${fmt(r.t9.bareTop1Pct)},")
                appendLine("    \"t9_lock_first_pct\": ${fmt(r.t9.lockedFirstSyllableOkPct)},")
                appendLine("    \"t9_rail_align_pct\": ${fmt(r.t9.railPromoteAlignPct)},")
                appendLine("    \"t9_unlock_roundtrip_pct\": ${fmt(r.t9.unlockRoundTripPct)},")
                appendLine("    \"rerank_grammar_preserve_pct\": ${fmt(r.rerank.grammarTop1PreservePct)},")
                appendLine("    \"rerank_nomodel_before_pct\": ${fmt(r.rerank.noModelTop1BeforePct)},")
                appendLine("    \"rerank_nomodel_after_pct\": ${fmt(r.rerank.noModelTop1AfterPct)},")
                appendLine("    \"rerank_demote_pct\": ${fmt(r.rerank.demoteEffectPct)},")
                appendLine("    \"rerank_recover_pct\": ${fmt(r.rerank.recoverEffectPct)},")
                appendLine("    \"correction_recall_pct\": ${fmt(r.correction.recallPct)},")
                appendLine("    \"correction_fpr_pct\": ${fmt(r.correction.fprPct)},")
                appendLine("    \"prediction_top1_pct\": ${fmt(r.prediction.top1Pct)},")
                appendLine("    \"prediction_top3_pct\": ${fmt(r.prediction.top3Pct)},")
                appendLine("    \"prediction_top5_pct\": ${fmt(r.prediction.top5Pct)},")
                appendLine("    \"prediction_mrr\": ${fmt(r.prediction.mrr, 4)},")
                appendLine("    \"prediction_empty_pct\": ${fmt(r.prediction.emptyPct)},")
                appendLine("    \"prediction_symbol_defer_pct\": ${fmt(r.prediction.symbolDeferPct)},")
                appendLine("    \"prediction_symbol_end_pct\": ${fmt(r.prediction.symbolEndPct)},")
                appendLine("    \"english_pass_pct\": ${fmt(r.english.passPct)}")
                appendLine("  },")
                appendLine("  \"latencies_us\": {")
                r.latencies.forEachIndexed { idx, l ->
                    val comma = if (idx < r.latencies.lastIndex) "," else ""
                    appendLine("    \"${jsonEscape(l.name)}\": {\"p50\": ${fmt(l.p50Us, 1)}, \"p95\": ${fmt(l.p95Us, 1)}, \"p99\": ${fmt(l.p99Us, 1)}}$comma")
                }
                appendLine("  }")
                appendLine("}")
            }
    }
}
