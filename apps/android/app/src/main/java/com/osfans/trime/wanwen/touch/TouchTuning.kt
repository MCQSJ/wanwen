/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import com.osfans.trime.wanwen.WanwenSpec

/**
 * 手势层的**全部**阈值，单位一律 px。
 *
 * 纯数据 + 一个换算函数，不 import 任何 `android.*`：宿主（`KeyboardView`）用 [of] 按屏幕密度
 * 建一份，JVM 单测直接给字面量。dp 真值仍然只有 [WanwenSpec] 一处（`_DP` 常量），这里不重定义。
 */
data class TouchTuning(
    /** 横向仲裁的基础阈值：位移超过它**且**以横向为主 = 用户在拖，不是点按 */
    val slopPx: Float,
    /** 快速手势时阈值最多放大到几倍 */
    val slopMaxScale: Float,
    /** 平均速度达到这个值（px/ms）就用满放大倍数 */
    val slopFullSpeedPxPerMs: Float,
    /** 上滑结算：纵向位移至少这么多 */
    val swipeUpMinPx: Float,
    /** 上滑结算：横向漂移超过这么多就不算上滑（回落成点按） */
    val swipeUpMaxDxPx: Float,
    /** 手指离开键帽超过这么多 = 撤按下态、作废点按 */
    val dragOutPadPx: Float,
    val longPressMs: Long,
    val repeatIntervalMs: Long,
    /** 命中区外扩量 = `键距 × 这个比例`（0.5 = 半个键距，相邻键外扩后边界相接不重叠） */
    val hitExpandRatio: Float,
    /**
     * 抬手改判的位移上限：从 DOWN 到 UP 的**净位移**超过它就不改判。
     *
     * 改判只服务「边缘误按」这一种情况——手指基本没动（≤10dp，约一个键宽的三分之一），
     * 只是落点在键边缘 / 缝隙、指腹压到了隔壁键。真滑动（滚动候选栏、滑出取消）位移远超这个值，
     * 一律不进改判，行为与旧版完全一致。
     */
    val retargetMaxPx: Float,
    /**
     * 「边缘落点」的判定宽度：DOWN 点到原键矩形四条边的**最小距离**不超过它才算边缘落点。
     *
     * 键心落点（距离 ≥ 半键宽 ≈ 17dp）永远不参与改判，避免把正常点按搬到别的键上。
     */
    val retargetEdgePx: Float,
    /** 动态偏置：内核内缩（px） */
    val biasCoreInsetPx: Float,
    /** 动态偏置：横向高斯带宽（px） */
    val biasSigmaXPx: Float,
    /** 动态偏置：纵向高斯带宽（px） */
    val biasSigmaYPx: Float,
    /** 动态偏置：先验权重（1/px）：`score = z − weight × biasPx`；[of] 已按 density 折算成与 dp 等价 */
    val biasPriorWeight: Float,
    /** 动态偏置：正偏置上限（px，≥ 0） */
    val biasPosPx: Float,
    /** 动态偏置：负偏置下限（px，≤ 0） */
    val biasNegPx: Float,
    /** 偏置改判的抬手收回门槛（px）：净位移达到它才把结果收回原键 */
    val biasRevertMinPx: Float,
    /** T3.1 打字态功能键隐形内缩（px） */
    val functionShiftInsetPx: Float = WanwenSpec.TOUCH_FUNCTION_SHIFT_INSET_DP,
    val functionBackspaceInsetPx: Float = WanwenSpec.TOUCH_FUNCTION_BACKSPACE_INSET_DP,
    val functionSpaceInsetPx: Float = WanwenSpec.TOUCH_FUNCTION_SPACE_INSET_DP,
    val functionModeInsetPx: Float = WanwenSpec.TOUCH_FUNCTION_MODE_INSET_DP,
    /** alpha73 首字母起手常驻轻度内缩（px） */
    val startShiftInsetPx: Float = WanwenSpec.TOUCH_START_SHIFT_INSET_DP,
    val startSpaceInsetPx: Float = WanwenSpec.TOUCH_START_SPACE_INSET_DP,
    val startModeInsetPx: Float = WanwenSpec.TOUCH_START_MODE_INSET_DP,
    /** T3.3 九键右侧功能列防火墙与重输核心区 */
    val t9RightFirewallPx: Float = WanwenSpec.TOUCH_T9_RIGHT_FIREWALL_DP,
    val t9ClearCoreRatio: Float = WanwenSpec.TOUCH_T9_CLEAR_CORE_RATIO,
    /** T3.3 九键纵向偏置幅值（px） */
    val t9BiasLimitPx: Float = WanwenSpec.TOUCH_BIAS_T9_DP,
    /** T3.1 模式键防蹭锁窗口 / 边带 / 转交半径（px） */
    val modeGuardWindowMs: Long = WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
    val modeGuardEdgeRatio: Float = WanwenSpec.TOUCH_MODE_GUARD_EDGE_RATIO,
    val modeGuardRadiusPx: Float = WanwenSpec.TOUCH_MODE_GUARD_RADIUS_DP,
    /** T3.4 空格滑移与退格左滑阈值（px） */
    val spaceTrackpadStartPx: Float = WanwenSpec.SPACE_TRACKPAD_START_DP,
    val spaceTrackpadStepPx: Float = WanwenSpec.SPACE_TRACKPAD_STEP_DP,
    val backspaceSwipeStartPx: Float = WanwenSpec.BACKSPACE_SWIPE_START_DP,
    val backspaceSwipeStepPx: Float = WanwenSpec.BACKSPACE_SWIPE_STEP_DP,
    /** 同一点在 40ms 内重复 DOWN：触控噪声，忽略 */
    val noiseWindowMs: Long = 40L,
    val noiseDistancePx: Float = 8f,
    /** MotionEvent.getSize 阈值；默认禁用（POSITIVE_INFINITY）——部分华为/荣耀/安卓12固件普通手指恒报 1.0f */
    val palmSizeThreshold: Float = Float.POSITIVE_INFINITY,
    /** alpha75 落点亚军采集的高斯分差上限（无量纲；超过则 alt=0） */
    val spatialGapMax: Float = WanwenSpec.TOUCH_SPATIAL_GAP_MAX,
) {
    /**
     * 速度自适应阈值：`slopPx × [1, slopMaxScale]`，按**平均速度**线性插值。
     *
     * 取值依据（这是「快打漏字」的直接解法）：
     * - 拇指快打时，手指从键帽中心向外滚动的横向位移实测 9–15dp，旧的固定 8dp
     *   一超就判成「拖动」→ 点按作废 → 按下去了却没出字；
     * - 横向漂移与人手瞬时速度成正比，所以阈值跟平均速度走：慢速微动仍按 8dp 判
     *   （没想走就别让它滑出去），快速划过放宽到 14dp（1.75 倍）不再算误触；
     * - 上限 1.75 倍 ≈ 键宽（34.5dp）的 40%：再大就会把用户真正的拖动也当成点按，
     *   候选栏滚动 / 滑出取消这两条就没法用了。
     *
     * 真值在 [WanwenSpec]：`TOUCH_SLOP_DP` / `SLOP_MAX_SCALE` / `SLOP_FULL_SPEED_DP_PER_MS`。
     */
    fun slopFor(speedPxPerMs: Float): Float {
        val t = (speedPxPerMs / slopFullSpeedPxPerMs).coerceIn(0f, 1f)
        return slopPx * (1f + (slopMaxScale - 1f) * t)
    }

    companion object {
        fun of(density: Float): TouchTuning =
            TouchTuning(
                slopPx = WanwenSpec.TOUCH_SLOP_DP * density,
                slopMaxScale = WanwenSpec.SLOP_MAX_SCALE,
                slopFullSpeedPxPerMs = WanwenSpec.SLOP_FULL_SPEED_DP_PER_MS * density,
                swipeUpMinPx = WanwenSpec.SWIPE_UP_MIN_DP * density,
                swipeUpMaxDxPx = WanwenSpec.SWIPE_UP_MAX_DX_DP * density,
                dragOutPadPx = WanwenSpec.KEY_DRAG_OUT_CANCEL_DP * density,
                longPressMs = WanwenSpec.LONG_PRESS_MS,
                repeatIntervalMs = WanwenSpec.KEY_REPEAT_INTERVAL_MS,
                hitExpandRatio = WanwenSpec.KEY_HIT_EXPAND_RATIO,
                retargetMaxPx = WanwenSpec.KEY_RETARGET_MAX_DP * density,
                retargetEdgePx = WanwenSpec.KEY_RETARGET_EDGE_DP * density,
                biasCoreInsetPx = WanwenSpec.TOUCH_BIAS_CORE_INSET_DP * density,
                biasSigmaXPx = WanwenSpec.TOUCH_BIAS_SIGMA_X_DP * density,
                biasSigmaYPx = WanwenSpec.TOUCH_BIAS_SIGMA_Y_DP * density,
                // 先验按 dp 计分：biasPx 已乘 density，这里必须除回去，否则位移随屏幕密度放大
                biasPriorWeight = WanwenSpec.TOUCH_BIAS_PRIOR_WEIGHT / density,
                biasPosPx = WanwenSpec.TOUCH_BIAS_POS_DP * density,
                biasNegPx = WanwenSpec.TOUCH_BIAS_NEG_DP * density,
                biasRevertMinPx = WanwenSpec.TOUCH_BIAS_RETARGET_DP * density,
                functionShiftInsetPx = WanwenSpec.TOUCH_FUNCTION_SHIFT_INSET_DP * density,
                functionBackspaceInsetPx = WanwenSpec.TOUCH_FUNCTION_BACKSPACE_INSET_DP * density,
                functionSpaceInsetPx = WanwenSpec.TOUCH_FUNCTION_SPACE_INSET_DP * density,
                functionModeInsetPx = WanwenSpec.TOUCH_FUNCTION_MODE_INSET_DP * density,
                startShiftInsetPx = WanwenSpec.TOUCH_START_SHIFT_INSET_DP * density,
                startSpaceInsetPx = WanwenSpec.TOUCH_START_SPACE_INSET_DP * density,
                startModeInsetPx = WanwenSpec.TOUCH_START_MODE_INSET_DP * density,
                t9RightFirewallPx = WanwenSpec.TOUCH_T9_RIGHT_FIREWALL_DP * density,
                t9ClearCoreRatio = WanwenSpec.TOUCH_T9_CLEAR_CORE_RATIO,
                t9BiasLimitPx = WanwenSpec.TOUCH_BIAS_T9_DP * density,
                modeGuardWindowMs = WanwenSpec.TOUCH_MODE_GUARD_WINDOW_MS,
                modeGuardEdgeRatio = WanwenSpec.TOUCH_MODE_GUARD_EDGE_RATIO,
                modeGuardRadiusPx = WanwenSpec.TOUCH_MODE_GUARD_RADIUS_DP * density,
                spaceTrackpadStartPx = WanwenSpec.SPACE_TRACKPAD_START_DP * density,
                spaceTrackpadStepPx = WanwenSpec.SPACE_TRACKPAD_STEP_DP * density,
                backspaceSwipeStartPx = WanwenSpec.BACKSPACE_SWIPE_START_DP * density,
                backspaceSwipeStepPx = WanwenSpec.BACKSPACE_SWIPE_STEP_DP * density,
                noiseWindowMs = 15L,
                noiseDistancePx = 4f * density,
                // 禁用未校准 getSize() 误杀：部分华为/荣耀设备普通点按恒报 1.0f，改由 API 34+ TOOL_TYPE_PALM 判定手掌
                palmSizeThreshold = Float.POSITIVE_INFINITY,
                spatialGapMax = WanwenSpec.TOUCH_SPATIAL_GAP_MAX,
            )
    }
}
