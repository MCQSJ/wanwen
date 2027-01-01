/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.OverScroller
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.osfans.trime.wanwen.touch.BackspaceSwipePhase
import com.osfans.trime.wanwen.touch.Bounds
import com.osfans.trime.wanwen.touch.Cancelable
import com.osfans.trime.wanwen.touch.GestureEvent
import com.osfans.trime.wanwen.touch.GestureScheduler
import com.osfans.trime.wanwen.touch.KeyboardGeometry
import com.osfans.trime.wanwen.touch.PointerTracker
import com.osfans.trime.wanwen.touch.TouchKey
import com.osfans.trime.wanwen.touch.TouchRole
import com.osfans.trime.wanwen.touch.OneHandFrame
import com.osfans.trime.wanwen.touch.OneHandGeometry
import com.osfans.trime.wanwen.touch.OneHandMode
import com.osfans.trime.wanwen.touch.TouchTuning
import com.osfans.trime.wanwen.ui2.WanwenTheme
import timber.log.Timber

private const val VOICE_WAVE_SEGMENTS = 56

/**
 * 自绘键盘：一屏圆角矩形键帽 + 键字 / 矢量图形，不用任何 XML 布局或子 View。
 *
 * 几何：
 * - 键高由控件高度反推（`(高 − 顶内距 − 3×纵隙) / 4`），默认设置下正好 49dp；
 *   设置页把键盘高度调大调小，这里跟着变
 * - 列宽口径与留白 / 键距 / 圆角全部走 [KbdGeometry]，由设置页实时下发
 *
 * 手势走**多指轨迹**（[PointerTracker]：一个 pointerId 一条轨迹，DOWN 定键、MOVE 只仲裁自己
 * 这条、UP 只结算自己这条）。第二根手指落下**不会**取消第一根——快打时两指交叠 10–30ms 是常态，
 * 旧实现（全局一套 gestureKey）正是在这里丢字：
 * ```
 * DOWN 记起点 + 命中键（可见矩形优先，缝里才用外扩半个键距的兜底区，见 PointerTracker）
 * MOVE |dx| > slop(随速度 8→14dp) 且 |dx| > |dy| → 横向拖动：作废点按、撤长按与气泡
 *      |dy| > slop 且 dy < 0 且 |dx| < 20dp 且有上档 → 标记「可能是上滑」，同上作废
 *      离开键帽 24dp → 撤按下态、作废点按（上滑仍在抬手时结算）
 * HOLD 400ms 且没被上面作废 → 长按（角标符号 / 空格语音 / 「，」五标点）
 * UP   上滑标记 且 dy ≤ −18dp 且 |dx| ≤ 20dp → 上屏上档符号（**不再**提交字母）
 *      否则没被作废 → 正常点按
 * CANCEL（系统级中断）→ 全部轨迹作废，一个字符都不出
 * ```
 * - 退格在 `DOWN` 当场删一个，按住 [WanwenSpec.LONG_PRESS_MS] 后每
 *   [WanwenSpec.KEY_REPEAT_INTERVAL_MS] 连删一次，抬手 / 取消 / 滑出 / 脱离窗口立刻停
 * - `DOWN` 首帧就 `requestUnbufferedDispatch`：按 vsync 批投会多压一帧，快打时这一帧就是
 *   「按了没反应」
 * - 按下与抬起只重绘该键的矩形，不整屏重绘
 *
 * 按键气泡（R-10）画在本控件之外——键帽顶边距键盘顶只有 6dp，气泡要浮到候选栏上面去，
 * 所以由 [onBubble] 把「键矩形 + 键面字」交给上层的气泡浮层；本控件只负责决定显示与隐藏。
 */
