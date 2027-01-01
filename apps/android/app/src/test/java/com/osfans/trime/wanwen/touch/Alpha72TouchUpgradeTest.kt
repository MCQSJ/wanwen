/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.predict.EnglishBiasCalculator
import com.osfans.trime.wanwen.predict.EnglishSpacePeriodGuard
import com.osfans.trime.wanwen.predict.T9DigitBiasCalculator
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.shouldBe

private const val VIEW_W = 425f
private const val VIEW_H = 240f

private class Sched : GestureScheduler {
    override fun postDelayed(
        delayMs: Long,
        action: () -> Unit,
    ): Cancelable = Cancelable { }
}

private class Geo(
    override val keys: List<TouchKey>,
) : KeyboardGeometry {
    override val viewport = Bounds(0f, 0f, VIEW_W, VIEW_H)
    override val gapX = 7.5f
    override val gapY = 11f
}

private fun setupTracker(
    keys: List<TouchKey>,
    bias: Boolean = true,
): Pair<PointerTracker, MutableList<GestureEvent>> {
    val events = mutableListOf<GestureEvent>()
    val tracker = PointerTracker(TouchTuning.of(1f), Sched()) { events += it }
    tracker.setGeometry(Geo(keys))
    tracker.biasEnabled = bias
    tracker.biasSceneAllowed = true
    return tracker to events
}

private fun resolver(): DynamicHitResolver {
    val t = TouchTuning.of(1f)
    return DynamicHitResolver(
        coreInsetPx = t.biasCoreInsetPx,
        sigmaXPx = t.biasSigmaXPx,
        sigmaYPx = t.biasSigmaYPx,
        priorWeight = t.biasPriorWeight,
        posLimitPx = t.biasPosPx,
        negLimitPx = t.biasNegPx,
        functionShiftInsetPx = t.functionShiftInsetPx,
        functionBackspaceInsetPx = t.functionBackspaceInsetPx,
        functionSpaceInsetPx = t.functionSpaceInsetPx,
        functionModeInsetPx = t.functionModeInsetPx,
        t9RightFirewallPx = t.t9RightFirewallPx,
        t9ClearCoreRatio = t.t9ClearCoreRatio,
        t9BiasLimitPx = t.t9BiasLimitPx,
    )
}

private fun areas(keys: List<TouchKey>): List<HitArea> =
    keys.map { HitArea(it, Bounds(0f, 0f, VIEW_W, VIEW_H), 7.5f, 11f, WanwenSpec.KEY_HIT_EXPAND_RATIO) }

/** 一组角色明确的 26 键最小几何，覆盖 T3.1 四类内缩。 */
private fun roleKeys(): List<TouchKey> =
    listOf(
        // Shift 左、Z 右：右沿内缩
        TouchKey(0, Bounds(0f, 0f, 34.5f, 49f), role = TouchRole.SHIFT),
        TouchKey(1, Bounds(42f, 0f, 76.5f, 49f), letterIndex = 25, role = TouchRole.LETTER),
        // 上方字母 A / 下方 Shift（上沿内缩）
        TouchKey(2, Bounds(100f, 0f, 134.5f, 49f), letterIndex = 0, role = TouchRole.LETTER),
        TouchKey(3, Bounds(100f, 60f, 134.5f, 109f), role = TouchRole.SHIFT),
        // 退格右、M 左（左沿内缩）
        TouchKey(4, Bounds(180f, 0f, 214.5f, 49f), letterIndex = 12, role = TouchRole.LETTER),
        TouchKey(5, Bounds(222f, 0f, 256.5f, 49f), role = TouchRole.BACKSPACE, repeatOnDown = true),
        // 空格下、V 上（上沿内缩）
        TouchKey(6, Bounds(280f, 0f, 314.5f, 49f), letterIndex = 21, role = TouchRole.LETTER),
        TouchKey(7, Bounds(275f, 60f, 330f, 109f), role = TouchRole.SPACE, horizontalSlide = true),
        // 底排模式键下、C 上（上沿内缩）
        TouchKey(8, Bounds(340f, 0f, 374.5f, 49f), letterIndex = 2, role = TouchRole.LETTER),
        TouchKey(9, Bounds(335f, 60f, 380f, 109f), role = TouchRole.BOTTOM_MODE),
    )

