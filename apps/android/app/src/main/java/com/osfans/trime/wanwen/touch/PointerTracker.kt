/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.touch

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 屏上矩形（px）。右下开区间，相邻键的可见矩形在边界上不重叠。 */
data class Bounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left

    val height: Float get() = bottom - top

    fun contains(
        x: Float,
        y: Float,
    ): Boolean = x >= left && x < right && y >= top && y < bottom
}

/**
 * 一个可命中的键：几何 + 手势能力。
 *
 * [id] 由宿主分配（这里是键位表里的下标），语义事件原样带回，宿主据此找回自己的对象。
 */
data class TouchKey(
    val id: Int,
    val rect: Bounds,
    /** 有上档：上滑出角标字符 / 符号 */
    val swipeUp: Boolean = false,
    /** 有长按动作（角标 / 五标点 / 语音 / 切层） */
    val longPress: Boolean = false,
    /** 按下即触发一次，之后长按连发（退格） */
    val repeatOnDown: Boolean = false,
    /** 长按判定时长，逐键可配（默认 400ms） */
    val longPressDelayMs: Long = 400L,
    /**
     * 字母下标（0 = a … 25 = z，−1 = 不是字母键）。
     *
     * 动态偏置只按它查 26 项偏置表；数字 / 空格 / 功能键一律 −1，偏置恒 0。
     */
    val letterIndex: Int = -1,
    /** 允许横向滑动按步进触发（空格滑移光标）：开启后横向滑动不作废而是按步进发 [GestureEvent.SlideStep] */
    val horizontalSlide: Boolean = false,
    /** 触控角色（内缩 / 防火墙 / 防蹭锁 / 滑移语义）；缺省按 letterIndex 推断字母键 */
    val role: TouchRole = if (letterIndex >= 0) TouchRole.LETTER else TouchRole.OTHER,
    /** 九键数字 2–9（role = T9_DIGIT 时有效） */
    val t9Digit: Int = 0,
)

/** 键位几何。宿主在排版完成 / 切换键盘层 / 控件尺寸变化后给一份新的。 */
interface KeyboardGeometry {
    /** 键盘可视范围（控件 `0..宽 / 0..高`）：贴边键向屏外非对称外扩以它为界 */
    val viewport: Bounds

    /** 横向键距（px） */
    val gapX: Float

    /** 纵向键距（px） */
    val gapY: Float

    val keys: List<TouchKey>
}

/**
 * 一个键的命中区。
 *
 * - [visible]：键帽与可视范围的交集。**优先**——点在键帽上永远命中这个键
 * - [hit]：兜底区。可见矩形向外扩 `键距 × hitExpandRatio`（默认半个键距）；贴屏幕边的那一侧
 *   直接扩到屏幕边——这是「贴边键向屏外非对称外扩」：留白与首末行上下的空档都归它
 *
 * 相邻键的兜底区在缝隙中点相接（可能重合一两个像素），由「离可见矩形最近者胜」的裁决消解，
 * 于是**任何一点只归一个键**：缝隙不再吃事件，也不会串到隔壁键——重叠正是误触的来源。
 *
 * `internal` 而不是 `private`：[DynamicHitResolver] 要拿它算动态偏置的竞争，但它是
 * 手势层的内部结构，不该出现在模块的公开 API 里。
 */
internal class HitArea(
    val key: TouchKey,
    viewport: Bounds,
    gapX: Float,
    gapY: Float,
    expandRatio: Float,
) {
    val visible: Bounds =
        Bounds(
            max(key.rect.left, viewport.left),
            max(key.rect.top, viewport.top),
            min(key.rect.right, viewport.right),
            min(key.rect.bottom, viewport.bottom),
        )

    private val expandX = gapX * expandRatio
    private val expandY = gapY * expandRatio

    val hit: Bounds =
        Bounds(
            max(visible.left - expandX, viewport.left),
            max(visible.top - expandY, viewport.top),
            min(visible.right + expandX, viewport.right),
            min(visible.bottom + expandY, viewport.bottom),
        )

    /** 点到可见矩形的距离平方（只用来比大小，不开根） */
    fun distanceSquared(
        x: Float,
        y: Float,
    ): Float {
        val dx =
            when {
                x < visible.left -> visible.left - x
                x >= visible.right -> x - visible.right
                else -> 0f
            }
        val dy =
            when {
                y < visible.top -> visible.top - y
                y >= visible.bottom -> y - visible.bottom
                else -> 0f
            }
        return dx * dx + dy * dy
    }
}

/** 退格左滑快删的阶段。 */
enum class BackspaceSwipePhase { START, UPDATE, COMMIT, CANCEL }

/** tracker 对外的语义事件：宿主只按语义反应，不再自己算坐标。 */
sealed interface GestureEvent {
    /** 按下命中了键：给触感、按下态、气泡 */
    data class Down(val pointerId: Int, val keyId: Int) : GestureEvent

    /** 连发一次（退格：按下当场一次，之后每 repeatIntervalMs 一次） */
    data class Repeat(val pointerId: Int, val keyId: Int) : GestureEvent

    /** 点按结算：真的上屏这个键 */
    data class Tap(
        val pointerId: Int,
        val keyId: Int,
        /**
         * 这一下是「增强救回来的」：落点在键帽矩形**之外**、命中区**之内**。
         *
         * 关掉增强时这里不属于任何键（缝隙），开了才归到最近的键。只用于统计，
         * 不影响上屏语义。
         */
        val rescued: Boolean = false,
        /** alpha75 落点亚军字母（0–25 = a–z，−1 = 无）；仅 26 键中文非键心、分差达标时非零 */
        val altLetter: Int = -1,
        /** 亚军高斯分 − 主键高斯分（越小越接近）；无亚军为 +∞ */
        val altScoreGap: Float = Float.POSITIVE_INFINITY,
    ) : GestureEvent

    /** 长按动作已触发：抬手不再当点按 */
    data class LongPressFired(val pointerId: Int, val keyId: Int) : GestureEvent

    /** 已判定「可能是上滑」：气泡与长按立刻作废，等抬手结算 */
    data class SwipeArmed(val pointerId: Int, val keyId: Int) : GestureEvent

    /** 上滑结算：上屏上档，且**不再**提交字母 */
    data class SwipeUp(val pointerId: Int, val keyId: Int) : GestureEvent

    /** 手指离开键帽 [TouchTuning.dragOutPadPx]：撤按下态、作废点按 */
    data class DragOut(val pointerId: Int, val keyId: Int) : GestureEvent

    /** 横向拖动：作废点按（按下态留到 DragOut / Up 再撤） */
    data class TapCancelled(val pointerId: Int, val keyId: Int) : GestureEvent

    /** 空格横向滑移光标：delta = -1 向左一格 / +1 向右一格 */
    data class SlideStep(val pointerId: Int, val keyId: Int, val delta: Int) : GestureEvent

    /** 退格左滑快删：START / UPDATE（steps 选区段数、cancelled 滑回右侧取消区）/ COMMIT / CANCEL */
    data class BackspaceSwipe(
        val pointerId: Int,
        val keyId: Int,
        val phase: BackspaceSwipePhase,
        val steps: Int = 0,
        val cancelled: Boolean = false,
    ) : GestureEvent

    /**
     * 这条轨迹结算完毕（无论出没出字），宿主据此收尾视觉与诊断日志。
     *
     * [keyId] 是**按下时那个键**，不是 [Tap] 可能改判后的键：宿主用它撤按下态。
     */
    data class Up(
        val pointerId: Int,
        val keyId: Int?,
        val dx: Float,
        val dy: Float,
        val swipeArmed: Boolean,
        val upper: Boolean,
    ) : GestureEvent

