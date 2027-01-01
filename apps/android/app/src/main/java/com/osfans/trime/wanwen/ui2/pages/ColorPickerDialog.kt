/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.wanwen.ImeThemeEngine
import com.osfans.trime.wanwen.ui2.*

/**
 * 纯 Canvas 可视 HSV 调色盘弹窗（零第三方依赖）：
 * - 上方饱和度 / 明度二维调色板；
 * - 中间彩虹色相滑条；
 * - 底部「发送」回车效果实时预览胶囊 + `#RRGGBB` 双向同步输入框。
 */
object ColorPickerDialog {
    fun show(
        context: Context,
        initialColor: Int,
        onPicked: (argb: Int) -> Unit,
    ) {
        val hsv = FloatArray(3)
        Color.colorToHSV(initialColor or 0xFF000000.toInt(), hsv)
        var currentColor = Color.HSVToColor(hsv)
        var syncingText = false

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val previewPill =
            TextView(context).apply {
                text = "发送"
                WanwenTheme.applyText(this, WanwenTheme.labelStrong, ImeThemeEngine.safeOnAccent(currentColor))
                gravity = Gravity.CENTER
                setPadding(context.dp(16), 0, context.dp(16), 0)
            }

        val hexInput =
            EditText(context).apply {
                hint = "#1FC472"
                setSingleLine(true)
                filters = arrayOf(InputFilter.LengthFilter(7))
                setText(String.format("#%06X", currentColor and 0xFFFFFF))
                setTextColor(WanwenTheme.ink)
                setHintTextColor(WanwenTheme.inkTertiary)
                setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
                background =
                    GradientDrawable().apply {
                        cornerRadius = context.dp(12).toFloat()
                        setColor(WanwenTheme.sunken)
                    }
            }

        fun updatePreview(color: Int) {
            currentColor = color or 0xFF000000.toInt()
            previewPill.setTextColor(ImeThemeEngine.safeOnAccent(currentColor))
            previewPill.background =
                GradientDrawable().apply {
                    cornerRadius = context.dp(12).toFloat()
                    setColor(currentColor)
                }
        }

        val svPalette =
            SvPaletteView(context, hsv[0], hsv[1], hsv[2]) { s, v ->
                hsv[1] = s
                hsv[2] = v
                val c = Color.HSVToColor(hsv)
                updatePreview(c)
                syncingText = true
                hexInput.setText(String.format("#%06X", c and 0xFFFFFF))
                hexInput.setSelection(hexInput.text.length)
                syncingText = false
            }

        val hueBar =
            HueBarView(context, hsv[0]) { h ->
                hsv[0] = h
                svPalette.setHue(h)
                val c = Color.HSVToColor(hsv)
                updatePreview(c)
                syncingText = true
                hexInput.setText(String.format("#%06X", c and 0xFFFFFF))
                hexInput.setSelection(hexInput.text.length)
                syncingText = false
            }

        hexInput.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                override fun afterTextChanged(s: Editable?) {
                    if (syncingText) return
                    val raw = s?.toString()?.trim()?.removePrefix("#").orEmpty()
                    if (raw.matches(Regex("^[0-9a-fA-F]{6}$"))) {
                        val parsed = runCatching { Color.parseColor("#$raw") }.getOrNull() ?: return
                        Color.colorToHSV(parsed, hsv)
                        hueBar.setHue(hsv[0])
                        svPalette.setHsv(hsv[0], hsv[1], hsv[2])
                        updatePreview(parsed)
                    }
                }
            },
        )

        updatePreview(currentColor)

        val previewRow =
            context.row().apply {
                addView(
                    previewPill,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, context.dp(42)).apply {
                        marginEnd = context.dp(10)
                    },
                )
                addView(
                    hexInput,
                    LinearLayout.LayoutParams(0, context.dp(42), 1f),
                )
            }

        val card =
            SquircleCard(context).apply {
                addView(context.text("自定义强调色", WanwenTheme.section, WanwenTheme.ink))
                addView(
                    context.text("拖动调色盘或输入 6 位 HEX 色值，将自动保护对比度。", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                        setPadding(0, context.dp(WanwenTheme.S1), 0, context.dp(WanwenTheme.S3))
                    },
                )
                addView(
                    svPalette,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(176)),
                )
                addView(
                    hueBar,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(26)).apply {
                        topMargin = context.dp(WanwenTheme.S3)
                    },
                )
                addView(previewRow, fullWidth(context.dp(WanwenTheme.S3)))
                addView(
                    context.row().apply {
                        gravity = Gravity.END
                        addView(
                            textButton(context, "取消") { dialog.dismiss() },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                context.dp(WanwenTheme.H_CONTROL),
                            ),
                        )
                        addView(
                            wanwenButton(context, "应用", WanwenButtonStyle.PRIMARY) {
                                dialog.dismiss()
                                onPicked(currentColor)
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                context.dp(WanwenTheme.H_CONTROL),
                            ).apply { marginStart = context.dp(WanwenTheme.S2) },
                        )
                    },
                    fullWidth(context.dp(WanwenTheme.S4)),
                )
            }

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((context.resources.displayMetrics.widthPixels * 0.90f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }
}

