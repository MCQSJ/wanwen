/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class NeuralHardwarePolicyTest :
    FunSpec({
        test("支持 arm64 + SDOT + >=4GB + V7.6 40M 合理耗时 → 推荐开启") {
            val rec =
                NeuralHardwarePolicy.recommend(
                    isArm64 = true,
                    hasSdot = true,
                    totalRamMb = 8192L,
                    loaded = true,
                    latencyMs = 80L,
                )
            rec shouldBe NeuralHardwarePolicy.Recommendation.RECOMMEND_ON
            rec.defaultEnabled shouldBe true
        }

        test("arm64 无 SDOT 但耗时可接受且内存够 → 可选开启") {
            val rec =
                NeuralHardwarePolicy.recommend(
                    isArm64 = true,
                    hasSdot = false,
                    totalRamMb = 6144L,
                    loaded = true,
                    latencyMs = 150L,
                )
            rec shouldBe NeuralHardwarePolicy.Recommendation.RECOMMEND_OPTIONAL
            rec.defaultEnabled shouldBe true
        }

        test("32位 / 低内存 / 加载失败 / 超时慢机 → 建议关闭且默认关") {
            NeuralHardwarePolicy.recommend(false, false, 8192L, true, 10L) shouldBe NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF
            NeuralHardwarePolicy.recommend(true, true, 2048L, true, 10L) shouldBe NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF
            NeuralHardwarePolicy.recommend(true, true, 8192L, false, 10L) shouldBe NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF
            val slow = NeuralHardwarePolicy.recommend(true, false, 4096L, true, 250L)
            slow shouldBe NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF
            slow.defaultEnabled shouldBe false
        }

        test("加速标签清晰准确") {
            NeuralHardwarePolicy.accelLabel(false, false, false) shouldBe "不支持"
            NeuralHardwarePolicy.accelLabel(true, false, false) shouldBe "待加载"
            NeuralHardwarePolicy.accelLabel(true, true, true) shouldBe "SDOT"
            NeuralHardwarePolicy.accelLabel(true, true, true, hasI8mm = true) shouldBe "I8MM"
            NeuralHardwarePolicy.accelLabel(true, false, true, hasI8mm = true) shouldBe "I8MM"
            NeuralHardwarePolicy.accelLabel(true, false, true) shouldBe "NEON"
        }

        test("支持 arm64 + I8MM + >=4GB + 合理耗时 → 推荐开启") {
            val rec =
                NeuralHardwarePolicy.recommend(
                    isArm64 = true,
                    hasSdot = true,
                    totalRamMb = 8192L,
                    loaded = true,
                    latencyMs = 60L,
                    hasI8mm = true,
                )
            rec shouldBe NeuralHardwarePolicy.Recommendation.RECOMMEND_ON
            rec.defaultEnabled shouldBe true
        }
    })
