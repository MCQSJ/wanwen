/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import timber.log.Timber
import java.io.ByteArrayOutputStream

/** 采样率：语音识别的标准输入 */
internal const val VOICE_SAMPLE_RATE = 16000

/** 声道数：单声道（识别模型只吃单声道） */
internal const val VOICE_CHANNELS = 1

/** 位深：16 bit 线性 PCM */
internal const val VOICE_BITS_PER_SAMPLE = 16

/**
 * 给 PCM 套一层 44 字节的 RIFF/WAVE 头。
 *
 * PCM 只有裸采样，识别接口要的是能自描述的 WAV；头里除 `data` 长度外都是常量，
 * 所以不做流式写入，一次性拼出来（60 秒 16 kHz 单声道约 1.9 MB，内存扛得住）。
 */
object WavWriter {
    /** `RIFF` + `fmt ` + `data` 三段固定头长度 */
    const val HEADER_BYTES = 44

    fun wav(pcm: ByteArray): ByteArray {
        val out = ByteArray(pcm.size + HEADER_BYTES)
        val byteRate = VOICE_SAMPLE_RATE * VOICE_CHANNELS * VOICE_BITS_PER_SAMPLE / 8

        ascii(out, 0, "RIFF")
        intLe(out, 4, pcm.size + HEADER_BYTES - 8) // RIFF 块长度 = 文件长 - 8
        ascii(out, 8, "WAVE")
        ascii(out, 12, "fmt ")
        intLe(out, 16, 16) // fmt 块长度：PCM 固定 16
        shortLe(out, 20, 1) // 编码：1 = PCM
        shortLe(out, 22, VOICE_CHANNELS)
        intLe(out, 24, VOICE_SAMPLE_RATE)
        intLe(out, 28, byteRate)
        shortLe(out, 32, VOICE_CHANNELS * VOICE_BITS_PER_SAMPLE / 8) // 块对齐
        shortLe(out, 34, VOICE_BITS_PER_SAMPLE)
        ascii(out, 36, "data")
        intLe(out, 40, pcm.size)
        pcm.copyInto(out, HEADER_BYTES)
        return out
    }

    private fun ascii(
        out: ByteArray,
        offset: Int,
        text: String,
    ) {
        for (i in text.indices) out[offset + i] = text[i].code.toByte()
    }

    /** WAV 的整数一律小端 */
    private fun intLe(
        out: ByteArray,
        offset: Int,
        value: Int,
    ) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun shortLe(
        out: ByteArray,
        offset: Int,
        value: Int,
    ) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }
}

/**
 * 短语音的可判定口径（**纯算术**，JVM 单测直接断言）。
 *
 * 三条都由实测反馈定的：
 * 1. 最短 **200ms**：旧值 300ms 会把「说得快、时间短」的正常一句直接判成「太短，没听清」；
 *    200ms 已覆盖汉语最短的完整单字（含起音），再低就只剩噪声了。
 * 2. 短音频**尾部补 150ms 静音**：VAD / 流式解码要看到「话结束了」才收尾；用户不会在
 *    句尾拖一条静音，短句尤其容易被判成「没说完」。只补静音，不动用户声音。
 * 3. 补静音只对 **< 1500ms** 的短音频做：长句尾部本来就有自然停顿，再补只是浪费。
 */
internal object VoiceAudioPolicy {
    /** 最短有效语音（ms）：低于它才判「太短」 */
    const val MIN_SPEECH_MS = 200

    /** 短音频尾部补的静音（ms）：120–200 之间取中 */
    const val TAIL_SILENCE_MS = 150

    /** 只有短于这个时长才补静音（ms） */
    const val TAIL_SILENCE_BELOW_MS = 1500

    private const val BYTES_PER_MS = VOICE_SAMPLE_RATE * VOICE_CHANNELS * (VOICE_BITS_PER_SAMPLE / 8) / 1000