/** 二维饱和度/明度调色板：横向白→纯色相，纵向透明→黑 */
private class SvPaletteView(
    context: Context,
    initialHue: Float,
    initialSat: Float,
    initialVal: Float,
    private val onChange: (sat: Float, value: Float) -> Unit,
) : View(context) {
    private var hue = initialHue.coerceIn(0f, 360f)
    private var sat = initialSat.coerceIn(0f, 1f)
    private var value = initialVal.coerceIn(0f, 1f)

    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringOuter =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = context.dp(2.5f).coerceAtLeast(2).toFloat()
        }
    private val ringInner =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x66000000
            strokeWidth = context.dp(1f).coerceAtLeast(1).toFloat()
        }
    private val fillThumb = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val bounds = RectF()
    private val radius = context.dp(14f).toFloat()
    private val thumbRadius = context.dp(9f).toFloat()

    fun setHue(newHue: Float) {
        hue = newHue.coerceIn(0f, 360f)
        rebuildShaders()
        invalidate()
    }

    fun setHsv(newHue: Float, newSat: Float, newVal: Float) {
        hue = newHue.coerceIn(0f, 360f)
        sat = newSat.coerceIn(0f, 1f)
        value = newVal.coerceIn(0f, 1f)
        rebuildShaders()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bounds.set(0f, 0f, w.toFloat(), h.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        rebuildShaders()
    }

    private fun rebuildShaders() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pureColor = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        satPaint.shader = LinearGradient(0f, 0f, w, 0f, Color.WHITE, pureColor, Shader.TileMode.CLAMP)
        valPaint.shader = LinearGradient(0f, 0f, 0f, h, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(bounds, satPaint)
        canvas.drawRect(bounds, valPaint)
        canvas.restore()

        val cx = (sat * width).coerceIn(thumbRadius, (width - thumbRadius).coerceAtLeast(thumbRadius))
        val cy = ((1f - value) * height).coerceIn(thumbRadius, (height - thumbRadius).coerceAtLeast(thumbRadius))
        fillThumb.color = Color.HSVToColor(floatArrayOf(hue, sat, value))
        canvas.drawCircle(cx, cy, thumbRadius, fillThumb)
        canvas.drawCircle(cx, cy, thumbRadius, ringOuter)
        canvas.drawCircle(cx, cy, thumbRadius + ringOuter.strokeWidth * 0.5f, ringInner)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (width > 0 && height > 0) {
                    sat = (event.x / width).coerceIn(0f, 1f)
                    value = (1f - event.y / height).coerceIn(0f, 1f)
                    invalidate()
                    onChange(sat, value)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

/** 7 段彩虹色相滑条（0°–360°） */
private class HueBarView(
    context: Context,
    initialHue: Float,
    private val onChange: (hue: Float) -> Unit,
) : View(context) {
    private var hue = initialHue.coerceIn(0f, 360f)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbStroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = context.dp(2.5f).coerceAtLeast(2).toFloat()
        }
    private val thumbShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000 }
    private val rect = RectF()
    private val colors =
        intArrayOf(
            0xFFFF0000.toInt(),
            0xFFFFFF00.toInt(),
            0xFF00FF00.toInt(),
            0xFF00FFFF.toInt(),
            0xFF0000FF.toInt(),
            0xFFFF00FF.toInt(),
            0xFFFF0000.toInt(),
        )

    fun setHue(newHue: Float) {
        hue = newHue.coerceIn(0f, 360f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val pad = h / 2f
        barPaint.shader = LinearGradient(pad, 0f, (w - pad).coerceAtLeast(pad + 1f), 0f, colors, null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val barH = (h * 0.56f).coerceAtLeast(dp(12).toFloat())
        val top = (h - barH) / 2f
        rect.set(0f, top, w, top + barH)
        canvas.drawRoundRect(rect, barH / 2f, barH / 2f, barPaint)

        val thumbR = (h * 0.44f).coerceAtLeast(dp(9).toFloat())
        val usable = (w - thumbR * 2f).coerceAtLeast(1f)
        val cx = thumbR + (hue / 360f) * usable
        val cy = h / 2f
        canvas.drawCircle(cx, cy + dp(1).toFloat(), thumbR + dp(0.5f).toFloat(), thumbShadow)
        thumbFill.color = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        canvas.drawCircle(cx, cy, thumbR, thumbFill)
        canvas.drawCircle(cx, cy, thumbR, thumbStroke)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val thumbR = (height * 0.44f).coerceAtLeast(dp(9).toFloat())
                val usable = (width - thumbR * 2f).coerceAtLeast(1f)
                hue = (((event.x - thumbR) / usable).coerceIn(0f, 1f)) * 360f
                invalidate()
                onChange(hue)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