    /** 系统级中断（ACTION_CANCEL）：全部轨迹作废，一个字符都不出 */
    data class Cancel(val pointerIds: List<Int>) : GestureEvent
}

/** 可取消的定时器句柄 */
fun interface Cancelable {
    fun cancel()
}

/**
 * 可注入的定时器。
 *
 * 生产实现走 `Handler.postDelayed`，单测用假时钟推进——长按 / 连发的时间语义因此能被
 * 机械断言，不必真的等 400ms，也不依赖 Android 框架。
 */
interface GestureScheduler {
    fun postDelayed(
        delayMs: Long,
        action: () -> Unit,
    ): Cancelable
}

/** 一个指针的轨迹：DOWN 到 UP 之间独立存在，别的指针落下 / 抬起都不碰它。 */
private class Track(
    val pointerId: Int,
    val key: TouchKey?,
    val downX: Float,
    val downY: Float,
    val downTime: Long,
    /**
     * DOWN 坐标按**纯几何**（可见矩形优先、缝隙最近）算出的键，不含动态偏置。
     *
     * 偏置可以把 DOWN 判到隔壁键（例如拼音上更可能的下一个字母），但抬手改判的
     * 「边缘 / 距离」必须按用户手指真正落下的那个键算——否则偏置一旦生效，
     * 改判的参照系也跟着漂移。偏置关着时它与 [key] 恒等。
     */
    val rawVisibleKey: TouchKey? = key,
    /** DOWN 命中是否用了 EMA 落点校准（诊断用；手势位移 / 上滑 / 改判仍按 raw 坐标算） */
    val calibrationUsed: Boolean = false,
    /**
     * DOWN 键是不是**动态偏置**改出来的（诊断 / 抬手改判用）。
     *
     * 判定基准是「同一个修正后坐标上的纯几何命中」：校准把落点从 A 挪到 B、偏置又保持 B，
     * 这里必须是 false——校准改的键不算偏置。
     */
    val biasUsed: Boolean = false,
    /** 这条轨迹存活期间是否有别的指头同时按着（多指点按不学） */
    var multiPointer: Boolean = false,
    /** 命中模式键边缘后被防蹭锁转交给邻近字母键：不参与校准学习 */
    val guardRetargeted: Boolean = false,
    /** alpha75 落点亚军字母（0–25，−1 = 无）与高斯分差 */
    val spatialAltLetter: Int = -1,
    val spatialAltGap: Float = Float.POSITIVE_INFINITY,
) {
    /** 抬手还算不算点按 */
    var tapValid: Boolean = key != null

    /** 已判定「可能是上滑」 */
    var swipeArmed: Boolean = false

    /** 长按动作已经触发过：抬手不再当短按 */
    var longPressFired: Boolean = false

    /** DOWN 时已经出过键（退格），抬手不再补一次 */
    var consumedOnDown: Boolean = false

    /** 手指还在键帽附近（按下态视觉还在） */
    var pressed: Boolean = key != null

    /** 横向拖动已作废点按（事件只发一次） */
    var abandoned: Boolean = false

    /** 空格横向滑移光标模式已激活，以及上次触发步进的 x 坐标 */
    var sliding: Boolean = false
    var slideAnchorX: Float = downX

    /** 连发计数（退格连删满 8 次后自动加速） */
    var repeatCount: Int = 0

    /** 双指 Rollover 已提前结算（后续 UP 不再重复出字） */
    var earlyCommitted: Boolean = false

    /** 退格左滑快删：已进入 / 最近一次步数与取消状态 */
    var swipeDeleteActive: Boolean = false
    var swipeDeleteSteps: Int = 0
    var swipeDeleteCancelled: Boolean = false

    var longPressTimer: Cancelable? = null
    var repeatTimer: Cancelable? = null
}

/**
 * 多指指针追踪器（参考 HeliBoard `PointerTracker`，只留键盘要的那几条语义）。
 *
 * 一条轨迹 = 一个 pointerId：DOWN 定键、MOVE 只仲裁自己这条、UP 只结算自己这条。
 * **任何一根手指落下都不会取消别人的轨迹**——快打时两根手指交叠 10–30ms 是常态，
 * 旧实现（全局一套 gestureKey + `ACTION_POINTER_DOWN` 直接 cancel）因此丢字。
 *
 * 本类不碰 `android.view.MotionEvent`：宿主把事件译成 [down] / [move] / [up] / [cancel]，
 * 坐标与时间全是纯数值，于是整条手势逻辑能在 JVM 上跑单测。
 */