    /** 最短有效语音对应的 PCM 字节数 */
    fun minBytes(minMs: Int = MIN_SPEECH_MS): Int = BYTES_PER_MS * minMs

    /** PCM 时长（ms） */
    fun durationMs(pcmBytes: Int): Int = pcmBytes / BYTES_PER_MS

    /** 这段 PCM 够不够长（够长才上传） */
    fun isLongEnough(pcmBytes: Int): Boolean = pcmBytes >= minBytes()

    /** 短音频要补静音吗 */
    fun needsTailSilence(pcmBytes: Int): Boolean = durationMs(pcmBytes) < TAIL_SILENCE_BELOW_MS

    /** 在 PCM 末尾补一段全零静音 */
    fun padWithSilence(
        pcm: ByteArray,
        silenceMs: Int = TAIL_SILENCE_MS,
    ): ByteArray {
        val silence = ByteArray(BYTES_PER_MS * silenceMs)
        val out = ByteArray(pcm.size + silence.size)
        pcm.copyInto(out)
        silence.copyInto(out, pcm.size)
        return out
    }
}

/**
 * V3：起录的结构化结果——不再用 Boolean 吞掉原因。
 *
 * - [Ok]：AudioRecord 已进入 RECORDING；
 * - [NoPermission]：没有 RECORD_AUDIO；
 * - [MicUnavailable]：无麦克风 / 被占用 / 初始化失败（附简要原因）；
 * - [StartException]：`startRecording()` 抛异常或启动后状态不对（带异常类型）。
 */
sealed interface PcmStartResult {
    val failureMessage: String?

    data object Ok : PcmStartResult {
        override val failureMessage: String? = null
    }

    data object NoPermission : PcmStartResult {
        override val failureMessage: String = "麦克风未授权：请到 万文 App → 配置 → 语音 授权麦克风"
    }

    data class MicUnavailable(
        val reason: String,
    ) : PcmStartResult {
        override val failureMessage: String
            get() = if (reason.isBlank()) "麦克风被占用或初始化失败" else "麦克风被占用或初始化失败：$reason"
    }

    data class StartException(
        val type: String,
    ) : PcmStartResult {
        override val failureMessage: String
            get() = "AudioRecord 启动异常：$type"
    }
}

/**
 * 按住说话用的录音器：16 kHz / 单声道 / 16 bit PCM，收工后直接给一段 WAV。
 *
 * 三条纪律：
 * 1. **权限不在这里要**——授权入口在设置页，服务层调用前先查；没权限时 `start()` 返回 false 不崩。
 * 2. **不写文件**——音频只在内存里活这一次，识别完就丢；失败也不留残渣。
 * 3. **最长 180 秒**——读线程自己按 deadline 收工；超长语音由 [ChunkedTranscriber] 分段上传，
 *    内存里只保留一整段 PCM（180 秒约 5.8 MB），不再无限增长。
 *
 * 电平回调按 20 ms 一片推进（50 Hz），波形跟手；录音本身仍连续写入内存。
 */
