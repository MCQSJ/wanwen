/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 长语音分段与拼接：把一段 WAV 切成若干不超过 [maxSegmentMs] 的段，逐段识别再合并。
 *
 * 为什么需要它：多数 OpenAI 兼容 ASR 对单次上传有大小/时长限制，60 秒以上的整段
 * 音频既容易被服务端拒绝，也会让客户端一次性持有整段 PCM 与 multipart 副本。分段后：
 * - 每段独立请求，单段失败可重试，不会整段丢；
 * - 每段有上限，客户端内存峰值可控；
 * - 段间留 [overlapMs] 重叠，合并时去掉重复，减少切在词中间导致的丢字。
 *
 * 切分优先找**静音**：在 [maxSegmentMs] 前 2 秒的窗口里找能量最低的 20ms 帧；
 * 找不到就硬切。硬切不是理想情况，但比「上传整段被拒」好。
 *
 * 本文件不依赖 Android，也不联网；识别函数由调用方注入，单测可以直接喂合成 PCM。
 */
object WavSegmenter {
    const val HEADER_BYTES = 44
    private const val FRAME_MS = 20
    private const val MIN_SILENCE_MS = 120
    private const val SILENCE_SEARCH_MS = 2_000

    /** 一段切好的 WAV 与其在原音频中的时间范围（用于进度与调试） */
    data class Segment(
        val wav: ByteArray,
        val startMs: Long,
        val endMs: Long,
    )

    /**
     * 把 [wav] 切成若干段。
     *
     * 只支持 16-bit / 单声道 / 44 字节标准头的 WAV（[PcmRecorder] 产出的就是这种）。
     * 头不合法时返回整段一条，不让调用方因为格式探测失败而丢录音。
     */
    fun split(
        wav: ByteArray,
        maxSegmentMs: Int = 20_000,
        overlapMs: Int = 200,
    ): List<Segment> {
        if (wav.size <= HEADER_BYTES || maxSegmentMs <= 0) return listOf(Segment(wav, 0L, 0L))
        val info = parse(wav) ?: return listOf(Segment(wav, 0L, 0L))
        val pcm = wav.copyOfRange(HEADER_BYTES, wav.size)
        val bytesPerMs = info.sampleRate * info.channels * info.bitsPerSample / 8 / 1000
        if (bytesPerMs <= 0) return listOf(Segment(wav, 0L, 0L))
        val totalMs = pcm.size / bytesPerMs
        if (totalMs <= maxSegmentMs) return listOf(Segment(wav, 0L, totalMs.toLong()))

        val frameBytes = max(2, info.sampleRate * info.channels * info.bitsPerSample / 8 * FRAME_MS / 1000)
        val energies = frameEnergies(pcm, frameBytes, info)
        val noise = percentile(energies, 0.10)
        val threshold = max(noise * 2.5, 0.006)

        val segments = ArrayList<Segment>()
        var startMs = 0
        while (startMs < totalMs) {
            val remaining = totalMs - startMs
            if (remaining <= maxSegmentMs) {
                segments += slice(wav, pcm, info, startMs, totalMs)
                break
            }
            val hardEnd = min(totalMs, startMs + maxSegmentMs)
            val searchStart = max(startMs + maxSegmentMs - SILENCE_SEARCH_MS, startMs + 1_000)
            val cut = findQuietCut(energies, frameBytes, bytesPerMs, searchStart, hardEnd, threshold) ?: hardEnd
            val safeCut = max(cut, startMs + 1_000)
            segments += slice(wav, pcm, info, startMs, safeCut)
            // 下一段回退 overlap：切在词中间时，重叠能把半个字补回来
            startMs = max(startMs + 1_000, safeCut - overlapMs)
        }
        return segments.ifEmpty { listOf(Segment(wav, 0L, totalMs.toLong())) }
    }

    /** 从原 WAV 头复制一份，改 data 长度；不重新编码、不改变采样参数 */
    private fun slice(
        original: ByteArray,
        pcm: ByteArray,
        info: WavInfo,
        startMs: Int,
        endMs: Int,
    ): Segment {
        val blockAlign = max(1, info.channels * (info.bitsPerSample / 8))
        val bytesPerMs = info.sampleRate * blockAlign / 1000
        val rawFrom = (startMs.toLong() * bytesPerMs).toInt().coerceIn(0, pcm.size)
        val rawTo = (endMs.toLong() * bytesPerMs).toInt().coerceIn(rawFrom, pcm.size)
        val from = rawFrom - (rawFrom % blockAlign)
        val to = (rawTo - (rawTo % blockAlign)).coerceAtLeast(from)
        val body = pcm.copyOfRange(from, to)
        val out = ByteArray(HEADER_BYTES + body.size)
        original.copyInto(out, 0, 0, min(HEADER_BYTES, original.size))
        patchInt(out, 4, out.size - 8)
        patchInt(out, 40, body.size)
        body.copyInto(out, HEADER_BYTES)
        return Segment(out, startMs.toLong(), endMs.toLong())
    }

