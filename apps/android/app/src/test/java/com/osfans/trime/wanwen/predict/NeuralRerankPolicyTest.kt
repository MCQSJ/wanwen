/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class NeuralRerankPolicyTest :
    FunSpec({
        test("仅在中文26键非T9且两句≥4字不同时触发") {
            NeuralRerankPolicy.shouldAttempt(
                enabled = true,
                asciiMode = false,
                t9Active = false,
                hasLocalPredictions = false,
                topEngineText = "我会尽快给你恢复",
                gramSentence = "我会尽快给你恢复",
                altSentence = "我会尽快给你回复",
            ).shouldBeTrue()

            // 关闭开关 / 英文 / 九键 / 联想态均不触发
            NeuralRerankPolicy.shouldAttempt(false, false, false, false, "我会尽快给你恢复", "我会尽快给你恢复", "我会尽快给你回复").shouldBeFalse()
            NeuralRerankPolicy.shouldAttempt(true, true, false, false, "我会尽快给你恢复", "我会尽快给你恢复", "我会尽快给你回复").shouldBeFalse()
            NeuralRerankPolicy.shouldAttempt(true, false, true, false, "我会尽快给你恢复", "我会尽快给你恢复", "我会尽快给你回复").shouldBeFalse()
            NeuralRerankPolicy.shouldAttempt(true, false, false, true, "我会尽快给你恢复", "我会尽快给你恢复", "我会尽快给你回复").shouldBeFalse()

            // 短词（<4字）或相同句不触发
            NeuralRerankPolicy.shouldAttempt(true, false, false, false, "排期", "排期", "排气").shouldBeFalse()
            NeuralRerankPolicy.shouldAttempt(true, false, false, false, "今天天气真好", "今天天气真好", "今天天气真好").shouldBeFalse()
            // 顶部候选已被个人词/其他重排替换时不强行覆盖
            NeuralRerankPolicy.shouldAttempt(true, false, false, false, "其他候选", "我会尽快给你恢复", "我会尽快给你回复").shouldBeFalse()
        }

        test("用户手动降权永远优先于神经重排") {
            NeuralRerankPolicy.shouldAttempt(
                enabled = true,
                asciiMode = false,
                t9Active = false,
                hasLocalPredictions = false,
                topEngineText = "我会尽快给你恢复",
                gramSentence = "我会尽快给你恢复",
                altSentence = "我会尽快给你回复",
                demotedWords = setOf("我会尽快给你回复"),
            ).shouldBeFalse()

            NeuralRerankPolicy.shouldAttempt(
                enabled = true,
                asciiMode = false,
                t9Active = false,
                hasLocalPredictions = false,
                topEngineText = "我会尽快给你恢复",
                gramSentence = "我会尽快给你恢复",
                altSentence = "我会尽快给你回复",
                demotedWords = setOf("我会尽快给你恢复"),
            ).shouldBeFalse()
        }

        test("NaN/超时/低于阈值严格回退原首位") {
            NeuralRerankPolicy.shouldPromoteAlt(Float.NaN).shouldBeFalse()
            NeuralRerankPolicy.shouldPromoteAlt(Float.POSITIVE_INFINITY).shouldBeFalse()
            NeuralRerankPolicy.shouldPromoteAlt(0.99f).shouldBeFalse()
            NeuralRerankPolicy.shouldPromoteAlt(1.00f).shouldBeFalse()
            NeuralRerankPolicy.shouldPromoteAlt(1.01f).shouldBeTrue()
            NeuralRerankPolicy.shouldPromoteAlt(0.49f, threshold = 0.5f).shouldBeFalse()
            NeuralRerankPolicy.shouldPromoteAlt(0.51f, threshold = 0.5f).shouldBeTrue()
            NeuralRerankPolicy.shouldPromoteAlt(-1.2f).shouldBeFalse()
        }

        test("promoteToTop 将备选置顶且紧跟保留原 gram 首选并去重") {
            val rows = listOf("我会尽快给你恢复", "我会", "我回", "我会尽快给你回复")
            NeuralRerankPolicy.promoteToTop(rows, "我会尽快给你回复") { it } shouldBe
                listOf("我会尽快给你回复", "我会尽快给你恢复", "我会", "我回")
        }

        test("sanitizeContextPrefix 保留尾部纯中文与核心标点并拦截换行/ASCII/纯标点") {
            NeuralRerankPolicy.sanitizeContextPrefix(null) shouldBe ""
            NeuralRerankPolicy.sanitizeContextPrefix("") shouldBe ""
            NeuralRerankPolicy.sanitizeContextPrefix("hello world") shouldBe ""
            NeuralRerankPolicy.sanitizeContextPrefix("，。") shouldBe ""
            NeuralRerankPolicy.sanitizeContextPrefix("第一段\n第二段，") shouldBe "第二段，"
            NeuralRerankPolicy.sanitizeContextPrefix("https://a.com 合同已经发你邮箱了，") shouldBe "合同已经发你邮箱了，"
            NeuralRerankPolicy.sanitizeContextPrefix("abc123") shouldBe ""
            NeuralRerankPolicy.sanitizeContextPrefix("今天天气真不错啊，咱们一起去吃火锅吧，记得多穿点衣服避免感冒", maxChars = 12) shouldBe
                "，记得多穿点衣服避免感冒"
            NeuralRerankPolicy.sanitizeContextPrefix("你好，world") shouldBe ""
        }

        test("toRimePreceding 截去标点前句并限长对齐 collocation_max_length") {
            NeuralRerankPolicy.toRimePreceding("") shouldBe ""
            NeuralRerankPolicy.toRimePreceding("今天天气，") shouldBe ""
            NeuralRerankPolicy.toRimePreceding("合同发你邮箱了，记得") shouldBe "记得"
            NeuralRerankPolicy.toRimePreceding("一二三四五六七八九十", maxChars = 8) shouldBe "三四五六七八九十"
        }

        test("简拼与混拼带前文时动态放宽异步拉取上限至 44/28，单字声母放宽至 56/48") {
            NeuralRerankPolicy.hasAbbrevSegment("q y").shouldBeTrue()
            NeuralRerankPolicy.hasAbbrevSegment("gao su s f z").shouldBeTrue()
            NeuralRerankPolicy.hasAbbrevSegment("j i d").shouldBeTrue()
            NeuralRerankPolicy.hasAbbrevSegment("tian qi").shouldBeFalse()
            NeuralRerankPolicy.hasAbbrevSegment("pai qi").shouldBeFalse()
            NeuralRerankPolicy.hasAbbrevSegment("").shouldBeFalse()
            NeuralRerankPolicy.shortPhraseFetchCountFor("q y", "契约") shouldBe 44
            NeuralRerankPolicy.shortPhraseMaxCandsFor("q y", "契约") shouldBe 28
            NeuralRerankPolicy.shortPhraseFetchCountFor("tian qi", "多元") shouldBe 24
            NeuralRerankPolicy.shortPhraseMaxCandsFor("tian qi", "多元") shouldBe 18
            NeuralRerankPolicy.shortPhraseFetchCountFor("n", "你") shouldBe 56
            NeuralRerankPolicy.shortPhraseMaxCandsFor("n", "你") shouldBe 48
            NeuralRerankPolicy.shortPhraseFetchCountFor("d u o", "多") shouldBe 56
            NeuralRerankPolicy.shortPhraseMaxCandsFor("d u o", "多") shouldBe 48
        }

        test("全拼态 excludedTexts 排除非精确拼音候选（防 zheng bao -> 争霸 劫持）") {
            NeuralRerankPolicy.selectShortPhraseCandidates(
                topText = "蒸包",
                rawCandidates = listOf("蒸包", "争霸", "郑宝", "整把"),
                excludedTexts = setOf("争霸", "整把"),
            ) shouldBe listOf("蒸包", "郑宝")
            // 原首选本身不在 excludedTexts 约束下被删（避免误伤）
            NeuralRerankPolicy.selectShortPhraseCandidates(
                topText = "争霸",
                rawCandidates = listOf("争霸", "蒸包"),
                excludedTexts = setOf("争霸"),
            ) shouldBe listOf("争霸", "蒸包")
        }

        test("selectShortPhraseCandidates 仅保留同长度纯汉字且去重并避开降权词") {
            val pool =
                NeuralRerankPolicy.selectShortPhraseCandidates(
                    topText = "多元",
                    rawCandidates = listOf("多元", "fan", "多样", "多用", "多余", "多云", "多云啊", "多于"),
                    demotedWords = setOf("多样"),
                    maxCount = 5,
                )
            pool shouldBe listOf("多元", "多用", "多余", "多云", "多于")
            NeuralRerankPolicy.selectShortPhraseCandidates("多", listOf("多", "夺")) shouldBe listOf("多", "夺")
            NeuralRerankPolicy.selectShortPhraseCandidates("", listOf("多", "夺")) shouldBe emptyList()
            NeuralRerankPolicy.selectShortPhraseCandidates("多元", listOf("多元"), emptySet()) shouldBe emptyList()
            NeuralRerankPolicy.selectShortPhraseCandidates("多元", listOf("多元", "多云"), setOf("多元")) shouldBe emptyList()
        }

        test("默认短词池上限 18 可覆盖排在第 14-18 位的常用天气词") {
            val duoy =
                listOf(
                    "多元", "多样", "多用", "多余", "多于", "多有",
                    "多以", "多远", "多亿", "多页", "多疑", "多与",
                    "多言", "多雨", "多要", "多由", "躲雨", "多云", "多益",
                )
            val pool = NeuralRerankPolicy.selectShortPhraseCandidates("多元", duoy)
            pool.size shouldBe 18
            pool.contains("多雨").shouldBeTrue()
            pool.contains("多云").shouldBeTrue()
            pool.contains("多益").shouldBeFalse()
        }

        test("pickWinningAlternative 严格执行分差阈值并忽略 NaN/无穷值") {
            val cands = listOf("排期", "排气", "排齐")
            NeuralRerankPolicy.pickWinningAlternative(cands, floatArrayOf(-10.0f, -5.89f, -15.0f), 2.0f)?.first shouldBe "排气"
            NeuralRerankPolicy.pickWinningAlternative(cands, floatArrayOf(-10.0f, -8.5f, -15.0f), 2.0f) shouldBe null
            NeuralRerankPolicy.pickWinningAlternative(cands, floatArrayOf(-10.0f, Float.NaN, -11.0f), 1.0f) shouldBe null
            NeuralRerankPolicy.pickWinningAlternative(cands, floatArrayOf(Float.NaN, -1.0f, -2.0f), 1.0f) shouldBe null
            NeuralRerankPolicy.pickWinningAlternative(cands, floatArrayOf(-5.0f, -5.1f, -6.0f), 1.0f) shouldBe null
        }

        test("decideAlternative 三档置信度分层准确拦截平局并区分高稳与中可信") {
            // 1. 高稳档：m0 > 2.0, p >= 0.82, gap12 >= 1.3（含「我会尽快给你 + 恢复/回复」diff=3.09 / prob=0.96 实测）
            val high = NeuralRerankPolicy.decideAlternative(listOf("排期", "排气", "排齐", "拍起"), floatArrayOf(-20.0f, -15.89f, -18.24f, -21.0f), isLongMode = false)
            high?.candidate shouldBe "排气"
            high?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH

            val huifuHigh = NeuralRerankPolicy.decideAlternative(listOf("恢复", "回复", "回府", "汇付"), floatArrayOf(-18.0f, -14.91f, -21.0f, -22.0f), isLongMode = false)
            huifuHigh?.candidate shouldBe "回复"
            huifuHigh?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH

            // 2. 中可信档：m0 > 1.3, p >= 0.65，但未达 HIGH（多词竞争与双词 (1.3, 2.0] 备选均走 MEDIUM 空心星 ✧）
            val med = NeuralRerankPolicy.decideAlternative(listOf("免费", "麻烦", "米饭", "米粉"), floatArrayOf(-30.0f, -29.0f, -21.66f, -22.54f), isLongMode = false)
            med?.candidate shouldBe "米饭"
            med?.tier shouldBe NeuralRerankPolicy.NeuralTier.MEDIUM

            val pairMed = NeuralRerankPolicy.decideAlternative(listOf("回复", "恢复", "汇付", "回府"), floatArrayOf(-8.6f, -7.0f, -14.0f, -15.0f), isLongMode = false)
            pairMed?.candidate shouldBe "恢复"
            pairMed?.tier shouldBe NeuralRerankPolicy.NeuralTier.MEDIUM

            // 双词分差 <= 1.3 仍保持静默，防误亮 ✧
            NeuralRerankPolicy.decideAlternative(listOf("回复", "恢复", "汇付", "回府"), floatArrayOf(-8.1f, -7.0f, -14.0f, -15.0f), isLongMode = false) shouldBe null

            // 3. 低置信档：虽然 m0 > 3.0，但多个候选平局导致 p ~ 0.32（今天 + 多远 / 天气 + 多雨实测量级）
            val low = NeuralRerankPolicy.decideAlternative(listOf("多元", "多样", "多余", "多雨", "多云"), floatArrayOf(-26.6f, -24.1f, -24.0f, -23.7f, -24.5f), isLongMode = false)
            low shouldBe null

            // 4. 长句 2 候选（V5_40M 甜点）：margin > 1.8 -> HIGH，(1.0, 1.8] -> MEDIUM，<= 1.0 -> 跳过
            val longHigh = NeuralRerankPolicy.decideAlternative(listOf("反感领导需要同步", "方案领导需要同步"), floatArrayOf(-15.0f, -12.9f), isLongMode = true)
            longHigh?.candidate shouldBe "方案领导需要同步"
            longHigh?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH

            val longMed = NeuralRerankPolicy.decideAlternative(listOf("反感领导需要同步", "方案领导需要同步"), floatArrayOf(-15.0f, -13.5f), isLongMode = true)
            longMed?.candidate shouldBe "方案领导需要同步"
            longMed?.tier shouldBe NeuralRerankPolicy.NeuralTier.MEDIUM

            NeuralRerankPolicy.decideAlternative(listOf("反感领导需要同步", "方案领导需要同步"), floatArrayOf(-15.0f, -14.2f), isLongMode = true) shouldBe null

            // 5. NaN / 首位已最高 -> null
            NeuralRerankPolicy.decideAlternative(listOf("排期", "排气"), floatArrayOf(-5.0f, -8.0f), isLongMode = false) shouldBe null
            NeuralRerankPolicy.decideAlternative(listOf("排期", "排气"), floatArrayOf(Float.NaN, -1.0f), isLongMode = false) shouldBe null

            // 6. 单字声母 allowMedium=false：阻断 MEDIUM（防 无畏契约+s -> 式），保留 HIGH（100% 精确率）
            NeuralRerankPolicy.decideAlternative(
                candidates = listOf("是", "式", "上", "说"),
                scores = floatArrayOf(-33.37f, -31.21f, -34.89f, -35.04f),
                isLongMode = false,
                allowMedium = false,
            ) shouldBe null
            NeuralRerankPolicy.decideAlternative(
                candidates = listOf("你", "呢", "内"),
                scores = floatArrayOf(-20.0f, -15.5f, -21.0f),
                isLongMode = false,
                allowMedium = false,
            )?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH

            // 7. 纯简拼多字词（m g r）：收紧门槛，拦截「健康长寿是 -> 美国人 (m0=3.20, p=0.795)」压线置顶
            NeuralRerankPolicy.isPureAbbrev("m g r").shouldBeTrue()
            NeuralRerankPolicy.isPureAbbrev("q y").shouldBeTrue()
            NeuralRerankPolicy.isPureAbbrev("shao j").shouldBeFalse()
            NeuralRerankPolicy.isPureAbbrev("n").shouldBeFalse()
            NeuralRerankPolicy.isPureAbbrev("tian qi").shouldBeFalse()
            val mgrDecision =
                NeuralRerankPolicy.decideAlternative(
                    candidates = listOf("蒙古人", "美国人", "每个人", "某个人"),
                    scores = floatArrayOf(-35.66f, -32.46f, -34.02f, -37.70f),
                    isLongMode = false,
                    allowMedium = true,
                    isPureAbbrev = true,
                )
            mgrDecision?.tier shouldBe NeuralRerankPolicy.NeuralTier.MEDIUM
            val qyHigh =
                NeuralRerankPolicy.decideAlternative(
                    candidates = listOf("企业", "契约", "区域"),
                    scores = floatArrayOf(-25.0f, -20.5f, -26.0f),
                    isLongMode = false,
                    allowMedium = true,
                    isPureAbbrev = true,
                )
            qyHigh?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH
            // 强语境纯简拼（我会尽快给你 + h f）：diff=3.09, prob>=0.95 -> HIGH，不再被旧 3.5 门槛压成 MEDIUM
            val hfHigh =
                NeuralRerankPolicy.decideAlternative(
                    candidates = listOf("恢复", "回复", "挥发", "画幅"),
                    scores = floatArrayOf(-28.09f, -25.00f, -31.20f, -32.10f),
                    isLongMode = false,
                    allowMedium = true,
                    isPureAbbrev = true,
                )
            hfHigh?.candidate shouldBe "回复"
            hfHigh?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH
        }

        test("decideTypoNormAlternative 按每字均分救回过切错拼且忽略低优势项") {
            // 一直坐姿 (-22 / 5 = -4.4) vs 一直在 (-12 / 4 = -3.0), diff = +1.4 > 1.2 -> HIGH
            val win =
                NeuralRerankPolicy.decideTypoNormAlternative(
                    listOf("一直坐姿", "一直在", "一直"),
                    floatArrayOf(-22.0f, -12.0f, -13.0f),
                )
            win?.candidate shouldBe "一直在"
            win?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH

            // 优势仅 0.8 <= 1.1 -> 不改（1.15 > 1.1 -> HIGH）
            NeuralRerankPolicy.decideTypoNormAlternative(
                listOf("一直坐姿", "一直在"),
                floatArrayOf(-18.0f, -11.2f),
            ) shouldBe null

            val borderWin =
                NeuralRerankPolicy.decideTypoNormAlternative(
                    listOf("一直坐姿", "一直在"),
                    floatArrayOf(-20.0f, -11.4f),
                )
            borderWin?.candidate shouldBe "一直在"
            borderWin?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH

            // 更长补全候选（国家安全 -> 国家安全委员会）绝不误提拔
            NeuralRerankPolicy.decideTypoNormAlternative(
                listOf("国家安全", "国家安全委员会"),
                floatArrayOf(-20.0f, -10.0f),
            ) shouldBe null
        }

        test("placeAtSecond 保住首位不动并避开纠错槽且去重") {
            NeuralRerankPolicy.placeAtSecond(
                rows = listOf("时间", "事件", "实践", "世间"),
                altRow = "实践",
                textOf = { it },
            ) shouldBe listOf("时间", "实践", "事件", "世间")

            // 已有纠错提示占第 1 位时，中可信档顺延至第 2 位
            val withCorr =
                listOf(
                    "多元" to "",
                    "纠错词" to "纠错",
                    "多样" to "",
                    "多余" to "",
                )
            NeuralRerankPolicy.placeAtSecond(
                rows = withCorr,
                altRow = "多余" to "ai",
                textOf = { it.first },
                isCorrectionRow = { it.second == "纠错" },
            ) shouldBe listOf("多元" to "", "纠错词" to "纠错", "多余" to "ai", "多样" to "")
        }

        test("selectPredictionCandidates 与 selectPredictionTailPool 正确区分首位标点并支持标点后尾排") {
            NeuralRerankPolicy.selectPredictionCandidates(
                rawPredictions = listOf("。", "提醒", "带伞"),
            ) shouldBe emptyList()
            NeuralRerankPolicy.selectPredictionTailPool(
                rawPredictions = listOf("。", "提醒", "带伞", "出门", "带伞"),
                demotedWords = setOf("出门"),
            ) shouldBe listOf("提醒", "带伞")
            NeuralRerankPolicy.selectPredictionTailPool(
                rawPredictions = listOf("上次", "提醒", "带伞"),
            ) shouldBe emptyList()
            NeuralRerankPolicy.computeRankedOrder(
                candidates = listOf("提醒", "带伞"),
                scores = floatArrayOf(-12.0f, -8.0f),
                rankOffset = 1,
            ) shouldBe listOf("带伞", "提醒")
            NeuralRerankPolicy.selectPredictionCandidates(
                rawPredictions = listOf("上次", "。", "提醒", "带伞", "出门", "带伞"),
                demotedWords = setOf("出门"),
                maxCount = 4,
            ) shouldBe listOf("上次", "提醒", "带伞")
            NeuralRerankPolicy.selectPredictionCandidates(
                rawPredictions = listOf("上次"),
            ) shouldBe emptyList()
        }

        test("decidePredictionAlternative 仅高稳档触发且拦下弱平局与不相关历史词") {
            // 高稳：真实 logP 过及格线(-1.91 >= -3.8)，margin=4.09 > 2.5, p=0.97 >= 0.70, gap12=4.09 >= 1.2
            val hit =
                NeuralRerankPolicy.decidePredictionAlternative(
                    candidates = listOf("样", "办", "说"),
                    scores = floatArrayOf(-6.0f, -1.91f, -6.0f),
                )
            hit?.candidate shouldBe "办"
            hit?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH

            // 矮子里拔将军：两个都不搭边的历史词（如「你吃饭了没」后出现「这件事太棒了 / 恢复」）-> 绝对分不达标，必须拦下
            NeuralRerankPolicy.decidePredictionAlternative(
                candidates = listOf("这件事太棒了", "恢复"),
                scores = floatArrayOf(-26.0f, -11.5f),
            ) shouldBe null

            // 不同长度温和归一化：更合理的长短语不应被较差的短词仅凭字数少碾压
            val longHit =
                NeuralRerankPolicy.decidePredictionAlternative(
                    candidates = listOf("好", "早点休息"),
                    scores = floatArrayOf(-5.5f, -5.8f),
                )
            longHit?.candidate shouldBe "早点休息"
            longHit?.tier shouldBe NeuralRerankPolicy.NeuralTier.HIGH

            // 弱优势（margin > 2.5 但平局拉低 prob 与 gap12）-> 跳过
            NeuralRerankPolicy.decidePredictionAlternative(
                candidates = listOf("上次", "提醒", "带伞", "穿衣"),
                scores = floatArrayOf(-9.0f, -3.4f, -3.2f, -3.5f),
            ) shouldBe null

            // NaN 或首位最高 -> 跳过
            NeuralRerankPolicy.decidePredictionAlternative(listOf("样", "办"), floatArrayOf(-2.0f, -5.0f)) shouldBe null
            NeuralRerankPolicy.decidePredictionAlternative(listOf("样", "办"), floatArrayOf(Float.NaN, -1.0f)) shouldBe null
        }

        test("splitConfirmedPreedit 与 mergeContextWithConfirmed 正确拼接部分选词/自造词前文") {
            NeuralRerankPolicy.splitConfirmedPreedit("wo men tian qi") shouldBe ("" to "wo men tian qi")
            NeuralRerankPolicy.splitConfirmedPreedit("我们tian qi") shouldBe ("我们" to "tian qi")
            NeuralRerankPolicy.splitConfirmedPreedit("我们 h f") shouldBe ("我们" to "h f")
            NeuralRerankPolicy.splitConfirmedPreedit("我们484 38") shouldBe ("我们" to "484 38")
            NeuralRerankPolicy.splitConfirmedPreedit("484 38") shouldBe ("" to "484 38")

            NeuralRerankPolicy.mergeContextWithConfirmed("今天", "我们") shouldBe "今天我们"
            NeuralRerankPolicy.mergeContextWithConfirmed("", "我会尽快给你") shouldBe "我会尽快给你"
            NeuralRerankPolicy.mergeContextWithConfirmed("今天", "") shouldBe "今天"
        }

        test("clampIdleDelayMs 对齐到最近支持档位") {
            NeuralRerankPolicy.clampIdleDelayMs(50) shouldBe 120
            NeuralRerankPolicy.clampIdleDelayMs(120) shouldBe 120
            NeuralRerankPolicy.clampIdleDelayMs(190) shouldBe 200
            NeuralRerankPolicy.clampIdleDelayMs(300) shouldBe 320
            NeuralRerankPolicy.clampIdleDelayMs(900) shouldBe 500
        }

        test("computeTailOrder 与 applyTailOrder 静默尾排保护首位/纠错槽/非池项且保留 engineIndex") {
            // index 0 排除；index 1=-20-0.69=-20.69, index 2=-18-1.10=-19.10, index 3=-15-1.39=-16.39
            val tail =
                NeuralRerankPolicy.computeTailOrder(
                    candidates = listOf("蒙古人", "某个人", "美国人", "每个人"),
                    scores = floatArrayOf(-35.0f, -20.0f, -18.0f, -15.0f),
                    beta = 1.0f,
                )
            tail shouldBe listOf("每个人", "美国人", "某个人")
            NeuralRerankPolicy.computeTailOrder(listOf("甲", "乙"), floatArrayOf(-1f, -2f)) shouldBe emptyList()
            NeuralRerankPolicy.computeTailOrder(listOf("甲", "乙", "丙"), floatArrayOf(-1f, Float.NaN, -2f)) shouldBe emptyList()

            // 原地槽位重排：#0 蒙古人不动，#1 纠错槽不动，😀 非池项槽位不动，其余保留原 engineIndex
            val rows =
                listOf(
                    "蒙古人" to 0,
                    "纠错词" to -1,
                    "某个人" to 1,
                    "😀" to 2,
                    "美国人" to 3,
                    "每个人" to 4,
                )
            val applied =
                NeuralRerankPolicy.applyTailOrder(
                    rows = rows,
                    tailOrder = tail,
                    textOf = { it.first },
                    protectedTopCount = 1,
                    isCorrectionRow = { it.second == -1 },
                )
            applied shouldBe
                listOf(
                    "蒙古人" to 0,
                    "纠错词" to -1,
                    "每个人" to 4,
                    "😀" to 2,
                    "美国人" to 3,
                    "某个人" to 1,
                )

            // protectedTopCount = 2 时前两位均不动
            val applied2 =
                NeuralRerankPolicy.applyTailOrder(
                    rows = listOf("蒙古人" to 0, "美国人" to -4, "某个人" to 1, "每个人" to 4),
                    tailOrder = tail,
                    textOf = { it.first },
                    protectedTopCount = 2,
                )
            applied2 shouldBe listOf("蒙古人" to 0, "美国人" to -4, "每个人" to 4, "某个人" to 1)
        }

        test("parseAndFilterFreePredictions 严格拦下生造词/残片/复读/降权并保留高质量续写") {
            val known = setOf("带伞", "注意安全", "注意", "穿衣", "面接", "面试", "好了", "排骨", "牛肉", "牛肉面", "羊肉", "茄子")
            val raw =
                listOf(
                    "生造词\t-0.50",
                    "的雨\t-0.60",
                    "面试\t-0.70",
                    "好了\t-0.80",
                    "带伞\t-1.29",
                    "穿衣\t-1.80",
                    "注意安全\t-2.16",
                    "注意\t-2.58",
                    "茄子\t-4.50",
                )
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "下周面试记得",
                rawEntries = raw,
                knownWords = known,
                demotedWords = setOf("穿衣"),
                maxCount = 3,
            ) shouldBe listOf("带伞", "注意安全")

            // 已有 2 条且同 2 字前缀时跳过第 3 条重复前缀
            val dupPrefix = listOf("排骨\t-1.1", "牛肉\t-1.2", "牛肉面\t-1.3", "茄子\t-1.5")
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "晚上做红烧",
                rawEntries = dupPrefix,
                knownWords = known,
                maxCount = 3,
            ) shouldBe listOf("排骨", "牛肉", "茄子")

            // 高置信单字（如 记得带->伞 59%）直接保留并居首，虚词/低概率单字拦截
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "外面那么大的雨出门记得带",
                rawEntries = listOf("伞\t-0.52", "的\t-0.40", "口\t-4.03", "口罩\t-2.40"),
                knownWords = setOf("口罩"),
                maxCount = 3,
            ) shouldBe listOf("伞", "口罩")

            // 完句祝福低置信复读尾巴（V76_blend 实测 新年快乐→新春 -3.11 / 哈哈 -3.27）被 -2.5f 门槛精准拦截
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "新年快乐",
                rawEntries = listOf("新春\t-3.11", "哈哈\t-3.27"),
                knownWords = setOf("新春", "哈哈"),
                maxCount = 3,
            ) shouldBe emptyList()

            // 单字防复读仅拦紧邻结尾：出门别忘了关 -> 门 允许通过；大门 -> 门 被拦
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "出门别忘了关",
                rawEntries = listOf("门\t-1.56"),
                knownWords = setOf("上门"),
                maxCount = 2,
            ) shouldBe listOf("门")
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "大门",
                rawEntries = listOf("门\t-1.20"),
                knownWords = setOf("门"),
                maxCount = 2,
            ) shouldBe emptyList()

            // 前缀撞车去重（安全/安、支持/支）+ 多字词 16 字窗口反重复（神经网络、手机）
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "去张家界旅游一定要注意",
                rawEntries = listOf("安全\t-1.10", "安\t-1.30"),
                knownWords = setOf("安全"),
                maxCount = 2,
            ) shouldBe listOf("安全")
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "感谢各位同事的大力",
                rawEntries = listOf("支\t-0.90", "支持\t-1.00"),
                knownWords = setOf("支持"),
                maxCount = 2,
            ) shouldBe listOf("支持")
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "训练神经网络之前要先把",
                rawEntries = listOf("神经网络\t-1.40", "神经\t-1.60", "数据\t-1.80"),
                knownWords = setOf("神经网络", "神经", "数据"),
                maxCount = 2,
            ) shouldBe listOf("数据")
            NeuralRerankPolicy.parseAndFilterFreePredictions(
                prefix = "手机充不上电可能是",
                rawEntries = listOf("手机\t-1.90", "接口\t-2.10"),
                knownWords = setOf("手机", "接口"),
                maxCount = 2,
            ) shouldBe listOf("接口")

            // 4 字词回退池支持 maxWordLen = 4，且简拼拉取扩至 44/28
            NeuralRerankPolicy.shortPhraseFetchCountFor("h z", "或者") shouldBe 44
            NeuralRerankPolicy.shortPhraseMaxCandsFor("h z", "或者") shouldBe 28
            NeuralRerankPolicy.selectShortPhraseCandidates(
                topText = "所思所想",
                rawCandidates = listOf("所思所想", "事事顺心", "省时省心"),
                maxWordLen = 4,
            ) shouldBe listOf("所思所想", "事事顺心", "省时省心")
        }

        test("applyNeuralOverlay 保证主栏与展开层一致且 MEDIUM 让位纠错槽时不被尾排移走") {
            data class Row(
                val text: String,
                val idx: Int,
                val comment: String = "",
            )
            // MEDIUM 遇 #1 纠错槽顺延至 #2，尾排必须从 #3 开始（不能动 #2 的神经候选！）
            val base = listOf(Row("方式", 0), Row("法术", -1, "纠错"), Row("发烧", 2), Row("放松", 3), Row("反思", 4))
            val (out, applied) =
                NeuralRerankPolicy.applyNeuralOverlay(
                    rows = base,
                    promotedGram = "方式",
                    promotedAltRow = Row("发烧", -4),
                    promotedTier = NeuralRerankPolicy.NeuralTier.MEDIUM,
                    tailGram = "方式",
                    tailOrder = listOf("反思", "发烧", "放松"),
                    demotedWords = emptySet(),
                    textOf = { it.text },
                    isAltRow = { it.idx == -4 },
                    isCorrectionRow = { it.idx == -1 && it.comment == "纠错" },
                )
            applied shouldBe true
            out.map { it.text } shouldBe listOf("方式", "法术", "发烧", "反思", "放松")
            out[2].idx shouldBe -4

            // HIGH 晋升至 #0，原首选留 #1，降权词被硬拦
            val (highOut, highApplied) =
                NeuralRerankPolicy.applyNeuralOverlay(
                    rows = listOf(Row("所思所想", 0), Row("诉讼时效", 1), Row("事事顺心", 2), Row("省时省心", 3)),
                    promotedGram = "所思所想",
                    promotedAltRow = Row("事事顺心", -4),
                    promotedTier = NeuralRerankPolicy.NeuralTier.HIGH,
                    tailGram = "所思所想",
                    tailOrder = listOf("省时省心", "诉讼时效"),
                    demotedWords = emptySet(),
                    textOf = { it.text },
                    isAltRow = { it.idx == -4 },
                    isCorrectionRow = { it.idx == -1 && it.comment == "纠错" },
                )
            highApplied shouldBe true
            highOut.map { it.text } shouldBe listOf("事事顺心", "所思所想", "省时省心", "诉讼时效")

            val (vetoOut, vetoApplied) =
                NeuralRerankPolicy.applyNeuralOverlay(
                    rows = listOf(Row("所思所想", 0), Row("事事顺心", 1)),
                    promotedGram = "所思所想",
                    promotedAltRow = Row("事事顺心", -4),
                    promotedTier = NeuralRerankPolicy.NeuralTier.HIGH,
                    tailGram = null,
                    tailOrder = emptyList(),
                    demotedWords = setOf("事事顺心"),
                    textOf = { it.text },
                    isAltRow = { it.idx == -4 },
                    isCorrectionRow = { it.idx == -1 && it.comment == "纠错" },
                )
            vetoApplied shouldBe false
            vetoOut.map { it.text } shouldBe listOf("所思所想", "事事顺心")
        }

        test("mergeFreePredictions 保留首位强标点并保护个人学习联想优先于自由续写") {
            NeuralRerankPolicy.FREE_PRED_MAX_COUNT shouldBe 2

            NeuralRerankPolicy.mergeFreePredictions(
                staticPredictions = listOf("！", "好梦", "明天见"),
                freePredictions = listOf("早点休息", "好梦"),
            ) shouldBe listOf("！", "早点休息", "好梦", "明天见")

            NeuralRerankPolicy.mergeFreePredictions(
                staticPredictions = listOf("！", "鸡爪", "鸡翅", "肉"),
                freePredictions = listOf("牛肉", "排骨"),
                learnedWords = setOf("鸡爪", "鸡翅"),
            ) shouldBe listOf("！", "鸡爪", "鸡翅", "牛肉", "排骨", "肉")

            // 超过 2 条个人学习词时只锁定前 2 条，避免挤掉模型补位
            NeuralRerankPolicy.mergeFreePredictions(
                staticPredictions = listOf("A", "B", "C", "D"),
                freePredictions = listOf("牛肉", "排骨"),
                learnedWords = setOf("A", "B", "C"),
            ) shouldBe listOf("A", "B", "牛肉", "排骨", "C", "D")

            NeuralRerankPolicy.mergeFreePredictions(
                staticPredictions = listOf("以前", "当时"),
                freePredictions = listOf("带伞", "注意安全"),
            ) shouldBe listOf("带伞", "注意安全", "以前", "当时")

            NeuralRerankPolicy.mergeFreePredictions(
                staticPredictions = emptyList(),
                freePredictions = listOf("排骨", "牛肉"),
            ) shouldBe listOf("排骨", "牛肉")
        }

        test("parseNeuralPunctuation 仅提取合法核心中文标点并尊重降权表与门槛") {
            val parsed =
                NeuralRerankPolicy.parseNeuralPunctuation(
                    rawEntries = listOf("好\t-0.78", "？\t-0.42", "，\t-1.65", "!\t-0.10", "。\t-2.90", "！\t-1.20"),
                    demotedWords = setOf("！"),
                )
            parsed shouldBe
                listOf(
                    NeuralRerankPolicy.NeuralPunct("？", -0.42f),
                    NeuralRerankPolicy.NeuralPunct("，", -1.65f),
                )
        }

        test("applyNeuralPunctuation 完句补标点、重排静态标点、保护个人学习标点并守住配额上限") {
            // 1. 完句态无静态标点（如「你吃饭了没」）：强置信问号置顶并标 ✦
            val (qList, qBadge) =
                NeuralRerankPolicy.applyNeuralPunctuation(
                    orderedLocal = listOf("有", "事", "关系"),
                    neuralPuncts = listOf(NeuralRerankPolicy.NeuralPunct("？", -0.42f), NeuralRerankPolicy.NeuralPunct("，", -1.65f)),
                    hasFreeWords = false,
                )
            qList shouldBe listOf("？", "有", "事", "关系")
            qBadge shouldBe "？"

            // 2. 静态首位标点按神经分重排（不突破符号配额）
            val (reordered, reorderedBadge) =
                NeuralRerankPolicy.applyNeuralPunctuation(
                    orderedLocal = listOf("！", "，", "我", "谢谢"),
                    neuralPuncts = listOf(NeuralRerankPolicy.NeuralPunct("，", -0.55f), NeuralRerankPolicy.NeuralPunct("！", -1.40f)),
                    hasFreeWords = false,
                )
            reordered shouldBe listOf("，", "！", "我", "谢谢")
            reorderedBadge shouldBe "，"

            // 3. 个人学习标点（learned-symbol）在第 0 格时绝对受保护，永不被神经标点顶替
            val (learnedKept, learnedBadge) =
                NeuralRerankPolicy.applyNeuralPunctuation(
                    orderedLocal = listOf("！", "好梦"),
                    neuralPuncts = listOf(NeuralRerankPolicy.NeuralPunct("？", -0.30f)),
                    learnedSymbols = setOf("！"),
                    hasFreeWords = false,
                )
            learnedKept shouldBe listOf("！", "好梦")
            learnedBadge shouldBe null

            // 4. 句中存在自由续写词时，中等置信逗号绝不抢第 0 格，退居前 2 词之后兜底
            val (midList, midBadge) =
                NeuralRerankPolicy.applyNeuralPunctuation(
                    orderedLocal = listOf("带伞", "注意安全", "以前"),
                    neuralPuncts = listOf(NeuralRerankPolicy.NeuralPunct("，", -1.75f)),
                    hasFreeWords = true,
                )
            midList shouldBe listOf("带伞", "注意安全", "，", "以前")
            midBadge shouldBe null

            // 5. 强句末标点（。！？）即使有续写词也能置顶，且全局符号总数 <= 2
            val (cappedList, cappedBadge) =
                NeuralRerankPolicy.applyNeuralPunctuation(
                    orderedLocal = listOf("有", "事", "，", "。"),
                    neuralPuncts = listOf(NeuralRerankPolicy.NeuralPunct("？", -0.60f)),
                    hasFreeWords = true,
                )
            cappedList shouldBe listOf("？", "有", "事", "，")
            cappedBadge shouldBe "？"

            // 6. 空列表遇到弱标点（-2.10 <= lp < -1.386）仅兜底展示、不亮 ✦ 角标
            val (weakEmptyList, weakEmptyBadge) =
                NeuralRerankPolicy.applyNeuralPunctuation(
                    orderedLocal = emptyList(),
                    neuralPuncts = listOf(NeuralRerankPolicy.NeuralPunct("，", -1.64f)),
                    hasFreeWords = false,
                )
            weakEmptyList shouldBe listOf("，")
            weakEmptyBadge shouldBe null
        }
    })