class KeyboardView(
    context: Context,
    var hapticMode: HapticMode,
    private val onKey: (Key) -> Unit,
    private val onBubble: (RectF?, String) -> Unit = { _, _ -> },
    /**
     * 语音开始时问上层「能不能录」：false = 别开「正在听」浮层（密码框 / 没配接口 / 没权限 / 正在识别）。
     * 理由由上层调用 [showVoiceError] 画在同一张语音卡里，不再弹 Toast。
     */
    private val onVoiceStart: () -> Boolean = { false },
    /** 语音结束（[cancelled] = 上滑取消）；录音的收尾与上传都在上层 */
    private val onVoiceEnd: (cancelled: Boolean) -> Unit = {},
) : View(context) {
    private val density = resources.displayMetrics.density
    private val spUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)

    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenSpec.COLOR_KEY_SHADOW }
    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = WanwenSpec.COLOR_KEY_TEXT
        }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = WanwenSpec.COLOR_KEY_TEXT
        }
    /** 角标画笔：**左对齐**——右边缘由墨迹包围盒反推（见 [drawCorner]），不靠 em 框右对齐 */
    private val cornerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            color = WanwenSpec.COLOR_CORNER
        }
    private val iconRect = RectF()

    /** 键帽实体微渐变画笔（按行缓存，零直线白条、零每帧分配） */
    private val capGradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outlinePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
            color = ImeTheme.keyOutline
        }
    private val textStrokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            textAlign = Paint.Align.CENTER
        }
    private val rowGradCache = HashMap<Long, Shader>()

    /** 空格横滑移光标进行中：空格键面显示极简双向箭头，其余键墨迹淡化到 35% */
    private var cursorSlideActive = false
    private var cursorSlidePointerId = -1

    /** 最近一步滑移方向：-1 左 / +1 右 / 0 复位；决定哪侧细箭头高亮 */
    private var cursorSlideDir = 0

    /** 滑移箭头专用画笔（细线圆头圆角，零分配复用） */
    private val slidePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

    /** 非空格键墨迹淡化用的图层边界（避免每帧分配 RectF） */
    private val slideDimRect = RectF()

    /** T9 九宫格左侧合并槽：空闲中文标点 / 输入态音节筛选（最多同时展示 4 行，可上下滑） */
    private var t9RailItems: List<String> = listOf("，", "。", "？", "！")
    private var t9RailSelected: String? = null
    private var t9RailScrollY = 0f
    private var t9RailPointerId = -1
    private var t9RailDownY = 0f
    private var t9RailLastY = 0f
    private var t9RailMoved = false
    private var t9RailRect: RectF? = null
    private var t9RailVelocityTracker: VelocityTracker? = null
    private val t9RailScroller = OverScroller(context)
    private val t9RailScratch = RectF()
    private val t9RailVisible = 4

    /** 左列合并槽被点选（空闲标点 / 输入态音节）时回调服务层 */
    var onT9RailPick: ((String) -> Unit)? = null

    fun setT9Rail(
        items: List<String>,
        selected: String? = null,
    ) {
        val changed = t9RailItems != items
        if (!changed && t9RailSelected == selected) return
        t9RailItems = items
        t9RailSelected = selected
        if (changed) {
            t9RailScroller.abortAnimation()
            t9RailScrollY = 0f
        }
        val maxScroll = t9RailMaxScroll()
        if (t9RailScrollY > maxScroll) t9RailScrollY = maxScroll
        invalidate()
    }

    /** 左槽当前可滚动距离（像素）：项数不足一屏时为 0 */
    private fun t9RailMaxScroll(): Float {
        val rect =
            t9RailRect
                ?: placedKeys.firstOrNull { it.key.action is KeyAction.T9Rail }?.rect
                ?: return 0f
        val itemH = rect.height() / t9RailVisible
        return ((t9RailItems.size - t9RailVisible).coerceAtLeast(0) * itemH)
    }

    override fun computeScroll() {
        if (t9RailScroller.computeScrollOffset()) {
            val next = t9RailScroller.currY.toFloat().coerceIn(0f, t9RailMaxScroll())
            if (next != t9RailScrollY) {
                t9RailScrollY = next
                invalidate()
            }
            postInvalidateOnAnimation()
        }
    }

    private fun keyGradient(
        top: Float,
        bottom: Float,
        topColor: Int,
        bottomColor: Int,
    ): Shader {
        val key =
            (top.toInt().toLong() and 0xFFFFL) or
                ((bottom.toInt().toLong() and 0xFFFFL) shl 16) or
                ((topColor.toLong() and 0xFFFFL) shl 32) or
                ((bottomColor.toLong() and 0xFFFFL) shl 48)
        return rowGradCache.getOrPut(key) {
            LinearGradient(0f, top, 0f, bottom, topColor, bottomColor, Shader.TileMode.CLAMP)
        }
    }
    /** 绘制复用的临时矩形：避免 onDraw 每帧为每个键帽分配多个 RectF */
    private val tmpRectF = RectF()

    /** 墨迹框（按字形实际占的框居中，见 [drawInkCentered]） */
    private val inkBounds = Rect()

    /** 「中/英」两侧的加粗字重 */
    private val boldTypeface: Typeface = Typeface.DEFAULT_BOLD

    /** 当前是否为繁体中文模式（用于在单态中英文键上显示「繁」/「中」） */
    var traditionalMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 语言切换的过渡进度：0 = 上一次的状态，1 = 当前状态；只用来插值颜色 */
    private var langAnimT = 1f
    private var langAnimFromAscii = false
    private var langAnimStartAt = 0L

    private val langAnimRunnable =
        object : Runnable {
            override fun run() {
                val elapsed = SystemClock.uptimeMillis() - langAnimStartAt
                langAnimT = (elapsed / WanwenSpec.LANG_SWITCH_ANIM_MS.toFloat()).coerceIn(0f, 1f)
                invalidate()
                if (langAnimT < 1f) postOnAnimation(this)
            }
        }

    /** 回车当前是不是「动作型」（发送 / 前往 / 搜索 / 下一项 / 完成） */
    var enterIsAction: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 动作型回车上写的字（发送 / 前往 / 搜索 / 下一项 / 完成） */
    var enterLabel: String = ""
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 当前是英文态：「中/英」键里哪一侧高亮 */
    var asciiMode: Boolean = false
        set(value) {
            if (field == value) return
            langAnimFromAscii = field
            field = value
            langAnimT = 0f
            langAnimStartAt = SystemClock.uptimeMillis()
            removeCallbacks(langAnimRunnable)
            postOnAnimation(langAnimRunnable)
            invalidate()
        }

    private val handler = Handler(Looper.getMainLooper())

    /** 手势阈值（px）：dp 真值只在 [WanwenSpec] 一处，这里只做 dp → px */
    private val touchTuning: TouchTuning = TouchTuning.of(density)

    /** 按 pointerId 记录被按住的键（值为 [placedKeys] 的下标）：多指同按一建也不会相互清掉按下态 */
    private val pressedByPointer = HashMap<Int, Int>()

    /** 长按 / 连发定时器由 tracker 自己管，这里只把 Handler 包成可注入的调度器 */
    private val handlerScheduler =
        object : GestureScheduler {
            override fun postDelayed(
                delayMs: Long,
                action: () -> Unit,
            ): Cancelable {
                val runnable = Runnable { action() }
                handler.postDelayed(runnable, delayMs)
                return Cancelable { handler.removeCallbacks(runnable) }
            }
        }

    private val tracker =
        PointerTracker(
            tuning = touchTuning,
            scheduler = handlerScheduler,
            emit = ::onGesture,
        )

    /** 「，」长按不再接管任何浮层：点按与上滑由 PointerTracker 结算 */

    /** 几何：留白 / 键距 / 纵隙 / 圆角，改动即重排 */
    var geometry: KbdGeometry = KbdGeometry()
        set(value) {
            if (field == value) return
            field = value
            rebuildGeometry()
            invalidate()
        }

    /** 误触防护：关掉后不做模式键防蹭转交 / 忽略（供触控增强页开关） */
    var misTouchGuardEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            tracker.guardEnabled = value
        }

    /** 按键气泡开关（R-10） */
    var bubbleEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) onBubble(null, "")
        }

    /** 按下形变开关（R-13） */
    var deformEnabled: Boolean = true

    /** 按键主字字号缩放（85%–125%） */
    var keyFontScale: Float = WanwenSpec.KEY_FONT_SCALE_DEFAULT
        set(value) {
            val clamped = value.coerceIn(WanwenSpec.KEY_FONT_SCALE_MIN, WanwenSpec.KEY_FONT_SCALE_MAX)
            if (field == clamped) return
            field = clamped
            invalidate()
        }

    /** 按键主字字重 */
    var keyFontWeight: KeyFontWeight = KeyFontWeight.REGULAR
        set(value) {
            if (field == value) return
            field = value
            keyTypeface = com.osfans.trime.wanwen.ui2.WanwenTheme.typeface(context, value.weight)
            invalidate()
        }

    private var keyTypeface: Typeface =
        com.osfans.trime.wanwen.ui2.WanwenTheme.typeface(context, KeyFontWeight.REGULAR.weight)

    /** 键帽风格预设（标准圆角 / 极简无边框 / 微立体描边） */
    var keyCapStyle: KeyCapStyle = KeyCapStyle.STANDARD
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 英文态字母键大小写是否跟随 Shift */
    var letterCaseFollowShift: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** 是否显示非三级（上滑符号）角标；关闭后上滑手势仍生效 */
    var showKeyCornerHints: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            cornerBandInkHeight = measureCornerBand()
            invalidate()
        }

    /** 双拼韵母/声母角标助记表（空表表示不显示双拼助记） */
    var shuangpinHints: Map<Char, String> = emptyMap()
        set(value) {
            if (field == value) return
            field = value
            cornerBandInkHeight = measureCornerBand()
            invalidate()
        }

    /** 主题调色板变化后刷新画笔、清行渐变缓存并重绘 */
    fun refreshTheme() {
        rowGradCache.clear()
        shadowPaint.color = ImeTheme.keyShadow
        linePaint.color = ImeTheme.ink
        textPaint.color = ImeTheme.ink
        cornerPaint.color = ImeTheme.inkTertiary
        outlinePaint.color = ImeTheme.keyOutline
        oneHandBarPaint.color = ImeTheme.keyboardCanvas
        oneHandButtonPaint.color = ImeTheme.keyCap
        invalidate()
    }

    /** 触控增强：命中区是否外扩到键帽之外（关掉 = 键帽矩形就是命中区） */
    var touchEnhance: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            tracker.hitExpandRatio = if (value) WanwenSpec.KEY_HIT_EXPAND_RATIO else 0f
            // 调试图层的红虚线画的是命中区，必须跟着变
            invalidate()
        }

    /** 气泡回调（支持区分普通点按与上滑角标高亮态）；为空时回落到构造参数 [onBubble] */
    var onBubbleStyled: ((RectF?, String, Boolean) -> Unit)? = null

    /** 空格横向滑移光标回调（delta = -1 左移 / +1 右移）；返回是否真的移动了光标（仅移动时震 TICK） */
    var keySoundEnabled: Boolean = false

    var onCursorSlide: ((Int) -> Boolean)? = null

    /** 退格左滑快删回调：阶段 / 选区段数 / 是否滑回取消区 */
    var onDeleteSwipe: ((BackspaceSwipePhase, Int, Boolean) -> Unit)? = null

    /** 当前退格左滑快删是否已激活（用于 Cancel 收尾） */
    private var deleteSwipeActive = false

    /** 上一次上报的选区段数（只在增长时给一次 TICK 触感） */
    private var lastDeleteSwipeSteps = -1

    /** 当前气泡归属哪根手指（多指交叠时避免先抬的手指把另一指的气泡熄掉） */
    private var bubblePointerId: Int = -1

    private fun emitBubble(
        rect: RectF?,
        label: String,
        accent: Boolean = false,
    ) {
        val styled = onBubbleStyled
        if (styled != null) {
            styled(rect, label, accent)
        } else {
            onBubble(rect, label)
        }
    }

    /** 「这一下是增强救回来的」回调（落在键帽外、命中区内且真的上屏了） */
    var onRescueHit: (() -> Unit)? = null

    // ---- 动态偏置（实验，默认关）----

    /** 复用 px 偏置缓冲，避免每次按键分配新 FloatArray */
    private val biasPxBuffer = FloatArray(26)

    /** 九键 2–9 偏置 dp / px 缓冲 */
    private var _t9DigitBias: FloatArray = PointerTracker.NO_DIGIT_BIAS
    private val t9DigitBiasPxBuffer = FloatArray(10)

    /** 动态偏置总开关（设置项 `touch_bias`）：关着时手势层完全走旧路径 */
    private var _touchBiasEnabled: Boolean = false
    var touchBiasEnabled: Boolean
        get() = _touchBiasEnabled
        set(value) {
            if (_touchBiasEnabled == value) return
            _touchBiasEnabled = value
            pushTouchBias()
        }

    /** 当前场景是否允许偏置（中文、非数字、非密码、非 URL / email），由服务层判定 */
    private var _sceneAllowed: Boolean = false
    var sceneAllowed: Boolean
        get() = _sceneAllowed
        set(value) {
            if (_sceneAllowed == value) return
            _sceneAllowed = value
            pushTouchBias()
        }

    /** 26 个字母的偏置（dp，a..z）：服务层按拼音前缀算好；键盘只负责 dp → px */
    private var _letterBias: FloatArray = PointerTracker.NO_BIAS
    var letterBias: FloatArray
        get() = _letterBias
        set(value) {
            _letterBias = value
            pushTouchBias()
        }

    /**
     * 服务层一次把三样都发过来：开关、场景、偏置表。
     *
     * 一次更新全部字段后再单次调用 [pushTouchBias]，零中间帧、零冗余数组分配。
     */
    fun applyTouchBias(
        enabled: Boolean,
        scene: Boolean,
        biasDp: FloatArray,
        t9DigitBiasDp: FloatArray = PointerTracker.NO_DIGIT_BIAS,
    ) {
        if (!enabled || !scene) tracker.clearPendingSample()
        _touchBiasEnabled = enabled
        _sceneAllowed = scene
        _letterBias = biasDp
        _t9DigitBias = t9DigitBiasDp
        pushTouchBias()
    }

    /** 宿主同步打字态 / 中英态 / 英文词长 / 九键上下文（只改语义，不动偏置） */
    fun applyTypingContext(
        composingActive: Boolean,
        asciiMode: Boolean,
        englishWordLen: Int,
        t9Mode: Boolean,
        t9Composing: Boolean,
    ) {
        tracker.updateTypingContext(composingActive, asciiMode, englishWordLen, t9Mode, t9Composing)
    }

    /** 同一坐标系里的场景变化（换输入框 / 切层 / 切中英文 / 设置变化）：清退格 bypass 计数 */
    fun clearTouchPending() {
        tracker.clearPendingSample()
    }

    /** 退格：清掉待提交样本 */
    fun onBackspacePressed() {
        tracker.onBackspacePressed()
    }

    /** 成功上屏一个字符：退格后的 bypass 计数递减 */
    fun onCharCommitted() {
        tracker.onCharCommitted()
    }

    /** 把 dp 偏置换算成 px 交给 tracker（复用缓冲，零堆分配） */
    private fun pushTouchBias() {
        tracker.adaptiveSigma = true
        tracker.speedAdaptiveEnabled = true
        tracker.biasEnabled = _touchBiasEnabled
        tracker.biasSceneAllowed = _sceneAllowed
        val bias = _letterBias
        if (bias === PointerTracker.NO_BIAS) {
            tracker.letterBiasPx = PointerTracker.NO_BIAS
        } else {
            val n = min(bias.size, biasPxBuffer.size)
            for (i in 0 until n) biasPxBuffer[i] = bias[i] * density
            for (i in n until biasPxBuffer.size) biasPxBuffer[i] = 0f
            tracker.letterBiasPx = biasPxBuffer
        }
        val digitBias = _t9DigitBias
        if (digitBias === PointerTracker.NO_DIGIT_BIAS) {
            tracker.t9DigitBiasPx = PointerTracker.NO_DIGIT_BIAS
        } else {
            val n = min(digitBias.size, t9DigitBiasPxBuffer.size)
            for (i in 0 until n) t9DigitBiasPxBuffer[i] = digitBias[i] * density
            for (i in n until t9DigitBiasPxBuffer.size) t9DigitBiasPxBuffer[i] = 0f
            tracker.t9DigitBiasPx = t9DigitBiasPxBuffer
        }
    }

    /** 上档已就绪（单次大写 / 中文态临时英文）——键下加一道横线 */
    private var shiftArmed = false

    /** 上档已锁定（连打大写）——键帽换深一档灰 + 横线 */
    private var shiftLocked = false

    fun setShiftVisual(
        armed: Boolean,
        locked: Boolean,
    ) {
        if (shiftArmed == armed && shiftLocked == locked) return
        shiftArmed = armed
        shiftLocked = locked
        invalidate()
    }

    /** 单手模式（alpha76）：由设置驱动；侧边操作条负责切换左右 / 恢复全宽 */
    var oneHandMode: OneHandMode = OneHandMode.OFF
        set(value) {
            if (field == value) return
            field = value
            oneHandActiveControl = 0
            rebuildGeometry()
            invalidate()
        }

    /** 切到另一侧（LEFT ⇄ RIGHT） */
    var onOneHandSwitch: (() -> Unit)? = null

    /** 恢复全宽 */
    var onOneHandReset: (() -> Unit)? = null

    private var oneHandActiveControl = 0
    private var oneHandFrame: OneHandFrame? = null

    private val oneHandBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenSpec.COLOR_KEYBOARD_CANVAS }
    private val oneHandButtonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ImeTheme.keyCap }

    /** 当前键位层 */
    var layout: KeyLayout = KeyLayout.letters
        set(value) {
            if (field === value) return
            field = value
            // 换层：手上那几条轨迹的键位已经不存在了，全清（只清轨迹，不出字）
            tracker.cancelAll()
            rebuildGeometry()
            invalidate()
        }

    private var placedKeys: List<PlacedKey> = emptyList()

    /** A1：键盘自身内部底部保留区（px）——背景铺满整高，键帽排布在 height - inset 之上 */
    private var keyboardBottomInset = 0

    fun setBottomInset(px: Int) {
        if (px == keyboardBottomInset) return
        keyboardBottomInset = px
        rebuildGeometry()
        invalidate()
    }

    /**
     * 调试图层开关（`adb shell settings put global wanwen_debug_overlay 1`，重开键盘生效）。
     *
     * 开了之后：每个键画「键帽边界（黑实线）· 命中区（红虚线，含贴边外扩）·
     * 墨迹包围盒（蓝框）· 键心十字（品红）」；同时把**全部键的矩形与墨迹框**以
     * 一行 JSON 打到 logcat `WanwenKeys`，由 `scripts/measure-keyboard.py` 解析成
     * 「墨迹中心 vs 键心」的逐键读数表。
     *
     * 存在的理由：以前靠肉眼比截图 + 猜坐标点按，差 1–2dp 看不出来，改了多轮还在错。
     * 这条路径让「偏没偏」变成一个数字，不靠谁的眼睛。
     */
    private var debugOverlay = false

    /**
     * 只导出几何、**不画**调试图层。
     *
     * 分开的原因：调试图层本身会画黑框 / 蓝框 / 品红十字，那些线就是「墨迹」，
     * 截图量包围盒时会把读数带偏。量几何时开 [debugDump]，看触控区时开 [debugOverlay]。
     */
    private var debugDump = false

    companion object {
        /** 空格滑移期，非空格键墨迹淡化 alpha（约 35%） */
        private const val SLIDE_DIM_INK_ALPHA = 89
        /** 调试图层的全局开关键名（settings put global <键> 1） */
        const val DEBUG_OVERLAY_KEY = "wanwen_debug_overlay"

        /** 只导几何、不画层的开关键名 */
        const val DEBUG_DUMP_KEY = "wanwen_debug_dump"

        /** 键面字缩字号的底线（sp）：再小就写不清了，宁可带子贴紧也不缩到看不清 */
        private const val MIN_LABEL_SP = 14f

        @Volatile
        private var lastTouchSize: Float = -1f

        @Volatile
        private var lastTouchTool: Int = -1

        @Volatile
        private var lastTouchFlags: Int = 0

        fun touchDiagnosticSummary(): String =
            if (lastTouchTool < 0) {
                "none"
            } else {
                String.format(
                    java.util.Locale.US,
                    "size=%.3f, tool=%d, flags=0x%x",
                    lastTouchSize,
                    lastTouchTool,
                    lastTouchFlags,
                )
            }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val cr = context.contentResolver
        debugOverlay = runCatching { Settings.Global.getInt(cr, DEBUG_OVERLAY_KEY, 0) == 1 }.getOrDefault(false)
        debugDump = debugOverlay || runCatching { Settings.Global.getInt(cr, DEBUG_DUMP_KEY, 0) == 1 }.getOrDefault(false)
        if (debugDump) post { dumpKeyGeometry() }
    }

    private fun dp(value: Float) = value * density

    private fun sp(value: Float) = value * spUnit

    /**
     * 排版 + 把新的键位几何交给 tracker。
     *
     * `id` 就用 [placedKeys] 的下标：语义事件只带一个 Int，回来时下标即对象，不用再查表。
     */
    private fun rebuildGeometry() {
        val usableH = (height - keyboardBottomInset).coerceAtLeast(0).toFloat()
        placedKeys = layout.place(width.toFloat(), usableH, density, geometry)
        oneHandFrame = OneHandGeometry.frame(width.toFloat(), usableH, oneHandMode, density)
        // 角标带高度随键位表变（每层角标字符不同）：先量出来，onDraw 才有一致的下沿
        cornerBandInkHeight = measureCornerBand()
        val t9 = layout.id == KeyLayout.t9.id
        val maxTop = placedKeys.maxOfOrNull { it.rect.top } ?: 0f
        val keys =
            placedKeys.mapIndexed { index, placed ->
                val atBottom = abs(placed.rect.top - maxTop) <= 0.5f
                val action = placed.key.action
                val letterIndex = letterIndexOf(placed.key)
                TouchKey(
                    id = index,
                    rect =
                        Bounds(
                            placed.rect.left,
                            placed.rect.top,
                            placed.rect.right,
                            placed.rect.bottom,
                        ),
                    swipeUp = placed.key.swipeUp != null,
                    longPress = placed.key.longPress != null,
                    repeatOnDown = action is KeyAction.Backspace,
                    longPressDelayMs = placed.key.longPressDelayMs,
                    letterIndex = letterIndex,
                    horizontalSlide = action is KeyAction.Space,
                    role = touchRoleOf(action, letterIndex, atBottom, t9),
                    t9Digit = (action as? KeyAction.T9Digit)?.digit ?: 0,
                )
            }
        tracker.setGeometry(
            object : KeyboardGeometry {
                override val viewport = Bounds(0f, 0f, width.toFloat(), usableH)
                override val gapX = dp(geometry.gapHDp)
                override val gapY = dp(geometry.gapVDp)
                override val keys = keys
            },
        )
        if (debugDump) post { dumpKeyGeometry() }
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildGeometry()
    }

    /**
     * 这个键的字母下标（0 = a … 25 = z，−1 = 不是字母键）。
     *
     * 判据只有三条：`LETTER` 键帽、交给引擎的 [KeyAction.ToRime]、键面字是一个 a–z 字母。
     * 数字层的 `LETTER` 键走 [KeyAction.Symbol]，角标不参与——偏置只服务字母。
     */
    private fun letterIndexOf(key: Key): Int {
        if (key.kind != KeyKind.LETTER || key.action !is KeyAction.ToRime) return -1
        if (key.label.length != 1) return -1
        val c = key.label[0]
        return if (c in 'a'..'z') c - 'a' else -1
    }

    private fun touchRoleOf(
        action: KeyAction,
        letterIndex: Int,
        atBottom: Boolean,
        t9: Boolean,
    ): TouchRole {
        if (letterIndex >= 0) return TouchRole.LETTER
        return when (action) {
            is KeyAction.T9Digit -> TouchRole.T9_DIGIT
            KeyAction.Shift -> TouchRole.SHIFT
            KeyAction.Backspace -> if (t9) TouchRole.T9_BACK else TouchRole.BACKSPACE
            KeyAction.T9Clear -> TouchRole.T9_CLEAR
            KeyAction.Space -> TouchRole.SPACE
            KeyAction.OpenNumbers,
            KeyAction.OpenPanel,
            KeyAction.ToggleAscii,
            KeyAction.Enter,
            is KeyAction.Symbol,
            -> if (atBottom) TouchRole.BOTTOM_MODE else TouchRole.OTHER
            else -> TouchRole.OTHER
        }
    }

    /**
     * 键面字：中文态字母键固定大写；英文态跟着 shift / caps lock 换大小写。
     *
     * 标点 / 数字走 [KeyAction.Symbol]：**键面字也要跟着中英态换**——动作层本来就按
     * `asciiMode` 上屏 `,` / `.`，键面却一直写中文「，」「。」，按下去出的是英文标点，
     * 主人报的「英文态键面还是中文」就是这里只处理了 ToRime。
     */
    private fun displayLabel(key: Key): String =
        when (val action = key.action) {
            is KeyAction.ToRime ->
                if (!asciiMode || !letterCaseFollowShift) {
                    key.label.uppercase()
                } else if (shiftArmed || shiftLocked) {
                    key.label.uppercase()
                } else {
                    key.label.lowercase()
                }

            is KeyAction.Symbol -> if (asciiMode) action.ascii else action.text

            else -> key.label
        }

    /** 下标即 [TouchKey.id]；越界（键位表刚换、事件还在路上）返回 null */
    private fun placedAt(keyId: Int?): PlacedKey? = if (keyId == null) null else placedKeys.getOrNull(keyId)

    private val dirtyRect = Rect()

    /** 只重绘一个键（外扩几像素兜住抗锯齿与按下形变的收缩边） */
    private fun invalidateKey(rect: RectF?) {
        if (rect == null) {
            invalidate()
            return
        }
        dirtyRect.set(
            (rect.left - 3f).toInt(),
            (rect.top - 3f).toInt(),
            (rect.right + 3f).toInt(),
            (rect.bottom + 3f).toInt(),
        )
        invalidate(dirtyRect)
    }

    private fun showBubble(
        target: PlacedKey?,
        pointerId: Int = -1,
    ) {
        if (!bubbleEnabled || target == null) {
            bubblePointerId = -1
            emitBubble(null, "", false)
            return
        }
        // 只给单个字的键冒泡：空格 / 中英 / ABC 这种多字标签塞进 36dp 里会溢出
        val label = displayLabel(target.key)
        if (label.length != 1) {
            bubblePointerId = -1
            emitBubble(null, "", false)
            return
        }
        bubblePointerId = pointerId
        emitBubble(RectF(target.rect), label, false)
    }

    /** 上滑预备态：气泡切换显示即将上屏的角标符号（浅薄荷高亮），松手前所见即所得 */
    private fun showCornerBubble(
        target: PlacedKey?,
        pointerId: Int,
    ) {
        if (!bubbleEnabled || target == null) return
        val key = target.key
        val text = if (asciiMode && key.cornerAscii.isNotEmpty()) key.cornerAscii else key.corner
        if (text.isEmpty()) {
            emitBubble(null, "", false)
            return
        }
        bubblePointerId = pointerId
        emitBubble(RectF(target.rect), text, true)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (placedKeys.isEmpty()) rebuildGeometry()

        val radius = dp(geometry.radiusDp)
        val softShadowDy = dp(2.5f)
        val hasWp = ImeTheme.hasWallpaper
        val wpAlpha = if (hasWp) ImeTheme.wallpaperKeyAlpha else 100
        val hideWpShadow = hasWp && wpAlpha < ImeWallpaperLogic.HIDE_SHADOW_ALPHA_THRESHOLD
        for ((index, placed) in placedKeys.withIndex()) {
            val key = placed.key
            val rect = placed.rect
            if (key.action is KeyAction.T9Rail) {
                drawT9Rail(canvas, rect, radius)
                continue
            }
            val isPressed = pressedByPointer.containsValue(index)
            // 动作型回车：绿底白字，与「换行」的白底 ↵ 是两种语义
            val actionEnter = key.kind == KeyKind.ENTER && enterIsAction
            val keepOpaqueCap = key.kind == KeyKind.ENTER || key.kind == KeyKind.PRIMARY
            // 物理按压下沉：按下时键帽向下沉 1dp、底影收薄，模拟实体键帽反馈
            val pressSink = if (isPressed) dp(1f) else 0f

            // 下沿投影：BORDERLESS 去投影保持极简；壁纸超低不透明度时隐藏投影防灰脏
            val drawShadow = keyCapStyle != KeyCapStyle.BORDERLESS && !hideWpShadow
            if (drawShadow) {
                if (!isPressed) {
                    shadowPaint.color = WanwenSpec.COLOR_KEY_SHADOW_SOFT
                    tmpRectF.set(rect.left, rect.top + softShadowDy, rect.right, rect.bottom + softShadowDy)
                    canvas.drawRoundRect(tmpRectF, radius, radius, shadowPaint)
                }
                shadowPaint.color = WanwenSpec.COLOR_KEY_SHADOW
                tmpRectF.set(rect.left, rect.top + (if (isPressed) 0.5f else 1f), rect.right, rect.bottom + (if (isPressed) 0.5f else 1f))
                canvas.drawRoundRect(tmpRectF, radius, radius, shadowPaint)
            }

            val drawRect =
                if (pressSink > 0f && drawShadow) {
                    tmpRectF.set(rect.left, rect.top + pressSink, rect.right, rect.bottom + pressSink)
                    tmpRectF
                } else {
                    rect
                }

            val spaceSliding = cursorSlideActive && key.action is KeyAction.Space
            val rawCapColor =
                when {
                    // 空格滑移：保持柔和按压态键帽底色（与普通按下态自然衔接），不整块涂绿；1dp 微光边单画
                    spaceSliding -> WanwenSpec.COLOR_KEY_CAP_PRESSED
                    key.kind == KeyKind.LETTER -> if (isPressed) WanwenSpec.COLOR_KEY_CAP_PRESSED else WanwenSpec.COLOR_KEY_CAP
                    key.kind == KeyKind.FUNCTION -> {
                        when {
                            key.action is KeyAction.Shift && shiftLocked -> ImeTheme.accentSoft
                            isPressed -> WanwenSpec.COLOR_FUNCTION_CAP_PRESSED
                            else -> WanwenSpec.COLOR_FUNCTION_CAP
                        }
                    }
                    key.kind == KeyKind.ENTER ->
                        when {
                            actionEnter -> if (isPressed) WanwenSpec.COLOR_ENTER_ACTION_CAP_PRESSED else WanwenSpec.COLOR_ENTER_ACTION_CAP
                            isPressed -> WanwenSpec.COLOR_ENTER_CAP_PRESSED
                            else -> WanwenSpec.COLOR_ENTER_CAP
                        }
                    else -> if (isPressed) WanwenSpec.COLOR_PRIMARY_CAP_PRESSED else WanwenSpec.COLOR_PRIMARY_CAP
                }
            capPaint.color =
                if (hasWp && !keepOpaqueCap) {
                    ImeWallpaperLogic.applyKeyCapAlpha(rawCapColor, wpAlpha)
                } else {
                    rawCapColor
                }
            if (keyCapStyle == KeyCapStyle.BORDERLESS) {
                if (isPressed || spaceSliding || key.kind == KeyKind.ENTER || key.kind == KeyKind.PRIMARY || (key.action is KeyAction.Shift && shiftLocked)) {
                    canvas.drawRoundRect(drawRect, radius, radius, capPaint)
                }
            } else if (hasWp && !keepOpaqueCap && wpAlpha < 100) {
                // 壁纸半透明键帽直接绘制带 alpha 的实色圆角，避免不透明梯度混色吃掉壁纸通透感
                if (wpAlpha > 0) {
                    canvas.drawRoundRect(drawRect, radius, radius, capPaint)
                }
                if (keyCapStyle == KeyCapStyle.EMBOSSED) {
                    val halfStroke = dp(0.5f)
                    outlinePaint.color = ImeTheme.keyOutline
                    outlinePaint.strokeWidth = dp(1f)
                    tmpRectF.set(
                        drawRect.left + halfStroke,
                        drawRect.top + halfStroke,
                        drawRect.right - halfStroke,
                        drawRect.bottom - halfStroke,
                    )
                    canvas.drawRoundRect(tmpRectF, (radius - halfStroke).coerceAtLeast(0f), (radius - halfStroke).coerceAtLeast(0f), outlinePaint)
                }
            } else {
                // 材质：键帽内部极轻的纵向明暗渐变，替代平涂；不再在顶部画一条横线
                val capBase = capPaint.color
                val capGloss = if (key.kind == KeyKind.PRIMARY || key.kind == KeyKind.ENTER) 0.08f else 0.16f
                val capTop = ColorUtils.blendARGB(capBase, ImeTheme.card, if (isPressed) 0.04f else capGloss)
                val capBottom = ColorUtils.blendARGB(capBase, ImeTheme.keyboardCanvas, if (isPressed) 0.16f else 0.09f)
                capGradPaint.shader = keyGradient(drawRect.top, drawRect.bottom, capTop, capBottom)
                canvas.drawRoundRect(drawRect, radius, radius, capGradPaint)
                if (keyCapStyle == KeyCapStyle.EMBOSSED) {
                    val halfStroke = dp(0.5f)
                    outlinePaint.color = ImeTheme.keyOutline
                    outlinePaint.strokeWidth = dp(1f)
                    tmpRectF.set(
                        drawRect.left + halfStroke,
                        drawRect.top + halfStroke,
                        drawRect.right - halfStroke,
                        drawRect.bottom - halfStroke,
                    )
                    canvas.drawRoundRect(tmpRectF, (radius - halfStroke).coerceAtLeast(0f), (radius - halfStroke).coerceAtLeast(0f), outlinePaint)
                }
            }

            val ink =
                when {
                    spaceSliding -> ImeTheme.accentText
                    key.kind == KeyKind.PRIMARY -> WanwenSpec.COLOR_PRIMARY_INK
                    actionEnter || key.kind == KeyKind.ENTER -> WanwenSpec.COLOR_ENTER_ACTION_INK
                    key.action is KeyAction.Shift && shiftLocked -> ImeTheme.accentText
                    isPressed -> WanwenSpec.COLOR_PRESSED_INK
                    else -> WanwenSpec.COLOR_KEY_TEXT
                }
            val icon = key.icon
            // 非空格键的墨迹（字 / 图标 / 角标 / 麦克风）在空格滑移期整体淡化到 35%；键帽本体不淡化不变形
            val dimInk = cursorSlideActive && !spaceSliding
            val dimLayer =
                if (dimInk) {
                    slideDimRect.set(
                        drawRect.left - dp(1f),
                        drawRect.top - dp(1f),
                        drawRect.right + dp(1f),
                        drawRect.bottom + dp(1f),
                    )
                    canvas.saveLayerAlpha(slideDimRect, SLIDE_DIM_INK_ALPHA)
                } else {
                    -1
                }
            if (spaceSliding) {
                drawCursorSlideArt(canvas, drawRect)
            } else if (actionEnter) {
                textPaint.typeface = keyTypeface
                textPaint.color = ink
                textPaint.textSize = sp(WanwenSpec.FONT_ENTER_ACTION_SP * keyFontScale)
                // 按墨迹居中，不按 em 框：CJK 字在 em 框里偏下，按基线画会低 1.9dp（实测）
                drawInkCentered(canvas, enterLabel, drawRect.centerX(), drawRect.centerY())
            } else if (key.action is KeyAction.ToggleAscii) {
                // 中/英：两行字竖排，当前态变绿（微信就是这么标的，比地球图形直白）
                drawLangLabel(canvas, drawRect, ink)
            } else if (icon != null) {
                drawIcon(canvas, icon, drawRect, ink)
            } else {
                drawKeyLabel(canvas, key, drawRect, ink)
            }

            if (key.mic && !spaceSliding) drawKeyMic(canvas, drawRect, if (isPressed) ink else ImeTheme.inkTertiary)

            val cornerSpec = visibleCornerOf(key)
            if (cornerSpec != null) {
                drawCorner(canvas, drawRect, cornerSpec.first, cornerSpec.second, cornerSpec.third)
            }

            if (key.action is KeyAction.Shift && (shiftArmed || shiftLocked)) {
                drawShiftUnderline(canvas, drawRect)
            }
            if (dimLayer >= 0) canvas.restoreToCount(dimLayer)
        }
        drawDebugOverlay(canvas)
        drawOneHandBar(canvas)
    }

    /**
     * 空格滑移光标的极简视觉（alpha73）：无文字、无实心三角、不整块涂绿。
     *
     * 空格键保持按压态键帽底色，叠加一圈 1dp 主题色微光描边；键心画 `<` · `>` 双向细线
     * 箭头（总宽约 46dp）与中心短竖点。最近一步往哪边滑，对应侧高亮强调色，另一侧留淡灰。
     */
    private fun drawCursorSlideArt(
        canvas: Canvas,
        rect: RectF,
    ) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val radius = dp(geometry.radiusDp)

        // 1dp 主题色微光外框（贴合键帽内缘，不改变轮廓）
        slidePaint.color = ColorUtils.setAlphaComponent(ImeTheme.accentText, 72)
        slidePaint.strokeWidth = dp(1f)
        slideDimRect.set(
            rect.left + dp(0.5f),
            rect.top + dp(0.5f),
            rect.right - dp(0.5f),
            rect.bottom - dp(0.5f),
        )
        canvas.drawRoundRect(slideDimRect, radius, radius, slidePaint)

        // 双向轻箭头：每侧宽 4.5dp、高 10dp，整体中心距 18dp → 总宽约 40.5dp
        slidePaint.strokeWidth = dp(1.5f)
        val armW = dp(4.5f)
        val armH = dp(5f)
        val gapX = dp(18f)

        val leftColor =
            if (cursorSlideDir < 0) {
                ImeTheme.accentText
            } else {
                ColorUtils.setAlphaComponent(ImeTheme.inkTertiary, 170)
            }
        slidePaint.color = leftColor
        val leftX = cx - gapX
        canvas.drawLine(leftX + armW, cy - armH, leftX, cy, slidePaint)
        canvas.drawLine(leftX, cy, leftX + armW, cy + armH, slidePaint)

        val rightColor =
            if (cursorSlideDir > 0) {
                ImeTheme.accentText
            } else {
                ColorUtils.setAlphaComponent(ImeTheme.inkTertiary, 170)
            }
        slidePaint.color = rightColor
        val rightX = cx + gapX
        canvas.drawLine(rightX - armW, cy - armH, rightX, cy, slidePaint)
        canvas.drawLine(rightX, cy, rightX - armW, cy + armH, slidePaint)

        // 居中微动短竖点（不写文字）
        slidePaint.color =
            if (cursorSlideDir == 0) {
                ImeTheme.inkTertiary
            } else {
                ColorUtils.setAlphaComponent(ImeTheme.accentText, 190)
            }
        slidePaint.strokeWidth = dp(1.6f)
        canvas.drawLine(cx, cy - dp(2f), cx, cy + dp(2f), slidePaint)
    }

    /**
     * 单态居中中英文键：简体显示「简」、繁体显示「繁」、英文显示「En」。
     * 字号与字重严格复用旁边功能键（符 / 123）的同一套 `FONT_FUNCTION_LABEL_SP * keyFontScale` 与 `keyTypeface`。
     */
    private fun drawLangLabel(
        canvas: Canvas,
        rect: RectF,
        ink: Int,
    ) {
        val label =
            when {
                asciiMode -> "En"
                traditionalMode -> "繁"
                else -> "简"
            }
        val t = langAnimT
        val scale = if (t < 1f) 0.90f + 0.10f * t else 1f
        val baseSize = minOf(sp(WanwenSpec.FONT_FUNCTION_LABEL_SP * keyFontScale), rect.width() * 0.56f, rect.height() * 0.52f)
        val pressed = ink == WanwenSpec.COLOR_PRESSED_INK
        textPaint.textSize = baseSize * scale
        textPaint.typeface = keyTypeface
        textPaint.color =
            when {
                pressed -> WanwenSpec.COLOR_PRESSED_INK
                asciiMode -> WanwenSpec.COLOR_LANG_ACTIVE
                else -> ink
            }
        drawInkCentered(canvas, label, rect.centerX(), rect.centerY())
    }

    /** 按墨迹框居中（不是按 em 框）：字形实际占的上下沿对准目标中心线 */
    private fun drawInkCentered(
        canvas: Canvas,
        text: String,
        cx: Float,
        cy: Float,
    ) {
        textPaint.getTextBounds(text, 0, text.length, inkBounds)
        val baseline = cy - (inkBounds.top + inkBounds.bottom) / 2f
        // 水平方向也必须补墨迹偏移：`Align.CENTER` 居中的是**字宽**（advance），不是墨迹。
        // CJK 逗号「，」的墨迹整个偏在字框左侧，只按 advance 居中会左偏 13.75px（实测）；
        // 拉丁字母偏得少（1–2px），所以这个问题一直被肉眼漏掉。
        // 推导：CENTER 下墨迹中心 = x − advance/2 + (inkLeft+inkRight)/2 ⇒ 要它等于 cx，
        // 得 x = cx + advance/2 − (inkLeft+inkRight)/2（不是 cx − 平均，那样会再左偏半个字宽）。
        val advance = textPaint.measureText(text)
        val x = cx + advance / 2f - (inkBounds.left + inkBounds.right) / 2f
        val strokeColor = ImeTheme.wallpaperTextStrokeColor
        if (strokeColor != 0 && textPaint.color != WanwenSpec.COLOR_ENTER_ACTION_INK && textPaint.color != WanwenSpec.COLOR_PRIMARY_INK) {
            textStrokePaint.color = strokeColor
            textStrokePaint.textSize = textPaint.textSize
            textStrokePaint.typeface = textPaint.typeface
            textStrokePaint.strokeWidth = dp(1.6f)
            canvas.drawText(text, x, baseline, textStrokePaint)
        }
        canvas.drawText(text, x, baseline, textPaint)
    }

    // ---- 键面字（两段式：角标带 + 主字带）----

    /** 键面字的基准字号（sp）：回车动作字 / 空格两字 / 字母 / 功能键各一档，乘以 [keyFontScale] */
    private fun labelSizeSpOf(key: Key): Float =
        when {
            key.kind == KeyKind.ENTER && enterIsAction -> WanwenSpec.FONT_ENTER_ACTION_SP
            key.labelSp > 0f -> key.labelSp
            key.kind == KeyKind.LETTER -> WanwenSpec.FONT_KEY_LABEL_SP
            else -> WanwenSpec.FONT_FUNCTION_LABEL_SP
        } * keyFontScale

    /** 计算该键当前应绘制的角标（text, asciiText, tertiary）；返回 null 表示不绘制角标 */
    private fun visibleCornerOf(key: Key): Triple<String, String, Boolean>? {
        val numberRowLayout = layout.id == "letters" && layout.rowCount > 4
        val isLetter = key.kind == KeyKind.LETTER && key.label.length == 1 && key.label[0] in 'a'..'z'
        if (!asciiMode && isLetter && shuangpinHints.isNotEmpty()) {
            val hint = shuangpinHints[key.label[0]]
            if (!hint.isNullOrEmpty()) return Triple(hint, hint, true)
        }
        if (key.corner.isEmpty()) return null
        val isRedundantDigitCorner = key.corner.length == 1 && key.corner[0] in '0'..'9'
        if (numberRowLayout && isLetter && isRedundantDigitCorner) return null
        if (!showKeyCornerHints && !key.cornerTertiary) return null
        return Triple(key.corner, key.cornerAscii, key.cornerTertiary)
    }

    /**
     * 当前这一层所有角标共用的**最坏墨迹高**（px）：键位表一换就重算。
     *
     * 必须取最坏值而不是逐字测量：`-` 只有 1dp 高、`(` 有 9.6dp，逐字算会让两个键的主字
     * 顶到不同高度，一排字高低不齐（旧版角标「忽高忽低」就是这么来的）。
     */
    private var cornerBandInkHeight: Float = 0f

    private fun measureCornerBand(): Float {
        val glyphs = StringBuilder()
        for (row in layout.rows) {
            for (key in row.keys) {
                val spec = visibleCornerOf(key) ?: continue
                if (spec.first.isNotEmpty()) glyphs.append(spec.first)
                if (spec.second.isNotEmpty()) glyphs.append(spec.second)
            }
        }
        if (glyphs.isEmpty()) return 0f
        cornerPaint.textSize = sp(WanwenSpec.FONT_CORNER_SP)
        cornerPaint.getTextBounds(glyphs.toString(), 0, glyphs.length, inkBounds)
        return inkBounds.height().toFloat()
    }

    /**
     * 主字墨迹中心（px）：有角标的键按两段式摆，没有角标的键仍按键心居中。
     *
     * 放不下时逐档缩字号（最多让到 [MIN_LABEL_SP]），保证 44dp 键也不重叠——
     * 「靠加高键区掩盖」是主人明确不要的做法。
     *
     * @return 最终字号（sp）→ 墨迹中心 y（px）
     */
    private fun labelLayout(
        key: Key,
        rect: RectF,
        text: String,
        sizeSp: Float,
    ): Pair<Float, Float> {
        val maxW = (rect.width() - dp(4f)).coerceAtLeast(1f)
        val maxH = (rect.height() - dp(6f)).coerceAtLeast(1f)
        var size = sizeSp
        val hasVisibleCorner = visibleCornerOf(key) != null
        if (!hasVisibleCorner) {
            while (size > 10f) {
                textPaint.textSize = sp(size)
                textPaint.getTextBounds(text, 0, text.length, inkBounds)
                val w = max(textPaint.measureText(text), inkBounds.width().toFloat())
                if (w <= maxW && inkBounds.height().toFloat() <= maxH) break
                size = (size - 0.5f).coerceAtLeast(10f)
            }
            return size to rect.centerY()
        }
        var placement = placementFor(text, rect, size)
        while (size > 11f) {
            textPaint.textSize = sp(size)
            val w = textPaint.measureText(text)
            val needShrink = placement.overflow || w > maxW
            if (!needShrink) break
            size = (size - 0.5f).coerceAtLeast(11f)
            placement = placementFor(text, rect, size)
        }
        // 兜底钳制：极端矮键帽下即使仍有溢出，主字底沿也绝不越出键帽底边（留 ≥2dp 呼吸）
        textPaint.textSize = sp(size)
        textPaint.getTextBounds(text, 0, text.length, inkBounds)
        val halfH = inkBounds.height() / 2f
        val safeMaxY = (rect.bottom - dp(2f) - halfH).coerceAtLeast(rect.centerY())
        val safeCenterY = placement.centerY.coerceAtMost(safeMaxY)
        return size to safeCenterY
    }

    private fun placementFor(
        text: String,
        rect: RectF,
        sizeSp: Float,
    ): KeyLabelBands.Placement {
        textPaint.textSize = sp(sizeSp)
        textPaint.getTextBounds(text, 0, text.length, inkBounds)
        return KeyLabelBands.place(
            keyTop = rect.top,
            keyBottom = rect.bottom,
            keyCenterY = rect.centerY(),
            cornerInkHeight = cornerBandInkHeight,
            mainInkHeight = inkBounds.height().toFloat(),
            density = density,
        )
    }

    /** 画键面字：统一按**墨迹包围盒**居中（字母 / 数字 / 功能键同一口径） */
    private fun drawKeyLabel(
        canvas: Canvas,
        key: Key,
        rect: RectF,
        ink: Int,
    ) {
        val text = displayLabel(key)
        if (text.isEmpty()) return
        textPaint.typeface = keyTypeface
        val (sizeSp, centerY) = labelLayout(key, rect, text, labelSizeSpOf(key))
        textPaint.color = ink
        textPaint.textSize = sp(sizeSp)
        drawInkCentered(canvas, text, rect.centerX(), centerY)
    }

    // ---- 调试：键位几何自证（开关见 [debugOverlay]）----

    /** 键面字的「实际画什么」：图标 / 中英双字返回 null（它们不是单段文本，不参与墨迹居中判据） */
    private fun textOf(key: Key): String? =
        when {
            key.kind == KeyKind.ENTER && enterIsAction -> enterLabel
            key.action is KeyAction.ToggleAscii -> null
            key.icon != null -> null
            else -> displayLabel(key).ifEmpty { null }
        }

    /** 墨迹框的绝对坐标：按「墨迹居中」反推，与 [drawKeyLabel] 同一套算法 */
    private fun inkBoxOf(key: Key, rect: RectF): FloatArray? {
        val text = textOf(key) ?: return null
        val (sizeSp, cy) = labelLayout(key, rect, text, labelSizeSpOf(key))
        textPaint.textSize = sp(sizeSp)
        textPaint.getTextBounds(text, 0, text.length, inkBounds)
        val h = inkBounds.height().toFloat()
        val cx = rect.centerX()
        return floatArrayOf(cx + inkBounds.left, cy - h / 2f, cx + inkBounds.right, cy + h / 2f)
    }

    /** 角标的墨迹矩形（与 [drawCorner] 同一套算法）：量主字时要把这块排除掉 */
    private fun cornerBoxOf(key: Key, rect: RectF): FloatArray? {
        val spec = visibleCornerOf(key) ?: return null
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.textAlign = Paint.Align.LEFT
        p.textSize = sp(WanwenSpec.FONT_CORNER_SP)
        val corner = if (asciiMode && spec.second.isNotEmpty()) spec.second else spec.first
        p.getTextBounds(corner, 0, corner.length, inkBounds)
        // 与 drawCorner 完全同一套：水平居中、墨迹上沿钉在 CORNER_TOP_DP
        val x = rect.centerX() - (inkBounds.left + inkBounds.right) / 2f
        val inkTop = rect.top + dp(WanwenSpec.CORNER_TOP_DP)
        val baseline = inkTop - inkBounds.top
        return floatArrayOf(
            x + inkBounds.left,
            inkTop,
            x + inkBounds.right,
            baseline + inkBounds.bottom,
        )
    }

    /** 命中区（与 PointerTracker.HitArea 同一条口径：可见矩形外扩半个键距，贴边夹到屏幕） */
    private fun hitBoxOf(rect: RectF): FloatArray {
        val ratio = tracker.hitExpandRatio
        val gapX = dp(geometry.gapHDp) * ratio
        val gapY = dp(geometry.gapVDp) * ratio
        val l = max(rect.left, 0f)
        val t = max(rect.top, 0f)
        val r = min(rect.right, width.toFloat())
        val b = min(rect.bottom, height.toFloat())
        return floatArrayOf(
            max(l - gapX, 0f),
            max(t - gapY, 0f),
            min(r + gapX, width.toFloat()),
            min(b + gapY, height.toFloat()),
        )
    }

    private fun csv(array: FloatArray): String =
        array.joinToString(",") { String.format(java.util.Locale.US, "%.1f", it) }

    /** 这个键画的是什么：T=文本 / I=图标 / L=中英双字 / M=带麦克风的键（墨迹偏心是设计） */
    private fun modeOf(key: Key): String =
        when {
            key.kind == KeyKind.ENTER && enterIsAction -> "T"
            key.mic -> "M"
            key.action is KeyAction.ToggleAscii -> "L"
            key.icon != null -> "I"
            textOf(key) != null -> "T"
            else -> "-"
        }

    /**
     * 把全部键的几何逐行打到 logcat（tag `WanwenKeys`），供 `scripts/measure-keyboard.py` 解析。
     *
     * **一行一个键**：logcat 单行上限约 4 KB，44 个键塞一行会被截断，
     * 截断的 JSON 解析失败却「看起来有输出」，正是最难查的那种假绿。
     *
     * 行格式：`K|<i>|<kind>|<mode>|<label>|<cap l,t,r,b>|<hit l,t,r,b>|<corner l,t,r,b 或 ->`
     * 首行：`G|<w>|<h>|<density>|<count>|<screenX>|<screenY>`（后两个＝本控件在屏幕上的左上角，
     * 脚本据此把键帽矩形换算到整屏截图的像素坐标）
     *
     * **这里不输出墨迹框**：墨迹必须从真实截图里量。若由代码按同一公式反推，
     * 那就成了「自己证明自己」——量出来的 Δ 恒等于 0，改错了也发现不了。
     */
    private fun dumpKeyGeometry() {
        if (!debugDump || placedKeys.isEmpty() || width == 0) return
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        Timber.tag("WanwenKeys").i("G|%d|%d|%.2f|%d|%d|%d", width, height, density, placedKeys.size, loc[0], loc[1])
        for ((index, placed) in placedKeys.withIndex()) {
            val cap = floatArrayOf(placed.rect.left, placed.rect.top, placed.rect.right, placed.rect.bottom)
            Timber
                .tag("WanwenKeys")
                .i(
                    "K|%d|%s|%s|%s|%s|%s|%s",
                    index,
                    placed.key.kind.name,
                    modeOf(placed.key),
                    textOf(placed.key) ?: "-",
                    csv(cap),
                    csv(hitBoxOf(placed.rect)),
                    cornerBoxOf(placed.key, placed.rect)?.let { csv(it) } ?: "-",
                )
        }
    }

    /** 调试图层：键帽黑框 / 命中区红虚线 / 墨迹蓝框 / 键心十字 / 序号 */
    private fun drawDebugOverlay(canvas: Canvas) {
        if (!debugOverlay) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f }
        val dash = android.graphics.DashPathEffect(floatArrayOf(dp(4f), dp(3f)), 0f)
        val indexPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = sp(7f)
                color = 0xFFB42318.toInt()
            }
        for ((index, placed) in placedKeys.withIndex()) {
            val r = placed.rect
            p.color = 0xFF101828.toInt()
            p.pathEffect = null
            canvas.drawRect(r, p)
            val hit = hitBoxOf(r)
            p.color = 0xFFE5484D.toInt()
            p.pathEffect = dash
            canvas.drawRect(hit[0], hit[1], hit[2], hit[3], p)
            p.pathEffect = null
            inkBoxOf(placed.key, r)?.let { ink ->
                p.color = 0xFF1D6FF2.toInt()
                canvas.drawRect(ink[0] - 1f, ink[1] - 1f, ink[2] + 1f, ink[3] + 1f, p)
            }
            p.color = 0xFFB5179E.toInt()
            canvas.drawLine(r.centerX() - dp(6f), r.centerY(), r.centerX() + dp(6f), r.centerY(), p)
            canvas.drawLine(r.centerX(), r.centerY() - dp(6f), r.centerX(), r.centerY() + dp(6f), p)
            canvas.drawText(index.toString(), r.left + dp(3f), r.top + sp(9f), indexPaint)
        }
    }

    /** 九键左列合并槽：一整条功能灰块，里面竖排 4 项，可上下滑；选中项用 accentSoft 高亮 */
    private fun drawT9Rail(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
    ) {
        t9RailRect = rect
        val hasWp = ImeTheme.hasWallpaper
        val wpAlpha = if (hasWp) ImeTheme.wallpaperKeyAlpha else 100
        if (keyCapStyle != KeyCapStyle.BORDERLESS && !(hasWp && wpAlpha < ImeWallpaperLogic.HIDE_SHADOW_ALPHA_THRESHOLD)) {
            shadowPaint.color = WanwenSpec.COLOR_KEY_SHADOW_SOFT
            tmpRectF.set(rect.left, rect.top + dp(2.5f), rect.right, rect.bottom + dp(2.5f))
            canvas.drawRoundRect(tmpRectF, radius, radius, shadowPaint)
            shadowPaint.color = WanwenSpec.COLOR_KEY_SHADOW
            tmpRectF.set(rect.left, rect.top + dp(1f), rect.right, rect.bottom + dp(1f))
            canvas.drawRoundRect(tmpRectF, radius, radius, shadowPaint)
        }
        val base = WanwenSpec.COLOR_FUNCTION_CAP
        if (hasWp && wpAlpha < 100) {
            if (wpAlpha > 0) {
                capPaint.color = ImeWallpaperLogic.applyKeyCapAlpha(base, wpAlpha)
                canvas.drawRoundRect(rect, radius, radius, capPaint)
            }
        } else {
            capGradPaint.shader =
                keyGradient(
                    rect.top,
                    rect.bottom,
                    ColorUtils.blendARGB(base, ImeTheme.card, 0.16f),
                    ColorUtils.blendARGB(base, ImeTheme.keyboardCanvas, 0.09f),
                )
            canvas.drawRoundRect(rect, radius, radius, capGradPaint)
        }
        val items = t9RailItems
        if (items.isEmpty()) return
        val itemH = rect.height() / t9RailVisible
        if (itemH <= 0f) return
        val maxScroll = t9RailMaxScroll()
        val scroll = t9RailScrollY.coerceIn(0f, maxScroll)
        t9RailScrollY = scroll
        val inset = dp(3f)
        canvas.save()
        canvas.clipRect(rect.left, rect.top, rect.right, rect.bottom)
        val first = (scroll / itemH).toInt().coerceAtLeast(0)
        val last = min(items.lastIndex, ((scroll + rect.height()) / itemH).toInt())
        for (idx in first..last) {
            val text = items[idx]
            val top = rect.top + idx * itemH - scroll
            val selected = text == t9RailSelected
            if (selected) {
                t9RailScratch.set(rect.left + inset, top + dp(2f), rect.right - inset, top + itemH - dp(2f))
                capPaint.color = ImeTheme.accentSoft
                canvas.drawRoundRect(t9RailScratch, dp(6f), dp(6f), capPaint)
            }
            textPaint.textSize = sp(16f)
            textPaint.color = if (selected) ImeTheme.accentText else ImeTheme.ink
            drawInkCentered(canvas, text, rect.centerX(), top + itemH / 2f)
        }
        canvas.restore()
        // 还有更多项时画一条极淡的滚动提示
        if (scroll < maxScroll - 0.5f) {
            capPaint.color = ImeTheme.inkTertiary
            canvas.drawCircle(rect.centerX(), rect.bottom - dp(6f), dp(1.3f), capPaint)
        }
    }

    /**
     * 角标：10sp `#6C7076`，墨迹上沿钉在 [WanwenSpec.CORNER_TOP_DP]、水平按墨迹居中。
     *
     * 与旧版的差别只有一条但很关键：以前基线按 **em 框** 算（`top − fontMetrics.ascent`），
     * `(` `)` `;` 这些字的墨迹会落到基线以下，44dp 键上正好压到主字；现在按**墨迹**锚定，
     * 「角标带」的下沿就是这条带子的真实下沿，主字带据此让位（见 [KeyLabelBands]）。
     */
    private fun drawOneHandBar(canvas: Canvas) {
        val frame = oneHandFrame ?: return
        canvas.drawRect(frame.stripLeftPx, 0f, frame.stripRightPx, height.toFloat(), oneHandBarPaint)
        val side = if (oneHandMode == OneHandMode.LEFT) PhIcon.CARET_RIGHT else PhIcon.CARET_LEFT
        canvas.drawRoundRect(frame.switchRect, dp(10f), dp(10f), oneHandButtonPaint)
        canvas.drawRoundRect(frame.resetRect, dp(10f), dp(10f), oneHandButtonPaint)
        val iconPad = dp(9f)
        tmpRectF.set(frame.switchRect)
        tmpRectF.inset(iconPad, iconPad)
        GlyphArt.drawPhosphor(canvas, side, tmpRectF, ImeTheme.ink)
        tmpRectF.set(frame.resetRect)
        tmpRectF.inset(iconPad, iconPad)
        GlyphArt.drawPhosphor(canvas, PhIcon.ARROWS_CLOCKWISE, tmpRectF, ImeTheme.ink)
    }

    private fun drawCorner(
        canvas: Canvas,
        rect: RectF,
        text: String,
        textAscii: String,
        tertiary: Boolean = false,
    ) {
        val shown = if (asciiMode && textAscii.isNotEmpty()) textAscii else text
        val cornerFit = minOf(1f, rect.width() / dp(28f), rect.height() / dp(38f)).coerceIn(0.78f, 1f)
        cornerPaint.color = if (tertiary) ImeTheme.inkTertiary else WanwenSpec.COLOR_CORNER
        cornerPaint.textSize = sp(WanwenSpec.FONT_CORNER_SP * cornerFit)
        cornerPaint.getTextBounds(shown, 0, shown.length, inkBounds)
        // 水平按墨迹居中（每个字的左右留白不同，按 em 框居中会忽左忽右）
        val x = rect.centerX() - (inkBounds.left + inkBounds.right) / 2f
        // 在角标带 [CORNER_TOP_DP, CORNER_TOP_DP + cornerBandInkHeight] 内垂直居中：
        // `-`/`.`/`…` 等矮符号不再紧贴键顶飘浮，高符号（`(`/`/`）依然锚在角标带内不压主字。
        val bandTop = rect.top + dp(WanwenSpec.CORNER_TOP_DP)
        val bandCenter = bandTop + max(cornerBandInkHeight, inkBounds.height().toFloat()) / 2f
        val baseline = bandCenter - (inkBounds.top + inkBounds.bottom) / 2f
        canvas.drawText(shown, x, baseline, cornerPaint)
    }

    /**
     * 空格键**正中**那枚麦克风：18dp 线性图标，按墨迹居中画在键帽中心。
     *
     * 命中区就是**整枚空格**：短按 = 空格、长按 450ms = 语音（见 GestureEvent 的分流），
     * 不再有「右端一条 44dp 的独立命中区」——那套的做法是「画在右边、点右边才算」，
     * 与「空格正中放麦克风」的口径冲突。
     */
    private fun drawKeyMic(
        canvas: Canvas,
        rect: RectF,
        color: Int,
    ) {
        val size = dp(WanwenSpec.KEY_MIC_SIZE_DP)
        val cx = rect.centerX()
        val cy = rect.centerY()
        tmpRectF.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        GlyphArt.draw(
            canvas,
            Glyph.MIC,
            tmpRectF,
            color,
        )
    }

    /** 上档就绪 / 锁定：键下加一道 18×2dp 的横线（锁定时用强调墨绿） */
    private fun drawShiftUnderline(
        canvas: Canvas,
        rect: RectF,
    ) {
        val halfW = dp(9f)
        val y = rect.bottom - dp(7f)
        capPaint.color = if (shiftLocked) ImeTheme.accentText else WanwenSpec.COLOR_KEY_TEXT
        tmpRectF.set(rect.centerX() - halfW, y, rect.centerX() + halfW, y + dp(2f))
        canvas.drawRoundRect(
            tmpRectF,
            dp(1f),
            dp(1f),
            capPaint,
        )
    }

    /**
     * 键帽图形：统一 20dp 边长、1.8dp 线宽，形状全部走 [GlyphArt]——
     * 与工具栏、候选栏上画的同一枚图标共用一份几何，不手绘第三份。
     */
    private fun drawIcon(
        canvas: Canvas,
        icon: KeyIcon,
        rect: RectF,
        color: Int,
    ) {
        val size = dp(if (icon == KeyIcon.BACKSPACE) WanwenSpec.KEY_ICON_BACKSPACE_DP else WanwenSpec.KEY_ICON_DP)
        // 退格光学左移已统一收口到 GlyphArt.OPTICAL_OFFSET_X，此处不再重复叠加
        iconRect.set(
            rect.centerX() - size / 2f,
            rect.centerY() - size / 2f,
            rect.centerX() + size / 2f,
            rect.centerY() + size / 2f,
        )
        val glyph =
            when (icon) {
                KeyIcon.BACKSPACE -> Glyph.BACKSPACE
                KeyIcon.ENTER -> Glyph.ENTER
                KeyIcon.SHIFT -> Glyph.SHIFT_KEY
                KeyIcon.LANG -> Glyph.LANG
                KeyIcon.EMOJI -> Glyph.EMOJI
                KeyIcon.ARROW_LEFT -> Glyph.ARROW_LEFT
            }
        GlyphArt.draw(canvas, glyph, iconRect, color, dp(WanwenSpec.KEY_ICON_STROKE_DP), linePaint)
    }

    /** 左列合并槽自己吃掉触摸：像素跟手、惯性 fling、点选一项（不进入键帽 tracker） */
    private fun handleT9RailTouch(event: MotionEvent): Boolean {
        if (t9RailPointerId >= 0) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    t9RailVelocityTracker?.addMovement(event)
                    val rect = t9RailRect ?: return true
                    val dy = event.y - t9RailLastY
                    t9RailLastY = event.y
                    if (!t9RailMoved && kotlin.math.abs(event.y - t9RailDownY) > dp(4f)) t9RailMoved = true
                    if (t9RailMoved) {
                        val maxScroll = t9RailMaxScroll()
                        val next = (t9RailScrollY - dy).coerceIn(0f, maxScroll)
                        if (next != t9RailScrollY) {
                            t9RailScrollY = next
                            invalidate()
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val rect = t9RailRect
                    if (!t9RailMoved && rect != null) {
                        val itemH = rect.height() / t9RailVisible
                        if (itemH > 0f && t9RailItems.isNotEmpty()) {
                            val idx =
                                ((event.y - rect.top + t9RailScrollY) / itemH)
                                    .toInt()
                                    .coerceIn(0, t9RailItems.lastIndex)
                            onT9RailPick?.invoke(t9RailItems[idx])
                        }
                    } else if (t9RailMoved) {
                        var vy = 0f
                        t9RailVelocityTracker?.let {
                            it.computeCurrentVelocity(1000, dp(4000f))
                            vy = it.yVelocity
                        }
                        if (kotlin.math.abs(vy) > dp(60f)) {
                            val maxScroll = t9RailMaxScroll()
                            t9RailScroller.fling(
                                0,
                                t9RailScrollY.roundToInt(),
                                0,
                                (-vy).roundToInt(),
                                0,
                                0,
                                0,
                                maxScroll.roundToInt(),
                            )
                            postInvalidateOnAnimation()
                        }
                    }
                    resetT9RailTouch()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    resetT9RailTouch()
                    return true
                }
                else -> return true
            }
        }
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return false
        val rail =
            placedKeys.firstOrNull {
                it.key.action is KeyAction.T9Rail && it.rect.contains(event.x, event.y)
            } ?: return false
        t9RailScroller.abortAnimation()
        t9RailPointerId = event.getPointerId(0)
        t9RailDownY = event.y
        t9RailLastY = event.y
        t9RailMoved = false
        t9RailRect = rail.rect
        t9RailVelocityTracker?.recycle()
        t9RailVelocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
        return true
    }

    private fun resetT9RailTouch() {
        t9RailPointerId = -1
        t9RailRect = null
        t9RailMoved = false
        t9RailVelocityTracker?.recycle()
        t9RailVelocityTracker = null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (placedKeys.isEmpty()) rebuildGeometry()
        if (placedKeys.isEmpty()) return false
        val hand = oneHandFrame
        if (hand != null && oneHandMode.isActive) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (hand.containsSwitch(event.x, event.y)) {
                        oneHandActiveControl = 1
                        return true
                    }
                    if (hand.containsReset(event.x, event.y)) {
                        oneHandActiveControl = 2
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (oneHandActiveControl != 0) return true
                }
                MotionEvent.ACTION_UP -> {
                    if (oneHandActiveControl == 1) {
                        oneHandActiveControl = 0
                        if (hand.containsSwitch(event.x, event.y)) {
                            onOneHandSwitch?.invoke()
                        }
                        return true
                    }
                    if (oneHandActiveControl == 2) {
                        oneHandActiveControl = 0
                        if (hand.containsReset(event.x, event.y)) {
                            onOneHandReset?.invoke()
                        }
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (oneHandActiveControl != 0) {
                        oneHandActiveControl = 0
                        return true
                    }
                }
            }
        }
        if (handleT9RailTouch(event)) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 首帧就要低延迟：按 vsync 批投会多压一帧，快打时这一帧就是「按了没反应」
                requestUnbufferedDispatch(event)
                val id = event.getPointerId(0)
                lastTouchSize = event.getSize(0)
                lastTouchTool = event.getToolType(0)
                lastTouchFlags = event.flags
                downPoints[id] = floatArrayOf(event.x, event.y)
                // 不再拿未校准的 event.getSize() 过滤手掌（部分华为/EMUI/HarmonyOS 固件恒报 1.0f 导致全键失灵）
                tracker.down(id, event.x, event.y, event.eventTime, 0f)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // 第二根手指：**只新增**自己那条轨迹，绝不取消别人的（旧实现正是在这里丢字）
                val index = event.actionIndex
                val id = event.getPointerId(index)
                lastTouchSize = event.getSize(index)
                lastTouchTool = event.getToolType(index)
                lastTouchFlags = event.flags
                downPoints[id] = floatArrayOf(event.getX(index), event.getY(index))
                tracker.down(id, event.getX(index), event.getY(index), event.eventTime, 0f)
            }

            MotionEvent.ACTION_MOVE -> {
                // MOVE 的 actionIndex 恒为 0；这一帧带的是**所有**指针的最新坐标，
                // 所以按 pointerId 逐条更新各自的轨迹（不是全清，也不是只认第 0 根手指）
                for (index in 0 until event.pointerCount) {
                    tracker.move(
                        event.getPointerId(index),
                        event.getX(index),
                        event.getY(index),
                        event.eventTime,
                    )
                }
                updateVoiceDrag(event)
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                tracker.up(event.getPointerId(index), event.getX(index), event.getY(index), event.eventTime)
                downPoints.remove(event.getPointerId(index))
            }

            MotionEvent.ACTION_UP -> {
                tracker.up(event.getPointerId(0), event.x, event.y, event.eventTime)
                downPoints.remove(event.getPointerId(0))
            }

            MotionEvent.ACTION_CANCEL -> {
                downPoints.clear()
                tracker.cancelAll()
            }

            else -> return super.onTouchEvent(event)
        }
        return true
    }

    /**
     * tracker 的语义事件 → 本控件的动作。
     *
     * 键位一律用 [PlacedKey] 下标定位；键位表刚换过、事件还在路上时 [placedAt] 返回 null，忽略即可。
     */
    private fun onGesture(event: GestureEvent) {
        when (event) {
            is GestureEvent.Down -> {
                pressedByPointer[event.pointerId] = event.keyId
                val key = placedAt(event.keyId)?.key
                performHaptic(role = hapticRoleFor(key), key = key)
                placedAt(event.keyId)?.let {
                    invalidateKey(it.rect)
                    showBubble(it, event.pointerId)
                }
            }

            is GestureEvent.Repeat -> placedAt(event.keyId)?.let { onKey(it.key) }

            is GestureEvent.Tap -> placedAt(event.keyId)?.let { target ->
                // 「增强救回来的」：落点在键帽外、命中区内，且这一下真的结算成点按
                if (event.rescued) onRescueHit?.invoke()
                // 空格：短按永远是空格；语音只走「长按 450ms」（见 LongPressFired 分支）
                val key = target.key
                val updatedKey =
                    if (event.altLetter in 0..25 || event.rolloverOverlap || event.tapDownMs > 0L) {
                        key.copy(
                            spatialAlt = if (event.altLetter in 0..25) event.altLetter else -1,
                            spatialAltGap = if (event.altLetter in 0..25) event.altScoreGap else Float.POSITIVE_INFINITY,
                            spatialCredBonus = event.altCredibilityBonus,
                            spatialGapMax = event.altGapMax,
                            tapDownMs = event.tapDownMs,
                            tapUpMs = event.tapUpMs,
                            rolloverOverlap = event.rolloverOverlap,
                        )
                    } else {
                        key
                    }
                onKey(updatedKey)
            }

            is GestureEvent.LongPressFired -> {
                if (bubblePointerId == event.pointerId) emitBubble(null, "", false)
                val target = placedAt(event.keyId) ?: return
                val action = target.key.longPress ?: return
                performHaptic(role = HapticRole.TICK, longPress = true)
                if (action is KeyAction.Voice) {
                    // 长按空格：语音浮层由键盘自己接管（抬手即结束，见 GestureEvent.Up）。
                    // 语音不可用（没配置 / 没权限 / 没插件）时回落到空格：宁可没语音，也不能丢空格。
                    if (!openVoice(byHold = true, pointerId = event.pointerId)) {
                        onKey(target.key.copy(action = KeyAction.Space, longPress = null))
                    }
                } else {
                    onKey(target.key.copy(action = action, longPress = null))
                }
            }

            is GestureEvent.SwipeArmed -> {
                val target = placedAt(event.keyId)
                if (target != null && target.key.corner.isNotEmpty()) {
                    showCornerBubble(target, event.pointerId)
                } else if (bubblePointerId == event.pointerId) {
                    emitBubble(null, "", false)
                }
            }

            is GestureEvent.SwipeUp -> placedAt(event.keyId)?.let { target ->
                val upper = target.key.swipeUp ?: return@let
                val swipeKey = target.key.copy(action = upper, longPress = null)
                performHaptic(role = hapticRoleFor(target.key), key = swipeKey)
                onKey(swipeKey)
            }

            is GestureEvent.TapCancelled -> {
                if (bubblePointerId == event.pointerId) {
                    bubblePointerId = -1
                    emitBubble(null, "", false)
                }
            }

            is GestureEvent.BackspaceSwipe -> {
                when (event.phase) {
                    BackspaceSwipePhase.START -> {
                        deleteSwipeActive = true
                        lastDeleteSwipeSteps = 0
                        performHaptic(role = HapticRole.TICK, longPress = true)
                        onDeleteSwipe?.invoke(BackspaceSwipePhase.START, 0, false)
                    }
                    BackspaceSwipePhase.UPDATE -> {
                        if (event.steps > lastDeleteSwipeSteps) performHaptic(role = HapticRole.TICK)
                        lastDeleteSwipeSteps = event.steps
                        onDeleteSwipe?.invoke(BackspaceSwipePhase.UPDATE, event.steps, event.cancelled)
                    }
                    BackspaceSwipePhase.COMMIT -> {
                        deleteSwipeActive = false
                        lastDeleteSwipeSteps = 0
                        onDeleteSwipe?.invoke(BackspaceSwipePhase.COMMIT, event.steps, false)
                    }
                    BackspaceSwipePhase.CANCEL -> {
                        deleteSwipeActive = false
                        lastDeleteSwipeSteps = 0
                        onDeleteSwipe?.invoke(BackspaceSwipePhase.CANCEL, 0, true)
                    }
                }
            }

            is GestureEvent.SlideStep -> {
                val dir = if (event.delta < 0) -1 else if (event.delta > 0) 1 else 0
                val firstActivation = !cursorSlideActive
                if (firstActivation) {
                    cursorSlideActive = true
                    cursorSlidePointerId = event.pointerId
                }
                val dirChanged = cursorSlideDir != dir
                cursorSlideDir = dir
                if (firstActivation || dirChanged) invalidate()
                val moved = onCursorSlide?.invoke(event.delta) ?: false
                // alpha73：仅光标真实移动才震 TICK；顶到边界静默停震
                if (moved) performHaptic(role = HapticRole.TICK)
            }

            is GestureEvent.DragOut -> {
                pressedByPointer.remove(event.pointerId)
                placedAt(event.keyId)?.let { invalidateKey(it.rect) }
            }

            is GestureEvent.Up -> {
                if (deleteSwipeActive) {
                    deleteSwipeActive = false
                    lastDeleteSwipeSteps = 0
                    onDeleteSwipe?.invoke(BackspaceSwipePhase.CANCEL, 0, true)
                }
                if (cursorSlideActive && cursorSlidePointerId == event.pointerId) {
                    cursorSlideActive = false
                    cursorSlidePointerId = -1
                    cursorSlideDir = 0
                    invalidate()
                }
                pressedByPointer.remove(event.pointerId)
                val keyId = event.keyId
                if (keyId != null) {
                    placedAt(keyId)?.let { invalidateKey(it.rect) }
                } else {
                    invalidate()
                }
                // 多指交叠时只撤当前抬起手指的气泡；若还有别的手指按着则恢复它的气泡
                if (bubblePointerId == event.pointerId || pressedByPointer.isEmpty()) {
                    val remaining = pressedByPointer.entries.lastOrNull()
                    if (remaining != null) {
                        showBubble(placedAt(remaining.value), remaining.key)
                    } else {
                        bubblePointerId = -1
                        emitBubble(null, "", false)
                    }
                }
                // 长按空格起的语音：抬手即结束（微信语义：按住说、松开停）。
                // 上滑超过取消线时**取消**：把浮层的 cancelling 传下去，不发识别请求。
                if (voiceByHold) finishVoice(cancelled = voiceLayer?.isCancelling == true)
                // 诊断行：真机上核实「点按 / 上滑 / 长按」到底走了哪条路的唯一凭据，**不要删**
                Timber.d(
                    "gesture dx=%.1f dy=%.1f armed=%s upper=%s",
                    event.dx / density,
                    event.dy / density,
                    event.swipeArmed,
                    event.upper,
                )
            }

            is GestureEvent.Cancel -> {
                if (deleteSwipeActive) {
                    deleteSwipeActive = false
                    lastDeleteSwipeSteps = 0
                    onDeleteSwipe?.invoke(BackspaceSwipePhase.CANCEL, 0, true)
                }
                cursorSlideActive = false
                cursorSlidePointerId = -1
                cursorSlideDir = 0
                pressedByPointer.clear()
                bubblePointerId = -1
                emitBubble(null, "", false)
                invalidate()
                // 长按起的语音：这次 CANCEL 若是抬手那一下（浮窗弹出时的焦点迁移也有一次
                // CANCEL，靠 250ms 分辨），就按「松手结束」处理
                if (voiceByHold && SystemClock.uptimeMillis() - voiceOpenedAt > 250L) finishVoice()
            }
        }
    }

    // ---- 语音态（空格长按 / 工具栏麦克风）----

    private enum class VoiceState { LISTENING, PROCESSING, PARTIAL, DONE, ERROR }

    /** 语音层挂载点：默认挂到键盘本体的父容器；服务层会设成 stage，让语音层连候选槽一起盖住 */
    var voiceHost: ViewGroup? = null

    /** A1：语音层内部底部安全区（px）：浮层铺满 root，内容留在安全区上方 */
    private var voiceBottomInset = 0

    fun setVoiceBottomInset(px: Int) {
        if (px == voiceBottomInset) return
        voiceBottomInset = px
        voiceLayer?.setBottomInset(px)
    }

    /** 兼容旧调用名（alpha63 服务层用过），语义与 [setVoiceBottomInset] 相同 */
    fun setVoiceBottomReserve(px: Int) = setVoiceBottomInset(px)

    /** 浮在键盘上的语音层；null = 不在语音态。同一时刻只会有一个（单一覆盖层） */
    private var voiceLayer: VoiceLayer? = null

    /** 这一次语音是「长按空格」起的：抬手就结束（微信语义）；点麦克风起的则由浮层自己收 */
    private var voiceByHold = false

    /** 语音层弹出时刻：浮窗出现的瞬间可能收到一次 CANCEL（焦点迁移），250ms 内不认它为「抬手」 */
    private var voiceOpenedAt = 0L

    /** 每根手指按下时的坐标（Tap 事件只带 keyId，判「点的是不是麦克风」要原始点位） */
    private val downPoints = HashMap<Int, FloatArray>()

    /**
     * 长按空格起语音的那根手指：手势还在键盘上、浮层是**新加**的 View——
     * 它拿不到已经开始的那串事件（Android 的触摸目标在 DOWN 时就定死了），
     * 所以「上滑取消」只能由键盘侧算，再把位移喂给浮层（[updateVoiceDrag]）。
     */
    private var voicePointerId = -1

    /** 那根手指按下时的 y（键盘坐标系）：上滑位移 = 当前 y − 这个值 */
    private var voiceStartY = 0f

    /**
     * 手指在键盘上移动时，把「相对按下点的纵向位移」交给语音浮层判定取消。
     *
     * 只认长按起语音的那一根手指；浮层自己也有 onTouchEvent，但那条路径只在
     * 抬手之后（下一根手指）才可能走到，救不了这一次手势。
     */
    private fun updateVoiceDrag(event: MotionEvent) {
        if (!voiceByHold) return
        val layer = voiceLayer ?: return
        if (voicePointerId < 0) return
        for (index in 0 until event.pointerCount) {
            if (event.getPointerId(index) == voicePointerId) {
                layer.setDragOffset(event.getY(index) - voiceStartY)
                return
            }
        }
    }

    /** 把语音层挂到键盘同一个 FrameLayout；挂不上返回 false */
    private fun attachVoiceLayer(layer: VoiceLayer): Boolean {
        val host = voiceHost ?: parent as? ViewGroup ?: return false
        voiceLayer = layer
        layer.setBottomInset(voiceBottomInset)
        val params =
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        val added =
            runCatching {
                // root 子层顺序固定为 [column, bubble]：语音层插在 bubble 之前（column 之上、bubble 之下）
                if (host.childCount >= 2) {
                    host.addView(layer, host.childCount - 1, params)
                } else {
                    host.addView(layer, params)
                }
            }.isSuccess
        if (!added) {
            voiceLayer = null
            return false
        }
        return true
    }

    private fun detachVoiceLayer(layer: VoiceLayer) {
        if (voiceLayer === layer) voiceLayer = null
        (layer.parent as? ViewGroup)?.removeView(layer)
    }

    private fun openVoice(
        byHold: Boolean,
        pointerId: Int = -1,
    ): Boolean {
        if (voiceLayer != null || !isAttachedToWindow) return false
        // 先问上层能不能录；不能时上层会用 showVoiceError() 画一张错误卡，
        // 这里绝不再叠一个「正在听」的浮层。
        if (!onVoiceStart()) return false
        voiceByHold = byHold
        voiceOpenedAt = SystemClock.uptimeMillis()
        // 长按起的那次：记住是哪根手指、从哪个 y 按下的——上滑取消要靠它算位移
        voicePointerId = if (byHold) pointerId else -1
        voiceStartY = downPoints[pointerId]?.get(1) ?: 0f
        onBubble(null, "")
        val layer = VoiceLayer(holdMode = byHold)
        if (!attachVoiceLayer(layer)) {
            // 挂不上去就把已经开好的录音收掉，别留一个录着没人收的麦克风
            voiceByHold = false
            voicePointerId = -1
            onVoiceEnd(true)
            return false
        }
        Timber.d("voice open byHold=%s", byHold)
        return true
    }

    /** 工具栏 / 宫格菜单的语音入口：由上层调用，语义与点麦克风一致 */
    fun beginVoice() {
        openVoice(byHold = false)
    }

    /**
     * 松手结束：**浮层不消失**，切到「正在识别」；只有识别结果回来才收。
     * 上滑取消才立刻收掉，不发请求。
     */
    private fun finishVoice(cancelled: Boolean = false) {
        val layer = voiceLayer ?: return
        voiceByHold = false
        voicePointerId = -1
        if (cancelled) {
            detachVoiceLayer(layer)
            Timber.d("voice end cancelled=true")
            onVoiceEnd(true)
            return
        }
        layer.toProcessing()
        Timber.d("voice end cancelled=false; processing")
        onVoiceEnd(false)
    }

    /** 上层识别成功：绿色勾 +「已输入」，短暂停留后自己收 */
    fun showVoiceSuccess() {
        voiceLayer?.showDone()
    }

    /**
     * 流式识别中间态：已识别出的字 + 第几段/总段数。
     *
     * 不提交、不改变组合，只让用户先看到字；最终仍以 [showVoiceSuccess] 后的
     * `commitText` 为准，避免半句被当成结果。
     */
    fun showVoicePartial(
        text: String,
        completed: Int,
        total: Int,
    ) {
        voiceLayer?.showPartial(text, completed, total)
    }

    /**
     * 上层识别失败 / 太短 / 配置不对：红卡说明。
     *
     * [createIfMissing] = true：开始录音前的配置错误，需要凭空画一张错误卡；
     * = false：识别结果回来时用户已经点掉浮层，就不许再把它弹回来。
     */
    fun showVoiceError(
        message: String,
        createIfMissing: Boolean = true,
    ) {
        if (!isAttachedToWindow) return
        val existing = voiceLayer
        if (existing != null) {
            existing.showError(message)
            return
        }
        if (!createIfMissing) return
        val layer = VoiceLayer(VoiceState.ERROR, message)
        attachVoiceLayer(layer)
    }

    /** 语音层还在不在（返回键先判它：语音是瞬时层，不入常规层栈） */
    val isVoiceActive: Boolean get() = voiceLayer != null

    /** 返回键：取消这一轮语音（语义等同上滑取消，不发识别请求） */
    fun cancelVoice() {
        val layer = voiceLayer ?: return
        detachVoiceLayer(layer)
        voiceByHold = false
        voicePointerId = -1
        onVoiceEnd(true)
        Timber.d("voice cancelled by back")
    }

    /** 结果已经不需要（输入框切走等）：直接收，不弹任何东西 */
    fun dismissVoice() {
        voicePointerId = -1
        voiceByHold = false
        voiceLayer?.let { detachVoiceLayer(it) }
    }

    /** PCM 真实振幅（0..1）——只给「正在听」的波形用 */
    fun setVoiceLevel(level: Float) {
        voiceLayer?.setLevel(level)
    }

    /**
     * 语音态浮层：**全宽纯白不透明层**（顶部 20dp 圆角，底部铺满键区），**不是 Toast**。
     *
     * 状态：
     * - LISTENING：24 段波形按**每帧**真实 RMS 滚动；上滑 [VOICE_CANCEL_DP] 转 danger，松手取消；
     * - PROCESSING：松手后**不消失**，24 段波形 220ms 收束成细线，一条薄荷高光带循环扫过；
     * - PARTIAL：同一个收束线 + 高光带，另加「第 x/y 段」与已识别的字；
     * - DONE：绿色勾 +「已输入」，[VOICE_DONE_HOLD_MS] 后收；
     * - ERROR：红色说明，[VOICE_ERROR_HOLD_MS] 后收；也可以点一下提前收。
     *
     * 浮层直接加在键盘同一个 FrameLayout 里，不另开 PopupWindow：PopupWindow 挂在
     * IME 窗口 token 上，输入法一重排就被系统收掉，状态还会留在「已打开」。
     */
    private inner class VoiceLayer(
        initialState: VoiceState = VoiceState.LISTENING,
        initialMessage: String = "",
        private val holdMode: Boolean = false,
    ) : View(context) {
        private var state: VoiceState = initialState
        private var message: String = initialMessage
        private var partialText: String = ""
        private var partialDone: Int = 0
        private var partialTotal: Int = 0
        private var partialLabel: String = ""

        /** A1：底部安全区（px）：浮层铺满 root，内容居中在 height - inset 的可视区内 */
        private var bottomInsetPx = 0

        /** 真实 PCM 电平（0..1）与平滑值（上升 0.35 / 回落 0.12） */
        private var rawAmp = 0f
        private var smoothAmp = 0f

        /** 云团相位（rad）：安静 1.2 rad/s，说话加速到 2.8 rad/s */
        private var phase = 0f

        /** V4：识别中高斯光波相位（0..1 周期，约 0.9 周期/秒，左→右循环扫光） */
        private var shimmerPhase = 0f
        private var lastFrameAt = 0L
        private var processingSince = 0L
        private var startedAt = SystemClock.uptimeMillis()
        private var dismissScheduled = false

        private var downY = 0f
        private var dragging = false
        private var cancelling = false
        private var cancelSince = 0L

        private val density = resources.displayMetrics.density
        private val spUnit = resources.displayMetrics.scaledDensity

        // ---- V2：零分配绘制对象（全部类成员复用） ----
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        private val blobPaints = Array(3) { Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG) }
        private val blobMatrices = Array(3) { Matrix() }
        private val blobShadersMint =
            arrayOf(
                RadialGradient(0f, 0f, 1f, intArrayOf(0xD82DD4BF.toInt(), 0x705EEAD4, 0x005EEAD4), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP),
                RadialGradient(0f, 0f, 1f, intArrayOf(0xB834D399.toInt(), 0x5534D399, 0x0034D399), floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP),
                RadialGradient(0f, 0f, 1f, intArrayOf(0xA838BDF8.toInt(), 0x4867E8F9, 0x0067E8F9), floatArrayOf(0f, 0.50f, 1f), Shader.TileMode.CLAMP),
            )
        private val blobShadersCancel =
            arrayOf(
                RadialGradient(0f, 0f, 1f, intArrayOf(0xDCFF8FA3.toInt(), 0x78FFB3C1, 0x00FFB3C1), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP),
                RadialGradient(0f, 0f, 1f, intArrayOf(0xBCFF758F.toInt(), 0x55FFCCD5, 0x00FFCCD5), floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP),
                RadialGradient(0f, 0f, 1f, intArrayOf(0xA0FFA6B8.toInt(), 0x45FFD6E0, 0x00FFD6E0), floatArrayOf(0f, 0.50f, 1f), Shader.TileMode.CLAMP),
            )
        private val barHeights = FloatArray(41)

        private val topFadePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
        private var topFadeShader: LinearGradient? = null
        private var fadeH = -1

        private val barPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = dp(2.3f)
            }
        private val promptPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        private val transcriptPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
        private val timerPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                textAlign = Paint.Align.RIGHT
                textSize = sp(11f)
                color = ImeTheme.inkSecondary
                fontFeatureSettings = "tnum"
            }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.FILL }
        private val iconLinePaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        private val checkPath = Path()

        private var timerText = "0:00"
        private var timerSecond = -1L

        private val secondTicker =
            object : Runnable {
                override fun run() {
                    if (state == VoiceState.LISTENING || state == VoiceState.PROCESSING || state == VoiceState.PARTIAL) {
                        updateTimerText()
                        invalidate()
                        postDelayed(this, 1000L)
                    }
                }
            }

        private fun dp(v: Float) = v * density

        private fun sp(v: Float) = v * spUnit

        fun setBottomInset(px: Int) {
            if (bottomInsetPx == px) return
            bottomInsetPx = px
            invalidate()
        }

        val isCancelling: Boolean get() = cancelling

        fun setLevel(value: Float) {
            if (state != VoiceState.LISTENING) return
            rawAmp = VoiceMeter.shape(value).coerceIn(0f, 1f)
            invalidate()
        }

        private fun cancelProgress(): Float {
            if (state == VoiceState.ERROR) return 1f
            if (!cancelling) return 0f
            val elapsed = SystemClock.uptimeMillis() - cancelSince
            val t = (elapsed / 180f).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        private fun setCancelling(next: Boolean) {
            if (next == cancelling) return
            cancelling = next
            cancelSince = if (next) SystemClock.uptimeMillis() else 0L
            invalidate()
        }

        fun setDragOffset(dy: Float) {
            if (state != VoiceState.LISTENING) return
            setCancelling(dy <= -dp(WanwenSpec.VOICE_CANCEL_DP))
        }

        fun toProcessing() {
            state = VoiceState.PROCESSING
            cancelling = false
            cancelSince = 0L
            rawAmp = 0f
            processingSince = SystemClock.uptimeMillis()
            invalidate()
        }

        fun showDone() {
            state = VoiceState.DONE
            cancelling = false
            rawAmp = 0f
            message = "已上屏"
            clearPartial()
            invalidate()
            scheduleDismiss(WanwenSpec.VOICE_DONE_HOLD_MS)
        }

        fun showPartial(
            text: String,
            completed: Int,
            total: Int,
        ) {
            if (state == VoiceState.DONE || state == VoiceState.ERROR) return
            state = VoiceState.PARTIAL
            if (processingSince <= 0L) processingSince = SystemClock.uptimeMillis()
            partialText = text.takeLast(80)
            partialDone = completed
            partialTotal = total
            partialLabel = VoiceProgress.segmentLabel(completed, total)
            invalidate()
        }

        fun showError(text: String) {
            state = VoiceState.ERROR
            cancelling = false
            rawAmp = 0f
            message = if (text.length > 22) text.take(21) + "…" else text
            clearPartial()
            invalidate()
            scheduleDismiss(WanwenSpec.VOICE_ERROR_HOLD_MS)
        }

        private fun clearPartial() {
            partialText = ""
            partialDone = 0
            partialTotal = 0
            partialLabel = ""
        }

        private fun scheduleDismiss(delay: Long) {
            if (dismissScheduled) return
            dismissScheduled = true
            postDelayed({ detachVoiceLayer(this) }, delay)
        }

        private fun updateTimerText() {
            val sec = ((SystemClock.uptimeMillis() - startedAt) / 1000L).coerceIn(0L, 180L)
            if (sec == timerSecond) return
            timerSecond = sec
            val m = sec / 60
            val s = sec % 60
            timerText = m.toString() + ":" + (if (s < 10) "0" else "") + s
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            lastFrameAt = 0L
            removeCallbacks(secondTicker)
            if (state == VoiceState.LISTENING || state == VoiceState.PROCESSING || state == VoiceState.PARTIAL) {
                postDelayed(secondTicker, 1000L)
                postInvalidateOnAnimation()
            }
            if (state == VoiceState.ERROR) scheduleDismiss(WanwenSpec.VOICE_ERROR_HOLD_MS)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(secondTicker)
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(
            w: Int,
            h: Int,
            oldw: Int,
            oldh: Int,
        ) {
            super.onSizeChanged(w, h, oldw, oldh)
            ensureTopFade()
        }

        private fun ensureTopFade() {
            if (height <= 0 || fadeH == height) return
            fadeH = height
            topFadeShader =
                LinearGradient(
                    0f,
                    0f,
                    0f,
                    height * 0.32f,
                    intArrayOf(0xFFFFFFFF.toInt(), 0x00FFFFFF),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
        }

        /**
         * 声控 3 团动态弥散云雾（零分配）：通过预建的单位半径 RadialGradient + 复用 Matrix
         * 平移 / 缩放；cancelT 混合薄荷绿与取消粉两套色团。
         */
        private fun drawVoiceBlob(
            canvas: Canvas,
            index: Int,
            cx: Float,
            cy: Float,
            radius: Float,
            weight: Float,
            cancelT: Float,
            boost: Float,
        ) {
            val m = blobMatrices[index]
            m.reset()
            m.postScale(radius, radius * 0.85f)
            m.postTranslate(cx, cy)
            val baseAlpha = ((0.72f + 0.28f * boost) * weight * 255f).toInt().coerceIn(0, 255)
            if (cancelT < 0.99f) {
                val s = blobShadersMint[index]
                s.setLocalMatrix(m)
                val p = blobPaints[index]
                p.shader = s
                p.alpha = (baseAlpha * (1f - cancelT)).toInt().coerceIn(0, 255)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            }
            if (cancelT > 0.01f) {
                val s = blobShadersCancel[index]
                s.setLocalMatrix(m)
                val p = blobPaints[index]
                p.shader = s
                p.alpha = (baseAlpha * cancelT).toInt().coerceIn(0, 255)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            }
        }

        private fun drawWave(
            canvas: Canvas,
            w: Float,
            safeH: Float,
            boost: Float,
            cancelT: Float,
        ) {
            val waveCy = safeH * 0.62f
            val barCount = barHeights.size
            val totalW = w * 0.72f
            val startX = (w - totalW) * 0.5f
            val step = totalW / (barCount - 1)
            val minBar = dp(5f)
            val maxBar = dp(42f)
            val white = 0xFFFFFFFF.toInt()
            val red = 0xFFEF5350.toInt()
            if (state == VoiceState.PROCESSING || state == VoiceState.PARTIAL) {
                // V4：左→右循环高斯光波涟漪（扫光中心 −0.18 → 1.18，约 0.9 周期/秒）
                val scanPos = ((shimmerPhase % 1.0f) * 1.36f) - 0.18f
                val sigma = 0.14f
                val maxShimmerBar = dp(28f)
                for (i in 0 until barCount) {
                    val u = i.toFloat() / (barCount - 1)
                    val edge = (minOf(u, 1f - u) / 0.22f).coerceIn(0f, 1f)
                    val edgeSmooth = edge * edge * (3f - 2f * edge)
                    val dist = (u - scanPos) / sigma
                    val pulse = kotlin.math.exp(-0.5f * dist * dist)
                    val breathe = 0.08f + 0.04f * sin(phase * 2.2f + u * 6f)
                    val target = (breathe + 0.62f * pulse) * edgeSmooth
                    barHeights[i] += (target - barHeights[i]) * 0.28f
                    val halfH = (minBar + barHeights[i] * (maxShimmerBar - minBar)) * 0.5f
                    val barAlpha = ((0.38f + 0.58f * pulse) * edgeSmooth * 255f).toInt().coerceIn(0, 255)
                    barPaint.color = white
                    barPaint.alpha = barAlpha
                    val x = startX + i * step
                    canvas.drawLine(x, waveCy - halfH, x, waveCy + halfH, barPaint)
                }
            } else {
                for (i in 0 until barCount) {
                    val u = i.toFloat() / (barCount - 1)
                    val edge = (minOf(u, 1f - u) / 0.22f).coerceIn(0f, 1f)
                    val edgeSmooth = edge * edge * (3f - 2f * edge)
                    val organic =
                        (0.45f +
                            0.30f * sin(u * 14f + phase * 3.2f) +
                            0.25f * cos(u * 23f - phase * 4.5f + i * 0.35f)).coerceIn(0.12f, 1f)
                    val centerBias = 0.45f + 0.55f * sin(PI.toFloat() * u)
                    val target = (0.08f + boost * 0.92f * organic * centerBias) * edgeSmooth
                    barHeights[i] += (target - barHeights[i]) * 0.32f
                    val halfH = (minBar + barHeights[i] * (maxBar - minBar)) * 0.5f
                    val alpha = (235 * edgeSmooth).toInt().coerceIn(0, 255)
                    barPaint.color = ColorUtils.blendARGB(white, red, cancelT)
                    barPaint.alpha = alpha
                    val x = startX + i * step
                    canvas.drawLine(x, waveCy - halfH, x, waveCy + halfH, barPaint)
                }
            }
        }

        private fun drawPrompt(
            canvas: Canvas,
            cx: Float,
            textY: Float,
        ) {
            val text =
                when {
                    state == VoiceState.LISTENING && cancelling -> "松手取消"
                    state == VoiceState.LISTENING -> "松手结束，上滑取消"
                    state == VoiceState.PROCESSING || state == VoiceState.PARTIAL -> "正在识别…"
                    else -> return
                }
            when {
                state == VoiceState.LISTENING && cancelling -> {
                    promptPaint.textSize = sp(16f)
                    promptPaint.color = 0xFFEF5350.toInt()
                }
                state == VoiceState.LISTENING -> {
                    promptPaint.textSize = sp(15f)
                    promptPaint.color = 0xE1134E4A.toInt()
                }
                else -> {
                    promptPaint.textSize = sp(15f)
                    promptPaint.color = 0xE1134E4A.toInt()
                }
            }
            canvas.drawText(text, cx, textY, promptPaint)
        }

        private fun drawResult(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            success: Boolean,
        ) {
            val color = if (success) ImeTheme.accent else ImeTheme.danger
            iconPaint.color = ColorUtils.setAlphaComponent(color, 36)
            canvas.drawCircle(cx, cy, dp(25f), iconPaint)
            iconLinePaint.color = color
            iconLinePaint.strokeWidth = dp(2.4f)
            canvas.drawCircle(cx, cy, dp(18f), iconLinePaint)
            if (success) {
                checkPath.rewind()
                checkPath.moveTo(cx - dp(8f), cy + dp(1f))
                checkPath.lineTo(cx - dp(2f), cy + dp(7f))
                checkPath.lineTo(cx + dp(9f), cy - dp(7f))
                canvas.drawPath(checkPath, iconLinePaint)
            } else {
                canvas.drawLine(cx, cy - dp(8f), cx, cy + dp(1f), iconLinePaint)
                iconPaint.color = color
                canvas.drawCircle(cx, cy + dp(8f), dp(1.4f), iconPaint)
            }
            promptPaint.textSize = sp(15f)
            promptPaint.color = if (success) ImeTheme.ink else ImeTheme.danger
            canvas.drawText(message, cx, cy + dp(46f), promptPaint)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            ensureTopFade()
            val now = SystemClock.uptimeMillis()
            val dt = if (lastFrameAt == 0L) 0.016f else ((now - lastFrameAt).coerceIn(0L, 50L) / 1000f)
            lastFrameAt = now

            // 真实音量平滑：上升快 0.35，回落柔 0.12（安静时只慢速漂移）
            // V4：识别中/分段等待时平滑衰减到 0.22，让背景三团云雾保持轻缓温和呼吸，不突然熄灭
            val ampTarget =
                when (state) {
                    VoiceState.LISTENING -> rawAmp
                    VoiceState.PROCESSING, VoiceState.PARTIAL -> 0.22f
                    else -> 0f
                }
            smoothAmp += (ampTarget - smoothAmp) * if (ampTarget > smoothAmp) 0.35f else 0.12f
            smoothAmp = smoothAmp.coerceIn(0f, 1f)
            val boost = smoothAmp
            phase += dt * (1.2f + 1.6f * boost)
            if (state == VoiceState.PROCESSING || state == VoiceState.PARTIAL) {
                shimmerPhase += dt * 0.9f
                if (shimmerPhase >= 1f) shimmerPhase -= 1f
            }

            val cancelT = cancelProgress()

            // Step 1: 100% 不透明纯白底，彻底遮住底下键盘，绝不透字
            bgPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawColor(bgPaint.color)

            // Step 2: 声控 3 团动态弥散云雾（底部柔和漂移；说话扩张 + 上浮 + 加深）
            val lift = boost * dp(28f)
            val baseY = h * 0.88f - lift
            val baseR = maxOf(w, h) * (0.62f + 0.22f * boost)
            drawVoiceBlob(canvas, 0, w * 0.50f + sin(phase * 0.7f) * w * 0.06f, baseY, baseR * 1.10f, 1.0f, cancelT, boost)
            drawVoiceBlob(canvas, 1, w * 0.22f + cos(phase * 0.9f) * w * 0.08f, baseY + dp(10f) - lift * 0.3f, baseR * 0.85f, 0.9f, cancelT, boost)
            drawVoiceBlob(canvas, 2, w * 0.78f + sin(phase * 1.1f) * w * 0.08f, baseY + dp(6f) - lift * 0.4f, baseR * 0.88f, 0.85f, cancelT, boost)

            // Step 3: 顶部 22%（32% 视觉区）柔白羽化遮罩
            topFadeShader?.let { shader ->
                topFadePaint.shader = shader
                canvas.drawRect(0f, 0f, w, h * 0.32f, topFadePaint)
            }

            val safeH = (h - bottomInsetPx).coerceAtLeast(h * 0.6f)
            val cx = w * 0.5f

            if (state == VoiceState.DONE || state == VoiceState.ERROR) {
                drawResult(canvas, cx, safeH * 0.42f, state == VoiceState.DONE)
            } else {
                // Step 4: 41 根纤细对称声波 + 居中提示文字 + 极轻计时器
                val textY = safeH * 0.40f
                drawPrompt(canvas, cx, textY)
                drawWave(canvas, w, safeH, boost, cancelT)
                if (state == VoiceState.PARTIAL) {
                    transcriptPaint.textSize = sp(11f)
                    transcriptPaint.color = ImeTheme.inkSecondary
                    canvas.drawText(partialLabel, cx, safeH * 0.62f + dp(58f), transcriptPaint)
                    if (partialText.isNotBlank()) {
                        transcriptPaint.textSize = sp(15f)
                        transcriptPaint.color = ImeTheme.inkSecondary
                        canvas.drawText(partialText, cx, safeH * 0.62f + dp(82f), transcriptPaint)
                    }
                }
                if (state == VoiceState.LISTENING || state == VoiceState.PROCESSING || state == VoiceState.PARTIAL) {
                    timerPaint.alpha = 128
                    canvas.drawText(timerText, w - dp(20f), dp(34f), timerPaint)
                }
            }

            if (state == VoiceState.LISTENING || state == VoiceState.PROCESSING || state == VoiceState.PARTIAL) {
                postInvalidateOnAnimation()
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (state) {
                VoiceState.ERROR, VoiceState.DONE -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        detachVoiceLayer(this)
                    }
                    return true
                }

                VoiceState.LISTENING -> {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downY = event.y
                            dragging = false
                            return true
                        }

                        MotionEvent.ACTION_MOVE -> {
                            if (!dragging && abs(event.y - downY) >= dp(6f)) dragging = true
                            if (!dragging) return true
                            setCancelling(event.y - downY <= -dp(WanwenSpec.VOICE_CANCEL_DP))
                            return true
                        }

                        MotionEvent.ACTION_UP -> {
                            val cancelled = cancelling
                            setCancelling(false)
                            if (cancelled) {
                                detachVoiceLayer(this)
                                onVoiceEnd(true)
                            } else {
                                finishVoice(cancelled = false)
                            }
                            return true
                        }

                        MotionEvent.ACTION_CANCEL -> {
                            setCancelling(false)
                            return true
                        }
                    }
                }

                else -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        finishVoice(cancelled = false)
                        return true
                    }
                }
            }
            return true
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(langAnimRunnable)
        handler.removeCallbacksAndMessages(null)
        downPoints.clear()
        pressedByPointer.clear()
        tracker.cancelAll()
        t9RailScroller.abortAnimation()
        resetT9RailTouch()
        val hadVoice = voiceLayer != null
        voiceLayer?.let { layer -> (layer.parent as? ViewGroup)?.removeView(layer) }
        voiceLayer = null
        voiceByHold = false
        voicePointerId = -1
        if (hadVoice) onVoiceEnd(true)
        onBubble(null, "")
        super.onDetachedFromWindow()
    }

    // ---- 触感（R-11 七档，统一走 HapticEngine）----

    /** H1：CHAR（字母 / 数字 / 标点）/ ACTION（空格 / 退格 / 回车 / 切换）/ TICK（九键槽、长按） */
    private fun hapticRoleFor(key: Key?): HapticRole {
        if (key == null) return HapticRole.TICK
        return when {
            key.action is KeyAction.T9Rail ||
                key.action is KeyAction.T9Separator ||
                key.action is KeyAction.T9Clear -> HapticRole.TICK
            key.kind == KeyKind.LETTER -> HapticRole.CHAR
            else -> HapticRole.ACTION
        }
    }

    private fun performHaptic(
        role: HapticRole = HapticRole.CHAR,
        longPress: Boolean = false,
        key: Key? = null,
    ) {
        if (keySoundEnabled && !longPress && key != null) {
            KeySoundEngine.play(context, key.action)
        }
        HapticEngine.perform(context, this, hapticMode, role, longPress)
    }
}
