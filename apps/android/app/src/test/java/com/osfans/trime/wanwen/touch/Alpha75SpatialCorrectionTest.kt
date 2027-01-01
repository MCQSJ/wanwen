/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import com.osfans.trime.wanwen.WanwenSpec

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

private class Alpha75Scheduler : GestureScheduler {
    override fun postDelayed(delayMs: Long, action: () -> Unit): Cancelable = Cancelable { }
}

private class Alpha75Geometry(override val keys: List<TouchKey>) : KeyboardGeometry {
    override val viewport = Bounds(0f, 0f, 425f, 240f)
    override val gapX = 7.5f
    override val gapY = 11f
}

private fun alpha75Keys(count: Int = 2): List<TouchKey> {
    val y = 6f
    return (0 until count).map { i ->
        val left = 5f + i * (34.5f + 7.5f)
        TouchKey(
            id = i,
            rect = Bounds(left, y, left + 34.5f, y + 49f),
            letterIndex = i,
            role = TouchRole.LETTER,
        )
    }
}

private fun alpha75Areas(
    keys: List<TouchKey>,
    geometry: Alpha75Geometry = Alpha75Geometry(keys),
): List<HitArea> = keys.map { HitArea(it, geometry.viewport, geometry.gapX, geometry.gapY, 0.5f) }

private fun alpha75Resolver(): DynamicHitResolver =
    DynamicHitResolver(
        coreInsetPx = 4.5f,
        sigmaXPx = 15.5f,
        sigmaYPx = 20f,
        priorWeight = 1.1f,
        posLimitPx = 1.5f,
        negLimitPx = -0.5f,
    )

