/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe

/**
 * 语音电平换算：**耳语也看得见、正常说话不贴底、喊话不溢出、涨落不对称**。
 *
 * 原始 RMS 正常说话只有 0.01–0.15，直接当 0..1 用 = 「很大的声音才有反应」。
 * 另外这里钉住「正在识别」高光带的插值（纯函数）：往返三角相位 + smoothstep，
 * 端点速度为 0、循环点不跳变——旧版 `elapsed % 1200ms` 的锯齿会在折返处硬跳 1.0。
 */
class VoiceMeterTest :
    FunSpec({
        test("静音是 0，不留虚假基线") {
            VoiceMeter.shape(0f) shouldBe 0f
        }

        test("轻声 0.01 就要看得出来（≥0.2，否则等于没反应）") {
            VoiceMeter.shape(0.01f).toDouble() shouldBeGreaterThan 0.2
        }

        test("耳语 0.02 已经有明显高度（≥0.3 —— 「0.02 能看见」）") {
            VoiceMeter.shape(0.02f).toDouble() shouldBeGreaterThan 0.3
        }

        test("正常说话 0.05 过六成") {
            VoiceMeter.shape(0.05f).toDouble() shouldBeGreaterThan 0.6
        }

        test("提高音量 0.1 仍在 0.7 一带，不提前封顶（否则整排竖条一样高）") {
            VoiceMeter.shape(0.1f).toDouble() shouldBeGreaterThan 0.65
            VoiceMeter.shape(0.1f).toDouble() shouldBeLessThan 0.85
        }

        test("喊话（0.15）与满幅输入一路升高，最后才封顶 1.0") {
            VoiceMeter.shape(0.15f).toDouble() shouldBeGreaterThan 0.75
            VoiceMeter.shape(0.15f).toDouble() shouldBeLessThan 0.95
            VoiceMeter.shape(1f) shouldBe 1f
        }

        test("单调：0.01 / 0.05 / 0.1 / 0.2 一路不回落") {
            val light = VoiceMeter.shape(0.01f)
            val normal = VoiceMeter.shape(0.05f)
            val loud = VoiceMeter.shape(0.1f)
            val shout = VoiceMeter.shape(0.2f)
            light.toDouble() shouldBeLessThan normal.toDouble()
            normal.toDouble() shouldBeLessThan loud.toDouble()
            // 封顶之后允许相等，但绝不回落
            (shout >= loud) shouldBe true
        }

        test("流体声波窗函数 sin(πu)^2：两端归零、中点满幅、非负对称") {
            VoiceMeter.waveEnvelope(0f) shouldBe 0f
            VoiceMeter.waveEnvelope(1f) shouldBe 0f
            (kotlin.math.abs(VoiceMeter.waveEnvelope(0.5f) - 1f) < 1e-4f) shouldBe true
            (VoiceMeter.waveEnvelope(0.25f) > 0f) shouldBe true
            (kotlin.math.abs(VoiceMeter.waveEnvelope(0.25f) - VoiceMeter.waveEnvelope(0.75f)) < 1e-4f) shouldBe true
        }

        test("V1 竖条声波：41 根、两端 20% 渐隐、多峰形状不塌成单拱") {
            VoiceMeter.WAVE_BAR_COUNT shouldBe 41
            VoiceMeter.edgeFade(0f) shouldBe 0f
            VoiceMeter.edgeFade(1f) shouldBe 0f
            VoiceMeter.edgeFade(0.2f) shouldBe 1f
            VoiceMeter.edgeFade(0.8f) shouldBe 1f
            (VoiceMeter.edgeFade(0.1f) in 0.01f..0.99f) shouldBe true
            val shape = (0..40).map { VoiceMeter.waveShape(it / 40f, 1.7f) }
            (shape.max() in 0.45f..1.05f) shouldBe true
            (shape.min() >= 0f) shouldBe true
            (shape.distinct().size > 10) shouldBe true
        }

        test("attack 比 release 快：同样的落差，落得慢") {
            val rise = VoiceMeter.smooth(0f, 1f)
            val fall = VoiceMeter.smooth(1f, 0f)
            // 一帧到位 86%、只落 30%：声音上来立刻跟上，掉下去留尾巴
            rise.toDouble() shouldBeGreaterThan 0.7
            fall.toDouble() shouldBeGreaterThan 0.6
        }

        test("高光带往返：半程在中点，单程走到右端，回程过半再回到中点，整来回回到左端") {
            VoiceMeter.sweepFraction(0L) shouldBe 0f
            VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS / 2) shouldBe 0.5f
            // 单程终点 = 右端（不是旧版的 0——旧版正是在这里硬跳回左边）
            VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS) shouldBe 1f
            VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS * 3 / 2) shouldBe 0.5f
            // 回程走完正好接上去程起点：循环点 f = 0，相位连续
            VoiceMeter.sweepFraction(VoiceMeter.SWEEP_CYCLE_MS) shouldBe 0f
        }

        test("折返点前后不跳变：1 → 0 的瞬移已消失（单程终点与整来回接缝都在速度为 0 的折返处）") {
            val beforeEdge = VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS - 1L)
            val atEdge = VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS)
            val afterEdge = VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS + 1L)
            atEdge.toDouble() shouldBeGreaterThan 0.99
            (atEdge - beforeEdge).toDouble() shouldBeLessThan 0.01
            (atEdge - afterEdge).toDouble() shouldBeLessThan 0.01
            // 整来回的接缝在左端：一帧之前还贴着左端，一帧之后仍在左端附近
            VoiceMeter.sweepFraction(VoiceMeter.SWEEP_CYCLE_MS - 1L).toDouble() shouldBeLessThan 0.01
            VoiceMeter.sweepFraction(VoiceMeter.SWEEP_CYCLE_MS + 1L).toDouble() shouldBeLessThan 0.01
        }

        test("按 60fps 采样整两个来回：相邻两帧最大位移 < 0.03（旧锯齿在同一位置跳 1.0）") {
            val frame = 1_000L / 60
            var previous = VoiceMeter.sweepFraction(0L)
            var maxStep = 0f
            var t = 0L
            while (t <= VoiceMeter.SWEEP_CYCLE_MS * 2) {
                val value = VoiceMeter.sweepFraction(t)
                maxStep = maxOf(maxStep, kotlin.math.abs(value - previous))
                previous = value
                t += frame
            }
            // smoothstep 最大斜率 1.5 × 每帧相位 16.7ms/1200ms ≈ 0.021
            maxStep.toDouble() shouldBeLessThan 0.03
        }

        test("高光带两端缓入缓出：起步慢于线性、收尾也慢于线性") {
            // smoothstep(0.1) = 0.028、smoothstep(0.9) = 0.972
            VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS / 10).toDouble() shouldBeLessThan 0.05
            VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS - 1L).toDouble() shouldBeGreaterThan 0.95
        }

        test("去程单调不减、回程单调不增，全程不越界") {
            var rising = -1f
            // 去程 [0, 单程终点] 一路爬升，包括折返那一帧
            for (i in 0..20) {
                val value = VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS * i / 20)
                (value >= rising) shouldBe true
                (value <= 1f) shouldBe true
                rising = value
            }
            var falling = 1.1f
            // 回程 [单程终点, 整来回] 一路回落
            for (i in 0..20) {
                val value =
                    VoiceMeter.sweepFraction(
                        VoiceMeter.SWEEP_PERIOD_MS + VoiceMeter.SWEEP_PERIOD_MS * i / 20,
                    )
                (value <= falling) shouldBe true
                (value >= 0f) shouldBe true
                falling = value
            }
        }

        // ---- 高光带的绘制位置（旧版「只前进 1/10 就停」的几何根因）----
        // 卡片 320dp、基线左右各留 24dp、带宽 56dp：travel = 272 − 56 = 216dp。
        val left = 24f
        val right = 296f
        val band = 56f

        test("f=0 贴在基线左端，f=1 时带子右端正好到达基线右端") {
            VoiceMeter.sweepOffset(left, right, band, 0f) shouldBe left
            VoiceMeter.sweepOffset(left, right, band, 1f) shouldBe right - band
            // 关键是这条：平移量 + 带宽 = 基线终点，整条线都能扫到
            (VoiceMeter.sweepOffset(left, right, band, 1f) + band) shouldBe right
        }

        test("半程在中点：f=0.5 时带子中心落在基线正中") {
            val x = VoiceMeter.sweepOffset(left, right, band, 0.5f)
            ((x + band / 2f) - (left + right) / 2f).toDouble() shouldBeLessThan 1e-4
        }

        test("整趟都裁在基线内：任何时刻左端 ≥ left、右端 ≤ right") {
            for (i in 0..216) {
                val x = VoiceMeter.sweepOffset(left, right, band, i / 216f)
                (x >= left) shouldBe true
                (x + band <= right + 1e-3f) shouldBe true
            }
        }

        test("按时间算也走完全线：单程终点带子正好贴到右端（旧版 56dp 后落进透明端）") {
            val x =
                VoiceMeter.sweepOffset(
                    left,
                    right,
                    band,
                    VoiceMeter.sweepFraction(VoiceMeter.SWEEP_PERIOD_MS),
                )
            // 差不到 0.05dp：视觉上就是顶到线尾
            (right - (x + band)).toDouble() shouldBeLessThan 0.05
        }

        test("基线比带子还窄时退化为贴左端，不会算出负的行程") {
            VoiceMeter.sweepOffset(10f, 50f, 56f, 1f) shouldBe 10f
        }
    })
