/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import com.osfans.trime.wanwen.ui2.GlassSurfaceDrawable
import com.osfans.trime.wanwen.ui2.WanwenTheme

/**
 * 面板顶栏玻璃分段切换条（如「重写 | 翻译」）：
 * 外层是 GlassSurfaceDrawable 胶囊（随主题深浅色切换乳白 / 烟熏暗玻璃），
 * 选中段是品牌翠绿实心胶囊。
 */
class GlassSegmentedControl(
    context: Context,
    private val options: List<String>,
    selectedIndex: Int,
    private val itemWidthDp: Float = 78f,
) : View(context) {
    var selected: Int = selectedIndex
        set(value) {
            val v = value.coerceIn(0, options.lastIndex)
            if (field != v) {
                field = v
                invalidate()
            }
        }

    var onSelect: ((Int) -> Unit)? = null
    var hapticMode: HapticMode = HapticMode.MEDIUM

    private val density = resources.displayMetrics.density
    private val padPx = 3f * density
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = WanwenTheme.sp(context, 13f)
        }
    private val boldFace = WanwenTheme.typeface(context, 600)
    private val normalFace = WanwenTheme.typeface(context, 500)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.75f * density }
    private val rect = RectF()
    private var glass: GlassSurfaceDrawable? = null
    private var glassDark: Boolean? = null
    private var downX = 0f
    private var dragging = false
    private var dragFraction: Float? = null
    private var lastHapticIdx = -1

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val w = (options.size * itemWidthDp * density).toInt() + padPx.toInt() * 2
        val h = (34f * density).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    private fun indexAt(x: Float): Int {
        val inner = width - padPx * 2f
        if (inner <= 0f) return 0
        return ((x - padPx) / (inner / options.size)).toInt().coerceIn(0, options.lastIndex)
    }

    private fun fractionAt(x: Float): Float {
        val inner = width - padPx * 2f
        if (inner <= 0f || options.size <= 1) return 0f
        val segW = inner / options.size
        return ((x - padPx - segW / 2f) / segW).coerceIn(0f, options.lastIndex.toFloat())
    }

    override fun onDraw(canvas: Canvas) {
        val dark = ImeTheme.isDark
        if (glass == null || glassDark != dark) {
            glassDark = dark
            glass = GlassSurfaceDrawable(context, height / 2f, dark = dark)
        }
        glass?.let {
            it.setBounds(0, 0, width, height)
            it.draw(canvas)
        }
        val segW = (width - padPx * 2f) / options.size
        val activePos = dragFraction ?: selected.toFloat()
        val highlighted = kotlin.math.round(activePos).toInt().coerceIn(0, options.lastIndex)
        pillPaint.color = if (dark) 0x38FFFFFF else ImeTheme.card
        pillStrokePaint.color = ImeTheme.line
        val pillLeft = padPx + activePos * segW + 1.5f * density
        rect.set(
            pillLeft,
            padPx + 1.5f * density,
            pillLeft + segW - 3f * density,
            height - padPx - 1.5f * density,
        )
        val r = rect.height() / 2f
        canvas.drawRoundRect(rect, r, r, pillPaint)
        canvas.drawRoundRect(rect, r, r, pillStrokePaint)
        for (i in options.indices) {
            val left = padPx + i * segW
            val active = i == highlighted
            textPaint.typeface = if (active) boldFace else normalFace
            textPaint.color = if (active) ImeTheme.ink else ImeTheme.inkSecondary
            val baseline = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(options[i], left + segW / 2f, baseline, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                dragging = false
                lastHapticIdx = selected
                parent?.requestDisallowInterceptTouchEvent(true)
                animate().cancel()
                animate().scaleX(0.97f).scaleY(0.97f).setDuration(70L).start()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!dragging && kotlin.math.abs(event.x - downX) > touchSlop) {
                    dragging = true
                }
                if (dragging) {
                    val frac = fractionAt(event.x)
                    dragFraction = frac
                    val nearest = kotlin.math.round(frac).toInt().coerceIn(0, options.lastIndex)
                    if (nearest != lastHapticIdx) {
                        lastHapticIdx = nearest
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(130L).start()
                val idx =
                    if (dragging) {
                        kotlin.math.round(dragFraction ?: selected.toFloat()).toInt().coerceIn(0, options.lastIndex)
                    } else {
                        indexAt(event.x)
                    }
                val wasDragging = dragging
                dragging = false
                dragFraction = null
                if (idx != selected) {
                    selected = idx
                    if (!wasDragging) {
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    }
                    onSelect?.invoke(idx)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                dragFraction = null
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(130L).start()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/**
 * 面板内玻璃功能胶囊行：单行等距 4 颗（润色 / 更正式 / 更精简 / 改口语，或语言）。
 * 选中 = 品牌翠绿高亮胶囊；未选 = GlassSurfaceDrawable（必要时退化为淡底胶囊）。
 */
class GlassChipStrip(
    context: Context,
    options: List<String>,
    selectedIndex: Int,
) : View(context) {
    private var options: List<String> = options

    var selected: Int = selectedIndex
        set(value) {
            val v = value.coerceIn(0, options.lastIndex)
            if (field != v) {
                field = v
                invalidate()
            }
        }

    var onSelect: ((Int) -> Unit)? = null

    fun replaceOptions(
        labels: List<String>,
        selectedIndex: Int,
    ) {
        options = labels
        selected = selectedIndex
        requestLayout()
        invalidate()
    }

    private val density = resources.displayMetrics.density
    private val gapPx = 6f * density
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = WanwenTheme.sp(context, 12.5f)
        }
    private val boldFace = WanwenTheme.typeface(context, 600)
    private val normalFace = WanwenTheme.typeface(context, 500)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * density }
    private val unselectedBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = (34f * density).toInt()
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    private fun chipWidth(): Float {
        val inner = width - gapPx * (options.size - 1)
        return (inner / options.size).coerceAtLeast(1f)
    }

    override fun onDraw(canvas: Canvas) {
        val cw = chipWidth()
        val r = height / 2f
        pillPaint.color = ImeTheme.accentSoft
        pillStrokePaint.color = ImeTheme.accent
        unselectedBg.color = ImeTheme.sunken
        val textColorSelected = ImeTheme.accentText
        val textColorUnselected = ImeTheme.inkSecondary
        val inset = 0.5f * density
        for (i in options.indices) {
            val left = i * (cw + gapPx)
            rect.set(left + inset, inset, left + cw - inset, height.toFloat() - inset)
            val radius = minOf(r, cw / 2f)
            if (i == selected) {
                canvas.drawRoundRect(rect, radius, radius, pillPaint)
                canvas.drawRoundRect(rect, radius, radius, pillStrokePaint)
            } else {
                canvas.drawRoundRect(rect, radius, radius, unselectedBg)
            }
            textPaint.typeface = if (i == selected) boldFace else normalFace
            textPaint.color = if (i == selected) textColorSelected else textColorUnselected
            val baseline = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(options[i], left + cw / 2f, baseline, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val cw = chipWidth()
            val idx = (event.x / (cw + gapPx)).toInt().coerceIn(0, options.lastIndex)
            if (idx != selected) {
                selected = idx
                onSelect?.invoke(idx)
            }
            return true
        }
        return true
    }
}

fun refreshPanelPrimaryButtonTheme(button: TextView) {
    val d = button.resources.displayMetrics.density
    button.setTextColor(
        android.content.res.ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(ImeTheme.inkTertiary, ImeTheme.onAccent),
        ),
    )
    button.background =
        StateListDrawable().apply {
            addState(
                intArrayOf(-android.R.attr.state_enabled),
                GradientDrawable().apply {
                    cornerRadius = 16f * d
                    setColor(ImeTheme.functionCap)
                },
            )
            addState(
                intArrayOf(android.R.attr.state_pressed),
                GradientDrawable().apply {
                    cornerRadius = 16f * d
                    setColor(ImeTheme.accentPressed)
                },
            )
            addState(
                intArrayOf(),
                GradientDrawable().apply {
                    cornerRadius = 16f * d
                    setColor(ImeTheme.accent)
                },
            )
        }
}

fun refreshPanelGlassButtonTheme(button: TextView) {
    val d = button.resources.displayMetrics.density
    button.setTextColor(ImeTheme.ink)
    button.background = GlassSurfaceDrawable(button.context, 16f * d, dark = ImeTheme.isDark)
}

/** 面板底栏主钮：主题强调色胶囊；禁用态切换为克制功能键底 */
fun panelPrimaryButton(
    context: Context,
    label: String,
    onClick: () -> Unit,
): TextView =
    TextView(context).apply {
        text = label
        WanwenTheme.applyText(this, WanwenTheme.labelStrong, ImeTheme.onAccent)
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        refreshPanelPrimaryButtonTheme(this)
        setOnClickListener { onClick() }
    }

/** 面板底栏玻璃次按钮：GlassSurfaceDrawable 胶囊（深浅色随 ImeTheme） */
fun panelGlassButton(
    context: Context,
    label: String,
    onClick: () -> Unit,
): TextView =
    TextView(context).apply {
        text = label
        WanwenTheme.applyText(this, WanwenTheme.label, ImeTheme.ink)
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        refreshPanelGlassButtonTheme(this)
        setOnClickListener { onClick() }
    }