class Alpha75SpatialCorrectionTest :
    FunSpec({
        context("DynamicHitResolver.resolveWithRunnerUp（alpha75 落点亚军）") {
            test("键心 4.5dp 硬内核：primaryInCore=true、无亚军") {
                val keys = alpha75Keys()
                val res = alpha75Resolver().resolveWithRunnerUp(
                    17.25f, 30f, alpha75Areas(keys), FloatArray(26), context = HitContext(),
                )
                res.primary?.id shouldBe 0
                res.primaryInCore shouldBe true
                res.runnerUp shouldBe null
                res.scoreGap shouldBe Float.POSITIVE_INFINITY
            }

            test("键缝附近：主键不变、亚军为邻键、分差有限且非负") {
                val keys = alpha75Keys()
                val resolver = alpha75Resolver()
                val areas = alpha75Areas(keys)
                val x = 43.25f // 两键缝中点：不在任何 4.5dp 内核里
                val res = resolver.resolveWithRunnerUp(x, 30f, areas, FloatArray(26), context = HitContext())
                res.primary shouldNotBe null
                res.primaryInCore shouldBe false
                res.runnerUp shouldNotBe null
                res.runnerUp!!.id shouldNotBe res.primary!!.id
                (res.scoreGap >= 0f) shouldBe true
                (res.scoreGap < Float.POSITIVE_INFINITY) shouldBe true
                // 原 resolve 签名行为不变（主键一致）
                resolver.resolve(x, 30f, areas, FloatArray(26), context = HitContext())?.id shouldBe res.primary!!.id
            }

            test("偏置使主键翻盘时亚军记录仍为候选字母键") {
                val keys = alpha75Keys()
                val bias = FloatArray(26).apply { this[1] = 1.5f }
                val res =
                    alpha75Resolver().resolveWithRunnerUp(
                        37f, 30f, alpha75Areas(keys), bias, context = HitContext(),
                    )
                res.primary shouldNotBe null
                res.runnerUp shouldNotBe null
                (res.runnerUp!!.letterIndex in 0..25) shouldBe true
            }
        }

        context("PointerTracker 落点亚军采集到 Tap 事件") {
            test("落在键缝（非 4.5dp 内核）：Tap 携带 altLetter=邻键、gap ≤ 0.65") {
                val keys = alpha75Keys()
                val events = mutableListOf<GestureEvent>()
                val tracker = PointerTracker(TouchTuning.of(1f), Alpha75Scheduler()) { events += it }
                tracker.setGeometry(Alpha75Geometry(keys))
                tracker.biasSceneAllowed = true
                tracker.biasEnabled = true
                val x = 43.25f
                tracker.down(0, x, 30f, 100L)
                tracker.up(0, x, 30f, 140L)
                val tap = events.filterIsInstance<GestureEvent.Tap>().single()
                tap.keyId shouldBe 0
                tap.altLetter shouldBe 1
                (tap.altScoreGap in 0f..WanwenSpec.TOUCH_SPATIAL_GAP_MAX) shouldBe true
            }

            test("键心直击：altLetter=-1（零误纠）") {
                val keys = alpha75Keys()
                val events = mutableListOf<GestureEvent>()
                val tracker = PointerTracker(TouchTuning.of(1f), Alpha75Scheduler()) { events += it }
                tracker.setGeometry(Alpha75Geometry(keys))
                tracker.biasSceneAllowed = true
                tracker.biasEnabled = true
                tracker.down(0, 22.25f, 30f, 100L)
                tracker.up(0, 22.25f, 30f, 140L)
                val tap = events.filterIsInstance<GestureEvent.Tap>().single()
                tap.altLetter shouldBe -1
            }

            test("分差过大（靠近主键外侧）：altLetter=-1") {
                val keys = alpha75Keys()
                val events = mutableListOf<GestureEvent>()
                val tracker = PointerTracker(TouchTuning.of(1f), Alpha75Scheduler()) { events += it }
                tracker.setGeometry(Alpha75Geometry(keys))
                tracker.biasSceneAllowed = true
                tracker.biasEnabled = true
                tracker.down(0, 32f, 30f, 100L)
                tracker.up(0, 32f, 30f, 140L)
                val tap = events.filterIsInstance<GestureEvent.Tap>().single()
                tap.altLetter shouldBe -1
            }
        }

        context("SpatialHintMap 位置登记") {
            test("写入 / 覆盖 / 退格删除 / 清空") {
                val map = SpatialHintMap()
                map.put(0, 1) shouldBe true
                map.put(1, 12) shouldBe true
                map.get(0) shouldBe 1
                map.get(1) shouldBe 12
                map.size shouldBe 2
                map.remove(1) shouldBe 12
                map.get(1) shouldBe null
                map.put(0, 25) shouldBe true
                map.get(0) shouldBe 25
                map.put(0, 99) shouldBe true
                map.get(0) shouldBe null
                map.put(2, 3) shouldBe true
                map.clear() shouldBe true
                map.size shouldBe 0
                map.clear() shouldBe false
            }
        }

        context("SpatialCredibility 连续置信度曲线") {
            test("键缝最轻、外缘最重、单调递减") {
                val seam = SpatialCredibility.credibilityForGap(0f)
                val mid = SpatialCredibility.credibilityForGap(0.325f)
                val edge = SpatialCredibility.credibilityForGap(0.65f)
                seam shouldBe SpatialCredibility.SEAM_CREDIBILITY
                edge shouldBe SpatialCredibility.EDGE_CREDIBILITY
                requireNotNull(mid)
                (mid < seam!! && mid > edge!!) shouldBe true
            }

            test("越界 / 非有限 / 负值返回 null 不注入空间边") {
                SpatialCredibility.credibilityForGap(-0.01f) shouldBe null
                SpatialCredibility.credibilityForGap(0.66f) shouldBe null
                SpatialCredibility.credibilityForGap(Float.NaN) shouldBe null
                SpatialCredibility.credibilityForGap(Float.POSITIVE_INFINITY) shouldBe null
                SpatialCredibility.credibilityForGap(Float.NEGATIVE_INFINITY) shouldBe null
                SpatialCredibility.credibilityForGap(0.1f, maxGap = 0f) shouldBe null
            }
        }

        context("快打防串字回归（Rollover / 横滚 / hardCore 解耦）") {
            test("双指 Rollover 先结算第一指并刷新偏置，再判第二指") {
                val keys = alpha75Keys(count = 3)
                val events = mutableListOf<GestureEvent>()
                lateinit var tracker: PointerTracker
                tracker =
                    PointerTracker(TouchTuning.of(1f), Alpha75Scheduler()) { e ->
                        events += e
                        // 模拟第一指提前结算后宿主同步刷新拼音偏置，偏向 Key 1 而压低 Key 2
                        if (e is GestureEvent.Tap && e.keyId == 0) {
                            val nextBias = FloatArray(26)
                            nextBias[1] = 1.5f
                            nextBias[2] = -0.5f
                            tracker.letterBiasPx = nextBias
                        }
                    }
                tracker.setGeometry(Alpha75Geometry(keys))
                tracker.biasSceneAllowed = true
                tracker.biasEnabled = true

                // Key 1 (47..81.5) 与 Key 2 (89..123.5) 缝隙偏 Key 2 一侧 (x=86.5)
                val seamNearKey2 = 86.5f
                tracker.down(0, 22.25f, 30f, 100L)
                tracker.down(1, seamNearKey2, 30f, 120L)
                tracker.up(0, 22.25f, 30f, 140L)
                tracker.up(1, seamNearKey2, 30f, 160L)

                val taps = events.filterIsInstance<GestureEvent.Tap>()
                taps.map { it.keyId } shouldBe listOf(0, 1)
            }

            test("普通字母键 12dp 横滚不触发 TapCancelled、不吞字") {
                val keys = alpha75Keys(count = 2)
                val events = mutableListOf<GestureEvent>()
                val tracker = PointerTracker(TouchTuning.of(1f), Alpha75Scheduler()) { events += it }
                tracker.setGeometry(Alpha75Geometry(keys))
                tracker.down(0, 22.25f, 30f, 100L)
                tracker.move(0, 34.25f, 30f, 150L)
                tracker.up(0, 34.25f, 30f, 180L)

                events.filterIsInstance<GestureEvent.TapCancelled>().size shouldBe 0
                events.filterIsInstance<GestureEvent.Tap>().map { it.keyId } shouldBe listOf(0)
            }

            test("old hardCore 内但窄键心 30% 外的偏键落点仍采集落点亚军") {
                val y = 6f
                val k0 = TouchKey(id = 0, rect = Bounds(0f, y, 34f, y + 49f), letterIndex = 0, role = TouchRole.LETTER)
                val k1 = TouchKey(id = 1, rect = Bounds(35f, y, 69f, y + 49f), letterIndex = 1, role = TouchRole.LETTER)
                val events = mutableListOf<GestureEvent>()
                val tracker = PointerTracker(TouchTuning.of(1f), Alpha75Scheduler()) { events += it }
                tracker.setGeometry(
                    object : KeyboardGeometry {
                        override val keys = listOf(k0, k1)
                        override val viewport = Bounds(0f, 0f, 425f, 240f)
                        override val gapX = 1f
                        override val gapY = 11f
                    },
                )
                tracker.biasSceneAllowed = true
                tracker.biasEnabled = true
                tracker.letterBiasPx = FloatArray(26).also { it[1] = 1.5f }

                // x=29 距 k0 右沿 5dp（位于旧 4.5dp hardCore 内），但已超出中心 30%（17 ± 5.1）
                tracker.down(0, 29f, 30.5f, 100L)
                tracker.up(0, 29f, 30.5f, 140L)

                val tap = events.filterIsInstance<GestureEvent.Tap>().single()
                tap.keyId shouldBe 0
                tap.altLetter shouldBe 1
                (tap.altScoreGap in 0f..WanwenSpec.TOUCH_SPATIAL_GAP_MAX) shouldBe true
            }

            test("重交叠 Rollover（step=25ms, dwell=65ms）：隔键回按同字母不误吞") {
                fun replayRollover(
                    keys: List<TouchKey>,
                    seq: List<TouchKey>,
                    stepMs: Long,
                    dwellMs: Long,
                ): List<Int> {
                    val events = mutableListOf<GestureEvent>()
                    val tracker = PointerTracker(TouchTuning.of(1f), Alpha75Scheduler()) { events += it }
                    tracker.setGeometry(Alpha75Geometry(keys))
                    data class Ev(val t: Long, val isDown: Boolean, val id: Int, val x: Float, val y: Float)
                    val timeline = mutableListOf<Ev>()
                    seq.forEachIndexed { i, k ->
                        val cx = (k.rect.left + k.rect.right) / 2f
                        val cy = (k.rect.top + k.rect.bottom) / 2f
                        timeline += Ev(i * stepMs, true, i, cx, cy)
                        timeline += Ev(i * stepMs + dwellMs, false, i, cx, cy)
                    }
                    timeline.sortWith(compareBy<Ev> { it.t }.thenBy { if (it.isDown) 0 else 1 })
                    for (e in timeline) {
                        if (e.isDown) tracker.down(e.id, e.x, e.y, e.t) else tracker.up(e.id, e.x, e.y, e.t)
                    }
                    return events.filterIsInstance<GestureEvent.Tap>().map { it.keyId }
                }

                val letters =
                    ('a'..'z').mapIndexed { i, ch ->
                        val col = i % 10
                        val row = i / 10
                        val left = 5f + col * 42f
                        val top = 6f + row * 60f
                        TouchKey(id = ch.code, rect = Bounds(left, top, left + 34.5f, top + 49f), letterIndex = i, role = TouchRole.LETTER)
                    }
                val byChar = letters.associateBy { it.id.toChar() }

                replayRollover(letters, "shenme".map { byChar.getValue(it) }, 25L, 65L) shouldBe "shenme".map { it.code }
                replayRollover(letters, "jintianwanshang".map { byChar.getValue(it) }, 25L, 65L) shouldBe
                    "jintianwanshang".map { it.code }

                val t9Keys =
                    listOf(9, 6, 3).mapIndexed { i, d ->
                        val left = 10f + i * 70f
                        TouchKey(id = d, rect = Bounds(left, 10f, left + 60f, 59f), letterIndex = -1, role = TouchRole.T9_DIGIT, t9Digit = d)
                    }
                val byDigit = t9Keys.associateBy { it.id }
                replayRollover(t9Keys, listOf(9, 6, 6, 3, 6).map { byDigit.getValue(it) }, 35L, 60L) shouldBe
                    listOf(9, 6, 6, 3, 6)
            }
        }
    })
