/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.math.PI
import kotlin.math.sin

/**
 * 采集侧电平（T-218）：**静音就是 0，说话才起来**。
 *
 * 主人报「长按空格出现动画，里面的峰动画是满的，明明没有声音」。根因是设备直流偏置：
 * 旧实现对原始 sample 直接求 RMS，一段常量 DC 也是「能量」，过完感知曲线整排竖条顶满。
 * 这里钉住三件事：去直流、静音门限、真实波形不被改口径。
 */
class VoiceLevelTest :
    FunSpec({
        /** 把一串有符号 16-bit 样本打成小端 PCM */
        fun pcm(samples: IntArray): ByteArray {
            val out = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                out[i * 2] = (samples[i] and 0xFF).toByte()
                out[i * 2 + 1] = ((samples[i] shr 8) and 0xFF).toByte()
            }
            return out
        }

        /** 320 个样本（16 kHz 下的 20 ms）正弦，幅度 [amp] LSB，可叠直流 [dc] */
        fun sine(
            amp: Int,
            dc: Int = 0,
            frames: Int = 320,
        ): ByteArray =
            pcm(
                IntArray(frames) { i ->
                    (dc + amp * sin(2.0 * PI * i / frames)).toInt()
                },
            )

        test("常量正直流 → 0（设备把静音抬离 0，也不许画成满格波形）") {
            VoiceLevel.of(pcm(IntArray(320) { 5_000 }), 640) shouldBe 0f
        }

        test("常量负直流 → 0") {
            VoiceLevel.of(pcm(IntArray(320) { -3_000 }), 640) shouldBe 0f
        }

        test("全零静音 → 0") {
            VoiceLevel.of(ByteArray(640), 640) shouldBe 0f
        }

        test("底噪（几十 LSB 的随机抖动）→ 0，不当成声音") {
            // 确定性 LCG：均匀落在 ±60 LSB，RMS ≈ 35 LSB ≈ -59 dBFS
            var seed = 1_234_567
            val noise =
                IntArray(320) {
                    seed = seed * 11_039 + 12_345
                    ((seed ushr 8) % 121) - 60
                }
            VoiceLevel.of(pcm(noise), 640) shouldBe 0f
        }

        test("正常正弦 → 非 0，且落在 0..1 的真实振幅区间") {
            val level = VoiceLevel.of(sine(3_000), 640)
            level.toDouble() shouldBeGreaterThan 0.03
            level.toDouble() shouldBeLessThan 0.2
        }

        test("去直流不改真实波形：叠了 5000 直流的正弦，读数与不带直流时一致") {
            val clean = VoiceLevel.of(sine(3_000), 640)
            val offset = VoiceLevel.of(sine(3_000, dc = 5_000), 640)
            kotlin.math.abs((clean - offset).toDouble()) shouldBeLessThan 1e-3
        }

        test("轻声不过门限：幅度 600 LSB（约 -35 dBFS）仍然看得见") {
            VoiceLevel.of(sine(600), 640).toDouble() shouldBeGreaterThan 0.005
        }

        test("满幅交替 → 接近 1.0，不越界") {
            val full = VoiceLevel.of(pcm(IntArray(320) { if (it % 2 == 0) 32_767 else -32_768 }), 640)
            full.toDouble() shouldBeGreaterThan 0.99
            full.toDouble() shouldBeLessThan 1.001
        }

        test("单个尖峰不会被 RMS 平均掉（峰值混合口径还在）") {
            val impulse = IntArray(320)
            impulse[0] = 20_000
            VoiceLevel.of(pcm(impulse), 640).toDouble() shouldBeGreaterThan 0.1
        }

        test("空帧 / 半帧 / 奇数长度不崩：只按帧内的完整样本算") {
            VoiceLevel.of(ByteArray(0), 0) shouldBe 0f
            VoiceLevel.of(ByteArray(1), 1) shouldBe 0f
            // 5 字节 = 2 个完整样本（+30000 / −30000）+ 1 个落单字节，落单的忽略
            val odd = byteArrayOf(0x30, 0x75, 0xD0.toByte(), 0x8A.toByte(), 0x7F)
            VoiceLevel.of(odd, 5).toDouble() shouldBeGreaterThan 0.5
        }
    })
