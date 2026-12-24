/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.osfans.trime.wanwen.ui2.WanwenTheme

/**
 * 词库部署失败提示条（屏 08 · R-31 / R-60）。
 *
 * - 使用告警色体系（[WanwenSpec.COLOR_ALERT_BG] / [COLOR_ALERT_ICON] / [COLOR_ALERT_INK]）；
 * - 「重试」带圆角胶囊底与按压反馈；`ACTION_DOWN` 锁定目标，滑出取消防误触；
 * - 窄屏文案走 `breakText` 省略不硬切。
 */
class DeployBannerView(
    context: Context,
    private val onRetry: () -> Unit,
    private val onClose: () -> Unit,
) : View(context) {
    /** H1：统一触感档位（服务层下发，设置关震动时提示条也静音） */
    var hapticMode: HapticMode = HapticMode.MEDIUM

    private val density = resources.displayMetrics.density

    private val rect = RectF()
    private val iconRect = RectF()
    private val retryRect = RectF()
    private val retryPillRect = RectF()
    private val closeRect = RectF()
    private val path = Path()
    private val fm = Paint.FontMetrics()

    private enum class Target { NONE, RETRY, CLOSE }

    private var downTarget = Target.NONE
    private var pressedTarget = Target.NONE

    private val bgPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenSpec.COLOR_ALERT_BG
            style = Paint.Style.FILL
        }
    private val pillPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ImeTheme.card
            style = Paint.Style.FILL
        }
    private val iconPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenSpec.COLOR_ALERT_ICON
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = dpF(1.8f)
        }
    private val iconFillPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenSpec.COLOR_ALERT_ICON
            style = Paint.Style.FILL
        }
    private val titlePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenSpec.COLOR_ALERT_INK
            textSize = WanwenTheme.sp(context, WanwenSpec.FONT_BANNER_TITLE_SP)
            typeface = WanwenTheme.typeface(context, 600)
            textAlign = Paint.Align.LEFT
        }
    private val bodyPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenSpec.COLOR_ALERT_INK
            textSize = WanwenTheme.sp(context, WanwenSpec.FONT_BANNER_BODY_SP)
            typeface = WanwenTheme.typeface(context, 400)
            textAlign = Paint.Align.LEFT
        }
    private val actionPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenSpec.COLOR_ALERT_INK
            textSize = WanwenTheme.sp(context, WanwenSpec.FONT_BANNER_ACTION_SP)
            typeface = WanwenTheme.typeface(context, 600)
            textAlign = Paint.Align.CENTER
        }

    private fun dp(value: Float): Int = (value * density).toInt()

    private fun dpF(value: Float): Float = value * density

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(WanwenSpec.DEPLOY_BANNER_HEIGHT_DP))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = dpF(WanwenSpec.CONTROL_RADIUS_DP)
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, bgPaint)

        val closeWidth = dpF(WanwenSpec.CONTROL_HEIGHT_DP)
        closeRect.set(w - closeWidth, 0f, w, h)
        val retryWidth = actionPaint.measureText("重试") + dpF(14f) * 2
        retryRect.set(closeRect.left - retryWidth, 0f, closeRect.left, h)

        val copyLeft = dpF(12f + 20f + 8f)
        val copyMaxW = (retryRect.left - dpF(8f) - copyLeft).coerceAtLeast(1f)

        val iconSide = dpF(20f)
        iconRect.set(dpF(12f), h / 2f - iconSide / 2f, dpF(12f) + iconSide, h / 2f + iconSide / 2f)
        drawAlert(canvas, iconRect)

        titlePaint.getFontMetrics(fm)
        val titleAscent = fm.ascent
        val titleHeight = fm.descent - fm.ascent
        bodyPaint.getFontMetrics(fm)
        val bodyAscent = fm.ascent
        val bodyHeight = fm.descent - fm.ascent
        val gap = dpF(2f)
        val top = (h - (titleHeight + gap + bodyHeight)) / 2f
        val titleBaseline = top - titleAscent
        val bodyBaseline = top + titleHeight + gap - bodyAscent

        canvas.drawText(ellipsize("词库部署失败", titlePaint, copyMaxW), copyLeft, titleBaseline, titlePaint)
        canvas.drawText(ellipsize("点重试重新部署，或先用内置词库", bodyPaint, copyMaxW), copyLeft, bodyBaseline, bodyPaint)

        // 「重试」胶囊按钮（使用 actionPaint 自己的 fontMetrics 垂直居中）
        val pillH = dpF(30f)
        retryPillRect.set(retryRect.left, h / 2f - pillH / 2f, retryRect.right, h / 2f + pillH / 2f)
        pillPaint.color = if (pressedTarget == Target.RETRY) ImeTheme.sunken else ImeTheme.card
        canvas.drawRoundRect(retryPillRect, pillH / 2f, pillH / 2f, pillPaint)
        actionPaint.getFontMetrics(fm)
        canvas.drawText("重试", retryPillRect.centerX(), retryPillRect.centerY() - (fm.ascent + fm.descent) / 2f, actionPaint)

        if (pressedTarget == Target.CLOSE) {
            pillPaint.color = ImeTheme.alphaOver(0.12f, WanwenSpec.COLOR_ALERT_INK)
            canvas.drawCircle(closeRect.centerX(), closeRect.centerY(), dpF(16f), pillPaint)
        }
        drawClose(canvas, closeRect.centerX(), closeRect.centerY(), dpF(7f))
    }

    private fun ellipsize(
        text: String,
        paint: Paint,
        maxW: Float,
    ): String {
        if (paint.measureText(text) <= maxW) return text
        val ellW = paint.measureText("…")
        val count = paint.breakText(text, true, (maxW - ellW).coerceAtLeast(0f), null)
        return if (count <= 0) "…" else text.substring(0, count) + "…"
    }

    private fun drawAlert(
        canvas: Canvas,
        bounds: RectF,
    ) {
        val w = bounds.width()
        val h = bounds.height()
        path.reset()
        path.moveTo(bounds.left + w * 0.5f, bounds.top + h * 0.13f)
        path.lineTo(bounds.left + w * 0.94f, bounds.top + h * 0.87f)
        path.lineTo(bounds.left + w * 0.06f, bounds.top + h * 0.87f)
        path.close()
        canvas.drawPath(path, iconPaint)
        path.reset()
        path.moveTo(bounds.left + w * 0.5f, bounds.top + h * 0.4f)
        path.lineTo(bounds.left + w * 0.5f, bounds.top + h * 0.63f)
        canvas.drawPath(path, iconPaint)
        canvas.drawCircle(bounds.left + w * 0.5f, bounds.top + h * 0.76f, w * 0.055f, iconFillPaint)
    }

    private fun drawClose(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        half: Float,
    ) {
        path.reset()
        path.moveTo(cx - half, cy - half)
        path.lineTo(cx + half, cy + half)
        path.moveTo(cx + half, cy - half)
        path.lineTo(cx - half, cy + half)
        canvas.drawPath(path, iconPaint)
    }

    private fun targetAt(
        x: Float,
        y: Float,
    ): Target =
        when {
            closeRect.contains(x, y) -> Target.CLOSE
            retryRect.contains(x, y) -> Target.RETRY
            else -> Target.NONE
        }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTarget = targetAt(event.x, event.y)
                pressedTarget = downTarget
                if (downTarget != Target.NONE) invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (downTarget == Target.NONE) return true
                val next = if (targetAt(event.x, event.y) == downTarget) downTarget else Target.NONE
                if (next != pressedTarget) {
                    pressedTarget = next
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val fired = downTarget != Target.NONE && targetAt(event.x, event.y) == downTarget
                val target = if (fired) downTarget else Target.NONE
                downTarget = Target.NONE
                pressedTarget = Target.NONE
                invalidate()
                when (target) {
                    Target.CLOSE -> {
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                        onClose()
                    }
                    Target.RETRY -> {
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                        onRetry()
                    }
                    Target.NONE -> Unit
                }
                performClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                downTarget = Target.NONE
                pressedTarget = Target.NONE
                invalidate()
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