class PcmRecorder(
    context: Context,
    /** 每 ~100ms 的 RMS 振幅（0..1），只给界面画真实波形；不落盘、不参与识别 */
    private val onLevel: ((Float) -> Unit)? = null,
) {
    private val appContext = context.applicationContext

    /** PCM 缓冲；读线程写、主线程取，读写都过 [pcmLock] 这把锁；结束后替换释放大缓冲 */
    private val pcmLock = Any()
    private var pcm = ByteArrayOutputStream(INITIAL_PCM_CAPACITY)

    /** start/stop/cancel 生命周期互斥锁 */
    private val stateLock = Any()
    private var record: AudioRecord? = null
    private var reader: Thread? = null

    @Volatile
    private var running = false

    /**
     * 起录（V3：结构化结果，调用方拿到准确原因再展示）。
     */
    @SuppressLint("MissingPermission")
    fun start(): PcmStartResult =
        synchronized(stateLock) {
            if (running || record != null) return PcmStartResult.MicUnavailable("录音已在运行")
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                return PcmStartResult.NoPermission
            }
            if (!appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) {
                return PcmStartResult.MicUnavailable("未检测到麦克风")
            }
            val minBuffer =
                runCatching {
                    AudioRecord.getMinBufferSize(
                        VOICE_SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                }.onFailure { Timber.w(it, "voice minBuffer failed") }
                    .getOrDefault(0)
            if (minBuffer <= 0) return PcmStartResult.MicUnavailable("音频缓冲初始化失败")
            // 缓冲开两倍：一次 read 覆盖更长时间，UI 线程抢不到 CPU 时也不至于断帧
            val bufferSize = minBuffer * 2
            val recorder =
                open(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferSize)
                    ?: open(MediaRecorder.AudioSource.MIC, bufferSize)
                    ?: return PcmStartResult.MicUnavailable("AudioRecord 初始化失败或被占用")
            val startError = runCatching { recorder.startRecording() }.exceptionOrNull()
            if (startError != null) {
                Timber.w(startError, "voice startRecording failed")
                release(recorder)
                return PcmStartResult.StartException(startError.javaClass.simpleName)
            }
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                release(recorder)
                return PcmStartResult.StartException("IllegalStateException: state=${recorder.recordingState}")
            }
            record = recorder
            synchronized(pcmLock) { pcm = ByteArrayOutputStream(INITIAL_PCM_CAPACITY) }
            running = true
            // 20 ms 一片：波形 50 Hz 更新，辅音和音量突变不会等 100 ms 才被看见。
            val chunk = ByteArray(maxOf(320, VOICE_SAMPLE_RATE / 50 * 2))
            val thread = Thread({ readLoop(recorder, chunk) }, "wanwen-voice").apply { isDaemon = true }
            reader = thread
            thread.start()
            PcmStartResult.Ok
        }

    fun stop(): ByteArray? =
        synchronized(stateLock) {
            val recorder = record ?: return null
            finishLocked(recorder)
            val bytes =
                synchronized(pcmLock) {
                    val out = pcm.toByteArray()
                    // 取出后释放大数组，避免 5.8 MB 缓冲长期滞留 IME 堆
                    pcm = ByteArrayOutputStream(INITIAL_PCM_CAPACITY)
                    out
                }
            if (!VoiceAudioPolicy.isLongEnough(bytes.size)) return null
            val audio = if (VoiceAudioPolicy.needsTailSilence(bytes.size)) VoiceAudioPolicy.padWithSilence(bytes) else bytes
            WavWriter.wav(audio)
        }

    /** 取消：停、丢掉这段话、释放；不发请求 */
    fun cancel() {
        synchronized(stateLock) {
            val recorder = record ?: return
            finishLocked(recorder)
            synchronized(pcmLock) { pcm = ByteArrayOutputStream(INITIAL_PCM_CAPACITY) }
        }
    }

    /**
     * 收工顺序：**先让读线程退出并排空最后一片缓冲，再由读线程或本线程单方释放**，
     * 杜绝 `read()` 与 `release()` 并发触碰原生音频层。
     */
    private fun finishLocked(recorder: AudioRecord) {
        running = false
        // 先停硬件打断阻塞中的 AudioRecord.read()，再 join；旧顺序会白等满 600ms 才 stop
        runCatching {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        }.onFailure { Timber.w(it, "voice stop failed") }
        val thread = reader
        if (thread != null) {
            joinQuietly(thread)
            if (thread.isAlive) {
                joinQuietly(thread)
            }
        }
        reader = null
        record = null
        // 只有确认读线程已经退出才在此处释放；若读线程异常卡住，交由其 finally 释放避免 JNI 并发崩溃
        if (thread == null || !thread.isAlive) {
            stopAndRelease(recorder)
        }
    }

    private fun joinQuietly(thread: Thread) {
        try {
            thread.join(JOIN_TIMEOUT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun stopAndRelease(recorder: AudioRecord) {
        runCatching {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        }.onFailure { Timber.w(it, "voice stop failed") }
        release(recorder)
    }

    private fun readLoop(
        recorder: AudioRecord,
        chunk: ByteArray,
    ) {
        val deadline = SystemClock.uptimeMillis() + MAX_RECORD_MS
        var levelFrames = 0
        try {
            while (running && SystemClock.uptimeMillis() < deadline) {
                val read = recorder.read(chunk, 0, chunk.size)
                if (read > 0) {
                    synchronized(pcmLock) { pcm.write(chunk, 0, read) }
                    levelFrames++
                    if (levelFrames > LEVEL_WARMUP_FRAMES) onLevel?.invoke(level(chunk, read))
                } else if (read < 0) {
                    Timber.w("voice read error %d", read)
                    break
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "voice read failed")
        } finally {
            val autoEnded = running
            running = false
            drainTail(recorder, chunk)
            // 超时 180 秒或读错自行退出，或 finishLocked 因 join 超时放弃释放：由本线程兜底停录并释放
            val shouldRelease =
                synchronized(stateLock) {
                    if (record === recorder) {
                        if (autoEnded) {
                            record = null
                            reader = null
                            true
                        } else {
                            false
                        }
                    } else {
                        // finishLocked 已经放弃 record 且本线程刚刚退出：补释放
                        true
                    }
                }
            if (shouldRelease) stopAndRelease(recorder)
        }
    }

    private fun drainTail(
        recorder: AudioRecord,
        chunk: ByteArray,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val deadline = SystemClock.uptimeMillis() + TAIL_DRAIN_MS
        try {
            while (SystemClock.uptimeMillis() < deadline) {
                val read = recorder.read(chunk, 0, chunk.size, AudioRecord.READ_NON_BLOCKING)
                if (read <= 0) break
                synchronized(pcmLock) { pcm.write(chunk, 0, read) }
            }
        } catch (e: Exception) {
            Timber.w(e, "voice drain failed")
        }
    }

    /**
     * 16-bit little-endian PCM 的显示电平，归一化到 0..1。
     *
     * 算法全在 [VoiceLevel]（纯算术、可单测）：**先去直流**再算 RMS / 峰值，再过一道很低的
     * 静音门限。旧实现直接对原始 sample 求 RMS，设备有直流偏置时静音也是满格波形——
     * 主人看到的「明明没有声音，峰动画是满的」就是它。这里只转发，不放算术。
     */
    private fun level(
        buffer: ByteArray,
        length: Int,
    ): Float = VoiceLevel.of(buffer, length)

    private fun open(
        source: Int,
        bufferSize: Int,
    ): AudioRecord? {
        val recorder =
            runCatching {
                AudioRecord(
                    source,
                    VOICE_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize,
                )
            }.getOrNull() ?: return null
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            release(recorder)
            return null
        }
        return recorder
    }

    private fun release(recorder: AudioRecord) {
        runCatching { recorder.release() }
    }

    private companion object {
        /** 起始 PCM 缓冲容量（2 秒，避免空闲/结束时占用数 MB） */
        const val INITIAL_PCM_CAPACITY = VOICE_SAMPLE_RATE * 2 * 2

        /** 最长录一段（ms）：读线程到这个点自己收工 */
        const val MAX_RECORD_MS = 180_000L

        /** 等读线程退出的上限（ms）：一片约 20 ms，600 够 */
        const val JOIN_TIMEOUT_MS = 600L

        /** 退出前排空设备缓冲的上限（ms）：只取「已经采到的」那一片 */
        const val TAIL_DRAIN_MS = 160L

        /** 前 4 个 20ms buffer（80ms）只写 PCM、不上报波形，避开 AudioRecord 启动瞬态 */
        const val LEVEL_WARMUP_FRAMES = 4
    }
}
