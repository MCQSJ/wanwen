/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.net

import com.osfans.trime.wanwen.audio.WavWriter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.charset.StandardCharsets

/**
 * 端点归一 + WAV 头（在线 ASR 的两处纯函数）。
 *
 * 不起网络：`transcribe` 依赖真实服务，交给真机 / 手动测；
 * 这里只锁住「用户怎么填都能拼对」「发出去的东西是合法 WAV」两条。
 */
class AsrClientTest :
    FunSpec({
        context("endpoint") {
            test("完整端点原样保留") {
                AsrClient.endpoint("http://192.168.1.10:8000/v1/audio/transcriptions") shouldBe
                    "http://192.168.1.10:8000/v1/audio/transcriptions"
            }

            test("以 /v1 结尾只补路径") {
                AsrClient.endpoint("http://192.168.1.10:8000/v1") shouldBe
                    "http://192.168.1.10:8000/v1/audio/transcriptions"
            }

            test("裸主机自动补 /v1") {
                AsrClient.endpoint("https://api.example.com") shouldBe
                    "https://api.example.com/v1/audio/transcriptions"
            }

            test("空白与尾部斜杠先去掉") {
                AsrClient.endpoint("  http://h:8000/v1///  ") shouldBe
                    "http://h:8000/v1/audio/transcriptions"
            }

            test("空地址返回空串") {
                AsrClient.endpoint("   ") shouldBe ""
            }
        }

        context("AsrConfig.ready") {
            test("地址为空 = 未就绪") {
                AsrConfig(baseUrl = "", apiKey = "k", model = "whisper-1").ready shouldBe false
            }

            test("模型名为空 = 未就绪") {
                AsrConfig(baseUrl = "http://h:8000/v1", apiKey = "k", model = "  ").ready shouldBe false
            }

            test("地址与模型名齐了 = 就绪，密钥可空") {
                AsrConfig(baseUrl = "http://h:8000", apiKey = "", model = "whisper-1").ready shouldBe true
            }
        }

        context("WavWriter") {
            val pcm = ByteArray(3200) { (it % 256).toByte() } // 100 ms
            val wav = WavWriter.wav(pcm)

            test("长度 = 44 字节头 + PCM") {
                wav.size shouldBe pcm.size + 44
            }

            test("四段标记齐全") {
                ascii(wav, 0, 4) shouldBe "RIFF"
                ascii(wav, 8, 4) shouldBe "WAVE"
                ascii(wav, 12, 4) shouldBe "fmt "
                ascii(wav, 36, 4) shouldBe "data"
            }

            test("格式：PCM / 单声道 / 16000 Hz / 16 bit") {
                shortLe(wav, 20) shouldBe 1
                shortLe(wav, 22) shouldBe 1
                intLe(wav, 24) shouldBe 16000
                shortLe(wav, 34) shouldBe 16
            }

            test("字节率与块对齐与实际数据一致") {
                intLe(wav, 28) shouldBe 32000
                shortLe(wav, 32) shouldBe 2
            }

            test("两处长度字段都是小端且正确") {
                intLe(wav, 4) shouldBe wav.size - 8
                intLe(wav, 40) shouldBe pcm.size
            }

            test("PCM 原样跟在后头") {
                wav.copyOfRange(44, wav.size).contentEquals(pcm) shouldBe true
            }
        }
    })

private fun ascii(
    bytes: ByteArray,
    offset: Int,
    length: Int,
): String = String(bytes, offset, length, StandardCharsets.US_ASCII)

private fun intLe(
    bytes: ByteArray,
    offset: Int,
): Int =
    (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 3].toInt() and 0xFF) shl 24)

private fun shortLe(
    bytes: ByteArray,
    offset: Int,
): Int = (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
