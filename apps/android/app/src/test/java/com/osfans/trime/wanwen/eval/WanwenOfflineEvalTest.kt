/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.eval

import com.osfans.trime.wanwen.KeyAction
import com.osfans.trime.wanwen.KeyLayout
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.predict.EnglishBiasCalculator
import com.osfans.trime.wanwen.predict.PinyinBiasCalculator
import com.osfans.trime.wanwen.predict.PinyinSyllables
import com.osfans.trime.wanwen.predict.PredictionContext
import com.osfans.trime.wanwen.predict.PredictionEngine
import com.osfans.trime.wanwen.predict.PredictionSource
import com.osfans.trime.wanwen.predict.T9Pinyin
import com.osfans.trime.wanwen.predict.WordBigramPredictionSource
import com.osfans.trime.wanwen.touch.Bounds
import com.osfans.trime.wanwen.touch.DynamicHitResolver
import com.osfans.trime.wanwen.touch.HitArea
import com.osfans.trime.wanwen.touch.HitContext
import com.osfans.trime.wanwen.touch.TouchKey
import com.osfans.trime.wanwen.touch.TouchRole
import com.osfans.trime.wanwen.touch.TouchTuning
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * L1 离线量化评测台：纯 JVM，零侵入正式包（不碰 assets/shared，不改主 App 代码）。
 *
 * 三组固定语料各 60–80 条，输出：
 * 1. 触控动态热区 A/B（关 vs 开）：命中率、救回率、误杀率；
 * 2. 九键 T9：Top-1 解码命中率、左槽前 4 项首音节覆盖率；
 * 3. 本地联想：Top-1 / Top-3 命中率、零结果率；
 * 并写结构化 Markdown 到 `build/reports/wanwen-eval.md`（不改 UI、不依赖真机）。
 */
