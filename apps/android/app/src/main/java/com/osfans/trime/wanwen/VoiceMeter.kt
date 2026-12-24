/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * 语音电平（PCM RMS → 波形高度）的换算——纯函数，JVM 单测直接断言读数。
 *
 * 主人说的是「识别动画跟随音量不灵敏，很大的声音才有反应」。原因是 [PcmRecorder] 给的是
 * **原始 RMS**：正常说话大约 0.01–0.15，直接当 0..1 用就等于把整条波形压在底部 15% 里，
 * 只有喊话才能把竖条顶起来。
 *
 * 两步换算：
 * 1. **dB 感知曲线**：-55 dB → 0、-6 dB → 1，再取 0.92 次幂。正常说话落在 0.3–0.7，
 *    喊话才接近 1；不会像旧版那样 0.1 就封顶，整排竖条一样高；
 * 2. **attack / release 平滑**：涨得快（0.86，一帧到位八成六）、落得慢（0.30）。
 *    这对系数由**每一帧 PCM**推进（见 KeyboardView 的 setVoiceLevel），不再挂在
 *    900ms 的动画循环上——否则电平要等下一轮动画才动，手感慢半拍。
 */
object VoiceMeter {
    /** 下限：低于这个 dB 的帧视作静音，不再把底噪放大 */
    const val FLOOR_DB = -55f

    /** 上限：-6 dB 已经接近满幅；留下 6 dB 余量给喊话的瞬时峰值 */
    const val CEIL_DB = -6f

    /** 上升系数：50 Hz 采样下仍要一拍到位，波形跟得住辅音 */
    const val ATTACK = 0.86f

    /** 回落系数：比上一版快，但保留一点尾巴，不闪成锯齿 */
    const val RELEASE = 0.30f

    /** 「正在识别」时 28 段波形收束成细线的时长 */
    const val CONVERGE_MS = 220L

    /** 「正在识别」时高光带**单程**（左→右，或右→左）的时长 */
    const val SWEEP_PERIOD_MS = 1200L

    /** 往返一整趟：右端扫到边后原路退回，一个来回是两段单程 */
    const val SWEEP_CYCLE_MS = SWEEP_PERIOD_MS * 2

    /**
     * 原始 RMS → 0..1 的显示电平。
     *
     * 上一版用「×10 再 ^0.58」：正常说话 0.05 已经到 0.67，0.1 就封顶，
     * 于是整排竖条不是一直顶满、就是只在底部抽动——听得见大小，看不出起伏。
     * 改成 dB 映射：正常说话落在 0.3–0.7，喊话才接近 1，静音回到 0；动态范围回来了，
     * 耳语仍然看得见（-40 dB → 0.31）。
     */
    fun shape(raw: Float): Float {
        if (raw <= 1e-5f) return 0f
        val db = 20f * log10(raw.coerceIn(1e-5f, 1f))
        return ((db - FLOOR_DB) / (CEIL_DB - FLOOR_DB)).coerceIn(0f, 1f).pow(0.92f)
    }

    /**
     * 流体声波两端窗函数：`sin(πu)^2`，`u∈[0,1]` 两端为 0、中间为 1。
     * 保证波形中间鼓起、两侧自然归零消融，不出现「信号格掉尾巴」。
     */
    fun waveEnvelope(u: Float): Float {
        if (u <= 0f || u >= 1f) return 0f
        val s = sin(PI.toFloat() * u)
        return s * s
    }

    /** 弥散光晕语音的竖条数量（居中 41 根） */
    const val WAVE_BAR_COUNT = 41

    /**
     * 竖条两端 20% 平滑渐隐：0 → 1 → 0（smoothstep），边缘自然融进光晕。
     */
    fun edgeFade(u: Float): Float {
        val x = u.coerceIn(0f, 1f)
        val edge =
            when {
                x < 0.2f -> x / 0.2f
                x > 0.8f -> (1f - x) / 0.2f
                else -> 1f
            }
        return edge * edge * (3f - 2f * edge)
    }

    /**
     * 单根竖条的自然多峰形状（0..1）：宏观居中 + 多频正弦制造有机波谷，
     * 不是单调拱形；[phase] 由 60fps 相位推进，[u] 是竖条横向位置。
     */
    fun waveShape(
        u: Float,
        phase: Float,
    ): Float {
        val x = u.coerceIn(0f, 1f)
        val arch = 0.45f + 0.55f * sin(PI.toFloat() * x)
        val multi =
            0.55f +
                0.30f * sin(x * 12.6f + phase * 2.1f) +
                0.20f * sin(x * 21.5f - phase * 1.5f) +
                0.12f * sin(x * 7.5f + phase * 0.8f)
        return (0.25f + 0.75f * multi.coerceIn(0f, 1f)) * arch
    }

    /** 一帧平滑：涨用 [ATTACK]、落用 [RELEASE] */
    fun smooth(
        previous: Float,
        target: Float,
    ): Float = previous + (target - previous) * if (target > previous) ATTACK else RELEASE

    /**
     * 「正在识别」高光带的位置：0 = 带子在绿色基线左端，1 = 走到右端。
     *
     * **往返（ping-pong）**：`0 → 1 → 0` 走一个 [SWEEP_CYCLE_MS] 的三角相位，每一段再用
     * smoothstep（`3t² − 2t³`）缓入缓出——两端速度为零，带子到右端会**减速、停住、再加速
     * 退回来**，不是「走到头消失、从左边冒出来」。
     *
     * 旧实现是 `elapsed % 1200ms` 的锯齿：f 在整周期那一刻从 1 硬跳回 0，
     * 主人看到的「识别中的动画直接瞬移回开始」就是这一跳。改往返后相位本身连续，
     * 循环点（f=0 与 f=1）都落在速度为 0 的折返处，任何一帧都不会跳变。
     *
     * 纯函数，单测直接断言。
     */
    fun sweepFraction(elapsedMs: Long): Float {
        if (elapsedMs <= 0L) return 0f
        // 相位 0..2：0..1 去程，1..2 回程（2 与 0 是同一个折返点）
        val phase = (elapsedMs % SWEEP_CYCLE_MS).toFloat() / SWEEP_PERIOD_MS.toFloat()
        val t = if (phase <= 1f) phase else 2f - phase
        return t * t * (3f - 2f * t)
    }

    /**
     * 高光带在视图坐标里的左端：`fraction = 0` 贴着基线左端，`fraction = 1` 时带子的
     * **右端正好落在基线右端**（`right - bandW + bandW = right`）。
     *
     * 绘制侧（`KeyboardView.drawSweep`）把画布平移到这个位置，矩形画在局部 `0..bandW`；
     * 渐变坐标系也是 `0..bandW`，两者永远重合，于是带子在整条基线上都看得见。
     *
     * 旧版直接把矩形画在绝对 `x` 上：渐变只在画布 `0..sweepBandW` 有效，
     * 带子走到 56dp 之后整块落进 `TileMode.CLAMP` 的透明端——看起来「只前进 1/10 就停了」。
     */
    fun sweepOffset(
        left: Float,
        right: Float,
        bandW: Float,
        fraction: Float,
    ): Float {
        val travel = (right - left - bandW).coerceAtLeast(0f)
        return left + travel * fraction.coerceIn(0f, 1f)
    }
}
