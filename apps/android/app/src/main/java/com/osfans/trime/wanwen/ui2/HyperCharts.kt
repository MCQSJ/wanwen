/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/** 首页 / 统计页今日输入主卡底：HyperOS 明快亮翠绿双色进度（左 #33C767 + 右浅薄荷 #BEEAD0，最小 54% 亮绿底保白字高对比） */
class DualToneProgressDrawable(
    context: Context,
    var ratio: Float,
) : Drawable() {
    private val radius = context.dp(WanwenTheme.R_CARD).toFloat()
    private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFBEEAD0.toInt() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val r = bounds
        if (r.width() <= 0 || r.height() <= 0) return
        canvas.save()
        val clip = Path().apply { addRoundRect(RectF(r), radius, radius, Path.Direction.CW) }
        canvas.clipPath(clip)
        canvas.drawRect(r, base)
        val visualRatio = (0.54f + ratio.coerceIn(0f, 1f) * 0.46f).coerceIn(0.54f, 1f)
        val fillRight = r.left + r.width() * visualRatio
        fill.shader =
            LinearGradient(
                r.left.toFloat(),
                r.top.toFloat(),
                fillRight,
                r.bottom.toFloat(),
                intArrayOf(0xFF2DC566.toInt(), 0xFF39CE71.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(
            r.left.toFloat(),
            r.top.toFloat(),
            fillRight,
            r.bottom.toFloat(),
            fill,
        )
        fill.shader = null
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        base.alpha = alpha
        fill.alpha = alpha
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        base.colorFilter = colorFilter
        fill.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/** 首页迷你 7 日柱状预览（可点击整卡跳到统计页） */
class MiniWeekBars(
    context: Context,
) : View(context) {
    private val values = ArrayList<Int>()
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    fun setData(data: List<Int>) {
        values.clear()
        values.addAll(data.takeLast(7))
        invalidate()
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(56f).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return
        val n = values.size
        val slot = width.toFloat() / n
        val w = minOf(dp(18f), slot * 0.42f)
        val peak = max(1, values.maxOrNull() ?: 1)
        for (i in 0 until n) {
            val v = values[i]
            val h = if (v <= 0) dp(6f) else (height - dp(2f)) * (v.toFloat() / peak)
            val left = i * slot + (slot - w) / 2f
            r.set(left, height - h, left + w, height.toFloat())
            bar.color = if (i == n - 1) WanwenTheme.accent else WanwenTheme.chartEmptyBar
            canvas.drawRoundRect(r, w / 2f, w / 2f, bar)
        }
    }
}

/** 专业统计 7 日趋势柱状图：渐变圆角柱 + 虚线网格 + 可点选读数 */
class ProWeeklyBars(
    context: Context,
) : View(context) {
    private val values = ArrayList<Int>()
    private val labels = ArrayList<String>()
    private var selected = -1
    var onSelect: ((Int) -> Unit)? = null
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WanwenTheme.chartMutedBar
        strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(4f)), 0f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WanwenTheme.inkSecondary
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
        typeface = WanwenTheme.typeface(context, 400)
        fontFeatureSettings = "tnum"
    }
    private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WanwenTheme.inkTertiary
        textSize = sp(10f)
        textAlign = Paint.Align.RIGHT
        typeface = WanwenTheme.typeface(context, 400)
        fontFeatureSettings = "tnum"
    }
    private val rect = RectF()

    fun setData(vals: List<Int>, labs: List<String>) {
        values.clear()
        values.addAll(vals)
        labels.clear()
        labels.addAll(labs)
        if (selected !in values.indices) selected = values.lastIndex
        invalidate()
    }

    fun select(index: Int) {
        if (index in values.indices && index != selected) {
            selected = index
            invalidate()
        }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(116f).roundToInt())
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (values.isEmpty() || width <= 0) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_MOVE) {
            val left = dp(8f)
            val right = width - dp(28f)
            val slot = (right - left) / values.size
            val idx = ((event.x - left) / slot).toInt().coerceIn(0, values.lastIndex)
            if (idx != selected) {
                selected = idx
                invalidate()
                onSelect?.invoke(idx)
            }
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return
        val left = dp(8f)
        val right = width - dp(30f)
        val top = dp(18f)
        val bottom = height - dp(24f)
        val peak = max(1, values.maxOrNull() ?: 1)
        // 水平虚线网格
        for (step in 0..3) {
            val y = top + (bottom - top) * step / 3f
            canvas.drawLine(left, y, right, y, grid)
        }
        canvas.drawText(WanwenFormat.number(peak), width - dp(2f), top + dp(4f), peakPaint)
        canvas.drawText("0", width - dp(2f), bottom, peakPaint)
        val slot = (right - left) / values.size
        val barW = slot * 0.56f
        for (i in values.indices) {
            val v = values[i]
            val cx = left + slot * i + slot / 2f
            val h = if (v <= 0) dp(4f) else (bottom - top) * (v.toFloat() / peak)
            rect.set(cx - barW / 2f, bottom - h, cx + barW / 2f, bottom)
            val colors =
                if (i == selected) {
                    intArrayOf(WanwenTheme.accent, 0xFF6FC5A8.toInt())
                } else {
                    intArrayOf(0xFF8BC8F7.toInt(), 0xFFC7E6FB.toInt())
                }
            bar.shader =
                LinearGradient(
                    0f,
                    rect.top,
                    0f,
                    rect.bottom,
                    colors,
                    null,
                    Shader.TileMode.CLAMP,
                )
            canvas.drawRoundRect(rect, dp(6f), dp(6f), bar)
            bar.shader = null
            if (i < labels.size) {
                canvas.drawText(labels[i], cx, height - dp(4f), textPaint)
            }
        }
    }
}

