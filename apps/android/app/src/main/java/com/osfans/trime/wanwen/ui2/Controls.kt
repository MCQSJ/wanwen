/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * 开关：轨道 50×30、钮 26、行程 20，命中 50×44。
 *
 * 不用系统 `Switch`：它的轨道色会被系统叠透明度，薄荷会变成一层淡绿；
 * 这里按 token 直接画，开＝`accent`，关＝`track`，停用＝整体 40%。
 */
class WanwenSwitch(
    context: Context,
) : View(context) {
    var onCheckedChange: ((Boolean) -> Unit)? = null

    /** 只改状态与动画，不回调——绑定界面时不会误触发写盘 */
    var isChecked: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (!isAttachedToWindow) {
                animator?.cancel()
                fraction = if (value) 1f else 0f
                invalidate()
            } else {
                animateTo(if (value) 1f else 0f)
            }
        }

    /** 不可用：整体 40% 透明、不响应触摸（不隐藏，让它看得见「这里有个开关，但现在不能动」） */
    var isEnabledControl: Boolean = true
        set(value) {
            field = value
            alpha = if (value) 1f else 0.4f
            isClickable = value
        }

    private val density = resources.displayMetrics.density
    private var fraction = if (isChecked) 1f else 0f
    private var animator: ValueAnimator? = null
    private var pressAnimator: ValueAnimator? = null
    private var pressAmount = 0f

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animator?.isRunning != true) {
            fraction = if (isChecked) 1f else 0f
            pressAmount = 0f
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        pressAnimator?.cancel()
        pressAnimator = null
        fraction = if (isChecked) 1f else 0f
        pressAmount = 0f
        super.onDetachedFromWindow()
    }

    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isCheckable = true
        info.isChecked = isChecked
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.card }
    private val knobShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.shadowKnob }
    private val trackRect = RectF()

    private fun dp(v: Float) = v * density

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        setMeasuredDimension(dp(WanwenTheme.W_SWITCH.toFloat()).toInt(), dp(WanwenTheme.H_HIT.toFloat()).toInt())
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        val ms = WanwenTheme.duration(context, WanwenTheme.T_SWITCH)
        if (ms == 0L) {
            fraction = target
            invalidate()
            return
        }
        animator =
            ValueAnimator.ofFloat(fraction, target).apply {
                duration = ms
                interpolator = OvershootInterpolator(1.1f)
                addUpdateListener {
                    fraction = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    private fun animatePress(target: Float) {
        pressAnimator?.cancel()
        pressAnimator =
            ValueAnimator.ofFloat(pressAmount, target).apply {
                duration = WanwenTheme.duration(context, WanwenTheme.T_PRESS)
                addUpdateListener {
                    pressAmount = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val trackW = dp(WanwenTheme.W_SWITCH.toFloat())
        val trackH = dp(WanwenTheme.H_SWITCH.toFloat())
        val left = (width - trackW) / 2f
        val top = (height - trackH) / 2f
        trackRect.set(left, top, left + trackW, top + trackH)

        // 颜色跟着 fraction 走；越界值夹住，避免过冲时出现「开一半」
        val f = fraction.coerceIn(0f, 1f)
        trackPaint.color =
            Color.rgb(
                (Color.red(WanwenTheme.track) + (Color.red(WanwenTheme.accent) - Color.red(WanwenTheme.track)) * f).toInt(),
                (Color.green(WanwenTheme.track) + (Color.green(WanwenTheme.accent) - Color.green(WanwenTheme.track)) * f).toInt(),
                (Color.blue(WanwenTheme.track) + (Color.blue(WanwenTheme.accent) - Color.blue(WanwenTheme.track)) * f).toInt(),
            )
        canvas.drawRoundRect(trackRect, trackH / 2f, trackH / 2f, trackPaint)

        val knobR = dp(WanwenTheme.D_KNOB / 2f)
        val inset = dp(2f)
        val travel = trackW - knobR * 2f - inset * 2f
        // 过冲只允许露在轨道里：位移最多 ±4%，看起来是「弹一下」而不是「跑出去」
        val pos = fraction.coerceIn(-0.04f, 1.04f)
        val cx = trackRect.left + inset + knobR + travel * pos
        val cy = trackRect.centerY()
        val r = knobR * (1f - 0.02f * pressAmount)
        canvas.drawCircle(cx, cy + dp(1f), r, knobShadow)
        canvas.drawCircle(cx, cy, r, knobPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabledControl) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animatePress(1f)
                return true
            }

            MotionEvent.ACTION_UP -> {
                animatePress(0f)
                if (event.x >= 0f && event.x <= width && event.y >= 0f && event.y <= height) {
                    isChecked = !isChecked
                    onCheckedChange?.invoke(isChecked)
                    performClick()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                animatePress(0f)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/**
 * 分段：外槽 `sunken` 全圆，内嵌 36 高白色胶囊，命中 44。
 *
 * 指示器是一个真实子 View（跟着选中项平移），不是给文字换底色——
 * 换底色在切换瞬间会「闪一下」，平移读起来才是「这东西在动」。
 */
class Segmented(
    context: Context,
) : FrameLayout(context) {
    private val labels = mutableListOf<TextView>()
    private val indicator =
        View(context).apply {
            background = shape(context, WanwenTheme.card, WanwenTheme.R_PILL)
            elevation = dp(WanwenTheme.ELEV_CARD).toFloat()
        }
    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private var selected = 0
    private var disabledIndices: Set<Int> = emptySet()
    private var onSelect: ((Int) -> Unit)? = null
    private var laidOut = false

    init {
        background = shape(context, WanwenTheme.sunken, WanwenTheme.R_PILL)
        // 指示器有 elevation，会盖住文字层；把文字行抬高一层，选中项才不会消失
        row.elevation = dp(4f).toFloat()
        addView(indicator)
        addView(
            row,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    fun setItems(
        items: List<String>,
        selected: Int,
        disabledIndices: Set<Int> = emptySet(),
        onSelect: (Int) -> Unit,
    ) {
        this.selected = selected
        this.disabledIndices = disabledIndices
        this.onSelect = onSelect
        labels.clear()
        row.removeAllViews()
        items.forEachIndexed { index, label ->
            val disabled = index in disabledIndices
            val tv =
                context.text(
                    label,
                    WanwenTheme.label,
                    when {
                        disabled -> WanwenTheme.inkTertiary
                        index == selected -> WanwenTheme.ink
                        else -> WanwenTheme.inkSunken
                    },
                ).apply {
                    gravity = Gravity.CENTER
                    alpha = if (disabled) 0.38f else 1f
                    isClickable = !disabled
                    isFocusable = !disabled
                    if (!disabled) {
                        setOnClickListener {
                            if (!isEnabled || index in this@Segmented.disabledIndices) return@setOnClickListener
                            select(index)
                            onSelect(index)
                        }
                    }
                }
            tv.isEnabled = isEnabled && !disabled
            labels += tv
            row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        requestLayout()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.45f
        labels.forEachIndexed { i, tv -> tv.isEnabled = enabled && i !in disabledIndices }
    }

    fun select(index: Int) {
        if (index !in labels.indices || index in disabledIndices || selected == index) return
        selected = index
        labels.forEachIndexed { i, tv ->
            val color =
                when {
                    i in disabledIndices -> WanwenTheme.inkTertiary
                    i == index -> WanwenTheme.ink
                    else -> WanwenTheme.inkSunken
                }
            tv.setTextColor(color)
        }
        positionIndicator(animate = laidOut)
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(WanwenTheme.H_HIT), MeasureSpec.EXACTLY))
    }

    override fun onLayout(
        changed: Boolean,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ) {
        super.onLayout(changed, l, t, r, b)
        // 布局/旋转/重排时直接落位，不乱播弹跳动画
        positionIndicator(animate = false)
        laidOut = true
    }

    private var indicatorAnimator: ValueAnimator? = null

    override fun onDetachedFromWindow() {
        indicatorAnimator?.cancel()
        indicatorAnimator = null
        super.onDetachedFromWindow()
    }

    private fun positionIndicator(animate: Boolean) {
        val count = labels.size
        if (count == 0 || width == 0) return
        val pad = dp(4f).toFloat()
        val slot = (width - pad * 2f) / count
        val visualH = dp(WanwenTheme.H_SEG.toFloat())
        val top = (height - visualH) / 2f
        val targetX = pad + slot * selected
        indicatorAnimator?.cancel()
        indicatorAnimator = null
        if (!animate) {
            indicator.layout(targetX.roundToInt(), top.roundToInt(), (targetX + slot).roundToInt(), (top + visualH).roundToInt())
        } else {
            val from = indicator.left.toFloat()
            val ms = WanwenTheme.duration(context, WanwenTheme.T_SHEET)
            if (ms == 0L) {
                indicator.layout(targetX.roundToInt(), top.roundToInt(), (targetX + slot).roundToInt(), (top + visualH).roundToInt())
                return
            }
            indicatorAnimator =
                ValueAnimator.ofFloat(from, targetX).apply {
                    duration = ms
                    interpolator = OvershootInterpolator(0.9f)
                    addUpdateListener {
                        val x = (it.animatedValue as Float).coerceIn(pad, pad + slot * (count - 1))
                        indicator.layout(x.roundToInt(), top.roundToInt(), (x + slot).roundToInt(), (top + visualH).roundToInt())
                    }
                    start()
                }
        }
    }
}

/**
 * 滑杆：轨 4（按下 6）+ 拇指 20 + 命中 44；右侧读数用等宽数字。
 *
 * 值只在拖动结束 / 每次变化时回调；调用方决定写盘时机（本应用都是即时写）。
 */
class SliderRow(
    context: Context,
    private val title: String,
    private val min: Float,
    private val max: Float,
    private val step: Float,
    private val unit: String,
    private val format: (Float) -> String,
) : LinearLayout(context) {
    private val valueView =
        context.text(format(min), WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() }
    private val track = SliderTrackView(context)
    private var onValue: ((Float) -> Unit)? = null

    /** 真实值（不是 0–1 的比例）；读写都走这里，避免把 dp 值当比例塞进轨道 */
    var value: Float
        get() = min + track.value * (max - min)
        set(v) {
            val clamped = v.coerceIn(min, max)
            track.value = if (max > min) (clamped - min) / (max - min) else 0f
            valueView.text = format(clamped)
            contentDescription = contentDescriptionText()
        }

    init {
        orientation = VERTICAL
        // 外层 SettingsGroup.addRow 已有 PAD_ROW 左右内距，这里不重复加 20dp 避免双重缩进
        setPadding(0, dp(WanwenTheme.S1), 0, dp(WanwenTheme.S1))
        addView(
            row().apply {
                addView(
                    context.text(title, WanwenTheme.rowTitle, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(valueView)
            },
        )
        addView(
            track,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(WanwenTheme.H_HIT)).apply {
                topMargin = dp(WanwenTheme.S1)
            },
        )
        track.onDragStateChanged = { dragging ->
            valueView.setTextColor(if (dragging) WanwenTheme.ink else WanwenTheme.inkSecondary)
        }
        track.onFraction = { fraction ->
            val raw = min + (max - min) * fraction
            val snapped = if (step > 0f) min + ((raw - min) / step).roundToInt() * step else raw
            val clamped = snapped.coerceIn(min, max)
            track.value = if (max > min) (clamped - min) / (max - min) else 0f
            valueView.text = format(clamped)
            contentDescription = contentDescriptionText()
            onValue?.invoke(clamped)
        }
    }

    fun onChange(block: (Float) -> Unit) {
        onValue = block
    }

    /** 单位：`dp` / `条` / `次`，只用于无障碍描述，不额外占一行 */
    fun contentDescriptionText(): String = "$title ${format(value)}$unit"
}

/**
 * Apple Music 风格粗圆角无指示块滑杆：
 * 常态 8dp 圆角胶囊轨，按下/无极拖动时弹性撑粗至 15dp，完全无圆形 thumb 干扰，手势按 44dp 高命中。
 */
private class SliderTrackView(
    context: Context,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = android.graphics.Path()
    private val trackRect = RectF()
    private val fillRect = RectF()

    var value: Float = 0f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }

    var onFraction: ((Float) -> Unit)? = null
    var onDragStateChanged: ((Boolean) -> Unit)? = null
    private var pressAnim = 0f
    private var pressAnimator: ValueAnimator? = null

    private fun dp(v: Float) = v * density

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = dp(8f + 7f * pressAnim)
        val r = h / 2f
        val cy = height / 2f
        trackRect.set(0f, cy - r, width.toFloat(), cy + r)
        clipPath.reset()
        clipPath.addRoundRect(trackRect, r, r, android.graphics.Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        paint.color = WanwenTheme.sunken
        canvas.drawRect(trackRect, paint)
        val fillRight = (trackRect.width() * value).coerceIn(0f, trackRect.width())
        if (fillRight > 0f) {
            fillRect.set(0f, trackRect.top, fillRight, trackRect.bottom)
            paint.color = WanwenTheme.accent
            canvas.drawRect(fillRect, paint)
        }
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        pressAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onDragStateChanged?.invoke(true)
                animatePress(1f)
                update(event.x)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                update(event.x)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                onDragStateChanged?.invoke(false)
                animatePress(0f)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun animatePress(target: Float) {
        pressAnimator?.cancel()
        val ms = WanwenTheme.duration(context, WanwenTheme.T_FADE)
        if (ms == 0L) {
            pressAnim = target
            invalidate()
            return
        }
        pressAnimator =
            ValueAnimator.ofFloat(pressAnim, target).apply {
                duration = ms
                interpolator =
                    if (target > 0.5f) {
                        OvershootInterpolator(0.9f)
                    } else {
                        android.view.animation.DecelerateInterpolator()
                    }
                addUpdateListener {
                    pressAnim = (it.animatedValue as Float).coerceIn(0f, 1.08f)
                    invalidate()
                }
                start()
            }
    }

    private fun update(x: Float) {
        if (width <= 0) return
        val fraction = (x / width.toFloat()).coerceIn(0f, 1f)
        value = fraction
        onFraction?.invoke(fraction)
    }
}

/**
 * 步进器：− / 值 / +，每段 44 命中，值宽 ≥40、等宽数字；到边界置灰而不是隐藏。
 */
class Stepper(
    context: Context,
    private val min: Int,
    private val max: Int,
    private val step: Int = 1,
) : LinearLayout(context) {
    private val valueView =
        context.text("0", WanwenTheme.body, WanwenTheme.ink).apply {
            gravity = Gravity.CENTER
            tabular()
            minWidth = dp(40)
        }
    private val minus = stepButton(context, WanwenIcon.MINUS, "减少")
    private val plus = stepButton(context, WanwenIcon.PLUS, "增加")
    private var onValue: ((Int) -> Unit)? = null

    var value: Int = min
        set(v) {
            field = v.coerceIn(min, max)
            valueView.text = field.toString()
            minus.alpha = if (field > min) 1f else 0.4f
            plus.alpha = if (field < max) 1f else 0.4f
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), 0, dp(2), 0)
        background = shape(context, WanwenTheme.sunken, WanwenTheme.R_CONTROL)
        addView(minus, LayoutParams(dp(44), dp(44)))
        addView(valueView, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        addView(plus, LayoutParams(dp(44), dp(44)))
        value = min
        minus.setOnClickListener {
            if (value > min) {
                value -= step
                onValue?.invoke(value)
            }
        }
        plus.setOnClickListener {
            if (value < max) {
                value += step
                onValue?.invoke(value)
            }
        }
    }

    fun onChange(block: (Int) -> Unit) {
        onValue = block
    }

    private fun stepButton(
        context: Context,
        icon: WanwenIcon,
        desc: String,
    ): FrameLayout =
        FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = desc
            background = pressable(context, WanwenTheme.transparent, WanwenTheme.track, WanwenTheme.R_CONTROL)
            addView(
                iconView(context, icon, WanwenTheme.D_ICON_M, WanwenTheme.ink),
                FrameLayout.LayoutParams(dp(WanwenTheme.D_ICON_M), dp(WanwenTheme.D_ICON_M), Gravity.CENTER),
            )
        }
}

/**
 * 统一搜索框：白卡圆角 16 + 1dp 边框（聚焦态切换强调色），左搜索图标、中单行输入、右清空按钮。
 */
class SearchBarView(
    context: Context,
    hint: String,
    private val onQueryChange: (String) -> Unit,
) : android.widget.LinearLayout(context) {
    private val clearButton =
        FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "清除搜索"
            background = pressable(context, WanwenTheme.transparent, WanwenTheme.sunken, WanwenTheme.R_PILL)
            visibility = View.GONE
            addView(
                iconView(context, WanwenIcon.CLOSE, 18, WanwenTheme.inkTitle),
                FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER),
            )
        }

    val field: android.widget.EditText =
        android.widget.EditText(context).apply {
            WanwenTheme.applyText(this, WanwenTheme.body, WanwenTheme.ink)
            setHintTextColor(WanwenTheme.inkTitle)
            this.hint = hint
            contentDescription = hint
            gravity = Gravity.CENTER_VERTICAL
            background = null
            includeFontPadding = false
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setPadding(0, dp(10), 0, dp(10))
        }

    var query: String
        get() = this.field.text?.toString().orEmpty()
        set(value) {
            if (this.field.text?.toString() != value) {
                this.field.setText(value)
                this.field.setSelection(value.length)
            }
            clearButton.visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(14), 0, dp(6), 0)
        background = shape(context, WanwenTheme.card, 16f, 1f, WanwenTheme.lineStrong)
        addView(
            iconView(context, WanwenIcon.SEARCH, 18, WanwenTheme.inkSecondary),
            LayoutParams(dp(18), dp(18)).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = dp(10)
            },
        )
        addView(
            field,
            LayoutParams(0, dp(48), 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )
        addView(
            clearButton,
            LayoutParams(dp(36), dp(36)).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = dp(4)
            },
        )
        clearButton.setOnClickListener {
            clearInput()
            field.requestFocus()
        }
        field.setOnFocusChangeListener { _, focused ->
            background =
                if (focused) {
                    shape(context, WanwenTheme.card, 16f, 1.5f, WanwenTheme.accent)
                } else {
                    shape(context, WanwenTheme.card, 16f, 1f, WanwenTheme.lineStrong)
                }
        }
        field.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                override fun afterTextChanged(s: android.text.Editable?) {
                    val q = s?.toString().orEmpty()
                    clearButton.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                    onQueryChange(q)
                }
            },
        )
    }

    fun clearInput() {
        field.setText("")
        clearButton.visibility = View.GONE
    }

    fun focusInput() {
        field.requestFocus()
    }

    fun clearInputFocus() {
        field.clearFocus()
        background = shape(context, WanwenTheme.card, 16f, 1f, WanwenTheme.lineStrong)
    }
}
