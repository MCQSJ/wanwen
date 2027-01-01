/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

/**
 * 短语音的机械判据（T-215）：最短时长、尾部静音、不误触长音频。
 *
 * 背景：主人反馈「说话快、时间短时识别不到」。旧实现 <300ms 直接 `return null`
 * （客户端自己把音频丢了），这是能判定的那一半；服务端 VAD 空结果不在本文件范围。
 */
class VoiceAudioPolicyTest :
    FunSpec({
        test("最短 200ms：6400 字节是下限，少一字节也判太短") {
            VoiceAudioPolicy.minBytes() shouldBe 6_400
            VoiceAudioPolicy.durationMs(6_400) shouldBe 200
            VoiceAudioPolicy.isLongEnough(6_399).shouldBeFalse()
            VoiceAudioPolicy.isLongEnough(6_400).shouldBeTrue()
        }

        test("300ms 的短句不再被客户端直接丢（旧阈值 9600 字节）") {
            val bytes = VoiceAudioPolicy.minBytes(300)
            bytes shouldBe 9_600
            VoiceAudioPolicy.isLongEnough(bytes).shouldBeTrue()
        }

        test("短音频补 150ms 静音：只补尾巴，不改原音频") {
            val pcm = ByteArray(16_000) // 500ms
            val padded = VoiceAudioPolicy.padWithSilence(pcm)
            padded.size shouldBe pcm.size + 4_800
            padded.copyOfRange(0, pcm.size).contentEquals(pcm).shouldBeTrue()
            padded.copyOfRange(pcm.size, padded.size).all { it == 0.toByte() }.shouldBeTrue()
            VoiceAudioPolicy.needsTailSilence(pcm.size).shouldBeTrue()
        }

        test("长音频不补静音：句尾本来就有自然停顿") {
            val long = ByteArray(VoiceAudioPolicy.minBytes(1_500))
            VoiceAudioPolicy.needsTailSilence(long.size).shouldBeFalse()
        }
    })
