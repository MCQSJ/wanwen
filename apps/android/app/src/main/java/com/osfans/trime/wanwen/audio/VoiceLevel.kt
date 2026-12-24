/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 一帧 16-bit 小端 PCM 的显示电平（**纯算术**，JVM 单测直接断言）。
 *
 * 主人反馈「长按空格出现动画，里面的峰动画是满的，明明没有声音」。根因在采集侧的直流偏置：
 * 很多设备的 `VOICE_RECOGNITION` 源会把整段波形抬离 0（DC offset 几十到几百 LSB 很常见），
 * 而旧实现对**原始 sample** 直接求 RMS/峰值——静音时那串常量本身就是一份「能量」，
 * 几百 LSB 就有 -40 dB 左右，过完感知曲线整排竖条顶满。这不是动画假，是电平输入脏。
 *
 * 三步：
 * 1. **去直流**：先求这一帧的均值，再用 `sample − mean` 求 RMS / 峰值。常量 DC 减完就是 0，
 *    而人声（基频 80 Hz 起）在 20 ms 窗内的均值≈0，减掉它不改变波形形状；
 * 2. **静音门限**：去直流后**持续能量与瞬时峰双双**落在门限下，才判静音返回 0。
 *    用「双低」而不是「任一低」：一个只有瞬时峰的齿音不该被当成底噪抹掉；
 * 3. **RMS + 峰值混合**（1 : 0.22）：RMS 给持续音量，峰值给辅音的起音——20 ms 的爆破音
 *    会被 RMS 平均掉，波形看起来「说话也不动」。
 *
 * 输出的仍是**真实 PCM 口径**（0..1 的归一化振幅），感知曲线在 [VoiceMeter.shape] 里做；
 * 这里不造正弦、不做假动画。
 */
internal object VoiceLevel {
    /** 16-bit 有符号 PCM 的正半轴：把 sample 归一化到 0..1 的除数 */
    private const val FULL_SCALE = 32768.0

    /** 静音门限（去直流后的 RMS）：约 -50 dB，低于它的持续能量当作底噪 */
    const val SILENCE_RMS = 0.003f

    /** 静音门限（去直流后的峰值）：约 -34 dB，连一个瞬时峰都够不上才算真静音 */
    const val SILENCE_PEAK = 0.02f

    /** 峰值在混合里的权重：给起音一点分量，但不让单个尖峰冒充整句音量 */
    const val PEAK_WEIGHT = 0.22f

    /**
     * @param buffer 16-bit 小端 PCM
     * @param length 本帧有效字节数（奇数末尾那一个字节忽略）
     * @return 0..1 的显示电平；判为静音时为 0
     */
    fun of(
        buffer: ByteArray,
        length: Int,
    ): Float {
        val safeLength = length.coerceAtMost(buffer.size)
        if (safeLength < 2) return 0f
        val samples = safeLength / 2

        // 第一遍：这一帧的直流分量（用 Long 累加，长帧也不会溢出）
        var sum = 0L
        var i = 0
        while (i + 1 < safeLength) {
            sum += sampleAt(buffer, i)
            i += 2
        }
        val mean = sum.toDouble() / samples

        // 第二遍：减掉直流再算平方和与峰值
        var squares = 0.0
        var peak = 0.0
        i = 0
        while (i + 1 < safeLength) {
            val v = sampleAt(buffer, i) - mean
            squares += v * v
            if (abs(v) > peak) peak = abs(v)
            i += 2
        }
        val rms = (sqrt(squares / samples) / FULL_SCALE).toFloat()
        val peakLevel = (peak / FULL_SCALE).toFloat()

        // 双低才算静音：只有「没有持续能量」且「没有瞬时峰」时，才当作没声音
        if (rms < SILENCE_RMS && peakLevel < SILENCE_PEAK) return 0f
        return max(rms, peakLevel * PEAK_WEIGHT).coerceIn(0f, 1f)
    }

    /** 读第 i 个字节起的一个有符号 16-bit 小端样本 */
    private fun sampleAt(
        buffer: ByteArray,
        i: Int,
    ): Int {
        val lo = buffer[i].toInt() and 0xFF
        val hi = buffer[i + 1].toInt() // 有符号：高字节自带符号位
        return (hi shl 8) or lo
    }
}