class PointerTracker(
    private val tuning: TouchTuning,
    private val scheduler: GestureScheduler,
    private val emit: (GestureEvent) -> Unit,
) {
    private val tracks = LinkedHashMap<Int, Track>()
    private var areas: List<HitArea> = emptyList()

    /** 最近一次给的键位几何：命中区外扩比例改了要按它重排 */
    private var geometry: KeyboardGeometry? = null

    /** 当前有几个指针按着（诊断用） */
    val pointerCount: Int get() = tracks.size

    /** 上一次抬手的时刻/位置：用于滤掉 40ms 内同点的重复 DOWN（触控噪声） */
    private var lastUpTime = 0L
    private var lastUpX = 0f
    private var lastUpY = 0f

    /**
     * 命中区外扩比例（0 = 命中区就是键帽矩形）。
     *
     * 「触控增强」开关直接落在它上面：关掉以后键与键之间的缝隙不再属于任何键，
     * 点缝隙就是落空——这正是开关关掉后应有的行为，不是靠界面上说一句。
     */
    var hitExpandRatio: Float = tuning.hitExpandRatio
        set(value) {
            if (field == value) return
            field = value
            rebuild()
        }

    /** 误触防护（模式键快打防蹭锁）：关闭时整段防蹭评估跳过 */
    var guardEnabled: Boolean = true

    /** 键盘层切换 / 控件尺寸变化后必须调一次，否则还按旧的键位命中 */
    fun setGeometry(geometry: KeyboardGeometry) {
        val old = this.geometry
        this.geometry = geometry
        rebuild()
        // 只有**物理坐标系**变了（横竖屏 / 键盘宽高变化）才丢已学偏移；同一坐标系里换层 /
        // 换键位只是样本口径变了，拇指的落点偏差仍然成立，留给 clearPendingSample
        val physicalChanged =
            old == null ||
                old.viewport.width != geometry.viewport.width ||
                old.viewport.height != geometry.viewport.height
        if (physicalChanged) resetCalibration() else clearPendingSample()
    }

    // ---- 动态偏置（实验，默认关）----

    /**
     * 偏置总开关（设置项 `touch_bias`）。关着时 [keyAt] 走旧路径，行为与 alpha57 逐点一致。
     *
     * EMA 落点校准跟它同一个实验开关：关掉只丢待提交样本，已学偏移保留——重新打开时
     * 同一坐标系里的拇指偏差并没有变，没必要从冷启动再学一遍。
     */
    var biasEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) clearPendingSample()
        }

    /** 当前场景是否允许偏置：中文、非数字、非密码、非 URL / email。默认不允许 */
    var biasSceneAllowed: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            // 场景变了（进英文 / 数字 / 密码框）：上一套场景的待提交样本不再可比
            if (!value) clearPendingSample()
        }

    /** 26 个字母的偏置（px，dp × density）：服务层按拼音前缀算好，这里只读 */
    var letterBiasPx: FloatArray = NO_BIAS

    /** 九键 2–9 的轻量偏置（px，下标 0–9）：服务层按数字串合法前缀算好，这里只读 */
    var t9DigitBiasPx: FloatArray = NO_DIGIT_BIAS

    /** 宿主同步的打字态上下文（T3.1 / T3.3 / T3.4） */
    var composingActive: Boolean = false
    var asciiMode: Boolean = false
    var englishWordLen: Int = 0
    var t9Mode: Boolean = false
    var t9Composing: Boolean = false

    /** 最近一次字母 / 九键数字点按结算时刻：打字态 250ms、防蹭锁 130ms 均从这里算 */
    private var lastLetterTapMs: Long = 0L

    /** 宿主同步输入框 / 中英态 / 布局上下文；不触碰 26 键与九键各自已学偏移。 */
    fun updateTypingContext(
        composingActive: Boolean,
        asciiMode: Boolean,
        englishWordLen: Int,
        t9Mode: Boolean,
        t9Composing: Boolean,
    ) {
        this.composingActive = composingActive
        this.asciiMode = asciiMode
        this.englishWordLen = englishWordLen.coerceAtLeast(0)
        this.t9Mode = t9Mode
        this.t9Composing = t9Composing
    }

    /** 打字态判定：组合串或距上次字母 <250ms；停顿 ≥300ms 复原（停顿优先） */
    private fun typingActiveAt(timeMs: Long): Boolean {
        val recent =
            lastLetterTapMs > 0L &&
                timeMs >= lastLetterTapMs &&
                timeMs - lastLetterTapMs < TYPING_RECENT_MS
        val paused =
            lastLetterTapMs > 0L &&
                timeMs >= lastLetterTapMs &&
                timeMs - lastLetterTapMs >= TYPING_PAUSE_MS
        if (paused) return false
        return composingActive || recent
    }

    private fun hitContextAt(timeMs: Long): HitContext =
        HitContext(
            typingActive = typingActiveAt(timeMs),
            asciiMode = asciiMode,
            englishWordLen = englishWordLen,
            t9Mode = t9Mode,
            t9Composing = t9Composing,
            t9DigitBiasPx = t9DigitBiasPx,
        )

    private fun hasTypingRestrictions(context: HitContext): Boolean =
        context.typingActive || context.t9Mode

    /**
     * 偏置是否真的参与命中：两个开关都开、且不在退格后的 bypass 期才算。
     *
     * 退格后的 2 次上屏**偏置与校准一起绕开**：手指正在纠错，这一下按到哪都不该被
     * 拼音先验再挪一次。
     */
    private fun biasActive(): Boolean = biasEnabled && biasSceneAllowed && bypassCount == 0

    /** 偏置求解器：阈值全部来自 [tuning]，这里不再写第二份 dp 真值 */
    private val resolver =
        DynamicHitResolver(
            coreInsetPx = tuning.biasCoreInsetPx,
            sigmaXPx = tuning.biasSigmaXPx,
            sigmaYPx = tuning.biasSigmaYPx,
            priorWeight = tuning.biasPriorWeight,
            posLimitPx = tuning.biasPosPx,
            negLimitPx = tuning.biasNegPx,
            functionShiftInsetPx = tuning.functionShiftInsetPx,
            functionBackspaceInsetPx = tuning.functionBackspaceInsetPx,
            functionSpaceInsetPx = tuning.functionSpaceInsetPx,
            functionModeInsetPx = tuning.functionModeInsetPx,
            startShiftInsetPx = tuning.startShiftInsetPx,
            startSpaceInsetPx = tuning.startSpaceInsetPx,
            startModeInsetPx = tuning.startModeInsetPx,
            t9RightFirewallPx = tuning.t9RightFirewallPx,
            t9ClearCoreRatio = tuning.t9ClearCoreRatio,
            t9BiasLimitPx = tuning.t9BiasLimitPx,
        )

    // ---- EMA 落点校准（P2，实验，与 bias 同开关）----

    /** 动态偏置是否根据当前布局平均字母键帽宽高自适应缩放高斯带宽与内核（真机键盘开启，单测合成布局默认关） */
    var adaptiveSigma: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            recomputeAdaptiveSigma()
        }

    private var activeSigmaXPx: Float = tuning.biasSigmaXPx
    private var activeSigmaYPx: Float = tuning.biasSigmaYPx
    private var activeCoreInsetPx: Float = tuning.biasCoreInsetPx

    /** 落点校准器：样本不足 / bypass / 关闭时原样返回，不改变命中 */
    private val calibrator = ThumbOffsetCalibrator(tuning.calibrationMaxPx)

    /** 校准有新样本写入时的回调（宿主可节流持久化） */
    var onCalibrationUpdated: ((ThumbOffsetCalibrator.State) -> Unit)? = null

    fun calibrationState(): ThumbOffsetCalibrator.State = calibrator.snapshot()

    fun restoreCalibration(state: ThumbOffsetCalibrator.State) {
        calibrator.restore(state)
    }

    /** [ThumbOffsetCalibrator.correct] 的输出缓冲：DOWN 每帧调用，不分配 */
    private val correctedPoint = FloatArray(2)

    /** 退格后还有几次上屏不走校准（手指可能正在纠错，样本不可信） */
    private var bypassCount: Int = 0

    /** 上一键的干净点按样本：下一键落下时提交（字母）或丢弃（非字母 / 超时） */
    private var pendingSample: PendingSample? = null

    private data class PendingSample(
        val rawX: Float,
        val rawY: Float,
        val key: TouchKey,
        val timeMs: Long,
        val viewportWidth: Float,
    )

    /** 已积累的校准样本数（诊断 / 单测） */
    val calibrationSamples: Int get() = calibrator.totalSamples

    private fun rebuild() {
        val g = geometry ?: return
        areas =
            g.keys.map {
                HitArea(it, g.viewport, g.gapX, g.gapY, hitExpandRatio)
            }
        recomputeAdaptiveSigma()
    }

    /** 按实际字母键平均宽高自适应缩放高斯带宽与内核，适配高/矮键盘与窄屏浮窗 */
    private fun recomputeAdaptiveSigma() {
        if (!adaptiveSigma) {
            activeSigmaXPx = tuning.biasSigmaXPx
            activeSigmaYPx = tuning.biasSigmaYPx
            activeCoreInsetPx = tuning.biasCoreInsetPx
            return
        }
        var sumW = 0f
        var sumH = 0f
        var count = 0
        for (area in areas) {
            if (area.key.letterIndex < 0) continue
            if (area.visible.width <= 0f || area.visible.height <= 0f) continue
            sumW += area.visible.width
            sumH += area.visible.height
            count++
        }
        if (count == 0) {
            activeSigmaXPx = tuning.biasSigmaXPx
            activeSigmaYPx = tuning.biasSigmaYPx
            activeCoreInsetPx = tuning.biasCoreInsetPx
            return
        }
        val avgW = sumW / count
        val avgH = sumH / count
        // 基准比例与标准真机口径（34.5dp 宽 → 15.5dp σx，49dp 高 → 20dp σy，内核 ≈ 8.7% 键宽）一致
        val minSx = tuning.biasSigmaXPx * 0.72f
        val maxSx = tuning.biasSigmaXPx * 1.35f
        val minSy = tuning.biasSigmaYPx * 0.72f
        val maxSy = tuning.biasSigmaYPx * 1.35f
        activeSigmaXPx = (avgW * 0.449f).coerceIn(minSx, maxSx)
        activeSigmaYPx = (avgH * 0.408f).coerceIn(minSy, maxSy)
        activeCoreInsetPx = (min(avgW, avgH) * 0.087f).coerceIn(tuning.biasCoreInsetPx * 0.75f, tuning.biasCoreInsetPx * 1.25f)
    }

    /**
     * 命中：**可见矩形优先**，落在缝隙里才用兜底区，且取离可见矩形最近的那个键。
     *
     * 动态偏置开着（且场景允许、不在 bypass 期）时改走 [DynamicHitResolver]：键帽 3dp 内核
     * 绝对优先，非字母键帽直接保护，其余按「中心高斯 − 拼音先验」竞争。关着时与 alpha57
     * 的旧口径逐点一致。
     */
    fun keyAt(
        x: Float,
        y: Float,
    ): TouchKey? = resolveKeyAt(x, y, HitContext())

    private fun resolveKeyAt(
        x: Float,
        y: Float,
        context: HitContext,
    ): TouchKey? {
        val active = biasActive()
        return if (active || hasTypingRestrictions(context)) {
            keyAtBiased(x, y, active, context) ?: keyAtPlain(x, y)
        } else {
            keyAtPlain(x, y)
        }
    }

    /** 旧口径（alpha57）：可见矩形优先，缝隙取离可见矩形最近者 */
    private fun keyAtPlain(
        x: Float,
        y: Float,
    ): TouchKey? {
        var best: HitArea? = null
        var bestDistance = Float.MAX_VALUE
        for (area in areas) {
            if (area.visible.contains(x, y)) return area.key
            if (!area.hit.contains(x, y)) continue
            val distance = area.distanceSquared(x, y)
            if (distance < bestDistance) {
                bestDistance = distance
                best = area
            }
        }
        return best?.key
    }

    /** 动态偏置 / 打字态收边命中：没有候选时回退旧口径，保证任何键位都有结果 */
    private fun keyAtBiased(
        x: Float,
        y: Float,
        active: Boolean = biasActive(),
        context: HitContext = HitContext(),
    ): TouchKey? =
        resolver.resolve(
            x = x,
            y = y,
            areas = areas,
            letterBiasPx = if (active) letterBiasPx else NO_BIAS,
            sigmaXOverride = activeSigmaXPx,
            sigmaYOverride = activeSigmaYPx,
            coreInsetOverride = activeCoreInsetPx,
            context = context,
        )

    /** 一根手指落下：只新增本条的轨迹，**不碰任何其它指针** */
    fun down(
        pointerId: Int,
        x: Float,
        y: Float,
        timeMs: Long,
        touchSize: Float = 0f,
    ) {
        // 手掌/大面积触点：不产生按键（手指 normal 通常 <0.3，手掌 >0.8）
        if (touchSize > tuning.palmSizeThreshold) return
        // 同一点在噪声窗口内重复 DOWN：触控噪声，直接吞掉，避免连出两个字；
        // 一旦接受任何合法新键 DOWN，立刻清零 lastUpTime，防止隔键快速 Rollover（如 jintianwanshang@25）
        // 回到同键时被前指抬手时间误吞。
        if (tracks.isEmpty() &&
            lastUpTime > 0L &&
            timeMs - lastUpTime in 0..tuning.noiseWindowMs &&
            abs(x - lastUpX) <= tuning.noiseDistancePx &&
            abs(y - lastUpY) <= tuning.noiseDistancePx
        ) {
            return
        }
        lastUpTime = 0L
        // 同一个 pointerId 没抬起又来了 DOWN：先清旧轨迹（协议上不该出现，兜底）
        tracks.remove(pointerId)?.let { cancelTimers(it) }
        // T3.4 双指快打 Rollover 前置：先提前结算已在按的旧字母指，让宿主立刻更新最新拼音偏置，
        // 避免第二指仍拿旧偏置（如空串下把韵母 i/u/v 当非法首字母给负偏置）造成串字。
        for (other in tracks.values.toList()) {
            val otherKey = other.key ?: continue
            val sameVisible = areas.firstOrNull { it.key.id == otherKey.id }?.visible?.contains(x, y) == true
            if (!sameVisible && isRolloverCandidate(other)) commitEarly(other, timeMs)
        }
        // 偏置关着时 raw 与 key 恒等，不额外算一遍；开着时 raw 是「纯几何」的那个键，
        // 留给抬手改判做边缘基准（偏置可以把 DOWN 判到隔壁，但不能把参照系也带走）
        val active = biasActive()
        val raw = if (active) keyAtPlain(x, y) else null
        // 上一键的干净点按样本：这一键仍是字母才学习；非字母 / 超时当场丢弃
        if (active) commitPendingSample(raw, timeMs)
        // EMA 落点校准只修正**这一下 DOWN 的命中坐标**；手势位移 / 上滑 / retarget 一律 raw
        val calibrated =
            active &&
                calibrator.correct(x, y, viewportWidth(), correctedPoint)
        val hitX = if (calibrated) correctedPoint[0] else x
        val hitY = if (calibrated) correctedPoint[1] else y
        val context = hitContextAt(timeMs)
        val cachedBiasRes: HitResolution? =
            if (biasSceneAllowed && !context.asciiMode && !context.t9Mode && (active || hasTypingRestrictions(context))) {
                resolver.resolveWithRunnerUp(
                    x = hitX,
                    y = hitY,
                    areas = areas,
                    letterBiasPx = if (active) letterBiasPx else NO_BIAS,
                    sigmaXOverride = activeSigmaXPx,
                    sigmaYOverride = activeSigmaYPx,
                    coreInsetOverride = activeCoreInsetPx,
                    context = context,
                )
            } else {
                null
            }
        var key =
            if (cachedBiasRes != null) {
                cachedBiasRes.primary ?: keyAtPlain(hitX, hitY)
            } else {
                resolveKeyAt(hitX, hitY, context)
            }
        // 偏置是否真的改了「修正后坐标」的命中：拿同一个坐标的纯几何结果做对照，
        // 校准自己挪出来的键不算 bias（T-227 只绕开校准，这里把两者分清）
        val plainAtHit =
            when {
                !active || key == null -> key
                calibrated -> keyAtPlain(hitX, hitY)
                else -> raw
            }
        var biasUsed =
            active &&
                key != null &&
                (plainAtHit == null || plainAtHit.id != key.id)
        // T3.1 模式键快打防蹭锁：近 130ms 内刚打字母、落点又在模式键靠字母区 30% 边带 →
        // 有邻近字母则转交最近字母，否则整下忽略，绝不误切模式。核心 70% 原样通过。
        var guardRetargeted = false
        if (key != null && guardEnabled) {
            val resolved = key
            val area = areas.firstOrNull { it.key.id == resolved.id }
            val visible = area?.visible ?: resolved.rect
            when (
                val decision =
                    AccidentalTapGuard.evaluate(
                        key = resolved,
                        visible = visible,
                        x = x,
                        y = y,
                        timeMs = timeMs,
                        lastLetterTapMs = lastLetterTapMs,
                        areas = areas,
                        edgeRatio = tuning.modeGuardEdgeRatio,
                        radiusPx = tuning.modeGuardRadiusPx,
                        windowMs = tuning.modeGuardWindowMs,
                    )
            ) {
                GuardDecision.Ignore -> return
                is GuardDecision.Retarget -> {
                    key = decision.key
                    guardRetargeted = true
                    biasUsed = false
                }
                GuardDecision.Pass -> Unit
            }
        }
        // alpha75 落点亚军：用同一个修正后坐标与同一套高斯评分；键心/分差大/切 retarget 都为 no-op
        var spatialAltLetter = -1
        var spatialAltGap = Float.POSITIVE_INFINITY
        if (key != null && !guardRetargeted) {
            val spatialCtx = context
            val pair = spatialAltFor(hitX, hitY, key, spatialCtx, active, cachedBiasRes)
            spatialAltLetter = pair.first
            spatialAltGap = pair.second
        }
        // 快打轮指容忍：已按住的旧手指仍标记 multiPointer（若它后抬手就说明发生了和弦），
        // 新落下的手指只在抬手时仍有旧指未抬起、或与旧指交叠超过 45ms 时才判和弦。
        // 这样真和弦（down1 → down0 → up0 → up1）依然拒绝学习，但快打轮指（down1 → down0 → up1(+15ms) → up0）
        // 不会让快打用户永远凑不够校准样本。
        if (tracks.isNotEmpty()) {
            for (other in tracks.values) other.multiPointer = true
        }
        val track =
            Track(
                pointerId = pointerId,
                key = key,
                downX = x,
                downY = y,
                downTime = timeMs,
                rawVisibleKey = if (guardRetargeted) key else (raw ?: key),
                calibrationUsed = calibrated,
                biasUsed = biasUsed,
                multiPointer = false,
                guardRetargeted = guardRetargeted,
                spatialAltLetter = spatialAltLetter,
                spatialAltGap = spatialAltGap,
            )
        tracks[pointerId] = track
        if (key == null) return
        emit(GestureEvent.Down(pointerId, key.id))
        when {
            key.repeatOnDown -> {
                // 退格：按下当场删一个，之后长按连删——与旧实现同一条时间线
                track.consumedOnDown = true
                emit(GestureEvent.Repeat(pointerId, key.id))
                scheduleRepeat(track, tuning.longPressMs)
            }

            key.longPress -> {
                track.longPressTimer = scheduler.postDelayed(key.longPressDelayMs) { fireLongPress(track) }
            }
        }
    }

    /**
     * alpha75 落点亚军采集（只在 26 键中文非键心、分差达标时给字母）。
     *
     * 条件：中文非英文、非九键；主键是字母；落点**不在主键 4.5dp 键心硬保护区内**；
     * 高斯竞争亚军为另一字母键且 `secondScore − bestScore ≤ spatialGapMax`。
     * 键心直击 / 分差过大一律返回 (−1, ∞)：零误纠、零额外开销。
     */
    private fun spatialAltFor(
        x: Float,
        y: Float,
        key: TouchKey,
        context: HitContext,
        active: Boolean,
        precomputed: HitResolution? = null,
    ): Pair<Int, Float> {
        if (!biasSceneAllowed) return -1 to Float.POSITIVE_INFINITY
        if (context.asciiMode || context.t9Mode) return -1 to Float.POSITIVE_INFINITY
        if (key.letterIndex < 0 || key.role != TouchRole.LETTER) return -1 to Float.POSITIVE_INFINITY
        val area = areas.firstOrNull { it.key.id == key.id } ?: return -1 to Float.POSITIVE_INFINITY
        val v = area.visible
        if (v.width > 0f && v.height > 0f) {
            // 与动态偏置的 4.5dp hardCore 解耦：只跳过键帽正中心 30% 区域，
            // 轻微跨缝落点也把亚军和连续高斯分差交给语法模型决定是否翻案。
            val cx = v.left + v.width / 2f
            val cy = v.top + v.height / 2f
            val inNarrowCenter = abs(x - cx) < v.width * 0.15f && abs(y - cy) < v.height * 0.15f
            if (inNarrowCenter) return -1 to Float.POSITIVE_INFINITY
        }
        val res =
            if (precomputed != null && !precomputed.primaryInCore) {
                precomputed
            } else {
                resolver.resolveRunnerUpOnly(
                    x = x,
                    y = y,
                    areas = areas,
                    letterBiasPx = if (active) letterBiasPx else NO_BIAS,
                    sigmaXOverride = activeSigmaXPx,
                    sigmaYOverride = activeSigmaYPx,
                    context = context,
                )
            }
        val (alt, gap) =
            when {
                res.primary?.id == key.id -> res.runnerUp to res.scoreGap
                // hardCore 保住了主键、但高偏置邻键在高斯竞争里反超：把反超邻键作为 0 分差亚军交给语言模型裁决
                res.runnerUp?.id == key.id -> res.primary to 0f
                else -> return -1 to Float.POSITIVE_INFINITY
            }
        if (alt == null || alt.letterIndex !in 0..25 || alt.letterIndex == key.letterIndex) {
            return -1 to Float.POSITIVE_INFINITY
        }
        if (gap > tuning.spatialGapMax) return -1 to Float.POSITIVE_INFINITY
        return alt.letterIndex to gap
    }

    private fun isCharKey(key: TouchKey): Boolean =
        key.letterIndex >= 0 || key.role == TouchRole.LETTER || key.role == TouchRole.T9_DIGIT

    private fun isRolloverCandidate(track: Track): Boolean {
        val key = track.key ?: return false
        if (!isCharKey(key)) return false
        if (!track.tapValid) return false
        if (track.earlyCommitted || track.longPressFired || track.consumedOnDown) return false
        if (track.swipeArmed || track.abandoned || track.sliding || track.swipeDeleteActive) return false
        return true
    }

    /** Rollover 提前结算：按当前锁定键发一次 Tap，后续该指 UP 只发 Up 不重复出字。 */
    private fun commitEarly(
        track: Track,
        timeMs: Long,
    ) {
        val key = track.key ?: return
        if (track.earlyCommitted) return
        track.earlyCommitted = true
        track.tapValid = false
        track.multiPointer = true
        cancelTimers(track)
        val area = areas.firstOrNull { it.key.id == key.id }
        val geometricRescue =
            area != null &&
                !area.visible.contains(track.downX, track.downY) &&
                area.hit.contains(track.downX, track.downY)
        val biasRescue = track.biasUsed
        emit(
            GestureEvent.Tap(
                track.pointerId,
                key.id,
                geometricRescue || biasRescue,
                altLetter = track.spatialAltLetter,
                altScoreGap = track.spatialAltGap,
            ),
        )
        noteLetterTap(key, timeMs)
    }

    private fun noteLetterTap(
        key: TouchKey,
        timeMs: Long,
    ) {
        if (!isCharKey(key) || timeMs <= 0L) return
        lastLetterTapMs = timeMs
    }

    /** 某一根手指移动：只更新它自己那条 track */
    fun move(
        pointerId: Int,
        x: Float,
        y: Float,
        timeMs: Long,
    ) {
        val track = tracks[pointerId] ?: return
        val key = track.key ?: return
        if (track.longPressFired || track.earlyCommitted) return

        val dx = x - track.downX
        val dy = y - track.downY
        val adx = abs(dx)
        val ady = abs(dy)
        val elapsed = max(1L, timeMs - track.downTime)
        // 平均速度：位移 / 历时。逐帧瞬时速度抖得厉害，平均速度对「这一下是快打还是慢拖」更稳
        val speed = sqrt(dx * dx + dy * dy) / elapsed
        val slop = tuning.slopFor(speed)

        // T3.4 退格左滑快删：26 键与 9 键统一放行，左移 >12dp 进入（组合态松手清串；非组合态逐段选区预览）
        if (key.role == TouchRole.BACKSPACE || key.role == TouchRole.T9_BACK) {
            val movedLeft = -dx
            if (!track.swipeDeleteActive &&
                movedLeft > tuning.backspaceSwipeStartPx &&
                adx > ady
            ) {
                track.swipeDeleteActive = true
                track.tapValid = false
                track.abandoned = true
                cancelTimers(track)
                emit(GestureEvent.BackspaceSwipe(pointerId, key.id, BackspaceSwipePhase.START))
                updateBackspaceSwipe(track, key, x, pointerId)
                return
            }
            if (track.swipeDeleteActive) {
                updateBackspaceSwipe(track, key, x, pointerId)
                return
            }
        }

        // T3.4 空格键横向滑移光标：非组合态下横移 >10dp 激活，之后每 9dp 一步；松手不误上空格
        if (key.horizontalSlide) {
            if (track.sliding) {
                emitSpaceSlide(track, key, x, pointerId)
                return
            }
            if (!composingActive && adx > tuning.spaceTrackpadStartPx && adx > ady) {
                track.sliding = true
                track.abandoned = true
                track.tapValid = false
                track.slideAnchorX = track.downX
                cancelTimers(track)
                emit(GestureEvent.TapCancelled(pointerId, key.id))
                emitSpaceSlide(track, key, x, pointerId)
                return
            }
        }

        val cancelSlop = if (isCharKey(key)) max(slop * 1.5f, key.rect.width * 0.55f) else slop
        if (adx > cancelSlop && adx > ady && dy > -tuning.slopPx) {
            // 横向为主、且不是「已经往上走了一点」= 拖动（候选栏自己滚它自己那段，键区这边只作废）
            if (!track.abandoned) {
                track.abandoned = true
                track.tapValid = false
                cancelTimers(track)
                emit(GestureEvent.TapCancelled(pointerId, key.id))
            }
        } else if (dy < -slop && adx <= maxSwipeLateral(dy) && key.swipeUp) {
            // 向上就记「可能是上滑」：**不再要求纵向压过横向**——拇指上滑天然带 10–20dp
            // 横漂，旧判定先被横向吃掉 ⇒ 抬手既不结算上滑、点按又被作废（主人报的
            // 「要么不上去，要么没反应」）。这里只负责提前撤掉气泡/长按，最终由 UP 统一算账。
            if (!track.swipeArmed) {
                track.swipeArmed = true
                cancelTimers(track)
                emit(GestureEvent.SwipeArmed(pointerId, key.id))
            }
        }

        // 离开键帽超过 dragOutPad：撤按下态；**纵向离开不再作废点按**。
        // 旧实现把「上滑没达标但手指已经离开键」也判死，结果上滑和点按一起丢。
        // 现在只作废明确横向拖动；纵向轨迹留到 UP 按「上滑→点按→取消」结算。
        if (track.pressed && !withinPad(key.rect, x, y, tuning.dragOutPadPx)) {
            track.pressed = false
            val verticalIntent =
                dy < -tuning.slopPx &&
                    ady > adx &&
                    ady <= key.rect.height * 2f
            if (!verticalIntent) track.tapValid = false
            emit(GestureEvent.DragOut(pointerId, key.id))
        }
    }

    private fun updateBackspaceSwipe(
        track: Track,
        key: TouchKey,
        x: Float,
        pointerId: Int,
    ) {
        val movedLeft = -(x - track.downX)
        val cancelled = x > key.rect.right
        val steps =
            if (cancelled || movedLeft < tuning.backspaceSwipeStartPx) {
                0
            } else {
                max(1, (movedLeft / tuning.backspaceSwipeStepPx).toInt())
            }
        if (track.swipeDeleteSteps == steps && track.swipeDeleteCancelled == cancelled) return
        track.swipeDeleteSteps = steps
        track.swipeDeleteCancelled = cancelled
        emit(
            GestureEvent.BackspaceSwipe(
                pointerId = pointerId,
                keyId = key.id,
                phase = BackspaceSwipePhase.UPDATE,
                steps = steps,
                cancelled = cancelled,
            ),
        )
    }

    private fun emitSpaceSlide(
        track: Track,
        key: TouchKey,
        x: Float,
        pointerId: Int,
    ) {
        val stepPx = tuning.spaceTrackpadStepPx
        if (stepPx <= 0f) return
        val deltaX = x - track.slideAnchorX
        if (abs(deltaX) < stepPx) return
        val steps = (deltaX / stepPx).toInt()
        if (steps == 0) return
        track.slideAnchorX += steps * stepPx
        val dir = if (steps > 0) 1 else -1
        repeat(abs(steps)) {
            emit(GestureEvent.SlideStep(pointerId, key.id, dir))
        }
    }

    /**
     * 上滑允许的横向漂移：`8dp + 0.75 × 纵向距离`，且不小于旧的 28dp 绝对上限。
     *
     * 旧公式是固定 28dp；斜上滑时手指天然横漂 10–30dp，稍偏一点就被判失败。
     * 这里把「越往上、越允许偏」写成一个角度容差，同时保留旧上限作为最低保障。
     */
    private fun maxSwipeLateral(dy: Float): Float {
        val upward = (-dy).coerceAtLeast(0f)
        return max(tuning.swipeUpMaxDxPx, tuning.slopPx + 0.75f * upward)
    }

    /** 某一根手指抬起：只结算它自己那条 track，结算完即移除 */
    fun up(
        pointerId: Int,
        x: Float,
        y: Float,
        timeMs: Long = 0L,
    ) {
        val track = tracks.remove(pointerId) ?: return
        cancelTimers(track)
        // 若抬手时仍有更早按下的手指未抬起（嵌套和弦），或本指抬手时压着新手指超过 45ms，标记和弦不学习
        if (tracks.values.any { it.downTime <= track.downTime }) {
            track.multiPointer = true
        }
        for (other in tracks.values) {
            if (other.downTime > track.downTime && timeMs - other.downTime > ROLLOVER_MAX_OVERLAP_MS) {
                other.multiPointer = true
            }
        }
        if (tracks.isEmpty() && !track.earlyCommitted) {
            lastUpTime = timeMs
            lastUpX = x
            lastUpY = y
        } else {
            lastUpTime = 0L
        }
        val key = track.key
        val dx = x - track.downX
        val dy = y - track.downY
        if (key == null) {
            emit(GestureEvent.Up(pointerId, null, dx, dy, false, false))
            return
        }
        // T3.4 Rollover 已提前结算：抬手只发 Up 收尾，绝不重复出字
        if (track.earlyCommitted) {
            emit(GestureEvent.Up(pointerId, key.id, dx, dy, false, key.swipeUp))
            return
        }
        // T3.4 退格左滑快删：抬手提交 / 滑回右侧取消
        if (track.swipeDeleteActive) {
            val movedLeft = -dx
            val cancelledNow = x > key.rect.right || track.swipeDeleteCancelled
            if (cancelledNow) {
                emit(GestureEvent.BackspaceSwipe(pointerId, key.id, BackspaceSwipePhase.CANCEL, 0, true))
            } else {
                val steps =
                    if (movedLeft < tuning.backspaceSwipeStartPx) {
                        0
                    } else {
                        max(1, (movedLeft / tuning.backspaceSwipeStepPx).toInt())
                    }
                emit(GestureEvent.BackspaceSwipe(pointerId, key.id, BackspaceSwipePhase.COMMIT, steps, false))
            }
            emit(GestureEvent.Up(pointerId, key.id, dx, dy, false, key.swipeUp))
            return
        }
        // 上滑结算只看**抬手时的净位移**，不看中途有没有 arm 成功：
        // 一次斜着甩上去的快速手势，move 可能只来一帧，arm 与否不能决定出不出字。
        val upper =
            key.swipeUp &&
                dy <= -tuning.swipeUpMinPx &&
                abs(dx) <= maxSwipeLateral(dy)
        // 结算用的键：默认就是按下那个键；只有抬手改判（边缘误按 / 偏置收回）会改成别的键
        var settleKey = key
        when {
            // 长按已经出过结果 / 退格按下即删：抬手什么也不补
            track.longPressFired || track.consumedOnDown -> Unit
            // 上滑达标：只出上档，绝不顺带提交字母
            upper -> emit(GestureEvent.SwipeUp(pointerId, key.id))
            // 没被作废 = 点按（落点在键边 / 缝里、指腹压到隔壁时改判到隔壁）
            track.tapValid -> {
                settleKey = retargetedKey(key, track, dx, dy, x, y, timeMs)
                val geometricRescue = rescuedAt(settleKey, track.downX, track.downY)
                val biasRescue = biasedPick(track, key, settleKey)
                val sameKey = settleKey.id == key.id
                emit(
                    GestureEvent.Tap(
                        pointerId,
                        settleKey.id,
                        geometricRescue || biasRescue,
                        altLetter = if (sameKey) track.spatialAltLetter else -1,
                        altScoreGap = if (sameKey) track.spatialAltGap else Float.POSITIVE_INFINITY,
                    ),
                )
                noteLetterTap(settleKey, timeMs)
                rememberSample(track, key, settleKey, geometricRescue || biasRescue, timeMs)
            }

            else -> Unit
        }
        // Up 的 keyId 永远是**按下时那个键**：KeyboardView 用它撤按下态。
        // Tap 可能已改判到隔壁键；若这里也发 settleKey，原键的按下态就永远留在屏幕上。
        emit(GestureEvent.Up(pointerId, key.id, dx, dy, track.swipeArmed, key.swipeUp))
    }

    // ---- EMA 落点校准：样本生灭 ----

    /**
     * 只把「干净点按」留作下一键的校准样本。
     *
     * 全部满足才留：偏置 + 场景开着（校准跟它同开关）、不在退格后的 bypass 期、单指、
     * 没长按 / 连发 / 上滑 / 横向取消、最终结算键就是**纯几何**的 DOWN 键（偏置改判 /
     * 抬手改判 / 增强救回都不学）、而且是字母键。下一键不是字母或超过
     * [CALIBRATION_MAX_GAP_MS] 时由 [commitPendingSample] 丢弃。
     */
    private fun rememberSample(
        track: Track,
        downKey: TouchKey,
        settleKey: TouchKey,
        rescued: Boolean,
        timeMs: Long,
    ) {
        if (!biasActive()) return
        if (track.multiPointer || track.guardRetargeted) return
        if (track.longPressFired || track.consumedOnDown || track.swipeArmed) return
        if (!track.tapValid) return
        val raw = track.rawVisibleKey ?: return
        if (!isCharKey(raw)) return
        if (downKey.id != raw.id || settleKey.id != raw.id) return
        if (rescued) return
        pendingSample =
            PendingSample(
                rawX = track.downX,
                rawY = track.downY,
                key = raw,
                timeMs = timeMs,
                viewportWidth = viewportWidth(),
            )
    }

    /**
     * 下一键落下：结算上一键的样本。
     *
     * 当前键不是字母（空格 / 回车 / 退格 / 符号 / 切层）、距上一键超过 800ms、时钟倒退
     * 都丢弃——这些都不像「连续打两个字母」的干净序列。
     */
    private fun commitPendingSample(
        currentRaw: TouchKey?,
        timeMs: Long,
    ) {
        val pending = pendingSample ?: return
        pendingSample = null
        if (currentRaw == null || !isCharKey(currentRaw)) return
        val gap = timeMs - pending.timeMs
        if (gap < 0L || gap > CALIBRATION_MAX_GAP_MS) return
        calibrator.record(pending.rawX, pending.rawY, pending.key.rect, pending.viewportWidth)
        onCalibrationUpdated?.invoke(calibrator.snapshot())
    }

    /**
     * 退格：清待提交样本，并让接下来 [BACKSPACE_BYPASS_COMMITS] 次上屏**偏置与校准都绕开**。
     *
     * 刚退格时手指多半在纠错，这一下的落点不能当作「用户想按这个键」的干净样本；
     * 拼音先验也不该在纠错时再挪一次命中。
     */
    fun onBackspacePressed() {
        pendingSample = null
        bypassCount = BACKSPACE_BYPASS_COMMITS
    }

    /** 成功上屏一个字符：退格后的 bypass 计数递减 */
    fun onCharCommitted() {
        if (bypassCount > 0) bypassCount--
    }

    /**
     * 同一物理坐标系里的场景变化（换输入框 / 切层 / 切中英文 / 设置变化 / 关掉实验开关）：
     * 只丢待提交样本与 bypass 计数，**已学偏移保留**——拇指的落点偏差并没有因为换了个
     * 输入框就消失。
     */
    fun clearPendingSample() {
        pendingSample = null
        bypassCount = 0
    }

    /**
     * **物理坐标系**变化（横竖屏 / 键盘宽高变化 / 用户重置 / 单手模式）：偏移与样本全部归零。
     *
     * 只有这里会调 [ThumbOffsetCalibrator.reset]；`setGeometry` 先比较视口宽高再决定走这条路。
     */
    fun resetCalibration() {
        calibrator.reset()
        pendingSample = null
        bypassCount = 0
    }

    private fun viewportWidth(): Float = geometry?.viewport?.width ?: 0f

    /**
     * 抬手的**结算改判**：只改结算结果，不改按下视觉（DOWN / 长按 / 上滑 / 连发一律不动）。
     *
     * 偏置把 DOWN 判到隔壁键时（`biasUsed`），默认**保留偏置结果**——原位轻点、垂直抬手
     * 都是「我就是要按这个键」，偏置救回的字不能被抖一下撤回。只有两种明确的修正会改回原键：
     * 1. 抬手落在原键（纯几何 DOWN 键）的**内核**里：用户主动把手指移到了键心；
     * 2. 净位移 ≥ [TouchTuning.biasRevertMinPx]（2.5dp）且抬手仍在原键键帽内：主动向原键修正。
     *
     * 偏置没改 DOWN 时，走旧的六条边缘改判，行为与 alpha57 一致：
     * 1. 点按仍有效（没被横向拖动 / 滑出作废）
     * 2. 没触发长按、不是「按下即出键」的连发键、没进入上滑态
     * 3. DOWN→UP 的净位移 ≤ [TouchTuning.retargetMaxPx]（手指基本没动，是真点按不是滑动）
     * 4. DOWN 点在原键的**边缘**：到原键矩形四条边的最小距离 ≤ [TouchTuning.retargetEdgePx]
     * 5. UP 点在**另一个键的键帽可见矩形**内（`visibleKeyAt`：不吃命中区外扩、不做最近键兜底）
     * 6. 那个键不是按下时的键
     */
    private fun retargetedKey(
        key: TouchKey,
        track: Track,
        dx: Float,
        dy: Float,
        upX: Float,
        upY: Float,
        timeMs: Long = 0L,
    ): TouchKey {
        if (!track.tapValid) return key
        if (track.longPressFired || track.consumedOnDown || track.swipeArmed) return key
        // 边缘基准用**纯几何**的 DOWN 键：偏置可以把 DOWN 判到隔壁，但「这一下按在哪个键的
        // 边上」必须按手指真实落点算，否则偏置一开，改判的参照系也跟着漂移。
        val base = track.rawVisibleKey ?: key
        if (track.biasUsed && base.id != key.id) {
            val rawVisible = visibleOf(base)
            if (inCore(rawVisible, upX, upY, activeCoreInsetPx)) return base
            val moved = dx * dx + dy * dy >= tuning.biasRevertMinPx * tuning.biasRevertMinPx
            if (moved && rawVisible.contains(upX, upY)) return base
            return key
        }
        // 连续快打态信任 DOWN 落点，防止抬手朝下一键自然滚动时误改判去隔壁；
        // 但校准把 DOWN 从原始可见键移到隔壁时（key.id != base.id），仍允许抬手退回原键。
        if (typingActiveAt(timeMs) && key.id == base.id) return key
        if (dx * dx + dy * dy > tuning.retargetMaxPx * tuning.retargetMaxPx) return key
        if (distanceToEdge(base.rect, track.downX, track.downY) > tuning.retargetEdgePx) return key
        val other = visibleKeyAt(upX, upY) ?: return key
        return if (other.id == key.id) key else other
    }

    /** 键在屏上的**可见**矩形（被视口裁过）；几何刚换过、找不到时退回键的完整矩形 */
    private fun visibleOf(key: TouchKey): Bounds = areas.firstOrNull { it.key.id == key.id }?.visible ?: key.rect

    /** 点是否落在 [b] 内缩 [inset] 之后的内核里；内缩后退化（宽/高 ≤ 0）就没有内核 */
    private fun inCore(
        b: Bounds,
        x: Float,
        y: Float,
        inset: Float,
    ): Boolean {
        val left = b.left + inset
        val top = b.top + inset
        val right = b.right - inset
        val bottom = b.bottom - inset
        if (right <= left || bottom <= top) return false
        return x >= left && x < right && y >= top && y < bottom
    }

    /**
     * 这一下最终上屏的键，是不是**动态偏置**改出来的。
     *
     * 只算一种情况：纯几何的 DOWN 键与偏置判出的 DOWN 键不同，且抬手没有把结果改回别的键。
     * 偏置关着时恒为 false；校准改出来的键也不算（biasUsed 只看偏置）。
     */
    private fun biasedPick(
        track: Track,
        downKey: TouchKey,
        settleKey: TouchKey,
    ): Boolean {
        if (!biasActive()) return false
        return track.biasUsed && settleKey.id == downKey.id
    }

    /** 只认键帽可见矩形（不吃命中区外扩、不做最近键兜底）：抬手改判专用 */
    private fun visibleKeyAt(
        x: Float,
        y: Float,
    ): TouchKey? = areas.firstOrNull { it.visible.contains(x, y) }?.key

    /**
     * 点到矩形四条边的**最小距离**。
     *
     * - 点在矩形内：取到左 / 右 / 上 / 下四条边的最小值（键心 ≈ 半键宽，边缘趋近 0）
     * - 点在矩形外：取到矩形最近点的距离（缝隙 / 键帽外）
     *
     * 不能用「到矩形的距离」判边缘——那对矩形内**任何一点**都是 0，会把整个键都算成边缘。
     */
    private fun distanceToEdge(
        rect: Bounds,
        x: Float,
        y: Float,
    ): Float {
        if (rect.contains(x, y)) {
            return minOf(x - rect.left, rect.right - x, y - rect.top, rect.bottom - y)
        }
        val dx =
            when {
                x < rect.left -> rect.left - x
                x >= rect.right -> x - rect.right
                else -> 0f
            }
        val dy =
            when {
                y < rect.top -> rect.top - y
                y >= rect.bottom -> y - rect.bottom
                else -> 0f
            }
        return sqrt(dx * dx + dy * dy)
    }

    /**
     * 落点是否在键帽矩形之外（但仍命中了它）。
     *
     * 用 DOWN 时的坐标判定：这一下从哪里按下去的，就是它有没有被增强救回来。
     * 找不到对应命中区（几何刚换过）时返回 false——宁可不记，也不虚增。
     */
    private fun rescuedAt(
        key: TouchKey,
        x: Float,
        y: Float,
    ): Boolean {
        val area = areas.firstOrNull { it.key.id == key.id } ?: return false
        return !area.visible.contains(x, y) && area.hit.contains(x, y)
    }

    /** 系统级中断：全部轨迹作废（只有 ACTION_CANCEL 该走这里） */
    fun cancelAll() {
        // 被系统打断的序列不再算「连续输入」：上一键的样本也别留到下一次按键
        pendingSample = null
        if (tracks.isEmpty()) return
        val ids = tracks.keys.toList()
        for (track in tracks.values) cancelTimers(track)
        tracks.clear()
        emit(GestureEvent.Cancel(ids))
    }

    /**
     * 排下一次连发：**第一次**等满长按时长（[TouchTuning.longPressMs]），之后每
     * [TouchTuning.repeatIntervalMs] 一次——与旧实现的时间线一致（400ms 起、每 80ms 一个）。
     */
    private fun scheduleRepeat(
        track: Track,
        delayMs: Long,
    ) {
        track.repeatTimer =
            scheduler.postDelayed(delayMs) {
                val key = track.key ?: return@postDelayed
                // 回调回来时这条轨迹可能已经抬起 / 被新轨迹顶替：认准同一个对象
                if (tracks[track.pointerId] !== track || !track.pressed) return@postDelayed
                track.repeatCount++
                emit(GestureEvent.Repeat(track.pointerId, key.id))
                // 连续删满 8 字后自动提速（80ms → 45ms），删长句更顺手
                val nextDelay =
                    if (track.repeatCount >= 8) {
                        min(tuning.repeatIntervalMs, 45L)
                    } else {
                        tuning.repeatIntervalMs
                    }
                scheduleRepeat(track, nextDelay)
            }
    }

    private fun fireLongPress(track: Track) {
        val key = track.key ?: return
        if (tracks[track.pointerId] !== track) return
        if (!track.pressed || track.longPressFired || track.consumedOnDown) return
        track.longPressFired = true
        // 长按已出结果：抬手不再当点按（「，」：菜单已弹，别再补一个逗号）
        track.tapValid = false
        emit(GestureEvent.LongPressFired(track.pointerId, key.id))
    }

    private fun cancelTimers(track: Track) {
        track.longPressTimer?.cancel()
        track.longPressTimer = null
        track.repeatTimer?.cancel()
        track.repeatTimer = null
    }

    private fun withinPad(
        rect: Bounds,
        x: Float,
        y: Float,
        pad: Float,
    ): Boolean = x >= rect.left - pad && x <= rect.right + pad && y >= rect.top - pad && y <= rect.bottom + pad

    companion object {
        /** 全 0 偏置（只读共享）：偏置没开 / 没有信号时用它 */
        val NO_BIAS: FloatArray = FloatArray(26)

        /** 九键 2–9 无偏置（下标 0–9，只读共享） */
        val NO_DIGIT_BIAS: FloatArray = FloatArray(10)

        /** 打字态最近字母键窗口（ms） */
        private const val TYPING_RECENT_MS = 250L

        /** 停顿超过它即恢复功能键原有命中（ms） */
        private const val TYPING_PAUSE_MS = 300L

        /** 样本必须在下一键落下后 800ms 内提交；再晚就不像连续输入，丢弃 */
        private const val CALIBRATION_MAX_GAP_MS = 800L

        /** 快打轮指容忍上限：两指短暂交叠 ≤45ms 且先按先抬时，后一指仍可记为干净校准样本 */
        const val ROLLOVER_MAX_OVERLAP_MS = 45L

        /** 退格后跳过校准的上屏次数（手指在纠错，样本不可信） */
        private const val BACKSPACE_BYPASS_COMMITS = 2
    }
}