class WanwenOfflineEvalTest : FunSpec({
    test("L1 离线量化评测：触控热区 / 九键 T9 / 本地联想") {
        val started = System.nanoTime()

        // ---- 1. 触控手抖集（80 条）----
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
                val c = box.key.label.trim().lowercase().firstOrNull()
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
        val gapX = WanwenSpec.KEY_GAP_H_DP
        val gapY = WanwenSpec.KEY_GAP_V_DP
        val areas =
            touchKeys.map {
                HitArea(it, viewport, gapX, gapY, WanwenSpec.KEY_HIT_EXPAND_RATIO)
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
        val avgW =
            areas.map { it.key }.filter { it.letterIndex >= 0 }.map { it.rect.width }.average().toFloat()
        val avgH =
            areas.map { it.key }.filter { it.letterIndex >= 0 }.map { it.rect.height }.average().toFloat()
        val adaptiveSx =
            (avgW * 0.449f).coerceIn(tuning.biasSigmaXPx * 0.72f, tuning.biasSigmaXPx * 1.35f)
        val adaptiveSy =
            (avgH * 0.408f).coerceIn(tuning.biasSigmaYPx * 0.72f, tuning.biasSigmaYPx * 1.35f)
        val adaptiveCore =
            (min(avgW, avgH) * 0.087f).coerceIn(tuning.biasCoreInsetPx * 0.75f, tuning.biasCoreInsetPx * 1.25f)

        fun plainKey(
            x: Float,
            y: Float,
        ): TouchKey? {
            var best: HitArea? = null
            var bestDistance = Float.MAX_VALUE
            for (area in areas) {
                if (area.visible.contains(x, y)) return area.key
                if (!area.hit.contains(x, y)) continue
                val d = area.distanceSquared(x, y)
                if (d < bestDistance) {
                    bestDistance = d
                    best = area
                }
            }
            return best?.key
        }

        // T1：frequencyWeighted 默认已改为 true，这里直接用默认构造验证生产口径
        val biasCalculator = PinyinBiasCalculator()
        val pinyinWords =
            listOf(
                "nihao", "zhongguo", "renmin", "gongzuo", "xuexi", "shenghuo", "shijie",
                "pengyou", "laoshi", "tongxue", "diannao", "shouji", "yinyue", "dianying",
                "shijian", "difang", "wenhua", "lishi", "jingji", "zhengzhi", "shehui",
                "kexue", "jishu", "yishu", "tiyu", "lvyou", "meishi", "tianqi", "xinwen",
                "fangxiang", "kaishi", "jieshu", "wenti", "daan", "fangfa", "mubiao",
            )
        val rnd = Random(20261220)
        val touchCases = mutableListOf<TouchCase>()
        var wordCursor = 0
        while (touchCases.size < 80) {
            val word = pinyinWords[wordCursor % pinyinWords.size]
            wordCursor++
            for (pos in word.indices) {
                if (touchCases.size >= 80) break
                val targetIndex = word[pos] - 'a'
                val key = touchKeys.firstOrNull { it.letterIndex == targetIndex } ?: continue
                val r = key.rect
                val offset = 2f + rnd.nextFloat() * 3f
                val side = rnd.nextInt(4)
                val outward = rnd.nextBoolean()
                val jitter = (rnd.nextFloat() - 0.5f) * 4f
                val cx = (r.left + r.right) / 2f
                val cy = (r.top + r.bottom) / 2f
                val x: Float
                val y: Float
                when (side) {
                    0 -> {
                        x = if (outward) r.left - offset else r.left + offset
                        y = cy + jitter
                    }
                    1 -> {
                        x = if (outward) r.right + offset else r.right - offset
                        y = cy + jitter
                    }
                    2 -> {
                        x = cx + jitter
                        y = if (outward) r.top - offset else r.top + offset
                    }
                    else -> {
                        x = cx + jitter
                        y = if (outward) r.bottom + offset else r.bottom - offset
                    }
                }
                val px = x.coerceIn(1f, width - 1f)
                val py = y.coerceIn(1f, height - 1f)
                val context = word.substring(0, pos)
                val bias = biasCalculator.computeBias(context).copyOf()
                val plain = plainKey(px, py)
                val biased =
                    resolver.resolve(
                        x = px,
                        y = py,
                        areas = areas,
                        letterBiasPx = bias,
                        sigmaXOverride = adaptiveSx,
                        sigmaYOverride = adaptiveSy,
                        coreInsetOverride = adaptiveCore,
                    )
                touchCases +=
                    TouchCase(
                        index = touchCases.size,
                        context = context,
                        target = word[pos].toString(),
                        side = side,
                        outward = outward,
                        plain = plain?.letterIndex,
                        biased = biased?.letterIndex,
                        x = px,
                        y = py,
                        bias = bias,
                    )
            }
        }

        val touchPlainHit = touchCases.count { it.plain == it.target[0] - 'a' }
        val touchBiasHit = touchCases.count { it.biased == it.target[0] - 'a' }
        val rescued = touchCases.count { it.plain != it.target[0] - 'a' && it.biased == it.target[0] - 'a' }
        val falseKill = touchCases.count { it.plain == it.target[0] - 'a' && it.biased != it.target[0] - 'a' }
        val plainMiss = touchCases.size - touchPlainHit
        val hitRateOff = touchPlainHit * 100f / touchCases.size
        val hitRateOn = touchBiasHit * 100f / touchCases.size
        val rescueRate = if (plainMiss == 0) 0f else rescued * 100f / plainMiss
        val falseKillRate = if (touchPlainHit == 0) 0f else falseKill * 100f / touchPlainHit

        // T1：TOUCH_BIAS_CORE_INSET_DP 三档数据门禁扫描（4.5 / 5.5 / 6.5）
        // 复用同一组 80 条手抖样本，只替换 coreInset 档位；硬门禁=误杀率 0.0% 且救回率最高。
        val scanCoreInsets = listOf(4.5f, 5.5f, 6.5f)
        val scanRows =
            scanCoreInsets.map { coreDp ->
                val tuningC = tuning.copy(biasCoreInsetPx = coreDp)
                val resolverC =
                    DynamicHitResolver(
                        coreInsetPx = tuningC.biasCoreInsetPx,
                        sigmaXPx = tuningC.biasSigmaXPx,
                        sigmaYPx = tuningC.biasSigmaYPx,
                        priorWeight = tuningC.biasPriorWeight,
                        posLimitPx = tuningC.biasPosPx,
                        negLimitPx = tuningC.biasNegPx,
                    )
                val adaptiveSxC =
                    (avgW * 0.449f).coerceIn(tuningC.biasSigmaXPx * 0.72f, tuningC.biasSigmaXPx * 1.35f)
                val adaptiveSyC =
                    (avgH * 0.408f).coerceIn(tuningC.biasSigmaYPx * 0.72f, tuningC.biasSigmaYPx * 1.35f)
                val adaptiveCoreC =
                    (min(avgW, avgH) * 0.087f).coerceIn(tuningC.biasCoreInsetPx * 0.75f, tuningC.biasCoreInsetPx * 1.25f)
                val hitC =
                    touchCases.count { tc ->
                        val resolved =
                            resolverC.resolve(
                                x = tc.x,
                                y = tc.y,
                                areas = areas,
                                letterBiasPx = tc.bias,
                                sigmaXOverride = adaptiveSxC,
                                sigmaYOverride = adaptiveSyC,
                                coreInsetOverride = adaptiveCoreC,
                            )?.letterIndex
                        resolved == tc.target[0] - 'a'
                    }
                val rescueC = touchCases.count { tc ->
                    if (tc.plain == tc.target[0] - 'a') return@count false
                    val resolved =
                        resolverC.resolve(
                            x = tc.x,
                            y = tc.y,
                            areas = areas,
                            letterBiasPx = tc.bias,
                            sigmaXOverride = adaptiveSxC,
                            sigmaYOverride = adaptiveSyC,
                            coreInsetOverride = adaptiveCoreC,
                        )?.letterIndex
                    resolved == tc.target[0] - 'a'
                }
                val falseKillC = touchCases.count { tc ->
                    if (tc.plain != tc.target[0] - 'a') return@count false
                    val resolved =
                        resolverC.resolve(
                            x = tc.x,
                            y = tc.y,
                            areas = areas,
                            letterBiasPx = tc.bias,
                            sigmaXOverride = adaptiveSxC,
                            sigmaYOverride = adaptiveSyC,
                            coreInsetOverride = adaptiveCoreC,
                        )?.letterIndex
                    resolved != tc.target[0] - 'a'
                }
                ScanRow(
                    coreDp = coreDp,
                    hit = hitC,
                    rescue = rescueC,
                    rescueRate = if (plainMiss == 0) 0f else rescueC * 100f / plainMiss,
                    falseKill = falseKillC,
                    falseKillRate = if (touchPlainHit == 0) 0f else falseKillC * 100f / touchPlainHit,
                )
            }

        // ---- 2. 九键 T9 歧义/多字词集（60 条）----
        val singleSyllables =
            listOf(
                "ni", "mi", "hao", "gao", "gan", "han", "zhang", "xiang", "li", "shi",
                "jiu", "qiu", "xiao", "jiao", "zhong", "guo", "ren", "min", "de", "le",
                "ma", "ba", "wo", "ta", "men", "zai", "you", "mei", "tian", "feng",
            )
        val multiWords =
            listOf(
                "ni hao", "zhong guo", "ren min", "gong zuo", "xue xi",
                "sheng huo", "shi jie", "peng you", "lao shi", "tong xue",
                "dian nao", "shou ji", "yin yue", "dian ying", "shi jian",
                "di fang", "wen hua", "li shi", "jing ji", "zheng zhi",
                "she hui", "ke xue", "ji shu", "yi shu", "ti yu",
                "lv you", "mei shi", "tian qi", "xin wen", "fang xiang",
            )
        val t9Cases = mutableListOf<T9Case>()
        for (s in singleSyllables) {
            t9Cases += T9Case(T9Pinyin.codeOf(s), s, s, "单音节")
        }
        for (p in multiWords) {
            val syllables = p.split(" ")
            val digits = syllables.joinToString("") { T9Pinyin.codeOf(it) }
            t9Cases += T9Case(digits, p.replace(" ", ""), syllables.first(), "多字词")
        }
        val t9Top1 = t9Cases.count { tc ->
            (T9Pinyin.decode(tc.digits)?.replace("'", "") ?: "") == tc.expected
        }
        val t9RailCovered =
            t9Cases.count { tc ->
                T9Pinyin.syllablesFor(tc.digits.replace("'", "")).take(4).contains(tc.firstSyllable)
            }
        val t9Top1Rate = t9Top1 * 100f / t9Cases.size
        val t9RailRate = t9RailCovered * 100f / t9Cases.size

        // ---- 3. 联想集（60 条）----
        val predictionPairs =
            listOf(
                "一个" to "问题", "一些" to "问题", "一定" to "程度", "一年" to "四季",
                "一张" to "照片", "一本" to "正经", "一样" to "可以", "一款" to "游戏",
                "一步" to "到位", "一段" to "时间", "一直" to "以来", "一种" to "方法",
                "一篇" to "文章", "一级" to "市场", "一线" to "城市", "一般" to "来说",
                "一部" to "电影", "三国" to "演义", "上市" to "公司", "上海" to "大学",
                "上班" to "时间", "下载" to "地址", "不会" to "出现", "不可" to "避免",
                "不同" to "程度", "不断" to "提高", "不是" to "一个", "不能" to "接受",
                "不要" to "因为", "中国" to "人民", "人民" to "政府", "政府" to "工作",
                "工作" to "人员", "我们" to "的", "时间" to "问题", "问题" to "在于",
                "发展" to "经济", "经济" to "发展", "社会" to "发展", "科学" to "技术",
                "技术" to "创新", "学习" to "方法", "生活" to "方式", "朋友" to "之间",
                "老师" to "学生", "学生" to "时代", "电脑" to "网络", "手机" to "号码",
                "音乐" to "会", "电影" to "院", "世界" to "上", "历史" to "上",
                "文化" to "传统", "教育" to "部", "国家" to "有", "企业" to "管理",
                "市场" to "经济", "产品" to "质量", "服务" to "质量", "安全" to "生产",
            )
        val bigramFile = File("src/main/assets/word-bigram.tsv")
        val table = WordBigramPredictionSource.load(bigramFile.bufferedReader())
        val engine =
            PredictionEngine(
                listOf(
                    object : PredictionSource {
                        override val id: String = "static-word-bigram"

                        override fun predict(
                            previous: String,
                            limit: Int,
                        ): List<String> = table.predict(PredictionContext(previous), limit).map { it.text }
                    },
                ),
            )
        val predCases =
            predictionPairs.map { (context, expected) ->
                val actual = engine.predict(context, 3)
                PredCase(context, expected, actual)
            }
        val predTop1 = predCases.count { it.actual.firstOrNull() == it.expected }
        val predTop3 = predCases.count { it.expected in it.actual }
        val predZero = predCases.count { it.actual.isEmpty() }
        val predTop1Rate = predTop1 * 100f / predCases.size
        val predTop3Rate = predTop3 * 100f / predCases.size
        val predZeroRate = predZero * 100f / predCases.size

        // ---- 4. T3.1 功能键边缘内缩 + 核心区误纠门禁 ----
        val typingCtx = HitContext(typingActive = true, asciiMode = false)
        val functionKeys = touchKeys.filter {
            it.role == TouchRole.SHIFT ||
                it.role == TouchRole.BACKSPACE ||
                it.role == TouchRole.SPACE ||
                it.role == TouchRole.BOTTOM_MODE
        }
        val letterKeys = touchKeys.filter { it.letterIndex >= 0 }
        fun nearestLetter(x: Float, y: Float): TouchKey? =
            letterKeys.minByOrNull { k ->
                val dx = when {
                    x < k.rect.left -> k.rect.left - x
                    x >= k.rect.right -> x - k.rect.right
                    else -> 0f
                }
                val dy = when {
                    y < k.rect.top -> k.rect.top - y
                    y >= k.rect.bottom -> y - k.rect.bottom
                    else -> 0f
                }
                dx * dx + dy * dy
            }

        val functionEdgeCases = mutableListOf<FunctionEdgeCase>()
        fun addFunctionEdge(
            key: TouchKey,
            x: Float,
            y: Float,
        ) {
            val px = x.coerceIn(1f, width - 1f)
            val py = y.coerceIn(1f, height - 1f)
            val target = nearestLetter(px, py) ?: return
            val targetIdx = target.letterIndex
            // 只在落点确实不在目标字母键帽内时才算「靠边缘蹭到」的救援样本
            if (target.rect.contains(px, py)) return
            functionEdgeCases +=
                FunctionEdgeCase(
                    role = key.role,
                    target = targetIdx,
                    source = key.id,
                    x = px,
                    y = py,
                )
        }
        for (key in functionKeys) {
            val b = key.rect
            when (key.role) {
                TouchRole.SHIFT -> {
                    addFunctionEdge(key, b.right - 1.5f, b.top + b.height / 2f)
                    addFunctionEdge(key, b.left + b.width / 2f, b.top + 1.5f)
                }
                TouchRole.BACKSPACE -> addFunctionEdge(key, b.left + 1.5f, b.top + b.height / 2f)
                TouchRole.SPACE -> {
                    addFunctionEdge(key, b.left + b.width * 0.35f, b.top + 1.5f)
                    addFunctionEdge(key, b.left + b.width * 0.5f, b.top + 1.5f)
                    addFunctionEdge(key, b.left + b.width * 0.65f, b.top + 1.5f)
                }
                TouchRole.BOTTOM_MODE -> {
                    addFunctionEdge(key, b.left + b.width * 0.35f, b.top + 1.5f)
                    addFunctionEdge(key, b.left + b.width * 0.65f, b.top + 1.5f)
                }
                else -> Unit
            }
        }
        val functionEdgeHits =
            functionEdgeCases.count { c ->
                val resolved =
                    resolver.resolve(
                        x = c.x,
                        y = c.y,
                        areas = areas,
                        letterBiasPx = PinyinBiasCalculator.NONE,
                        sigmaXOverride = adaptiveSx,
                        sigmaYOverride = adaptiveSy,
                        coreInsetOverride = adaptiveCore,
                        context = typingCtx,
                    )?.letterIndex
                resolved == c.target
            }
        val functionEdgePlainRescued =
            functionEdgeCases.count { c ->
                val plain = plainKey(c.x, c.y)?.letterIndex
                val resolved =
                    resolver.resolve(
                        x = c.x,
                        y = c.y,
                        areas = areas,
                        letterBiasPx = PinyinBiasCalculator.NONE,
                        sigmaXOverride = adaptiveSx,
                        sigmaYOverride = adaptiveSy,
                        coreInsetOverride = adaptiveCore,
                        context = typingCtx,
                    )?.letterIndex
                plain != c.target && resolved == c.target
            }
        // 核心区保护：每个功能键 3×3 个中心点采样，打字态不得把功能键改判成别的键（误纠率硬门槛 0.0%）
        var functionCoreSamples = 0
        var functionFalseCorrection = 0
        for (key in functionKeys) {
            val b = key.rect
            for (ix in -1..1) {
                for (iy in -1..1) {
                    val x = b.left + b.width * (0.5f + ix * 0.22f)
                    val y = b.top + b.height * (0.5f + iy * 0.22f)
                    val plain = plainKey(x, y)?.id ?: continue
                    if (plain != key.id) continue
                    functionCoreSamples++
                    val resolved =
                        resolver.resolve(
                            x = x,
                            y = y,
                            areas = areas,
                            letterBiasPx = PinyinBiasCalculator.NONE,
                            sigmaXOverride = adaptiveSx,
                            sigmaYOverride = adaptiveSy,
                            coreInsetOverride = adaptiveCore,
                            context = typingCtx,
                        )?.id
                    if (resolved != key.id) functionFalseCorrection++
                }
            }
        }
        val functionFalseCorrectionRate =
            if (functionCoreSamples == 0) 0f else functionFalseCorrection * 100f / functionCoreSamples

        // ---- 5. T3.2 英文 Bigram 贴边救回 + 误纠率硬门槛 ----
        val englishCalc = EnglishBiasCalculator()
        val englishTargets =
            listOf(
                "q" to 'u', "t" to 'h', "th" to 'e', "s" to 't', "c" to 'h',
                "in" to 'g', "he" to 'n', "re" to 'a', "an" to 'd', "on" to 'e',
                "st" to 'e', "ou" to 't', "wh" to 'e', "ma" to 'n', "co" to 'n',
            )
        var englishEdgeSamples = 0
        var englishEdgeRescued = 0
        var englishCoreSamples = 0
        var englishFalseCorrection = 0
        val englishBadcases = mutableListOf<EnglishBadcase>()
        for ((prefix, targetChar) in englishTargets) {
            val key = letterKeys.firstOrNull { it.letterIndex == targetChar - 'a' } ?: continue
            val bias = englishCalc.computeBias(prefix)
            val enCtx = HitContext(typingActive = true, asciiMode = true, englishWordLen = prefix.length)
            val b = key.rect
            val cx = (b.left + b.right) / 2f
            val cy = (b.top + b.bottom) / 2f
            // 边缘采样：键帽外侧 2–5dp 的四个方向；只在 plain 不是目标时记救回率
            for (offset in listOf(2f, 3.5f, 5f)) {
                val probes =
                    listOf(
                        cx to b.top - offset,
                        cx to b.bottom + offset,
                        b.left - offset to cy,
                        b.right + offset to cy,
                    )
                for ((x, y) in probes) {
                    val px = x.coerceIn(1f, width - 1f)
                    val py = y.coerceIn(1f, height - 1f)
                    val plain = plainKey(px, py)?.letterIndex
                    if (plain == targetChar - 'a') continue
                    englishEdgeSamples++
                    val resolved =
                        resolver.resolve(
                            x = px,
                            y = py,
                            areas = areas,
                            letterBiasPx = bias,
                            sigmaXOverride = adaptiveSx,
                            sigmaYOverride = adaptiveSy,
                            coreInsetOverride = adaptiveCore,
                            context = enCtx,
                        )?.letterIndex
                    if (resolved == targetChar - 'a') {
                        englishEdgeRescued++
                    } else if (englishBadcases.size < 10) {
                        englishBadcases +=
                            EnglishBadcase(
                                prefix = prefix,
                                target = targetChar,
                                plain = plain?.let { ('a' + it).toString() } ?: "∅",
                                biased = resolved?.let { ('a' + it).toString() } ?: "∅",
                            )
                    }
                }
            }
            // 目标键核心 / 可见区：plain 命中目标时偏置不得改判（误纠硬门槛 0.0%）
            for (ix in -1..1) {
                for (iy in -1..1) {
                    val x = b.left + b.width * (0.5f + ix * 0.25f)
                    val y = b.top + b.height * (0.5f + iy * 0.25f)
                    val plain = plainKey(x, y)?.letterIndex
                    if (plain != targetChar - 'a') continue
                    englishCoreSamples++
                    val resolved =
                        resolver.resolve(
                            x = x,
                            y = y,
                            areas = areas,
                            letterBiasPx = bias,
                            sigmaXOverride = adaptiveSx,
                            sigmaYOverride = adaptiveSy,
                            coreInsetOverride = adaptiveCore,
                            context = enCtx,
                        )?.letterIndex
                    if (resolved != targetChar - 'a') englishFalseCorrection++
                }
            }
        }
        val englishFalseCorrectionRate =
            if (englishCoreSamples == 0) 0f else englishFalseCorrection * 100f / englishCoreSamples

        // ---- 6. alpha73 空串首字母偏置 + 起手常驻功能键内缩 ----
        val startBias = PinyinBiasCalculator().computeBias("")
        val startCtx = HitContext(typingActive = false, asciiMode = false)
        val startEdgeCases = mutableListOf<StartEdgeCase>()
        for (key in functionKeys) {
            if (key.role == TouchRole.BACKSPACE) continue
            val b = key.rect
            fun addStartEdge(
                x: Float,
                y: Float,
            ) {
                val px = x.coerceIn(1f, width - 1f)
                val py = y.coerceIn(1f, height - 1f)
                val target = nearestLetter(px, py) ?: return
                if (!PinyinSyllables.canStart('a' + target.letterIndex)) return
                // 只在目标字母键帽外才算「靠边缘」样本
                if (target.rect.contains(px, py)) return
                startEdgeCases +=
                    StartEdgeCase(
                        target = target.letterIndex,
                        source = key.id,
                        x = px,
                        y = py,
                    )
            }
            when (key.role) {
                TouchRole.SHIFT -> {
                    addStartEdge(b.right - 1.5f, b.top + b.height / 2f)
                    addStartEdge(b.left + b.width / 2f, b.top + 1.5f)
                }
                TouchRole.SPACE -> {
                    addStartEdge(b.left + b.width * 0.35f, b.top + 1.5f)
                    addStartEdge(b.left + b.width * 0.5f, b.top + 1.5f)
                    addStartEdge(b.left + b.width * 0.65f, b.top + 1.5f)
                }
                TouchRole.BOTTOM_MODE -> {
                    addStartEdge(b.left + b.width * 0.35f, b.top + 1.5f)
                    addStartEdge(b.left + b.width * 0.65f, b.top + 1.5f)
                }
                else -> Unit
            }
        }
        var startEdgePlainHit = 0
        var startEdgeBiasedHit = 0
        var startEdgeRescued = 0
        var startEdgeFalseKill = 0
        for (c in startEdgeCases) {
            val plain = plainKey(c.x, c.y)?.letterIndex
            val biased =
                resolver.resolve(
                    x = c.x,
                    y = c.y,
                    areas = areas,
                    letterBiasPx = startBias,
                    sigmaXOverride = adaptiveSx,
                    sigmaYOverride = adaptiveSy,
                    coreInsetOverride = adaptiveCore,
                    context = startCtx,
                )?.letterIndex
            val hit = plain == c.target
            if (hit) startEdgePlainHit++
            if (biased == c.target) startEdgeBiasedHit++
            if (!hit && biased == c.target) startEdgeRescued++
            if (hit && biased != c.target) startEdgeFalseKill++
        }
        var startFuncCoreSamples = 0
        var startFuncCoreFalseCorrection = 0
        for (key in functionKeys) {
            val b = key.rect
            for (ix in -1..1) {
                for (iy in -1..1) {
                    val x = b.left + b.width * (0.5f + ix * 0.22f)
                    val y = b.top + b.height * (0.5f + iy * 0.22f)
                    val plain = plainKey(x, y)?.id ?: continue
                    if (plain != key.id) continue
                    startFuncCoreSamples++
                    val resolved =
                        resolver.resolve(
                            x = x,
                            y = y,
                            areas = areas,
                            letterBiasPx = startBias,
                            sigmaXOverride = adaptiveSx,
                            sigmaYOverride = adaptiveSy,
                            coreInsetOverride = adaptiveCore,
                            context = startCtx,
                        )?.id
                    if (resolved != key.id) startFuncCoreFalseCorrection++
                }
            }
        }

        // ---- 7. alpha73 贴 i / u / v 边缘（空串首字母偏置差值 1.2dp）----
        val iuvChars = charArrayOf('i', 'u', 'v')
        val iuvEdgeSamples = mutableListOf<IuvEdgeCase>()
        for (ch in iuvChars) {
            val key = letterKeys.firstOrNull { it.letterIndex == ch - 'a' } ?: continue
            val b = key.rect
            // 找 i/u/v 四周紧邻的合法首字母键，在邻键朝 iuv 的边缘外侧 2–5dp 采样：plain 多半落入 i/u/v，靠偏置救回邻键
            val neighbors = mutableListOf<Pair<TouchKey, Int>>()
            val sameRow =
                letterKeys.filter { k ->
                    k.letterIndex !in iuvChars.map { it - 'a' } &&
                        k.rect.top < b.bottom && k.rect.bottom > b.top
                }
            sameRow.filter { it.rect.right <= b.left }.maxByOrNull { it.rect.right }?.let { neighbors += it to 0 }
            sameRow.filter { it.rect.left >= b.right }.minByOrNull { it.rect.left }?.let { neighbors += it to 1 }
            val sameCol =
                letterKeys.filter { k ->
                    k.letterIndex !in iuvChars.map { it - 'a' } &&
                        k.rect.left < b.right && k.rect.right > b.left
                }
            sameCol.filter { it.rect.bottom <= b.top }.maxByOrNull { it.rect.bottom }?.let { neighbors += it to 2 }
            sameCol.filter { it.rect.top >= b.bottom }.minByOrNull { it.rect.top }?.let { neighbors += it to 3 }
            for ((targetKey, side) in neighbors) {
                if (!PinyinSyllables.canStart('a' + targetKey.letterIndex)) continue
                val tr = targetKey.rect
                for (offset in listOf(2f, 3.5f, 5f)) {
                    val x: Float
                    val y: Float
                    when (side) {
                        0 -> {
                            x = tr.right + offset
                            y = (tr.top + tr.bottom) / 2f
                        }
                        1 -> {
                            x = tr.left - offset
                            y = (tr.top + tr.bottom) / 2f
                        }
                        2 -> {
                            x = (tr.left + tr.right) / 2f
                            y = tr.bottom + offset
                        }
                        else -> {
                            x = (tr.left + tr.right) / 2f
                            y = tr.top - offset
                        }
                    }
                    val px = x.coerceIn(1f, width - 1f)
                    val py = y.coerceIn(1f, height - 1f)
                    iuvEdgeSamples +=
                        IuvEdgeCase(
                            source = ch,
                            target = targetKey.letterIndex,
                            x = px,
                            y = py,
                        )
                }
            }
        }
        var iuvEdgePlainHitTarget = 0
        var iuvEdgeRescuedToValid = 0
        var iuvEdgeFalseKill = 0
        var iuvEdgePlainHitIuv = 0
        for (c in iuvEdgeSamples) {
            val plain = plainKey(c.x, c.y)?.letterIndex
            val biased =
                resolver.resolve(
                    x = c.x,
                    y = c.y,
                    areas = areas,
                    letterBiasPx = startBias,
                    sigmaXOverride = adaptiveSx,
                    sigmaYOverride = adaptiveSy,
                    coreInsetOverride = adaptiveCore,
                    context = startCtx,
                )?.letterIndex
            if (plain == c.target) {
                iuvEdgePlainHitTarget++
                if (biased != c.target) iuvEdgeFalseKill++
            }
            if (plain != c.target && biased == c.target) iuvEdgeRescuedToValid++
            if (plain in iuvChars.map { it - 'a' }) iuvEdgePlainHitIuv++
        }
        // 贴 i/u/v 自身边缘：plain 落进非法首字母后，偏置把它拉向合法邻键（期望被拉出，不是误杀）
        var iuvEdgeSelfPlainIuv = 0
        var iuvEdgeSelfPulledOut = 0
        for (ch in iuvChars) {
            val key = letterKeys.firstOrNull { it.letterIndex == ch - 'a' } ?: continue
            val b = key.rect
            val cx = (b.left + b.right) / 2f
            val cy = (b.top + b.bottom) / 2f
            val probes =
                listOf(
                    b.left + 1.5f to cy,
                    b.right - 1.5f to cy,
                    cx to b.top + 1.5f,
                    cx to b.bottom - 1.5f,
                )
            for ((x, y) in probes) {
                val plain = plainKey(x, y)?.letterIndex
                if (plain != ch - 'a') continue
                iuvEdgeSelfPlainIuv++
                val biased =
                    resolver.resolve(
                        x = x,
                        y = y,
                        areas = areas,
                        letterBiasPx = startBias,
                        sigmaXOverride = adaptiveSx,
                        sigmaYOverride = adaptiveSy,
                        coreInsetOverride = adaptiveCore,
                        context = startCtx,
                    )?.letterIndex
                if (biased != ch - 'a') iuvEdgeSelfPulledOut++
            }
        }
        var iuvCoreSamples = 0
        var iuvCoreFalseCorrection = 0
        for (ch in iuvChars) {
            val key = letterKeys.firstOrNull { it.letterIndex == ch - 'a' } ?: continue
            val b = key.rect
            for (ix in -1..1) {
                for (iy in -1..1) {
                    val x = b.left + b.width * (0.5f + ix * 0.25f)
                    val y = b.top + b.height * (0.5f + iy * 0.25f)
                    val plain = plainKey(x, y)?.letterIndex
                    if (plain != ch - 'a') continue
                    iuvCoreSamples++
                    val resolved =
                        resolver.resolve(
                            x = x,
                            y = y,
                            areas = areas,
                            letterBiasPx = startBias,
                            sigmaXOverride = adaptiveSx,
                            sigmaYOverride = adaptiveSy,
                            coreInsetOverride = adaptiveCore,
                            context = startCtx,
                        )?.letterIndex
                    if (resolved != ch - 'a') iuvCoreFalseCorrection++
                }
            }
        }

        // ---- 写报告 ----
        fun pct(v: Float): String = String.format(Locale.US, "%.1f%%", v)

        val out = StringBuilder(4096)
        out.appendLine("# 万文输入法 L1 离线评测报告")
        out.appendLine()
        out.appendLine("> 生成方式：`WanwenOfflineEvalTest`（纯 JVM，默认包含在 `:app:testDebugUnitTest`）")
        out.appendLine("> 语料：触控 80 条 · 九键 T9 60 条 · 联想 60 条（共 200 条）；耗时 ${(System.nanoTime() - started) / 1_000_000} ms")
        out.appendLine()
        out.appendLine("## 1. 触控动态热区 A/B（26 键真实几何，±2–5dp 邻键边缘落点）")
        out.appendLine()
        out.appendLine("| 指标 | 读数 |")
        out.appendLine("|:---|---:|")
        out.appendLine("| 样本数 | ${touchCases.size} |")
        out.appendLine("| 关闭 touch_bias 命中率 | ${pct(hitRateOff)}（$touchPlainHit/${touchCases.size}） |")
        out.appendLine("| 开启 touch_bias 命中率 | ${pct(hitRateOn)}（$touchBiasHit/${touchCases.size}） |")
        out.appendLine("| 救回率（关时未中 → 开后命中） | ${pct(rescueRate)}（$rescued/$plainMiss） |")
        out.appendLine("| 误杀率（关时命中 → 开后误中） | ${pct(falseKillRate)}（$falseKill/$touchPlainHit） |")
        out.appendLine()
        out.appendLine("### T1 · `TOUCH_BIAS_CORE_INSET_DP` 三档扫描（误杀 0.0% 且救回率最高者合入）")
        out.appendLine()
        out.appendLine("| coreInsetDp | 命中率 | 救回率 | 误杀率 |")
        out.appendLine("|---:|---:|---:|---:|")
        scanRows.forEach { row ->
            out.appendLine(
                "| ${row.coreDp} | ${pct(row.hit * 100f / touchCases.size)}（${row.hit}/${touchCases.size}） | " +
                    "${pct(row.rescueRate)}（${row.rescue}/$plainMiss） | ${pct(row.falseKillRate)}（${row.falseKill}/$touchPlainHit） |",
            )
        }
        out.appendLine()
        out.appendLine("> 门禁：仅在误杀率 0.0% 的档位中选救回率最高；并列时取更保守（更小 coreInset）档位。")
        out.appendLine()
        out.appendLine("> 当前合入常量 `WanwenSpec.TOUCH_BIAS_CORE_INSET_DP = ${WanwenSpec.TOUCH_BIAS_CORE_INSET_DP}f`；硬门禁：误杀率严格 0.0% 且救回率最高。")
        out.appendLine()
        out.appendLine("### 触控 Badcase Top 10")
        out.appendLine()
        out.appendLine("| # | 上文 | 目标 | 落点 | 关→键 | 开→键 |")
        out.appendLine("|---:|:---|:---|:---|:---|:---|")
        touchCases.filter { it.biased != it.target[0] - 'a' || it.plain != it.target[0] - 'a' }.take(10).forEach { c ->
            out.appendLine("| ${c.index + 1} | ${c.context.ifEmpty { "∅" }} | ${c.target} | side=${c.side} outward=${c.outward} | ${c.plain?.let { ('a' + it) } ?: "∅"} | ${c.biased?.let { ('a' + it) } ?: "∅"} |")
        }
        out.appendLine()
        out.appendLine("## 2. 九键 T9")
        out.appendLine()
        out.appendLine("| 指标 | 读数 |")
        out.appendLine("|:---|---:|")
        out.appendLine("| 样本数 | ${t9Cases.size} |")
        out.appendLine("| Top-1 解码命中率 | ${pct(t9Top1Rate)}（$t9Top1/${t9Cases.size}） |")
        out.appendLine("| 左槽前 4 项首音节覆盖率 | ${pct(t9RailRate)}（$t9RailCovered/${t9Cases.size}） |")
        out.appendLine()
        out.appendLine("### 九键 Badcase Top 10")
        out.appendLine()
        out.appendLine("| # | 类型 | 数字串 | 期望 | Top-1 | 左槽前 4 项 |")
        out.appendLine("|---:|:---|:---|:---|:---|:---|")
        t9Cases.filter { tc ->
            (T9Pinyin.decode(tc.digits)?.replace("'", "") ?: "") != tc.expected ||
                !T9Pinyin.syllablesFor(tc.digits.replace("'", "")).take(4).contains(tc.firstSyllable)
        }.take(10).forEachIndexed { i, tc ->
            val top1 = T9Pinyin.decode(tc.digits)?.replace("'", "") ?: "∅"
            val rail = T9Pinyin.syllablesFor(tc.digits.replace("'", "")).take(4).joinToString("/").ifEmpty { "∅" }
            out.appendLine("| ${i + 1} | ${tc.kind} | ${tc.digits} | ${tc.expected} | $top1 | $rail |")
        }
        out.appendLine()
        out.appendLine("## 3. 本地联想（PredictionEngine + 随包 word-bigram）")
        out.appendLine()
        out.appendLine("| 指标 | 读数 |")
        out.appendLine("|:---|---:|")
        out.appendLine("| 样本数 | ${predCases.size} |")
        out.appendLine("| Top-1 命中率 | ${pct(predTop1Rate)}（$predTop1/${predCases.size}） |")
        out.appendLine("| Top-3 命中率 | ${pct(predTop3Rate)}（$predTop3/${predCases.size}） |")
        out.appendLine("| 零结果率 | ${pct(predZeroRate)}（$predZero/${predCases.size}） |")
        out.appendLine()
        out.appendLine("### 联想 Badcase Top 10")
        out.appendLine()
        out.appendLine("| # | 上文 | 期望 | 实际 Top-3 |")
        out.appendLine("|---:|:---|:---|:---|")
        predCases.filter { it.expected !in it.actual }.take(10).forEachIndexed { i, c ->
            out.appendLine("| ${i + 1} | ${c.context} | ${c.expected} | ${c.actual.joinToString(" / ").ifEmpty { "∅" }} |")
        }
        out.appendLine()
        out.appendLine("## 4. T3.1 功能键边缘内缩（26 键真实几何，打字态）")
        out.appendLine()
        out.appendLine("| 指标 | 读数 |")
        out.appendLine("|:---|---:|")
        out.appendLine("| 边缘样本数 | ${functionEdgeCases.size} |")
        out.appendLine("| 内缩后命中目标字母 | ${pct(if (functionEdgeCases.isEmpty()) 0f else functionEdgeHits * 100f / functionEdgeCases.size)}（$functionEdgeHits/${functionEdgeCases.size}） |")
        out.appendLine("| 原口径未中 → 内缩救回 | ${pct(if (functionEdgeCases.isEmpty()) 0f else functionEdgePlainRescued * 100f / functionEdgeCases.size)}（$functionEdgePlainRescued/${functionEdgeCases.size}） |")
        out.appendLine("| 核心区样本数 | $functionCoreSamples |")
        out.appendLine("| 核心区误纠率（硬门槛 0.0%） | ${pct(functionFalseCorrectionRate)}（$functionFalseCorrection/$functionCoreSamples） |")
        out.appendLine()
        out.appendLine("## 5. T3.2 英文 Bigram 贴边救回（26 键真实几何，打字态英文词中）")
        out.appendLine()
        out.appendLine("| 指标 | 读数 |")
        out.appendLine("|:---|---:|")
        out.appendLine("| 贴边样本数（plain 非目标） | $englishEdgeSamples |")
        out.appendLine("| 偏置救回率 | ${pct(if (englishEdgeSamples == 0) 0f else englishEdgeRescued * 100f / englishEdgeSamples)}（$englishEdgeRescued/$englishEdgeSamples） |")
        out.appendLine("| 目标区样本数 | $englishCoreSamples |")
        out.appendLine("| 英文误纠率（硬门槛 0.0%） | ${pct(englishFalseCorrectionRate)}（$englishFalseCorrection/$englishCoreSamples） |")
        out.appendLine()
        if (englishBadcases.isNotEmpty()) {
            out.appendLine("### 英文 Badcase Top 10")
            out.appendLine()
            out.appendLine("| # | 前缀 | 目标 | 原口径 | 偏置后 |")
            out.appendLine("|---:|:---|:---|:---|:---|")
            englishBadcases.take(10).forEachIndexed { i, c ->
                out.appendLine("| ${i + 1} | ${c.prefix} | ${c.target} | ${c.plain} | ${c.biased} |")
            }
            out.appendLine()
        }
        out.appendLine("## 6. alpha73 空串首字母偏置 + 起手常驻功能键内缩（非 typingActive 中文）")
        out.appendLine()
        out.appendLine("| 指标 | 读数 |")
        out.appendLine("|:---|---:|")
        out.appendLine("| 功能键边缘样本数 | ${startEdgeCases.size} |")
        out.appendLine("| 原口径命中 | ${pct(if (startEdgeCases.isEmpty()) 0f else startEdgePlainHit * 100f / startEdgeCases.size)}（$startEdgePlainHit/${startEdgeCases.size}） |")
        out.appendLine("| 起手内缩 + 空串偏置命中 | ${pct(if (startEdgeCases.isEmpty()) 0f else startEdgeBiasedHit * 100f / startEdgeCases.size)}（$startEdgeBiasedHit/${startEdgeCases.size}） |")
        out.appendLine("| 边缘救回 | ${pct(if (startEdgeCases.isEmpty()) 0f else startEdgeRescued * 100f / startEdgeCases.size)}（$startEdgeRescued/${startEdgeCases.size}） |")
        out.appendLine("| 误杀率（硬门槛 0.0%） | ${pct(if (startEdgeCases.isEmpty()) 0f else startEdgeFalseKill * 100f / startEdgeCases.size)}（$startEdgeFalseKill/${startEdgeCases.size}） |")
        out.appendLine("| 功能键核心样本数 | $startFuncCoreSamples |")
        out.appendLine("| 核心区误纠率（硬门槛 0.0%） | ${pct(if (startFuncCoreSamples == 0) 0f else startFuncCoreFalseCorrection * 100f / startFuncCoreSamples)}（$startFuncCoreFalseCorrection/$startFuncCoreSamples） |")
        out.appendLine()
        out.appendLine("## 7. alpha73 贴 i / u / v 边缘（空串合法首字母 +0.7 / iuv −0.5）")
        out.appendLine()
        out.appendLine("| 指标 | 读数 |")
        out.appendLine("|:---|---:|")
        out.appendLine("| 贴边样本数（合法邻键朝 i/u/v 外侧 2–5dp） | ${iuvEdgeSamples.size} |")
        out.appendLine("| 原口径命中邻键目标 | $iuvEdgePlainHitTarget |")
        out.appendLine("| 偏置救回邻键目标 | $iuvEdgeRescuedToValid |")
        out.appendLine("| 原口径落入 i/u/v | $iuvEdgePlainHitIuv |")
        out.appendLine("| 邻键目标误杀率（硬门槛 0.0%） | ${pct(if (iuvEdgePlainHitTarget == 0) 0f else iuvEdgeFalseKill * 100f / iuvEdgePlainHitTarget)}（$iuvEdgeFalseKill/$iuvEdgePlainHitTarget） |")
        out.appendLine("| 贴 i/u/v 自身边缘：plain 落 i/u/v / 偏置拉向合法邻键 | $iuvEdgeSelfPlainIuv / $iuvEdgeSelfPulledOut |")
        out.appendLine("| i/u/v 核心样本数 / 误纠率（硬门槛 0.0%） | $iuvCoreSamples / ${pct(if (iuvCoreSamples == 0) 0f else iuvCoreFalseCorrection * 100f / iuvCoreSamples)}（$iuvCoreFalseCorrection/$iuvCoreSamples） |")
        out.appendLine()
        val report = out.toString()
        val reportFile = File("build/reports/wanwen-eval.md")
        reportFile.parentFile?.mkdirs()
        reportFile.writeText(report)
        println(report)

        touchCases.size shouldBe 80
        // 原有中文 80 条：KEY_GAP_V_DP 对齐 11dp 后垂直误落自然减少（plainMiss 21→15），
        // 守住开启后总命中 ≥70/80（87.5%）、救回 ≥5/15（33.3%）、误杀 0.0%
        touchBiasHit shouldBeGreaterThanOrEqual 70
        rescued shouldBeGreaterThanOrEqual 5
        falseKill shouldBe 0
        // T3.1 / T3.2：功能键与英文误纠率硬门槛 0.0%
        functionCoreSamples shouldBeGreaterThan 0
        functionFalseCorrection shouldBe 0
        englishCoreSamples shouldBeGreaterThan 0
        englishFalseCorrection shouldBe 0
        englishEdgeSamples shouldBeGreaterThan 0
        englishEdgeRescued shouldBeGreaterThan 0
        // alpha73：空串首字母 + 起手内缩；所有误杀/误纠率硬门槛 0.0%
        startEdgeCases.isNotEmpty() shouldBe true
        startEdgeFalseKill shouldBe 0
        startFuncCoreSamples shouldBeGreaterThan 0
        startFuncCoreFalseCorrection shouldBe 0
        iuvEdgeSamples.isNotEmpty() shouldBe true
        iuvEdgeFalseKill shouldBe 0
        iuvEdgePlainHitIuv shouldBeGreaterThan 0
        iuvCoreSamples shouldBeGreaterThan 0
        iuvCoreFalseCorrection shouldBe 0
        val eligible = scanRows.filter { it.falseKill == 0 && it.falseKillRate == 0f }
        val best =
            eligible.maxWithOrNull(
                compareBy<ScanRow> { it.rescue }.thenByDescending { it.coreDp },
            )
        best?.let { WanwenSpec.TOUCH_BIAS_CORE_INSET_DP shouldBe it.coreDp }
        t9Cases.size shouldBe 60
        predCases.size shouldBe 60
        // alpha75 本地联想门禁：静态 word-bigram 扩充后 Top-1 ≥ 72% / Top-3 ≥ 82%
        (predTop1Rate >= 72f) shouldBe true
        (predTop3Rate >= 82f) shouldBe true
        reportFile.exists() shouldBe true
        (reportFile.length() > 500L) shouldBe true
    }
})

private data class TouchCase(
    val index: Int,
    val context: String,
    val target: String,
    val side: Int,
    val outward: Boolean,
    val plain: Int?,
    val biased: Int?,
    val x: Float,
    val y: Float,
    val bias: FloatArray,
)

private data class ScanRow(
    val coreDp: Float,
    val hit: Int,
    val rescue: Int,
    val rescueRate: Float,
    val falseKill: Int,
    val falseKillRate: Float,
)

private data class T9Case(
    val digits: String,
    val expected: String,
    val firstSyllable: String,
    val kind: String,
)

private data class PredCase(
    val context: String,
    val expected: String,
    val actual: List<String>,
)

private data class FunctionEdgeCase(
    val role: TouchRole,
    val target: Int,
    val source: Int,
    val x: Float,
    val y: Float,
)

private data class EnglishBadcase(
    val prefix: String,
    val target: Char,
    val plain: String,
    val biased: String,
)

private data class StartEdgeCase(
    val target: Int,
    val source: Int,
    val x: Float,
    val y: Float,
)

private data class IuvEdgeCase(
    val source: Char,
    val target: Int,
    val x: Float,
    val y: Float,
)
