/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import com.osfans.trime.wanwen.WanwenSpec

/** 触控求解上下文：中文 / 英文打字态、九键组合态与九键偏置。默认值保持 alpha71 行为。 */
data class HitContext(
    /** 打字态 = 有组合串或距上次字母键 < 250ms（由宿主 / 跟踪器传入并处理 300ms 停顿） */
    val typingActive: Boolean = false,
    val asciiMode: Boolean = false,
    /** 当前英文词前缀长度：英文态只在词中（≥1）收 Shift 热区 */
    val englishWordLen: Int = 0,
    val t9Mode: Boolean = false,
    val t9Composing: Boolean = false,
    /** 九键 2–9 的 dp 偏置（px 由手势层提供），按数字下标访问 */
    val t9DigitBiasPx: FloatArray = NO_DIGIT_BIAS,
) {
    companion object {
        val NO_DIGIT_BIAS: FloatArray = FloatArray(10)
    }
}

/** 一次命中的完整读数：主键 + 亚军（仅候选键高斯竞争的亚军）+ 分差 + 是否落在主键硬内核 */
data class HitResolution(
    val primary: TouchKey?,
    val runnerUp: TouchKey? = null,
    /** 亚军高斯分 − 主键高斯分；无亚军为 +Infinity。越小两键越接近 */
    val scoreGap: Float = Float.POSITIVE_INFINITY,
    /** 主键是否直接来自 hard core（4.5dp 键心硬保护）：true 时禁止采集落点亚军 */
    val primaryInCore: Boolean = false,
)

/**
 * 动态偏置（实验）的**纯几何**命中层：只有浮点运算，不 import 任何 `android.*`。
 *
 * 打分口径（B 路线：中心高斯 + 拼音先验），命中顺序固定：
 * 1. **内核**：`visible` 内缩 [coreInsetPx] 得到的矩形。点落在任一内核里 → 直接返回该键，
 *    偏置一像素都不参与。这是「键心按下去永远出这个键」的硬保证，也是偏置再大也不能
 *    把字偷走的边界。
 * 2. **非字母键的键帽**：数字 / 空格 / 功能键的 `visible` 直接归它们——偏置只服务字母，
 *    不允许把空格或功能键抢走。
 * 3. **字母键**：候选池是**全部字母键**（不按半键距裁切），按椭圆高斯打分
 *    `z = ((x−cx)/σx)² + ((y−cy)/σy)²`，再减去先验 `weight × biasPx`，取最小；
 *    严格小于，同分时先出现的键胜（与关闭时的「先到先得」一致）。
 *
 * alpha72 商用触控升级在以上骨架里加了「按角色收边」：
 * - 打字态 Shift / 退格 / 空格 / 底排模式键沿靠字母区的一侧隐形内缩；
 * - 九键组合态右列退格 / 重输左沿 4dp 防火墙，重输只认中心 70% 核心；
 * - 九键 2–9 作为可偏置候选参与同一套高斯竞争；
 * 内缩带里跳过非字母保护，直接交给候选高斯竞争救回邻近字母 / 数字。
 */
