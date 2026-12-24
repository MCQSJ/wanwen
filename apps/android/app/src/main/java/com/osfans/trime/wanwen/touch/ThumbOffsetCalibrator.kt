/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import kotlin.math.abs

/**
 * 拇指落点偏移的 EMA 校准（实验 P2，跟 `touch_bias` 同开关，默认关）。
 *
 * 只学**干净点按**：raw 落点相对键心的偏移，按左右手分侧（学习时以视口中线分侧）
 * 各维护一份 dx / dy 的指数滑动平均。样本不足 [minSamples] 时 [correct] 原样返回；
 * 偏移夹在 ±[maxOffsetPx]（2.5dp × density），只修「拇指系统性偏一点」，不试图把手指拉回键心。
 *
 * **中线过渡**：修正时 40%–60% 视口宽之间按右手权重线性插值，不再在中线硬切——
 * 拇指在中间区域落下时，两套偏移按比例混合，不会因为跨过一条看不见的线就跳 5dp。
 *
 * 纯 Kotlin + [Bounds]：没有 `android.graphics` / `RectF`，整条逻辑可在 JVM 上跑单测。
 */
/** 落点校准的独立存档槽：26 键与九键各自学习、互不串味。 */
enum class TouchCalibrationSlot(
    val tag: String,
) {
    LETTERS(""),
    T9("t9_"),
}

class ThumbOffsetCalibrator(
    /** 偏移上限（px）：2.5dp × density */
    private val maxOffsetPx: Float,
    /** EMA 平滑系数：0.05 = 约 20 个样本收敛 */
    private val alpha: Float = ALPHA,
    /** 冷启动样本数：不足它不参与命中 */
    private val minSamples: Int = MIN_SAMPLES,
) {
    private class Side {
        var dx: Float = 0f
        var dy: Float = 0f
        var samples: Int = 0
    }

    private val left = Side()
    private val right = Side()

    val leftSamples: Int get() = left.samples

    val rightSamples: Int get() = right.samples

    val totalSamples: Int get() = left.samples + right.samples

    /** 当前落点的 dx 偏移（px，已夹在 ±maxOffsetPx）；中线附近是左右两套偏移的插值 */
    fun offsetX(
        rawX: Float,
        viewportWidth: Float,
    ): Float {
        val w = rightWeight(rawX, viewportWidth)
        return (1f - w) * left.dx + w * right.dx
    }

    /** 当前落点的 dy 偏移（px，已夹在 ±maxOffsetPx）；中线附近是左右两套偏移的插值 */
    fun offsetY(
        rawX: Float,
        viewportWidth: Float,
    ): Float {
        val w = rightWeight(rawX, viewportWidth)
        return (1f - w) * left.dy + w * right.dy
    }

    /** 可持久化快照（由宿主按屏幕密度换算为 dp 落盘，重启无需重新冷启动） */
    data class State(
        val leftDx: Float,
        val leftDy: Float,
        val leftSamples: Int,
        val rightDx: Float,
        val rightDy: Float,
        val rightSamples: Int,
    )

    fun snapshot(): State =
        State(
            leftDx = left.dx,
            leftDy = left.dy,
            leftSamples = left.samples,
            rightDx = right.dx,
            rightDy = right.dy,
            rightSamples = right.samples,
        )

    fun restore(state: State) {
        left.dx = clamp(state.leftDx)
        left.dy = clamp(state.leftDy)
        left.samples = state.leftSamples.coerceAtLeast(0)
        right.dx = clamp(state.rightDx)
        right.dy = clamp(state.rightDy)
        right.samples = state.rightSamples.coerceAtLeast(0)
    }

    /** 场景 / 布局 / 输入框变化：两边样本与偏移全部归零 */
    fun reset() {
        left.dx = 0f
        left.dy = 0f
        left.samples = 0
        right.dx = 0f
        right.dy = 0f
        right.samples = 0
    }

    /**
     * 记录一次干净点按的落点偏移。
     *
     * `sampleDx = rawX − 键心 X`、`sampleDy = rawY − 键心 Y`；离键心太远的**脏样本**直接丢弃
     * （见 [CLEAN_SAMPLE_FRACTION]）。左右手各学各的：左手拇指的系统性偏移与右手不同号。
     * 学习仍按视口中线分侧（中线混合只作用于修正），样本不会被同时记到两套 EMA 里。
     */
    fun record(
        rawX: Float,
        rawY: Float,
        key: Bounds,
        viewportWidth: Float,
    ) {
        val sampleDx = rawX - (key.left + key.width / 2f)
        val sampleDy = rawY - (key.top + key.height / 2f)
        // 用半宽 / 半高比较：偏移超过半宽的 60%（≈键宽 30%）就不是「按在键心附近」的样本
        if (abs(sampleDx) > key.width / 2f * CLEAN_SAMPLE_FRACTION) return
        if (abs(sampleDy) > key.height / 2f * CLEAN_SAMPLE_FRACTION) return

        val side = sideFor(rawX, viewportWidth)
        side.dx = clamp((1f - alpha) * side.dx + alpha * sampleDx)
        side.dy = clamp((1f - alpha) * side.dy + alpha * sampleDy)
        side.samples++
    }

    /**
     * 按已学偏移修正落点：样本足够时把 `raw − offset` 写进 [out] 并返回 `true`；
     * 冷启动 / 还没样本时原样写回并返回 `false`（调用方据此保持旧行为）。
     *
     * 中线附近样本数也按同一权重折算：左边学满 8 个、右边 0 个时，50% 处只有 4 个有效样本，
     * 仍按冷启动处理——宁可少修，不拿半套数据把落点往中间拽。
     */
    fun correct(
        rawX: Float,
        rawY: Float,
        viewportWidth: Float,
        out: FloatArray,
    ): Boolean {
        require(out.size >= 2) { "out must hold at least x/y" }
        val w = rightWeight(rawX, viewportWidth)
        val samples = (1f - w) * left.samples + w * right.samples
        if (samples < minSamples.toFloat()) {
            out[0] = rawX
            out[1] = rawY
            return false
        }
        out[0] = rawX - clamp((1f - w) * left.dx + w * right.dx)
        out[1] = rawY - clamp((1f - w) * left.dy + w * right.dy)
        return true
    }

    /**
     * 右手权重：视口 40% 以左恒 0（纯左手），60% 以右恒 1（纯右手），中间线性插值。
     */
    private fun rightWeight(
        rawX: Float,
        viewportWidth: Float,
    ): Float {
        if (viewportWidth <= 0f) return 0f
        val t = (rawX / viewportWidth - BLEND_START) / (BLEND_END - BLEND_START)
        return t.coerceIn(0f, 1f)
    }

    private fun sideFor(
        rawX: Float,
        viewportWidth: Float,
    ): Side = if (viewportWidth > 0f && rawX >= viewportWidth / 2f) right else left

    private fun clamp(value: Float): Float = value.coerceIn(-maxOffsetPx, maxOffsetPx)

    companion object {
        const val ALPHA = 0.05f
        const val MIN_SAMPLES = 8

        /** 干净样本上限：半宽的 60%（≈键宽 30%） */
        const val CLEAN_SAMPLE_FRACTION = 0.6f

        /** 中线过渡区：视口宽的 40%–60%（右手权重从 0 线性升到 1） */
        const val BLEND_START = 0.4f
        const val BLEND_END = 0.6f
    }
}
