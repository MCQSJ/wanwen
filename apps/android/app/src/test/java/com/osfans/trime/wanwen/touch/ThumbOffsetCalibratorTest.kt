/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.math.abs

private const val VIEW_W = 425f
private const val MAX_OFFSET = 2.5f

private fun key(
    left: Float,
    top: Float = 0f,
    width: Float = 60f,
    height: Float = 49f,
): Bounds = Bounds(left, top, left + width, top + height)

private fun near(
    actual: Float,
    expected: Float,
    eps: Float = 0.01f,
): Boolean = abs(actual - expected) <= eps

class ThumbOffsetCalibratorTest :
    FunSpec({

        test("冷启动：样本不足 8 次不校正，输出原样") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            val out = FloatArray(2)
            repeat(7) {
                // 键心 (30, 20)：每次偏 +8 / +6
                calibrator.record(38f, 26f, key(0f), VIEW_W)
            }
            calibrator.totalSamples shouldBe 7
            calibrator.correct(30f, 20f, VIEW_W, out) shouldBe false
            out[0] shouldBe 30f
            out[1] shouldBe 20f
        }

        test("第 8 个样本后开始校正：方向正确、幅度按 EMA") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            val out = FloatArray(2)
            repeat(8) { calibrator.record(38f, 24.5f, key(0f), VIEW_W) }
            // 8*(1−0.95^8) ≈ 2.69，被夹到 2.5
            near(calibrator.offsetX(30f, VIEW_W), 2.5f) shouldBe true
            calibrator.correct(30f, 20f, VIEW_W, out) shouldBe true
            near(out[0], 27.5f) shouldBe true
            near(out[1], 20f) shouldBe true
        }

        test("左拇指常量 +8dp：20 次后收敛到 +2.5dp 上限") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            repeat(20) { calibrator.record(38f, 24.5f, key(0f), VIEW_W) }
            calibrator.offsetX(30f, VIEW_W) shouldBe 2.5f
            calibrator.offsetY(30f, VIEW_W) shouldBe 0f
        }

        test("左右手分离：同一份校准器两边互不影响") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            // 左手键心 (30,20)，偏 +8；右手键心 (330,20)，偏 −8
            repeat(8) { calibrator.record(38f, 20f, key(0f), VIEW_W) }
            repeat(8) { calibrator.record(322f, 20f, key(300f), VIEW_W) }

            calibrator.leftSamples shouldBe 8
            calibrator.rightSamples shouldBe 8
            near(calibrator.offsetX(30f, VIEW_W), 2.5f) shouldBe true
            near(calibrator.offsetX(330f, VIEW_W), -2.5f) shouldBe true
        }

        test("分侧边界：rawX == 视口一半归右侧，少一点归左侧") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            calibrator.record(VIEW_W / 2f, 20f, key(200f), VIEW_W)
            calibrator.record(VIEW_W / 2f - 0.01f, 20f, key(200f), VIEW_W)

            calibrator.rightSamples shouldBe 1
            calibrator.leftSamples shouldBe 1
        }

        test("脏样本拒绝：离键心超过半宽的 60% 不学") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            // 键 60dp 宽：半宽 30，上限 18dp；样本 20dp 拒绝
            calibrator.record(50f, 20f, key(0f), VIEW_W)
            // 键 49dp 高：半高 24.5，上限 14.7dp；样本 16.5dp 拒绝
            calibrator.record(30f, 41f, key(0f), VIEW_W)
            calibrator.totalSamples shouldBe 0

            // 上限内的样本正常收下
            calibrator.record(48f, 34.7f, key(0f), VIEW_W)
            calibrator.totalSamples shouldBe 1
        }

        test("reset：样本与偏移全部归零，重新回到冷启动") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            val out = FloatArray(2)
            repeat(20) { calibrator.record(38f, 20f, key(0f), VIEW_W) }
            calibrator.totalSamples shouldBe 20

            calibrator.reset()
            calibrator.totalSamples shouldBe 0
            calibrator.leftSamples shouldBe 0
            calibrator.rightSamples shouldBe 0
            calibrator.correct(30f, 20f, VIEW_W, out) shouldBe false
            out[0] shouldBe 30f
        }

        // ---- 中线过渡（40%–60% 线性插值，不再硬切）----

        test("中线插值：40% 纯左、50% 归零、60% 纯右，中间按权重混合") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            repeat(8) { calibrator.record(38f, 20f, key(0f), VIEW_W) } // 左 +8 ⇒ 夹到 +2.5
            repeat(8) { calibrator.record(322f, 20f, key(300f), VIEW_W) } // 右 −8 ⇒ 夹到 −2.5

            near(calibrator.offsetX(VIEW_W * 0.4f, VIEW_W), 2.5f) shouldBe true
            near(calibrator.offsetX(VIEW_W * 0.5f, VIEW_W), 0f) shouldBe true
            near(calibrator.offsetX(VIEW_W * 0.6f, VIEW_W), -2.5f) shouldBe true
            // 45%：右手权重 0.25 → 0.75×2.5 + 0.25×(−2.5) = 1.25
            near(calibrator.offsetX(VIEW_W * 0.45f, VIEW_W), 1.25f) shouldBe true
        }

        test("中线冷启动：一侧 8 个样本、另一侧 0 个，50% 处按 4 个有效样本仍不校正") {
            val calibrator = ThumbOffsetCalibrator(MAX_OFFSET)
            val out = FloatArray(2)
            repeat(8) { calibrator.record(38f, 20f, key(0f), VIEW_W) }
            calibrator.correct(VIEW_W * 0.5f, 20f, VIEW_W, out) shouldBe false
            out[0] shouldBe VIEW_W * 0.5f
            // 40% 以左仍是纯左：8 个样本够用
            calibrator.correct(VIEW_W * 0.4f, 20f, VIEW_W, out) shouldBe true
        }
    })
