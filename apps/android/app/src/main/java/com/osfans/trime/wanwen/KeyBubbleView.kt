/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View

/**
 * 按键气泡浮层（R-10）。
 *
 * - 使用不透明实心底色（常规白卡 + 1dp 柔和描边，上滑角标预览态用浅薄荷底 + 墨绿字），
 *   叠在候选栏上绝不透字；
 * - 左右及顶部均有窗口边界钳位，不裁切首行/边缘键气泡；
 * - 按墨迹包围盒居中（与 `KeyboardView.drawInkCentered` 一致），标点不再偏左偏下。
 */
class KeyBubbleView(
    context: Context,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val spUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)

    private val bubbleRect = RectF()
    private val shadowRect = RectF()
    private val inkBounds = Rect()
    private val capGradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastGradTop = Float.NaN
    private var lastGradBot = Float.NaN
    private var lastGradAccent = false

    private var visible = false
    private var label = ""
    private var accentStyle = false
    private var popScale = 1f
    private var popAnimator: android.animation.ValueAnimator? = null

    private val shadowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenSpec.COLOR_KEY_SHADOW
            alpha = 0x24
        }
    private val capPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ImeTheme.card
        }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
            color = ImeTheme.lineStrong
        }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = ImeTheme.ink
            textSize = WanwenSpec.FONT_BUBBLE_SP * spUnit
            typeface = Typeface.DEFAULT_BOLD
        }

    private fun dp(value: Float) = value * density

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * @param keyRect 键的视觉矩形（本浮层坐标系）
     * @param accent true = 上滑角标预览态（浅薄荷底 + 墨绿字，一眼区分主字与角标）
     */
    fun show(
        keyRect: RectF,
        text: String,
        accent: Boolean = false,
    ) {
        val baseW = dp(WanwenSpec.BUBBLE_W_DP)
        val h = dp(WanwenSpec.BUBBLE_H_DP)
        val lift = dp(WanwenSpec.BUBBLE_LIFT_DP)
        val w = if (text.length > 1) maxOf(baseW, dp(48f)) else baseW
        val cx = keyRect.centerX()
        var bottom = keyRect.top - lift
        var top = bottom - h
        val minTop = dp(2f)
        if (top < minTop) {
            top = minTop
            bottom = top + h
        }
        var left = cx - w / 2f
        var right = cx + w / 2f
        val sidePad = dp(4f)
        if (left < sidePad) {
            right += sidePad - left
            left = sidePad
        }
        val maxRight = (width.toFloat() - sidePad).coerceAtLeast(right)
        if (right > maxRight) {
            left -= right - maxRight
            right = maxRight
        }
        bubbleRect.set(left, top, right, bottom)
        shadowRect.set(bubbleRect)
        shadowRect.offset(0f, dp(2f))
        val wasVisible = visible && label == text && accentStyle == accent
        label = text
        accentStyle = accent
        visible = true
        if (!wasVisible) {
            popAnimator?.cancel()
            val dur = com.osfans.trime.wanwen.ui2.WanwenTheme.duration(context, 70L)
            if (dur > 0L) {
                popScale = 0.90f
                popAnimator =
                    android.animation.ValueAnimator.ofFloat(0.90f, 1.0f).apply {
                        duration = dur
                        interpolator = android.view.animation.DecelerateInterpolator(1.6f)
                        addUpdateListener {
                            popScale = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
            } else {
                popScale = 1f
                invalidate()
            }
        } else {
            invalidate()
        }
    }

    fun hide() {
        popAnimator?.cancel()
        popAnimator = null
        popScale = 1f
        if (!visible) return
        visible = false
        label = ""
        accentStyle = false
        invalidate()
    }

    override fun onDetachedFromWindow() {
        popAnimator?.cancel()
        popAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!visible || label.isEmpty()) return
        val radius = dp(WanwenSpec.BUBBLE_RADIUS_DP)
        canvas.save()
        if (popScale < 0.999f) {
            canvas.scale(popScale, popScale, bubbleRect.centerX(), bubbleRect.bottom)
        }
        canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)
        if (lastGradTop != bubbleRect.top || lastGradBot != bubbleRect.bottom || lastGradAccent != accentStyle) {
            lastGradTop = bubbleRect.top
            lastGradBot = bubbleRect.bottom
            lastGradAccent = accentStyle
            val (topC, botC) =
                if (accentStyle) {
                    0xFFEEF7F4.toInt() to 0xFFE0F0EA.toInt()
                } else {
                    0xFFFFFFFF.toInt() to 0xFFF4F5F2.toInt()
                }
            capGradPaint.shader =
                android.graphics.LinearGradient(
                    0f,
                    bubbleRect.top,
                    0f,
                    bubbleRect.bottom,
                    topC,
                    botC,
                    android.graphics.Shader.TileMode.CLAMP,
                )
        }
        strokePaint.color = if (accentStyle) ImeTheme.accent else ImeTheme.lineStrong
        canvas.drawRoundRect(bubbleRect, radius, radius, capGradPaint)
        canvas.drawRoundRect(bubbleRect, radius, radius, strokePaint)

        textPaint.color = if (accentStyle) ImeTheme.accentText else ImeTheme.ink
        textPaint.textSize = (if (label.length > 1) 18f else WanwenSpec.FONT_BUBBLE_SP) * spUnit
        textPaint.getTextBounds(label, 0, label.length, inkBounds)
        val baseline = bubbleRect.centerY() - (inkBounds.top + inkBounds.bottom) / 2f
        val advance = textPaint.measureText(label)
        val x = bubbleRect.centerX() + advance / 2f - (inkBounds.left + inkBounds.right) / 2f
        canvas.drawText(label, x, baseline, textPaint)
        canvas.restore()
    }
}