    /** 在 [fromMs, toMs] 内找能量最低的 20ms 帧，返回该帧中点（毫秒） */
    private fun findQuietCut(
        energies: DoubleArray,
        frameBytes: Int,
        bytesPerMs: Int,
        fromMs: Int,
        toMs: Int,
        threshold: Double,
    ): Int? {
        val frameMs = max(1, frameBytes / bytesPerMs)
        val first = (fromMs / frameMs).coerceIn(0, energies.lastIndex)
        val last = (toMs / frameMs).coerceIn(first, energies.lastIndex)
        var bestIndex = -1
        var best = Double.MAX_VALUE
        for (index in first..last) {
            if (energies[index] < threshold && energies[index] < best) {
                best = energies[index]
                bestIndex = index
            }
        }
        if (bestIndex < 0) return null
        // 要求至少有一段静音，太短的单帧静音不当作切点
        val silenceFrames = max(1, MIN_SILENCE_MS / frameMs)
        val quiet = (bestIndex until min(energies.size, bestIndex + silenceFrames)).count {
            energies[it] <= threshold
        }
        if (quiet < silenceFrames) return null
        return (bestIndex * frameMs + frameMs / 2)
    }

    private fun frameEnergies(
        pcm: ByteArray,
        frameBytes: Int,
        info: WavInfo,
    ): DoubleArray {
        val count = (pcm.size + frameBytes - 1) / frameBytes
        val out = DoubleArray(count)
        var frame = 0
        var offset = 0
        while (offset < pcm.size) {
            val end = min(pcm.size, offset + frameBytes)
            out[frame++] = rms(pcm, offset, end, info)
            offset = end
        }
        return out
    }

    private fun rms(
        pcm: ByteArray,
        from: Int,
        to: Int,
        info: WavInfo,
    ): Double {
        if (to - from < 2) return 0.0
        var sum = 0.0
        var index = from
        var samples = 0
        while (index + 1 < to) {
            val lo = pcm[index].toInt() and 0xFF
            val hi = pcm[index + 1].toInt()
            val sample = (hi shl 8) or lo
            sum += sample.toDouble() * sample
            samples++
            index += 2 * info.channels
        }
        if (samples == 0) return 0.0
        return sqrt(sum / samples) / 32768.0
    }