class DynamicHitResolver(
    /** 内核内缩（px） */
    private val coreInsetPx: Float,
    /** 横向高斯带宽（px） */
    private val sigmaXPx: Float,
    /** 纵向高斯带宽（px） */
    private val sigmaYPx: Float,
    /** 先验权重：`score = z − weight × biasPx`（1/px；调用方按 density 折算，使结果与屏幕密度无关） */
    private val priorWeight: Float,
    /** 正偏置上限（px，≥ 0） */
    private val posLimitPx: Float,
    /** 负偏置下限（px，≤ 0） */
    private val negLimitPx: Float,
    private val functionShiftInsetPx: Float = WanwenSpec.TOUCH_FUNCTION_SHIFT_INSET_DP,
    private val functionBackspaceInsetPx: Float = WanwenSpec.TOUCH_FUNCTION_BACKSPACE_INSET_DP,
    private val functionSpaceInsetPx: Float = WanwenSpec.TOUCH_FUNCTION_SPACE_INSET_DP,
    private val functionModeInsetPx: Float = WanwenSpec.TOUCH_FUNCTION_MODE_INSET_DP,
    private val startShiftInsetPx: Float = WanwenSpec.TOUCH_START_SHIFT_INSET_DP,
    private val startSpaceInsetPx: Float = WanwenSpec.TOUCH_START_SPACE_INSET_DP,
    private val startModeInsetPx: Float = WanwenSpec.TOUCH_START_MODE_INSET_DP,
    private val t9RightFirewallPx: Float = WanwenSpec.TOUCH_T9_RIGHT_FIREWALL_DP,
    private val t9ClearCoreRatio: Float = WanwenSpec.TOUCH_T9_CLEAR_CORE_RATIO,
    private val t9BiasLimitPx: Float = WanwenSpec.TOUCH_BIAS_T9_DP,
) {
    init {
        require(sigmaXPx > 0f && sigmaYPx > 0f) { "sigma must be positive" }
    }

    /** 某个键的限幅后偏置（px）：非字母键恒 0，数组越界也按 0 处理 */
    fun biasPx(
        letterIndex: Int,
        letterBiasPx: FloatArray,
    ): Float {
        if (letterIndex < 0 || letterIndex >= letterBiasPx.size) return 0f
        return letterBiasPx[letterIndex].coerceIn(negLimitPx, posLimitPx)
    }

    private fun digitBiasPx(
        digit: Int,
        digitBiasPx: FloatArray,
    ): Float {
        if (digit !in 2..9 || digit >= digitBiasPx.size) return 0f
        return digitBiasPx[digit].coerceIn(-t9BiasLimitPx, t9BiasLimitPx)
    }

    /**
     * 命中：内核 → 非字母键帽 → 字母键高斯竞争。
     *
     * @param letterBiasPx 26 个字母的偏置（px，dp × density）；只读，不修改
     */
    internal fun resolve(
        x: Float,
        y: Float,
        areas: List<HitArea>,
        letterBiasPx: FloatArray,
        sigmaXOverride: Float = sigmaXPx,
        sigmaYOverride: Float = sigmaYPx,
        coreInsetOverride: Float = coreInsetPx,
        context: HitContext = HitContext(),
    ): TouchKey? =
        resolveWithRunnerUp(
            x = x,
            y = y,
            areas = areas,
            letterBiasPx = letterBiasPx,
            sigmaXOverride = sigmaXOverride,
            sigmaYOverride = sigmaYOverride,
            coreInsetOverride = coreInsetOverride,
            context = context,
        ).primary

    /**
     * 与 [resolve] 完全同口径的命中，同时返回亚军键与高斯分差（alpha75 落点坐标级联合纠错）。
     *
     * 主键选择逐行保持 [resolve] 的行为不变（L1 误杀/误纠率不受影响）；只是在候选键高斯
     * 竞争那一步多记一个「次优键 + 次优分 − 最优分」。落点落在任一键 hard core 时
     * [HitResolution.primaryInCore] = true，调用方据此禁止采集亚军。
     */
    internal fun resolveWithRunnerUp(
        x: Float,
        y: Float,
        areas: List<HitArea>,
        letterBiasPx: FloatArray,
        sigmaXOverride: Float = sigmaXPx,
        sigmaYOverride: Float = sigmaYPx,
        coreInsetOverride: Float = coreInsetPx,
        context: HitContext = HitContext(),
    ): HitResolution {
        val sx = if (sigmaXOverride > 0f) sigmaXOverride else sigmaXPx
        val sy = if (sigmaYOverride > 0f) sigmaYOverride else sigmaYPx
        val core = coreInsetOverride.coerceAtLeast(0f)

        fun isCandidate(area: HitArea): Boolean =
            area.key.letterIndex >= 0 || (context.t9Mode && area.key.role == TouchRole.T9_DIGIT)

        // 1. 内核：绝对优先（九键重输走自己的中心 70% 核心，不套通用内核）
        for (area in areas) {
            val key = area.key
            if (context.t9Mode && key.role == TouchRole.T9_CLEAR) continue
            if (inCore(effectiveVisible(area, context), x, y, core)) {
                return HitResolution(primary = key, primaryInCore = true)
            }
        }
        // 2. 非候选键的键帽：直接保护，偏置抢不走空格 / 功能键（按角色收边后的 effective 区）
        for (area in areas) {
            if (isCandidate(area)) continue
            val key = area.key
            if (context.t9Mode && key.role == TouchRole.T9_CLEAR) {
                if (inT9ClearCore(area.visible, x, y, t9ClearCoreRatio)) return HitResolution(primary = key)
                continue
            }
            if (effectiveVisible(area, context).contains(x, y)) return HitResolution(primary = key)
        }
        // 2.5 非候选键外扩缝隙保护：落点不在任何候选键帽内时，按「收边后的命中区」判给更近的非候选键。
        var inCandidateVisible = false
        var minCandidateDistSq = Float.MAX_VALUE
        for (area in areas) {
            if (!isCandidate(area)) continue
            if (area.visible.contains(x, y)) {
                inCandidateVisible = true
                break
            }
            val d = area.distanceSquared(x, y)
            if (d < minCandidateDistSq) minCandidateDistSq = d
        }
        if (!inCandidateVisible) {
            var bestNonCandidate: HitArea? = null
            var bestNonCandidateDistSq = minCandidateDistSq
            for (area in areas) {
                if (isCandidate(area)) continue
                val key = area.key
                if (context.t9Mode && key.role == TouchRole.T9_CLEAR) continue
                val hit = effectiveHit(area, effectiveVisible(area, context))
                if (!hit.contains(x, y)) continue
                val d = area.distanceSquared(x, y)
                if (d < bestNonCandidateDistSq) {
                    bestNonCandidateDistSq = d
                    bestNonCandidate = area
                }
            }
            if (bestNonCandidate != null) return HitResolution(primary = bestNonCandidate.key)
        }
        // 3. 候选键（字母，九键态含 2–9）：中心高斯 + 偏置先验，取最小
        return resolveRunnerUpOnly(
            x = x,
            y = y,
            areas = areas,
            letterBiasPx = letterBiasPx,
            sigmaXOverride = sx,
            sigmaYOverride = sy,
            context = context,
        )
    }

    /**
     * 跳过 hardCore 与非候选保护，直接按椭圆高斯竞争求主键 / 亚军与分差
     * （专供落点亚军连续权重采样，使轻微跨缝落点也能向语言模型提供备胎边）。
     */
    internal fun resolveRunnerUpOnly(
        x: Float,
        y: Float,
        areas: List<HitArea>,
        letterBiasPx: FloatArray,
        sigmaXOverride: Float = sigmaXPx,
        sigmaYOverride: Float = sigmaYPx,
        context: HitContext = HitContext(),
    ): HitResolution {
        val sx = if (sigmaXOverride > 0f) sigmaXOverride else sigmaXPx
        val sy = if (sigmaYOverride > 0f) sigmaYOverride else sigmaYPx
        fun isCandidate(area: HitArea): Boolean =
            area.key.letterIndex >= 0 || (context.t9Mode && area.key.role == TouchRole.T9_DIGIT)

        var best: HitArea? = null
        var bestScore = Float.MAX_VALUE
        var second: HitArea? = null
        var secondScore = Float.MAX_VALUE
        for (area in areas) {
            if (!isCandidate(area)) continue
            val key = area.key
            if (area.visible.width <= 0f || area.visible.height <= 0f) continue
            val cx = area.visible.left + area.visible.width / 2f
            val cy = area.visible.top + area.visible.height / 2f
            val dx = (x - cx) / sx
            val dy = (y - cy) / sy
            val bias =
                if (key.letterIndex >= 0) {
                    biasPx(key.letterIndex, letterBiasPx)
                } else {
                    digitBiasPx(key.t9Digit, context.t9DigitBiasPx)
                }
            val score = dx * dx + dy * dy - priorWeight * bias
            if (score < bestScore) {
                if (best != null && best.key.id != key.id) {
                    second = best
                    secondScore = bestScore
                }
                bestScore = score
                best = area
            } else if (score < secondScore && best?.key?.id != key.id) {
                second = area
                secondScore = score
            }
        }
        val gap =
            if (best != null && second != null) {
                (secondScore - bestScore).coerceAtLeast(0f)
            } else {
                Float.POSITIVE_INFINITY
            }
        return HitResolution(
            primary = best?.key,
            runnerUp = second?.key,
            scoreGap = gap,
            primaryInCore = false,
        )
    }

    /** 按角色对键帽做的隐形内缩；非打字态 / 不适用角色时原样返回 visible。 */
    private fun effectiveVisible(
        area: HitArea,
        context: HitContext,
    ): Bounds {
        val v = area.visible
        if (v.width <= 0f || v.height <= 0f) return v
        var left = v.left
        var top = v.top
        var right = v.right
        var bottom = v.bottom
        when (area.key.role) {
            TouchRole.SHIFT -> {
                if (!context.t9Mode) {
                    val inset =
                        when {
                            // 中文：起手首字母也常驻轻度内缩（4dp），打字活跃升到 5dp
                            !context.asciiMode -> if (context.typingActive) functionShiftInsetPx else startShiftInsetPx
                            // 英文：只在词中（≥1）收 Shift，起手切大写不内缩
                            context.typingActive && context.englishWordLen >= 1 -> functionShiftInsetPx
                            else -> 0f
                        }
                    if (inset > 0f) {
                        right -= inset
                        top += inset
                    }
                }
            }
            TouchRole.BACKSPACE -> {
                if (context.typingActive && !context.t9Mode) left += functionBackspaceInsetPx
            }
            TouchRole.SPACE -> {
                if (!context.t9Mode) {
                    val inset =
                        when {
                            context.typingActive -> functionSpaceInsetPx
                            !context.asciiMode -> startSpaceInsetPx
                            else -> 0f
                        }
                    if (inset > 0f) top += inset
                }
            }
            TouchRole.BOTTOM_MODE -> {
                if (!context.t9Mode) {
                    val inset =
                        when {
                            context.typingActive -> functionModeInsetPx
                            !context.asciiMode -> startModeInsetPx
                            else -> 0f
                        }
                    if (inset > 0f) top += inset
                }
            }
            TouchRole.T9_BACK, TouchRole.T9_CLEAR -> {
                if (context.t9Mode && context.t9Composing) left += t9RightFirewallPx
            }
            TouchRole.LETTER, TouchRole.T9_DIGIT, TouchRole.OTHER -> Unit
        }
        if (right <= left || bottom <= top) return Bounds(left, top, left, top)
        return Bounds(left, top, right, bottom)
    }

    /**
     * 非候选键的收边命中区：被内缩的一侧同时取消外扩（例如打字态空格上沿的缝隙不再归空格），
     * 未内缩的侧保持原来的键距外扩。
     */
    private fun effectiveHit(
        area: HitArea,
        effectiveVisible: Bounds,
    ): Bounds {
        val hit = area.hit
        val v = area.visible
        var left = hit.left
        var top = hit.top
        var right = hit.right
        var bottom = hit.bottom
        if (effectiveVisible.left > v.left) left = effectiveVisible.left
        if (effectiveVisible.top > v.top) top = effectiveVisible.top
        if (effectiveVisible.right < v.right) right = effectiveVisible.right
        if (effectiveVisible.bottom < v.bottom) bottom = effectiveVisible.bottom
        return Bounds(left, top, right, bottom)
    }

    private fun inT9ClearCore(
        b: Bounds,
        x: Float,
        y: Float,
        ratio: Float,
    ): Boolean {
        if (b.width <= 0f || b.height <= 0f) return false
        val insetX = b.width * (1f - ratio) / 2f
        val insetY = b.height * (1f - ratio) / 2f
        val left = b.left + insetX
        val top = b.top + insetY
        val right = b.right - insetX
        val bottom = b.bottom - insetY
        if (right <= left || bottom <= top) return false
        return x >= left && x < right && y >= top && y < bottom
    }

    /** 点是否落在 [b] 内缩 [inset] 之后的内核里；内缩后退化（宽/高 ≤ 0）就没有内核 */
    private fun inCore(
        b: Bounds,
        x: Float,
        y: Float,
        inset: Float = coreInsetPx,
    ): Boolean {
        val left = b.left + inset
        val top = b.top + inset
        val right = b.right - inset
        val bottom = b.bottom - inset
        if (right <= left || bottom <= top) return false
        return x >= left && x < right && y >= top && y < bottom
    }
}