/** 专业统计速度 / 活跃时段渐变面积折线图 */
class ProSpeedArea(
    context: Context,
) : View(context) {
    private val values = ArrayList<Int>()
    private val labels = ArrayList<String>()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WanwenTheme.accent
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WanwenTheme.chartMutedBar
        strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(4f)), 0f)
    }
    private val scale = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WanwenTheme.inkTertiary
        textSize = sp(10f)
        textAlign = Paint.Align.RIGHT
        typeface = WanwenTheme.typeface(context, 400)
        fontFeatureSettings = "tnum"
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = WanwenTheme.inkSecondary
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
        typeface = WanwenTheme.typeface(context, 400)
        fontFeatureSettings = "tnum"
    }
    private val path = Path()
    private val fillPath = Path()
    private val linePath = Path()

    fun setData(vals: List<Int>, labs: List<String>) {
        values.clear()
        values.addAll(vals)
        labels.clear()
        labels.addAll(labs)
        invalidate()
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(112f).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.size < 2) return
        val left = dp(8f)
        val right = width - dp(38f)
        val top = dp(18f)
        val bottom = height - dp(26f)
        val peak = max(1, values.maxOrNull() ?: 1)
        for (step in 0..3) {
            val y = top + (bottom - top) * step / 3f
            canvas.drawLine(left, y, right, y, grid)
            val text = "${25 * (4 - step)}%"
            canvas.drawText(text, width - dp(2f), y + dp(4f), scale)
        }
        val stepX = (right - left) / (values.size - 1)
        path.reset()
        for (i in values.indices) {
            val x = left + stepX * i
            val y = bottom - (bottom - top) * (values[i].coerceAtLeast(0).toFloat() / peak)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        fillPath.reset()
        fillPath.addPath(path)
        fillPath.lineTo(right, bottom)
        fillPath.lineTo(left, bottom)
        fillPath.close()
        fill.shader =
            LinearGradient(
                0f,
                top,
                0f,
                bottom,
                intArrayOf(0x551F9D7A, 0x0A1F9D7A),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawPath(fillPath, fill)
        fill.shader = null
        canvas.drawPath(path, line)
        // 终点高亮圆环
        val lastX = right
        val lastY = bottom - (bottom - top) * (values.last().coerceAtLeast(0).toFloat() / peak)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.card }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.accent }
        canvas.drawCircle(lastX, lastY, dp(6f), ring)
        canvas.drawCircle(lastX, lastY, dp(4f), dot)
        // X 轴标签首尾与中点
        val marks = if (values.size <= 7) values.indices.toList() else listOf(0, values.size / 4, values.size / 2, values.size * 3 / 4, values.lastIndex)
        for (i in marks) {
            if (i < labels.size) {
                val x = (left + stepX * i).coerceIn(dp(16f), width - dp(40f))
                canvas.drawText(labels[i], x, height - dp(4f), label)
            }
        }
    }
}

/** 输入构成横向分段比例条（青绿中文 / 湖蓝英文 / 琥珀符号 / 靛紫语音） */
class CompositionBar(
    context: Context,
) : View(context) {
    private var counts: List<Int> = listOf(0, 0, 0, 0)
    private val colors =
        intArrayOf(
            WanwenTheme.jellyGreen,
            WanwenTheme.jellyBlue,
            WanwenTheme.jellyAmber,
            WanwenTheme.jellyViolet,
        )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    fun setData(data: List<Int>) {
        counts = data
        invalidate()
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(20f).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val total = counts.sum().coerceAtLeast(0)
        rectorH()
        if (total <= 0) {
            paint.color = WanwenTheme.sunken
            rect.set(0f, dp(2f), width.toFloat(), dp(18f))
            canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
            return
        }
        val gap = dp(2f)
        var x = 0f
        for (i in counts.indices) {
            val v = counts[i]
            if (v <= 0) continue
            val w = if (i == counts.lastIndex) {
                width - x
            } else {
                (width - gap * 3f) * (v.toFloat() / total)
            }
            if (w <= 0f) continue
            paint.color = colors[i % colors.size]
            rect.set(x, dp(2f), (x + w).coerceAtMost(width.toFloat()), dp(18f))
            canvas.drawRoundRect(rect, dp(8f), dp(8f), paint)
            x += w + gap
        }
    }

    private fun rectorH() = Unit
}