class Alpha72TouchUpgradeTest :
    FunSpec({
        val r = resolver()
        val all = roleKeys()
        val hs = areas(all)

        fun hit(
            x: Float,
            y: Float,
            ctx: HitContext,
        ): TouchKey? = r.resolve(x, y, hs, FloatArray(26), context = ctx)

        test("T3.1 Shift 右沿/上沿内缩 5dp：打字态让回 Z / A，非打字态与核心区保留 Shift") {
            val typingZh = HitContext(typingActive = true, asciiMode = false)
            // Shift 右边 1.5dp 内
            hit(33f, 24.5f, typingZh)?.id shouldBe 1
            // 非打字态英文不内缩仍命中 Shift
            hit(33f, 24.5f, HitContext(typingActive = false, asciiMode = true))?.id shouldBe 0
            // 核心区永远 Shift（即使打字态）
            hit(17f, 24.5f, typingZh)?.id shouldBe 0
            // 上沿内缩：下方 Shift 顶部 1.5dp 让给上方 A
            hit(117f, 61.5f, typingZh)?.id shouldBe 2
            hit(117f, 61.5f, HitContext(typingActive = false, asciiMode = true))?.id shouldBe 3
            // 英文态：词中（englishWordLen>=1）内缩；词首不内缩
            val enWord = HitContext(typingActive = true, asciiMode = true, englishWordLen = 2)
            val enStart = HitContext(typingActive = true, asciiMode = true, englishWordLen = 0)
            hit(33f, 24.5f, enWord)?.id shouldBe 1
            hit(33f, 24.5f, enStart)?.id shouldBe 0
            // alpha73：中文起手非打字态常驻 4dp Shift 内缩（右侧 1.5dp 仍让 Z，核心区保留 Shift）
            hit(33f, 24.5f, HitContext(typingActive = false, asciiMode = false))?.id shouldBe 1
            hit(29.5f, 24.5f, HitContext(typingActive = false, asciiMode = false))?.id shouldBe 0
            // 英文起手非打字态不收 Shift
            hit(33f, 24.5f, HitContext(typingActive = false, asciiMode = true))?.id shouldBe 0
        }

        test("T3.1 退格左沿 3.5dp / 空格上沿 4dp / 底排模式键上沿 3.5dp 内缩") {
            val ctx = HitContext(typingActive = true, asciiMode = false)
            // 退格左 1.5dp → M
            hit(223.5f, 24.5f, ctx)?.id shouldBe 4
            hit(223.5f, 24.5f, HitContext())?.id shouldBe 5
            // 空格上 1.5dp → V；上沿缝隙也不再归空格
            hit(297f, 61.5f, ctx)?.id shouldBe 6
            hit(297f, 61.5f, HitContext(typingActive = false, asciiMode = true))?.id shouldBe 7
            hit(297f, 56f, ctx)?.id shouldBe 6
            // 模式键上沿 1.5dp → C
            hit(357f, 61.5f, ctx)?.id shouldBe 8
            hit(357f, 61.5f, HitContext(typingActive = false, asciiMode = true))?.id shouldBe 9
            // 合适核心区保护
            hit(297f, 90f, ctx)?.id shouldBe 7
            hit(357f, 90f, ctx)?.id shouldBe 9
        }

        test("T3.3 九键右侧退格防火墙 4dp + 重输中心 70% 核心") {
            val keys =
                listOf(
                    TouchKey(0, Bounds(65.5f, 0f, 100f, 49f), role = TouchRole.T9_DIGIT, t9Digit = 3),
                    TouchKey(1, Bounds(108f, 0f, 142.5f, 49f), role = TouchRole.T9_BACK, repeatOnDown = true),
                    TouchKey(2, Bounds(65.5f, 60f, 100f, 109f), role = TouchRole.T9_DIGIT, t9Digit = 6),
                    TouchKey(3, Bounds(108f, 60f, 142.5f, 109f), role = TouchRole.T9_CLEAR),
                )
            val a = areas(keys)
            val ctx = HitContext(t9Mode = true, t9Composing = true)
            // 退格左沿 2dp 内 → 3（防火墙 4dp）
            r.resolve(110f, 24.5f, a, FloatArray(26), context = ctx)?.id shouldBe 0
            r.resolve(110f, 24.5f, a, FloatArray(26), context = HitContext(t9Mode = true))?.id shouldBe 1
            // 重输中心 → 重输；左边 15% 边带 → 6；非九键态老行为仍命中重输
            r.resolve(125f, 84f, a, FloatArray(26), context = ctx)?.id shouldBe 3
            r.resolve(111f, 84f, a, FloatArray(26), context = ctx)?.id shouldBe 2
            r.resolve(111f, 84f, a, FloatArray(26), context = HitContext(t9Mode = false))?.id shouldBe 3
        }

        test("T3.3 九键纵向轻量偏置 + 内核硬保护") {
            val keys =
                listOf(
                    TouchKey(0, Bounds(0f, 0f, 40f, 49f), role = TouchRole.T9_DIGIT, t9Digit = 2),
                    TouchKey(1, Bounds(0f, 60f, 40f, 109f), role = TouchRole.T9_DIGIT, t9Digit = 5),
                )
            val a = areas(keys)
            val bias = FloatArray(10).also {
                it[2] = -1.2f
                it[5] = 1.2f
            }
            val ctx = HitContext(t9Mode = true, t9Composing = true, t9DigitBiasPx = bias)
            // y=50 在 2/5 行间：无偏置归 2，+1.2/-1.2 纵向偏置归 5
            r.resolve(20f, 50f, a, FloatArray(26), context = HitContext(t9Mode = true))?.id shouldBe 0
            r.resolve(20f, 50f, a, FloatArray(26), context = ctx)?.id shouldBe 1
            // 内核硬保护：2 键中心附近偏置不能抢
            r.resolve(20f, 24f, a, FloatArray(26), context = ctx)?.id shouldBe 0
        }

        test("T3.1 AccidentalTapGuard：130ms 内边缘 30% 转交最近字母 / 无邻字忽略 / 核心通过") {
            val keys =
                listOf(
                    TouchKey(0, Bounds(0f, 0f, 34.5f, 49f), role = TouchRole.SHIFT),
                    TouchKey(1, Bounds(42f, 0f, 76.5f, 49f), letterIndex = 25, role = TouchRole.LETTER),
                    TouchKey(2, Bounds(120f, 60f, 200f, 109f), role = TouchRole.BOTTOM_MODE),
                    TouchKey(3, Bounds(140f, 0f, 174.5f, 49f), letterIndex = 2, role = TouchRole.LETTER),
                    TouchKey(4, Bounds(280f, 0f, 314.5f, 49f), role = TouchRole.SHIFT),
                )
            val a = areas(keys)
            val edge = Bounds(0f, 0f, 34.5f, 49f)
            AccidentalTapGuard.evaluate(keys[0], edge, 33f, 24.5f, 1000L, 900L, a, 0.3f, 20f, 130L) shouldBe
                GuardDecision.Retarget(keys[1])
            // 核心区通过
            AccidentalTapGuard.evaluate(keys[0], edge, 17f, 24.5f, 1000L, 900L, a, 0.3f, 20f, 130L) shouldBe GuardDecision.Pass
            // 超时通过
            AccidentalTapGuard.evaluate(keys[0], edge, 33f, 24.5f, 1200L, 900L, a, 0.3f, 20f, 130L) shouldBe GuardDecision.Pass
            // 边缘但 20dp 内没有字母 → 忽略（绝不误切模式）
            val emptyArea = areas(listOf(keys[4]))
            AccidentalTapGuard.evaluate(keys[4], Bounds(280f, 0f, 314.5f, 49f), 313.5f, 24.5f, 1000L, 900L, emptyArea, 0.3f, 20f, 130L) shouldBe GuardDecision.Ignore
            // 底排模式键上沿 → 最近 C
            (AccidentalTapGuard.evaluate(keys[2], Bounds(120f, 60f, 200f, 109f), 157f, 61.5f, 1000L, 900L, a, 0.3f, 20f, 130L) as GuardDecision.Retarget).key.id shouldBe 3
        }

        test("AccidentalTapGuard：26 键退格左/上沿 30% 快打防蹭、核心区直通；候选栏底沿 8dp 防误触") {
            val lKey = TouchKey(10, Bounds(250f, 0f, 284f, 49f), letterIndex = 11, role = TouchRole.LETTER)
            val backKey = TouchKey(11, Bounds(290f, 0f, 340f, 49f), role = TouchRole.BACKSPACE)
            val backArea = areas(listOf(lKey, backKey))
            // 160ms 内蹭到退格左沿 30% → 转交邻近 L
            AccidentalTapGuard.evaluate(
                backKey,
                backKey.rect,
                295f,
                24.5f,
                1050L,
                900L,
                backArea,
                0.3f,
                20f,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Retarget(lKey)
            // 160ms 内蹭到退格上沿 30%（无邻近字母）→ 忽略不误删
            AccidentalTapGuard.evaluate(
                backKey,
                backKey.rect,
                325f,
                5f,
                1050L,
                900L,
                areas(listOf(backKey)),
                0.3f,
                20f,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Ignore
            // 中心 70% 核心区随时直通
            AccidentalTapGuard.evaluate(
                backKey,
                backKey.rect,
                320f,
                30f,
                950L,
                900L,
                backArea,
                0.3f,
                20f,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Pass
            // 超出 160ms 正常删除
            AccidentalTapGuard.evaluate(
                backKey,
                backKey.rect,
                295f,
                24.5f,
                1060L,
                900L,
                backArea,
                0.3f,
                20f,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Pass
            // 候选栏底沿 8dp 防误触（160ms 内且 y >= height - 8dp）
            com.osfans.trime.wanwen.CandidateTapGuard.isBottomEdgeGuardHit(
                y = 52f,
                viewHeight = 58f,
                guardBandPx = 8f,
                nowMs = 1050L,
                lastTypingTapMs = 900L,
                windowMs = WanwenSpec.CANDIDATE_TYPING_GUARD_MS,
            ) shouldBe true
            com.osfans.trime.wanwen.CandidateTapGuard.isBottomEdgeGuardHit(
                y = 40f,
                viewHeight = 58f,
                guardBandPx = 8f,
                nowMs = 1050L,
                lastTypingTapMs = 900L,
                windowMs = WanwenSpec.CANDIDATE_TYPING_GUARD_MS,
            ) shouldBe false
            com.osfans.trime.wanwen.CandidateTapGuard.isBottomEdgeGuardHit(
                y = 55f,
                viewHeight = 58f,
                guardBandPx = 8f,
                nowMs = 1060L,
                lastTypingTapMs = 900L,
                windowMs = WanwenSpec.CANDIDATE_TYPING_GUARD_MS,
            ) shouldBe false
        }

        test("T3.2 EnglishBiasCalculator：Bigram/Trigram 与大写/缓存/幅值边界") {
            val calc = EnglishBiasCalculator()
            calc.computeBias("").all { it == 0f } shouldBe true
            val q = calc.computeBias("q")
            q['u' - 'a'] shouldBe WanwenSpec.TOUCH_BIAS_POS_DP
            q['u' - 'a'] shouldBeGreaterThan q['x' - 'a']
            val t = calc.computeBias("t")
            t['h' - 'a'] shouldBe WanwenSpec.TOUCH_BIAS_POS_DP
            t['e' - 'a'] shouldBeGreaterThan 0f
            val th = calc.computeBias("TH")
            th['e' - 'a'] shouldBe WanwenSpec.TOUCH_BIAS_POS_DP
            th['e' - 'a'] shouldBeGreaterThan th['x' - 'a']
            // 同一前缀（大小写归一）返回缓存实例
            (calc.computeBias("th") === calc.computeBias("TH")) shouldBe true
            // 空格截断：词尾空 → 无信号
            calc.computeBias("hello ").all { it == 0f } shouldBe true
            // 幅值上限
            calc.computeBias("th").forEach {
                (it <= WanwenSpec.TOUCH_BIAS_POS_DP) shouldBe true
                (it >= WanwenSpec.TOUCH_BIAS_NEG_DP) shouldBe true
            }
        }

        test("T3.2 EnglishSpacePeriodGuard：400ms 内双击出句号 + 紧接撤格撤回") {
            val g = EnglishSpacePeriodGuard()
            g.onSpace(0L, "Hello ", true) shouldBe false
            g.onSpace(300L, "Hello ", true) shouldBe true
            g.canUndo("Hello. ") shouldBe true
            g.consumeUndo()
            g.canUndo("Hello. ") shouldBe false
            // 第二下前必须是字母/数字 + 空格
            g.clear()
            g.onSpace(0L, "Hi ", true) shouldBe false
            g.onSpace(300L, "Hi! ", true) shouldBe false
            // 超过 600ms（alpha79.2 双击空格时间窗放宽到 600ms）
            g.clear()
            g.onSpace(0L, "Hi ", true) shouldBe false
            g.onSpace(601L, "Hi ", true) shouldBe false
            // 密码/URL/邮箱等场景直接 false 并清空
            g.clear()
            g.onSpace(0L, "Hi ", false) shouldBe false
            g.onSpace(300L, "Hi ", false) shouldBe false
            g.canUndo("Hi. ") shouldBe false
        }

        test("T3.3 T9DigitBiasCalculator：合法前缀继续给 +1.2，空/完整音节不误罚") {
            val calc = T9DigitBiasCalculator()
            calc.computeBias("").all { it == 0f } shouldBe true
            val b = calc.computeBias("64")
            b[6] shouldBe WanwenSpec.TOUCH_BIAS_T9_DP
            b[5] shouldBe 0f
            // 非法/不完整组合不崩溃
            calc.computeBias("'''").all { it == 0f } shouldBe true
        }

        test("T3.4 Rollover：B 按下立刻提前结算 A，A 的 UP 不重复") {
            val keys =
                listOf(
                    TouchKey(0, Bounds(0f, 0f, 34.5f, 49f), letterIndex = 0),
                    TouchKey(1, Bounds(42f, 0f, 76.5f, 49f), letterIndex = 1),
                    TouchKey(2, Bounds(84f, 0f, 118.5f, 49f), letterIndex = 2),
                )
            val (tracker, events) = setupTracker(keys)
            tracker.down(0, 17f, 24f, 1000L)
            tracker.down(1, 59f, 24f, 1010L)
            events.filterIsInstance<GestureEvent.Tap>().map { it.keyId } shouldBe listOf(0)
            tracker.up(0, 17f, 24f, 1020L)
            tracker.up(1, 59f, 24f, 1030L)
            events.filterIsInstance<GestureEvent.Tap>().map { it.keyId } shouldBe listOf(0, 1)
        }

        test("T3.4 Rollover 保护：Shift / 空格 / 退格都不提前结算") {
            val keys =
                listOf(
                    TouchKey(0, Bounds(0f, 0f, 34.5f, 49f), role = TouchRole.SHIFT),
                    TouchKey(1, Bounds(42f, 0f, 76.5f, 49f), letterIndex = 0),
                    TouchKey(2, Bounds(84f, 0f, 118.5f, 49f), letterIndex = 1),
                    TouchKey(3, Bounds(0f, 60f, 300f, 109f), role = TouchRole.SPACE),
                    TouchKey(4, Bounds(320f, 60f, 354.5f, 109f), role = TouchRole.BACKSPACE, repeatOnDown = true),
                )
            val (tracker, events) = setupTracker(keys)
            tracker.down(0, 17f, 24f, 1000L) // Shift
            tracker.down(1, 59f, 24f, 1010L) // 另一字母
            events.filterIsInstance<GestureEvent.Tap>() shouldBe emptyList()
            tracker.up(0, 17f, 24f, 1020L)
            tracker.up(1, 59f, 24f, 1030L)

            events.clear()
            tracker.down(0, 150f, 84f, 2000L) // 空格
            tracker.down(1, 100f, 24f, 2010L)
            events.filterIsInstance<GestureEvent.Tap>() shouldBe emptyList()
            tracker.up(0, 150f, 84f, 2020L)
            tracker.up(1, 100f, 24f, 2030L)

            events.clear()
            tracker.down(0, 337f, 84f, 3000L) // 退格
            tracker.down(1, 59f, 24f, 3010L)
            events.filterIsInstance<GestureEvent.Tap>() shouldBe emptyList()
        }

        test("T3.4 空格滑移：>10dp 激活，每 9dp 一步；组合态不滑移") {
            val space =
                TouchKey(0, Bounds(100f, 140f, 400f, 200f), longPress = true, horizontalSlide = true, role = TouchRole.SPACE)
            val keys = listOf(space)
            val (tracker, events) = setupTracker(keys)
            tracker.down(1, 200f, 170f, 0L)
            tracker.move(1, 209f, 170f, 10L) // 9dp 未到
            events.filterIsInstance<GestureEvent.SlideStep>() shouldBe emptyList()
            tracker.move(1, 211f, 170f, 20L) // 11dp 激活 → 立即 1 步
            events.filterIsInstance<GestureEvent.SlideStep>().map { it.delta } shouldBe listOf(1)
            tracker.move(1, 220f, 170f, 30L) // 再 9dp → 再一步
            events.filterIsInstance<GestureEvent.SlideStep>().map { it.delta } shouldBe listOf(1, 1)
            tracker.up(1, 220f, 170f, 40L)
            events.filterIsInstance<GestureEvent.Tap>() shouldBe emptyList()

            events.clear()
            val (t2, e2) = setupTracker(keys)
            t2.updateTypingContext(composingActive = true, asciiMode = false, englishWordLen = 0, t9Mode = false, t9Composing = false)
            t2.down(1, 200f, 170f, 0L)
            t2.move(1, 300f, 170f, 20L)
            t2.up(1, 300f, 170f, 30L)
            e2.filterIsInstance<GestureEvent.SlideStep>() shouldBe emptyList()
            e2.filterIsInstance<GestureEvent.Tap>() shouldBe emptyList()
        }

        test("alpha73 首字母非打字态常驻轻度内缩：中文 Shift 4 / 空格 2.5 / 模式键 2.5；英文不收") {
            val zhStart = HitContext(typingActive = false, asciiMode = false)
            // Shift 右沿 4dp：x=31 在带内让 Z，x=29.5 在核心仍 Shift；打字态 5dp 边界 x=29.8 也应让 Z
            hit(31f, 24.5f, zhStart)?.id shouldBe 1
            hit(29.5f, 24.5f, zhStart)?.id shouldBe 0
            hit(29.8f, 24.5f, HitContext(typingActive = true, asciiMode = false))?.id shouldBe 1
            // 空格上沿 2.5dp：y=63 在中文起手仍归空格（2.5dp 收边到 62.5），打字态 4dp 收边到 64 让 V
            hit(297f, 63f, zhStart)?.id shouldBe 7
            hit(297f, 63f, HitContext(typingActive = true, asciiMode = false))?.id shouldBe 6
            // 底排模式键上沿 2.5dp：y=63 起手归模式键，打字态 3.5dp 让 C
            hit(357f, 63f, zhStart)?.id shouldBe 9
            hit(357f, 63f, HitContext(typingActive = true, asciiMode = false))?.id shouldBe 8
            // 英文非词中不收
            hit(297f, 63f, HitContext(typingActive = false, asciiMode = true))?.id shouldBe 7
        }

        test("T3.4 退格左滑快删：>12dp START/UPDATE，抬手 COMMIT 一步；滑回右侧 CANCEL") {
            val bs =
                TouchKey(
                    0,
                    Bounds(300f, 100f, 380f, 160f),
                    repeatOnDown = true,
                    role = TouchRole.BACKSPACE,
                )
            val (tracker, events) = setupTracker(listOf(bs))
            tracker.down(0, 350f, 130f, 0L)
            events.count { it is GestureEvent.Repeat } shouldBe 1
            tracker.move(0, 337f, 130f, 10L) // 左 13dp
            val swipes = events.filterIsInstance<GestureEvent.BackspaceSwipe>()
            swipes.any { it.phase == BackspaceSwipePhase.START } shouldBe true
            val upd = swipes.first { it.phase == BackspaceSwipePhase.UPDATE }
            upd.steps shouldBe 1
            upd.cancelled shouldBe false
            tracker.move(0, 330f, 130f, 20L) // 左 20dp → 1 段（14dp 步长）
            tracker.up(0, 330f, 130f, 30L)
            val commit = events.filterIsInstance<GestureEvent.BackspaceSwipe>().last { it.phase == BackspaceSwipePhase.COMMIT }
            commit.steps shouldBe 1
            events.filterIsInstance<GestureEvent.Tap>() shouldBe emptyList()
            events.filterIsInstance<GestureEvent.Up>().size shouldBe 1

            events.clear()
            tracker.down(0, 350f, 130f, 100L)
            tracker.move(0, 335f, 130f, 110L)
            tracker.move(0, 385f, 130f, 120L) // 滑回退格右侧取消区
            val c = events.filterIsInstance<GestureEvent.BackspaceSwipe>().last { it.phase == BackspaceSwipePhase.UPDATE }
            c.cancelled shouldBe true
            c.steps shouldBe 0
            tracker.up(0, 385f, 130f, 130L)
            events.filterIsInstance<GestureEvent.BackspaceSwipe>().last().phase shouldBe BackspaceSwipePhase.CANCEL
            (events.none { it is GestureEvent.BackspaceSwipe && (it as GestureEvent.BackspaceSwipe).phase == BackspaceSwipePhase.COMMIT }) shouldBe true
        }

        test("九键退格 T9_BACK 左滑同样触发 BackspaceSwipe（START → UPDATE → COMMIT）") {
            val t9Bs =
                TouchKey(
                    0,
                    Bounds(300f, 100f, 380f, 160f),
                    repeatOnDown = true,
                    role = TouchRole.T9_BACK,
                )
            val (tracker, events) = setupTracker(listOf(t9Bs))
            tracker.down(0, 350f, 130f, 0L)
            events.count { it is GestureEvent.Repeat } shouldBe 1
            tracker.move(0, 332f, 130f, 10L)
            tracker.up(0, 332f, 130f, 20L)
            val swipes = events.filterIsInstance<GestureEvent.BackspaceSwipe>()
            swipes.any { it.phase == BackspaceSwipePhase.START } shouldBe true
            swipes.any { it.phase == BackspaceSwipePhase.UPDATE && it.steps >= 1 } shouldBe true
            swipes.last().phase shouldBe BackspaceSwipePhase.COMMIT
        }
    })
