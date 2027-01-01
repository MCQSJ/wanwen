/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.plugins.GrammarModelPolicy
import com.osfans.trime.wanwen.predict.CandidateReranker
import com.osfans.trime.wanwen.predict.ScoredNext
import com.osfans.trime.wanwen.touch.AccidentalTapGuard
import com.osfans.trime.wanwen.touch.Bounds
import com.osfans.trime.wanwen.touch.GuardDecision
import com.osfans.trime.wanwen.touch.HitArea
import com.osfans.trime.wanwen.touch.TouchKey
import com.osfans.trime.wanwen.touch.TouchRole
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class SwitchEndToEndEffectTest :
    FunSpec({
        test("bottomAreaDp 仅抬高键区与操作面板，浏览面板与展开候选只遵循系统 insetBottom") {
            val low = ImeBottomInsetPlan.dispatch(floatingActive = false, bottomAreaPx = 0, insetBottom = 42)
            val high = ImeBottomInsetPlan.dispatch(floatingActive = false, bottomAreaPx = 120, insetBottom = 42)
            low.keyboard shouldBe 42
            high.keyboard shouldBe 162
            high.voice shouldBe 162
            high.textEdit shouldBe 162
            high.commandMenu shouldBe 162
            high.keyboardSelect shouldBe 162
            low.expandedCandidate shouldBe 42
            high.expandedCandidate shouldBe 42
            high.symbol shouldBe 42
            high.emoji shouldBe 42
            high.collection shouldBe 42

            val floating = ImeBottomInsetPlan.dispatch(floatingActive = true, bottomAreaPx = 120, insetBottom = 42)
            floating.keyboard shouldBe 0
            floating.expandedCandidate shouldBe 0
            floating.symbol shouldBe 0
        }

        test("AccidentalTapGuard 覆盖 Shift、26 键退格与底排模式/标点键（160ms 边带保护，中心直通）") {
            val zKey = TouchKey(1, Bounds(40f, 0f, 75f, 49f), letterIndex = 25, role = TouchRole.LETTER)
            val shiftKey = TouchKey(2, Bounds(0f, 0f, 35f, 49f), role = TouchRole.SHIFT)
            val lKey = TouchKey(3, Bounds(250f, 0f, 285f, 49f), letterIndex = 11, role = TouchRole.LETTER)
            val backKey = TouchKey(4, Bounds(290f, 0f, 340f, 49f), role = TouchRole.BACKSPACE)
            val commaKey = TouchKey(5, Bounds(70f, 56f, 110f, 105f), role = TouchRole.BOTTOM_MODE)
            val viewport = Bounds(0f, 0f, 360f, 200f)
            val allAreas =
                listOf(zKey, shiftKey, lKey, backKey, commaKey).map { key ->
                    HitArea(key, viewport, 7.5f, 11f, WanwenSpec.KEY_HIT_EXPAND_RATIO)
                }

            AccidentalTapGuard.evaluate(
                shiftKey,
                shiftKey.rect,
                33f,
                25f,
                1000L,
                860L,
                allAreas,
                WanwenSpec.TOUCH_MODE_GUARD_EDGE_RATIO,
                WanwenSpec.TOUCH_MODE_GUARD_RADIUS_DP,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Retarget(zKey)

            AccidentalTapGuard.evaluate(
                backKey,
                backKey.rect,
                295f,
                25f,
                1000L,
                860L,
                allAreas,
                WanwenSpec.TOUCH_MODE_GUARD_EDGE_RATIO,
                WanwenSpec.TOUCH_MODE_GUARD_RADIUS_DP,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Retarget(lKey)

            AccidentalTapGuard.evaluate(
                commaKey,
                commaKey.rect,
                90f,
                60f,
                1000L,
                860L,
                allAreas,
                WanwenSpec.TOUCH_MODE_GUARD_EDGE_RATIO,
                WanwenSpec.TOUCH_MODE_GUARD_RADIUS_DP,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Retarget(zKey)

            AccidentalTapGuard.evaluate(
                commaKey,
                commaKey.rect,
                90f,
                60f,
                1000L,
                860L,
                listOf(HitArea(commaKey, viewport, 7.5f, 11f, WanwenSpec.KEY_HIT_EXPAND_RATIO)),
                WanwenSpec.TOUCH_MODE_GUARD_EDGE_RATIO,
                WanwenSpec.TOUCH_MODE_GUARD_RADIUS_DP,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Ignore

            // 中心区与超窗（>=160ms）均正常放行
            AccidentalTapGuard.evaluate(
                commaKey,
                commaKey.rect,
                90f,
                85f,
                1000L,
                860L,
                allAreas,
                WanwenSpec.TOUCH_MODE_GUARD_EDGE_RATIO,
                WanwenSpec.TOUCH_MODE_GUARD_RADIUS_DP,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Pass
            AccidentalTapGuard.evaluate(
                commaKey,
                commaKey.rect,
                90f,
                60f,
                1020L,
                860L,
                allAreas,
                WanwenSpec.TOUCH_MODE_GUARD_EDGE_RATIO,
                WanwenSpec.TOUCH_MODE_GUARD_RADIUS_DP,
                WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
            ) shouldBe GuardDecision.Pass
        }

        test("CandidateTapGuard 在 160ms 内拦截底沿 8dp 误触，主区域与超窗正常放行") {
            CandidateTapGuard.isBottomEdgeGuardHit(
                y = 51f,
                viewHeight = 58f,
                guardBandPx = WanwenSpec.CANDIDATE_BOTTOM_GUARD_DP,
                nowMs = 1000L,
                lastTypingTapMs = 850L,
                windowMs = WanwenSpec.CANDIDATE_TYPING_GUARD_MS,
            ).shouldBeTrue()
            CandidateTapGuard.isBottomEdgeGuardHit(
                y = 30f,
                viewHeight = 58f,
                guardBandPx = WanwenSpec.CANDIDATE_BOTTOM_GUARD_DP,
                nowMs = 1000L,
                lastTypingTapMs = 850L,
                windowMs = WanwenSpec.CANDIDATE_TYPING_GUARD_MS,
            ).shouldBeFalse()
            CandidateTapGuard.isBottomEdgeGuardHit(
                y = 55f,
                viewHeight = 58f,
                guardBandPx = WanwenSpec.CANDIDATE_BOTTOM_GUARD_DP,
                nowMs = 1010L,
                lastTypingTapMs = 850L,
                windowMs = WanwenSpec.CANDIDATE_TYPING_GUARD_MS,
            ).shouldBeFalse()
        }

        test("CandidateReranker 有模型守首位、无模型顶首位、关闭重排仍保留长按降权") {
            val reranker = CandidateReranker()
            val items = listOf("普通词", "干扰词", "目标词")
            val bi = listOf(ScoredNext(text = "目标词", count = 5, confidence = 0.95, rankScore = 5.0))

            val withModel =
                reranker.rerankScored(
                    items = items,
                    textOf = { it },
                    bigramTop = bi,
                    trigramTop = emptyList(),
                    hasGrammarModel = true,
                )
            withModel[0] shouldBe "普通词"
            withModel[1] shouldBe "目标词"

            val noModel =
                reranker.rerankScored(
                    items = items,
                    textOf = { it },
                    bigramTop = bi,
                    trigramTop = emptyList(),
                    hasGrammarModel = false,
                )
            noModel[0] shouldBe "目标词"

            reranker.forget("普通词")
            val demotedOnly = reranker.applyDemotions(items = items, textOf = { it })
            demotedOnly[0] shouldBe "干扰词"
            demotedOnly.last() shouldBe "普通词"
        }

        test("GrammarModelPolicy 与 FuzzyGroup 参数开关输出真实翻转") {
            val lines =
                GrammarModelPolicy.renderGrammarLines(
                    language = "wanwen-distill-v3-strict-zh-hans",
                    params =
                        mapOf(
                            "grammar/collocation_max_length" to "8",
                            "grammar/collocation_min_length" to "2",
                            "grammar/collocation_penalty" to "-15",
                            "grammar/non_collocation_penalty" to "-5",
                            "grammar/weak_collocation_penalty" to "-100",
                            "grammar/rear_penalty" to "-10",
                            "translator/contextual_suggestions" to "false",
                            "translator/max_homophones" to "8",
                        ),
                )
            val yaml = lines.joinToString("\n")
            yaml shouldContain "wanwen-distill-v3-strict-zh-hans"
            yaml shouldContain "collocation_penalty"
            yaml shouldContain "translator/contextual_suggestions"
            yaml shouldContain "false"

            val defaultRules = ConfigEngine.fuzzyRulesFor(setOf("zcs")).joinToString("\n")
            val fhRules = ConfigEngine.fuzzyRulesFor(setOf("fh")).joinToString("\n")
            defaultRules shouldContain "derive/^([zcs])h/"
            defaultRules shouldNotContain "derive/^f/h/"
            fhRules shouldContain "derive/^f/h/"
            fhRules shouldNotContain "derive/^([zcs])h/"
        }
    })
