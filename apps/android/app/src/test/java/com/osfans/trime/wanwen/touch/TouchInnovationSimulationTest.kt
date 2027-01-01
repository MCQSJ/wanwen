/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import com.osfans.trime.wanwen.HapticPolicy
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.predict.EnglishTypingAssist
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.random.Random

/**
 * 无状态（不挑握姿）触控增强仿真测试套件。
 * 覆盖：IKI 速度感知与零偷键、Rollover 交叠检测与 0% 误报、九键右列常驻防火墙、纯英文停用先验、vivo/华为触感策略。
 */
class TouchInnovationSimulationTest :
    FunSpec({
        fun buildQwertyGeometry(
            scaleW: Float = 1f,
            scaleH: Float = 1f,
            gapX: Float = 4f,
            gapY: Float = 8f,
        ): KeyboardGeometry {
            val kw = 34.5f * scaleW
            val kh = 49f * scaleH
            val gx = gapX * scaleW
            val gy = gapY * scaleH
            val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            val vw = 10f * kw + 9f * gx
            val vh = 3f * kh + 2f * gy
            val keys = ArrayList<TouchKey>(26)
            var id = 0
            rows.forEachIndexed { r, row ->
                val rw = row.length * kw + (row.length - 1) * gx
                val startX = (vw - rw) / 2f
                val top = r * (kh + gy)
                row.forEachIndexed { c, ch ->
                    val left = startX + c * (kw + gx)
                    keys.add(
                        TouchKey(
                            id = id++,
                            rect = Bounds(left, top, left + kw, top + kh),
                            letterIndex = ch - 'a',
                            role = TouchRole.LETTER,
                        ),
                    )
                }
            }
            return object : KeyboardGeometry {
                override val viewport = Bounds(0f, 0f, vw, vh)
                override val gapX = gx
                override val gapY = gy
                override val keys = keys
            }
        }

        val noopScheduler =
            object : GestureScheduler {
                override fun postDelayed(
                    delayMs: Long,
                    action: () -> Unit,
                ): Cancelable = Cancelable {}
            }

        test("IKI 速度感知与软过渡环：快慢打参数正确且 200 次硬内核零偷键") {
            AdaptiveTouchProfile.sigmaScaleFor(100f) shouldBe AdaptiveTouchProfile.FAST_SIGMA_SCALE
            AdaptiveTouchProfile.sigmaScaleFor(400f) shouldBe AdaptiveTouchProfile.SLOW_SIGMA_SCALE
            AdaptiveTouchProfile.spatialGapScaleFor(100f) shouldBe AdaptiveTouchProfile.FAST_GAP_SCALE
            AdaptiveTouchProfile.spatialGapScaleFor(400f) shouldBe AdaptiveTouchProfile.SLOW_GAP_SCALE
            AdaptiveTouchProfile.credibilityBonusFor(100f) shouldBe AdaptiveTouchProfile.FAST_CRED_BONUS
            AdaptiveTouchProfile.credibilityBonusFor(400f) shouldBe AdaptiveTouchProfile.SLOW_CRED_BONUS
            AdaptiveTouchProfile.innerCenterSkipHalfRatioFor(100f) shouldBeLessThan
                AdaptiveTouchProfile.innerCenterSkipHalfRatioFor(400f)

            val geom = buildQwertyGeometry()
            val events = mutableListOf<GestureEvent>()
            val tracker = PointerTracker(TouchTuning.of(1f), noopScheduler) { events.add(it) }
            tracker.adaptiveSigma = true
            tracker.speedAdaptiveEnabled = true
            tracker.biasEnabled = true
            tracker.biasSceneAllowed = true
            tracker.setGeometry(geom)

            val rng = Random(99)
            var t = 1000L
            var steals = 0
            repeat(200) { idx ->
                val target = geom.keys[idx % geom.keys.size]
                val hostile = FloatArray(26) { WanwenSpec.TOUCH_BIAS_POS_DP }
                hostile[target.letterIndex] = WanwenSpec.TOUCH_BIAS_NEG_DP
                tracker.letterBiasPx = hostile
                t += if (idx < 100) 90L else 420L
                val inset = WanwenSpec.TOUCH_BIAS_CORE_INSET_DP + 1f
                val x = target.rect.left + inset + rng.nextFloat() * (target.rect.width - inset * 2f)
                val y = target.rect.top + inset + rng.nextFloat() * (target.rect.height - inset * 2f)
                events.clear()
                tracker.down(0, x, y, t)
                tracker.up(0, x, y, t + 25L)
                val tap = events.filterIsInstance<GestureEvent.Tap>().single()
                if (tap.keyId != target.id) steals++
            }
            steals shouldBe 0
        }

        test("Rollover 交叠检测：真交叠召回 + 200 次正常快慢点按 0% 误报 + Tracker 联动") {
            val det = RolloverDetector()
            det.onLetter(0, 'a', 100L, 140L, rightHand = false) shouldBe null
            val pair = det.onLetter(1, 'h', 118L, 160L, rightHand = true, prevStillDown = true)
            pair shouldNotBe null
            pair!!.crossHand shouldBe true
            det.applySwap("ah", pair) shouldBe "ha"
            det.applySwap("ahx", pair) shouldBe "hax"

            det.reset()
            det.onLetter(0, 'n', 100L, 260L, rightHand = true)
            det.onLetter(1, 'i', 120L, 280L, rightHand = true, prevStillDown = true) shouldBe null

            det.reset()
            var now = 1000L
            var fps = 0
            repeat(200) { i ->
                val ch = ('a' + (i % 26))
                val down = now
                val up = down + 45L
                if (det.onLetter(i, ch, down, up, rightHand = i % 2 == 1, prevStillDown = false) != null) fps++
                now += 95L + (i % 5) * 20L
            }
            fps shouldBe 0

            val geom = buildQwertyGeometry()
            val events = mutableListOf<GestureEvent>()
            val tracker = PointerTracker(TouchTuning.of(1f), noopScheduler) { events.add(it) }
            tracker.setGeometry(geom)
            val aKey = geom.keys.first { it.letterIndex == 0 }
            val hKey = geom.keys.first { it.letterIndex == 'h' - 'a' }
            tracker.down(0, aKey.rect.left + 17f, aKey.rect.top + 24f, 500L)
            tracker.down(1, hKey.rect.left + 17f, hKey.rect.top + 24f, 515L)
            tracker.up(0, aKey.rect.left + 17f, aKey.rect.top + 24f, 535L)
            tracker.up(1, hKey.rect.left + 17f, hKey.rect.top + 24f, 550L)
            val taps = events.filterIsInstance<GestureEvent.Tap>()
            taps.size shouldBe 2
            taps[0].rolloverOverlap shouldBe false
            taps[1].rolloverOverlap shouldBe true
        }

        test("T9 零偏置 + 关闭 touchEnhance 下右侧防火墙依然常驻生效") {
            val t9Keys =
                listOf(
                    TouchKey(0, Bounds(65.5f, 0f, 100f, 49f), role = TouchRole.T9_DIGIT, t9Digit = 3),
                    TouchKey(1, Bounds(108f, 0f, 142.5f, 49f), role = TouchRole.T9_BACK, repeatOnDown = true),
                    TouchKey(2, Bounds(65.5f, 60f, 100f, 109f), role = TouchRole.T9_DIGIT, t9Digit = 6),
                    TouchKey(3, Bounds(108f, 60f, 142.5f, 109f), role = TouchRole.T9_CLEAR),
                )
            val geom =
                object : KeyboardGeometry {
                    override val viewport = Bounds(0f, 0f, 150f, 120f)
                    override val gapX = 8f
                    override val gapY = 11f
                    override val keys = t9Keys
                }
            val events = mutableListOf<GestureEvent>()
            val tracker = PointerTracker(TouchTuning.of(1f), noopScheduler) { events.add(it) }
            tracker.hitExpandRatio = 0f
            tracker.adaptiveSigma = true
            tracker.biasEnabled = true
            tracker.biasSceneAllowed = true
            tracker.updateTypingContext(
                composingActive = true,
                asciiMode = false,
                englishWordLen = 0,
                t9Mode = true,
                t9Composing = true,
            )
            tracker.setGeometry(geom)

            tracker.down(0, 110f, 24.5f, 100L)
            tracker.up(0, 110f, 24.5f, 130L)
            events.filterIsInstance<GestureEvent.Repeat>().size shouldBe 0
            events.filterIsInstance<GestureEvent.Tap>().single().keyId shouldBe 0

            events.clear()
            tracker.down(0, 111f, 84f, 200L)
            tracker.up(0, 111f, 84f, 230L)
            events.filterIsInstance<GestureEvent.Tap>().single().keyId shouldBe 2
            events.clear()
            tracker.down(0, 125f, 84f, 300L)
            tracker.up(0, 125f, 84f, 330L)
            events.filterIsInstance<GestureEvent.Tap>().single().keyId shouldBe 3
        }

        test("纯英文模式停用先验辅助 + vivo/华为触感策略自动走 View 反馈") {
            EnglishTypingAssist.assistAllowed(
                allowEnglishComposing = true,
                englishSuggest = true,
                rawMode = true,
            ) shouldBe false
            HapticPolicy.shouldPreferViewFeedback("vivo", "vivo", false) shouldBe true
            HapticPolicy.shouldPreferViewFeedback("vivo", "iQOO", false) shouldBe true
            HapticPolicy.shouldPreferViewFeedback("HUAWEI", "HUAWEI", false) shouldBe true
        }
    })
