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
    })
