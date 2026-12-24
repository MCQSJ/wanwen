/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.osfans.trime.wanwen.ui2.GlassSurfaceDrawable
import com.osfans.trime.wanwen.ui2.WanwenTheme

/**
 * 面板标题栏：**左上返回 + 标题 + 可选退格钮 + 右端「收起键盘」**（符号 / 表情面板用）。
 *
 * 与 [ImePanelScaffold] 对齐同一套边距（12dp）、标题字阶（17sp / 600 MiSans）与圆钮线宽（1.75dp）。
 */
class ImePanelHeader(
    context: Context,
    title: String,
) : FrameLayout(context) {
    /** H1：标题栏按钮触感档位（面板下发） */
    var hapticMode: HapticMode = HapticMode.MEDIUM
        set(value) {
            if (field == value) return
            field = value
            back.hapticMode = value
            backspace.hapticMode = value
            hide.hapticMode = value
        }

    var onBack: (() -> Unit)? = null

    /** 右端「收起键盘」：面板盖住工具栏时仍然要能一按收键盘 */
    var onHide: (() -> Unit)? = null

    /** 可选退格动作：符号/表情连点面板开启后，点错无需退出面板就能一键删除 */
    var onBackspace: (() -> Unit)? = null
        set(value) {
            field = value
            backspace.visibility = if (value != null) View.VISIBLE else View.GONE
        }

    private val density = resources.displayMetrics.density

    private val back =
        PanelIconButton(context).apply {
            glyph = Glyph.CHEVRON_LEFT
            iconDp = WanwenSpec.PANEL_BACK_ICON_DP
            contentDescription = "返回"
            onTap = { onBack?.invoke() }
        }

    private val backspace =
        PanelIconButton(context).apply {
            glyph = Glyph.BACKSPACE
            iconDp = WanwenSpec.TOP_ICON_DP
            contentDescription = "删除"
            visibility = View.GONE
            repeatOnHold = true
            onTap = { onBackspace?.invoke() }
        }

    private val hide =
        PanelIconButton(context).apply {
            glyph = Glyph.KEYBOARD_HIDE
            iconDp = WanwenSpec.TOP_ICON_DP
            contentDescription = "收起键盘"
            onTap = { onHide?.invoke() }
        }

    private val titleView =
        TextView(context).apply {
            text = title
            WanwenTheme.applyText(this, WanwenTheme.section, ImeTheme.ink)
        }

    init {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        isClickable = true
        val hit = dp(WanwenSpec.PANEL_BACK_HIT_DP)
        val edgeOffset = dp(PanelSpec.SIDE - (WanwenSpec.PANEL_BACK_HIT_DP - WanwenSpec.PANEL_BACK_SIZE_DP) / 2f)
        addView(
            back,
            LayoutParams(hit, hit, Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = edgeOffset
            },
        )
        addView(
            titleView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = dp(PanelSpec.SIDE + WanwenSpec.PANEL_BACK_HIT_DP + 4f)
            },
        )
        addView(
            backspace,
            LayoutParams(hit, hit, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = edgeOffset + hit
            },
        )
        addView(
            hide,
            LayoutParams(hit, hit, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = edgeOffset
            },
        )
    }

    override fun dispatchSetPressed(pressed: Boolean) = Unit

    fun refreshTheme() {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        titleView.setTextColor(ImeTheme.ink)
        for (i in 0 until childCount) {
            getChildAt(i).invalidate()
        }
        invalidate()
    }

    private fun dp(value: Float): Int = (value * density).toInt()
}

/**
 * 标题栏上的圆钮：白底 36dp + 线性图标（线宽统一 1.75dp），命中 48dp（按下才画凹面，滑出取消）。
 */
class PanelIconButton(
    context: Context,
) : View(context) {
    /** H1：当前触感档位 */
    var hapticMode: HapticMode = HapticMode.MEDIUM

    var glyph: Glyph = Glyph.CHEVRON_LEFT

    /** 图标布局盒边长（dp） */
    var iconDp: Float = WanwenSpec.TOP_ICON_DP

    var onTap: (() -> Unit)? = null

    /** 按住重复（复用 HoldRepeat 节拍）：表情/符号面板退格长按连删 */
    var repeatOnHold: Boolean = false

    private var repeatsFired = false

    private val repeatRunnable =
        object : Runnable {
            override fun run() {
                if (!isPressed) return
                repeatsFired = true
                onTap?.invoke()
                postDelayed(this, HoldRepeat.INTERVAL_MS)
            }
        }

    private val density = resources.displayMetrics.density
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val box = RectF()
    private var pressed = false
    private var glass: GlassSurfaceDrawable? = null
    private var glassDark: Boolean? = null

    init {
        isClickable = true
        isFocusable = false
    }

    private fun applyPressScale(on: Boolean) {
        animate().cancel()
        animate()
            .scaleX(if (on) 0.9f else 1f)
            .scaleY(if (on) 0.9f else 1f)
            .setDuration(if (on) 70L else 130L)
            .start()
    }

    private var glassRadius = -1f

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val maxDiam = (minOf(width, height) - dp(4f)).coerceAtLeast(dp(16f))
        val r = minOf(dp(WanwenSpec.PANEL_BACK_SIZE_DP), maxDiam) / 2f
        val dark = ImeTheme.isDark
        if (glass == null || glassDark != dark || kotlin.math.abs(glassRadius - r) > 0.5f) {
            glassDark = dark
            glassRadius = r
            glass = GlassSurfaceDrawable(context, r, dark = dark)
        }
        glass?.let { d ->
            d.setBounds((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
            d.draw(canvas)
        }
        if (pressed) {
            capPaint.color = if (dark) 0x33FFFFFF else 0x1A000000
            canvas.drawCircle(cx, cy, r, capPaint)
        }
        val icon = dp(iconDp)
        box.set(cx - icon / 2f, cy - icon / 2f, cx + icon / 2f, cy + icon / 2f)
        GlyphArt.draw(
            canvas,
            glyph,
            box,
            if (pressed) ImeTheme.accentText else ImeTheme.ink,
            1.75f * density,
            strokePaint,
            capPaint,
        )
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        if (this.pressed != pressed) {
            this.pressed = pressed
            applyPressScale(pressed)
            invalidate()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                repeatsFired = false
                if (repeatOnHold) postDelayed(repeatRunnable, HoldRepeat.FIRST_DELAY_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val inside = event.x >= 0 && event.y >= 0 && event.x <= width && event.y <= height
                if (isPressed != inside) isPressed = inside
                if (!inside) stopRepeat()
                return true
            }

            MotionEvent.ACTION_UP -> {
                val inside = event.x >= 0 && event.y >= 0 && event.x <= width && event.y <= height
                stopRepeat()
                isPressed = false
                if (inside && HoldRepeat.firesOnRelease(repeatsFired)) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    onTap?.invoke()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                stopRepeat()
                isPressed = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun stopRepeat() {
        removeCallbacks(repeatRunnable)
    }

    override fun onDetachedFromWindow() {
        stopRepeat()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Float): Int = (value * density).toInt()
}
