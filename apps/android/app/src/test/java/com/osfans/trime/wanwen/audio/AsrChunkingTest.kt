/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.math.sin

/**
 * 长语音分段与合并的机械判据：段数、段长上限、重叠、拼接去重、部分失败。
 *
 * 不在真机上跑 ASR；这里只证明「切得动、拼得对、失败不丢整段」。
 */
class AsrChunkingTest :
    FunSpec({
        fun patchInt(
            bytes: ByteArray,
            offset: Int,
            value: Int,
        ) {
            bytes[offset] = (value and 0xFF).toByte()
            bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
            bytes[offset + 2] = ((value ushr 16) and 0xFF).toByte()
            bytes[offset + 3] = ((value ushr 24) and 0xFF).toByte()
        }

        fun patchShort(
            bytes: ByteArray,
            offset: Int,
            value: Int,
        ) {
            bytes[offset] = (value and 0xFF).toByte()
            bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        }

        fun wav(
            seconds: Int,
            tone: Boolean = true,
        ): ByteArray {
            val rate = 16_000
            val samples = rate * seconds
            val pcm = ByteArray(samples * 2)
            for (i in 0 until samples) {
                val value = if (tone) (sin(i * 2.0 * Math.PI * 220 / rate) * 8_000).toInt() else 0
                pcm[i * 2] = (value and 0xFF).toByte()
                pcm[i * 2 + 1] = ((value ushr 8) and 0xFF).toByte()
            }
            val out = ByteArray(44 + pcm.size)
            "RIFF".forEachIndexed { index, ch -> out[index] = ch.code.toByte() }
            patchInt(out, 4, out.size - 8)
            "WAVE".forEachIndexed { index, ch -> out[8 + index] = ch.code.toByte() }
            "fmt ".forEachIndexed { index, ch -> out[12 + index] = ch.code.toByte() }
            patchInt(out, 16, 16)
            patchShort(out, 20, 1)
            patchShort(out, 22, 1)
            patchInt(out, 24, rate)
            patchInt(out, 28, rate * 2)
            patchShort(out, 32, 2)
            patchShort(out, 34, 16)
            "data".forEachIndexed { index, ch -> out[36 + index] = ch.code.toByte() }
            patchInt(out, 40, pcm.size)
            pcm.copyInto(out, 44)
            return out
        }

        test("短音频不切：整段返回一条") {
            val segments = WavSegmenter.split(wav(5), maxSegmentMs = 20_000)
            segments.size shouldBe 1
            segments[0].startMs shouldBe 0L
        }

        test("长音频按上限切段，每段不超过上限 + 余量") {
            val segments = WavSegmenter.split(wav(10), maxSegmentMs = 3_000, overlapMs = 200)
            segments.size shouldBeGreaterThanOrEqual 3
            for (segment in segments) {
                val duration = (segment.endMs - segment.startMs).toInt()
                duration shouldBeLessThanOrEqual 3_200
                duration shouldBeGreaterThanOrEqual 1_000
                segment.wav.size shouldBeGreaterThanOrEqual 44
                segment.wav[0] shouldBe 'R'.code.toByte()
            }
        }

        test("段间有重叠：下一段起点早于上一段终点") {
            val segments = WavSegmenter.split(wav(10), maxSegmentMs = 3_000, overlapMs = 200)
            for (index in 1 until segments.size) {
                segments[index].startMs.toInt() shouldBeLessThanOrEqual segments[index - 1].endMs.toInt()
            }
        }

        test("识别结果合并：中文重叠去重，英文补空格") {
            TranscriptMerger.merge(listOf("你好", "好世界")) shouldBe "你好世界"
            TranscriptMerger.merge(listOf("hello", "world")) shouldBe "hello world"
            TranscriptMerger.merge(listOf("你好。", "再见。")) shouldBe "你好。再见。"
            TranscriptMerger.merge(listOf("", "  ", "好")) shouldBe "好"
        }

        test("分段识别：逐段调用，拼接结果完整") {
            val calls = ArrayList<Int>()
            val result =
                ChunkedTranscriber(maxSegmentMs = 3_000, overlapMs = 0, maxRetries = 0)
                    .transcribe(wav(10)) {
                        calls += it.size
                        "第${calls.size}段"
                    }
            result.segmentCount shouldBeGreaterThanOrEqual 3
            result.completedSegments shouldBe result.segmentCount
            result.failedIndex shouldBe null
            result.text shouldBe (1..calls.size).joinToString("") { "第${it}段" }
        }

        test("分段流式：每段先回调增量，再回调完成进度") {
            val progress = ArrayList<String>()
            var segment = 0
            val result =
                ChunkedTranscriber(maxSegmentMs = 3_000, overlapMs = 0, maxRetries = 0)
                    .transcribeStreaming(
                        wav(10),
                        transcribe = { _segment, onDelta ->
                            segment++
                            onDelta("第${segment}段")
                            "第${segment}段"
                        },
                        onProgress = { text, completed, total ->
                            progress += "$text|$completed/$total"
                        },
                    )
            val expected = (1..result.segmentCount).joinToString("") { "第${it}段" }
            result.failedIndex shouldBe null
            result.text shouldBe expected
            progress.isNotEmpty() shouldBe true
            // 段号 1 起：旧实现把 0 基的 index 直接交给 UI，首帧闪「第 0/1 段」
            progress.none { it.contains("|0/") } shouldBe true
            progress.first().substringAfter('|') shouldBe "1/${result.segmentCount}"
            progress.last() shouldBe "$expected|${result.segmentCount}/${result.segmentCount}"
        }

        test("某段失败：重试后仍失败，保留已成功部分并标记段号") {
            var calls = 0
            val result =
                ChunkedTranscriber(maxSegmentMs = 3_000, overlapMs = 0, maxRetries = 1)
                    .transcribe(wav(10)) {
                        calls++
                        if (calls >= 2) error("service busy")
                        "第一段"
                    }
            result.failedIndex shouldBe 1
            result.text shouldBe "第一段"
            result.completedSegments shouldBe 1
        }
    })