    private fun percentile(values: DoubleArray, p: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sortedArray()
        val index = (p * (sorted.size - 1)).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    private data class WavInfo(
        val sampleRate: Int,
        val channels: Int,
        val bitsPerSample: Int,
    )

    private fun parse(wav: ByteArray): WavInfo? {
        if (wav.size < HEADER_BYTES) return null
        if (wav[0] != 'R'.code.toByte() || wav[1] != 'I'.code.toByte() ||
            wav[2] != 'F'.code.toByte() || wav[3] != 'F'.code.toByte()
        ) {
            return null
        }
        if (wav[8] != 'W'.code.toByte() || wav[9] != 'A'.code.toByte() ||
            wav[10] != 'V'.code.toByte() || wav[11] != 'E'.code.toByte()
        ) {
            return null
        }
        if (wav[36] != 'd'.code.toByte() || wav[37] != 'a'.code.toByte() ||
            wav[38] != 't'.code.toByte() || wav[39] != 'a'.code.toByte()
        ) {
            return null
        }
        val channels = readShort(wav, 22)
        val sampleRate = readInt(wav, 24)
        val bits = readShort(wav, 34)
        if (channels <= 0 || sampleRate <= 0 || bits != 16) return null
        return WavInfo(sampleRate, channels, bits)
    }

    private fun readInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readShort(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun patchInt(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        bytes[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}

/**
 * 分段识别 + 拼接。识别函数由调用方注入，便于单测与替换服务端。
 *
 * 失败策略：某段失败重试 [maxRetries] 次；仍失败则记下 [ChunkResult.failedIndex]，
 * 保留已成功的前半段，不把整段丢光。第一段就失败时返回空文本 + failedIndex=0。
 * 调用方可以据此提示「已识别 X 字，第 2 段失败」，而不是一句笼统的「识别失败」。
 */
class ChunkedTranscriber(
    private val maxSegmentMs: Int = 20_000,
    private val overlapMs: Int = 200,
    private val maxRetries: Int = 1,
) {
    data class ChunkResult(
        val text: String,
        val segmentCount: Int,
        val completedSegments: Int,
        val failedIndex: Int? = null,
        val lastError: Throwable? = null,
    )

    fun transcribe(
        wav: ByteArray,
        transcribe: (ByteArray) -> String,
    ): ChunkResult =
        transcribeStreaming(
            wav = wav,
            transcribe = { segment, _ -> transcribe(segment) },
            onProgress = { _, _, _ -> },
        )

    fun transcribeStreaming(
        wav: ByteArray,
        transcribe: (ByteArray, (String) -> Unit) -> String,
        onProgress: (text: String, completed: Int, total: Int) -> Unit,
    ): ChunkResult {
        val segments = WavSegmenter.split(wav, maxSegmentMs, overlapMs)
        val parts = ArrayList<String>(segments.size)
        var completedCount = 0
        var failed: Int? = null
        var lastError: Throwable? = null
        for ((index, segment) in segments.withIndex()) {
            var text: String? = null
            val segmentBuffer = StringBuilder()
            for (attempt in 0..maxRetries) {
                try {
                    segmentBuffer.setLength(0)
                    text =
                        transcribe(segment.wav) { delta ->
                            if (delta.isNotEmpty()) {
                                segmentBuffer.append(delta)
                                val preview = TranscriptMerger.merge(parts + segmentBuffer.toString())
                                onProgress(preview, index + 1, segments.size)
                            }
                        }
                    lastError = null
                    break
                } catch (error: Exception) {
                    throwIfCancellation(error)
                    lastError = error
                    // 401/403 鉴权或权限错误重试无意义，直接中止本段
                    if (error is com.osfans.trime.wanwen.net.AsrException &&
                        (error.httpStatus == 401 || error.httpStatus == 403)
                    ) {
                        break
                    }
                }
            }
            if (text == null) {
                failed = index
                break
            }
            completedCount++
            if (text.isNotBlank()) parts += text.trim()
            onProgress(TranscriptMerger.merge(parts), index + 1, segments.size)
        }
        return ChunkResult(
            text = TranscriptMerger.merge(parts),
            segmentCount = segments.size,
            completedSegments = completedCount,
            failedIndex = failed,
            lastError = lastError,
        )
    }

    private fun throwIfCancellation(error: Exception) {
        if (error is InterruptedException || error is kotlinx.coroutines.CancellationException) throw error
    }
}

/**
 * 合并分段识别结果：去掉相邻段因重叠产生的重复前缀/后缀。
 *
 * 中文没有词间空格，默认直接拼接；如果两段都是 ASCII 单词，补一个空格。
 * 不做「自动补标点」——那会把模型没说的内容写进用户输入框。
 */
object TranscriptMerger {
    fun merge(parts: List<String>): String {
        val cleaned = parts.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return ""
        if (cleaned.size == 1) return foldRepeats(cleaned[0])
        val out = StringBuilder(cleaned[0])
        for (index in 1 until cleaned.size) {
            val next = cleaned[index]
            val overlap = longestSuffixPrefix(out.toString(), next)
            val addition = if (overlap > 0) next.substring(overlap) else next
            if (addition.isEmpty()) continue
            if (needsSpace(out.lastOrNull(), addition.firstOrNull())) out.append(' ')
            out.append(addition)
        }
        return foldRepeats(out.toString())
    }

    /**
     * 折叠「整段恰好重复两遍」：`123123` → `123`、`你好你好` → `你好`、`你好。你好。` → `你好。`。
     *
     * 为什么要有它：识别服务（尤其小模型 / 短音频）会把同一句吐两遍，而**用户并没有说两遍**；
     * 这不是分段拼接造成的（分段合并走 [merge] 的重叠前缀），是单段结果本身就是两半相同。
     *
     * 收得很窄，宁可不折叠也不误删真话：
     * - 只认**整段**是两个完全相同的半边（不是「出现过两次」）；
     * - 半边至少两个字，且半边自身不是同一个字重复（`哈哈` / `哈哈哈哈` 是正常语气，不动）；
     * - 最多折 4 轮（`你好你好你好你好` → `你好`），不递归到单字。
     */
    fun foldRepeats(text: String): String {
        var value = text.trim()
        repeat(MAX_FOLD_ROUNDS) {
            if (value.length < 4 || value.length % 2 != 0) return value
            val half = value.length / 2
            val left = value.substring(0, half)
            val right = value.substring(half)
            if (left != right) return value
            if (left.toCharArray().distinct().size <= 1) return value
            value = left
        }
        return value
    }

    /** 折叠轮数的上限：防「a a a a a a a a」式输入把结果折成空 */
    private const val MAX_FOLD_ROUNDS = 4

    /** 前一段的后缀 == 后一段的前缀时，这个长度就是要去掉的重叠 */
    private fun longestSuffixPrefix(
        previous: String,
        next: String,
    ): Int {
        val max = min(previous.length, next.length).coerceAtMost(12)
        for (length in max downTo 1) {
            if (previous.regionMatches(previous.length - length, next, 0, length)) return length
        }
        return 0
    }

    private fun needsSpace(
        left: Char?,
        right: Char?,
    ): Boolean {
        if (left == null || right == null) return false
        return left.isLetterOrDigit() && left.code < 128 && right.isLetterOrDigit() && right.code < 128
    }
}
