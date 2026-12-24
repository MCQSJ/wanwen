/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/** 二级设置页微缩示意图类型（参考微信输入法灰白骨架 + 单点高亮风格） */
enum class MiniDiagramType {
    FUZZY,
    CORRECTION,
    MIXED_INPUT,
    DOUBLE_SPACE,
}

/**
 * 微信输入法风微缩示意图开关卡：
 * 纯白 22dp 卡片、无彩色徽章干扰，顶部「标题 + 可选绿色设置胶囊 + 开关」，
 * 下方 86dp 灰白抽象键盘/输入框示意图，一眼看懂功能效果。
 */
fun Context.miniDiagramSwitchCard(
    title: String,
    type: MiniDiagramType,
    checked: Boolean,
    enabled: Boolean = true,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onChange: (Boolean) -> Unit,
): SquircleCard {
    val card = SquircleCard(this, paddingDp = 16)
    val header =
        row().apply {
            addView(
                text(title, WanwenTheme.rowTitle, WanwenTheme.ink),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                val pill =
                    text(actionLabel, WanwenTheme.caption, 0xFFFFFFFF.toInt()).apply {
                        background = pressable(this@miniDiagramSwitchCard, WanwenTheme.accent, WanwenTheme.accentPressed, 10f)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { onAction() }
                    }
                addView(
                    pill,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(10)
                    },
                )
            }
            val sw =
                WanwenSwitch(this@miniDiagramSwitchCard).apply {
                    isChecked = checked
                    isEnabledControl = enabled
                    onCheckedChange = onChange
                }
            addView(
                sw,
                LinearLayout.LayoutParams(dp(WanwenTheme.W_SWITCH), dp(WanwenTheme.H_HIT)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
        }
    card.addView(header, fullWidth(0))
    val diagram = MiniDiagramView(this, type, checked)
    card.addView(diagram, fixedHeight(this, 84, topMargin = 10))
    return card
}

/** 纯 Canvas 绘制的灰白骨架微缩示意图，零图片资源开销 */
private class MiniDiagramView(
    context: Context,
    private val type: MiniDiagramType,
    private val active: Boolean,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            typeface = WanwenTheme.typeface(context, 500)
        }
    private val rect = RectF()

    private fun dp(v: Float) = v * density

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 外层极浅灰底板
        fillPaint.color = 0xFFF2F4F7.toInt()
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, dp(12f), dp(12f), fillPaint)

        when (type) {
            MiniDiagramType.FUZZY -> drawFuzzy(canvas, w, h)
            MiniDiagramType.CORRECTION -> drawCorrection(canvas, w, h)
            MiniDiagramType.MIXED_INPUT -> drawMixedInput(canvas, w, h)
            MiniDiagramType.DOUBLE_SPACE -> drawDoubleSpace(canvas, w, h)
        }
    }

    /** 模糊音：左右双胶囊 z c s = zh ch sh */
    private fun drawFuzzy(c: Canvas, w: Float, h: Float) {
        val pad = dp(12f)
        val midGap = dp(26f)
        val boxW = (w - pad * 2f - midGap) / 2f
        val boxH = h - dp(24f)
        val top = (h - boxH) / 2f

        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(pad, top, pad + boxW, top + boxH)
        c.drawRoundRect(rect, dp(10f), dp(10f), fillPaint)

        val rightLeft = pad + boxW + midGap
        rect.set(rightLeft, top, rightLeft + boxW, top + boxH)
        c.drawRoundRect(rect, dp(10f), dp(10f), fillPaint)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(15f)
        textPaint.color = WanwenTheme.inkSecondary
        val baseline = h / 2f + dp(5.5f)
        c.drawText("z   c   s", pad + boxW / 2f, baseline, textPaint)
        c.drawText("zh  ch  sh", rightLeft + boxW / 2f, baseline, textPaint)

        textPaint.color = if (active) WanwenTheme.accent else WanwenTheme.inkTertiary
        c.drawText("=", w / 2f, baseline, textPaint)
    }

    /** 智能拼写纠错：输入框展示误按自动纠偏 nihso → 你好 */
    private fun drawCorrection(c: Canvas, w: Float, h: Float) {
        drawInputAndKeys(c, w, h, highlightKeyCol = 4)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(13.5f)
        val y = dp(26.5f)
        textPaint.color = WanwenTheme.inkTertiary
        c.drawText("nihso", dp(20f), y, textPaint)
        textPaint.color = if (active) WanwenTheme.accent else WanwenTheme.inkTertiary
        c.drawText("→", dp(64f), y, textPaint)
        textPaint.color = WanwenTheme.ink
        c.drawText("你好", dp(82f), y, textPaint)
    }

    /** 中英混输：中文输入态直接敲英文 hello 出英文候选 Hello（不做自动插空格） */
    private fun drawMixedInput(c: Canvas, w: Float, h: Float) {
        drawInputAndKeys(c, w, h, highlightKeyCol = -1)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(13.5f)
        val y = dp(26.5f)
        textPaint.color = WanwenTheme.ink
        c.drawText("hello", dp(20f), y, textPaint)
        textPaint.color = if (active) WanwenTheme.accent else WanwenTheme.inkTertiary
        c.drawText("→", dp(62f), y, textPaint)
        textPaint.color = WanwenTheme.ink
        c.drawText("Hello", dp(80f), y, textPaint)
    }

    /** 英文双击空格输入句号：输入框显示英文句点 ". " + 底部空格键品牌绿描边 */
    private fun drawDoubleSpace(c: Canvas, w: Float, h: Float) {
        val padX = dp(12f)
        // 输入框
        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(padX, dp(10f), w - padX, dp(34f))
        c.drawRoundRect(rect, dp(7f), dp(7f), fillPaint)

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(15f)
        textPaint.color = WanwenTheme.ink
        c.drawText(". ", dp(20f), dp(27f), textPaint)

        // 底行骨架键帽 + 高亮空格键
        val rowTop = dp(44f)
        val rowBot = h - dp(10f)
        val gap = dp(5f)
        val sideW = dp(38f)
        val smallW = dp(26f)
        fillPaint.color = 0xFFE5E8EE.toInt()
        rect.set(padX, rowTop, padX + sideW, rowBot)
        c.drawRoundRect(rect, dp(6f), dp(6f), fillPaint)
        rect.set(w - padX - sideW, rowTop, w - padX, rowBot)
        c.drawRoundRect(rect, dp(6f), dp(6f), fillPaint)

        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(padX + sideW + gap, rowTop, padX + sideW + gap + smallW, rowBot)
        c.drawRoundRect(rect, dp(6f), dp(6f), fillPaint)
        rect.set(w - padX - sideW - gap - smallW, rowTop, w - padX - sideW - gap, rowBot)
        c.drawRoundRect(rect, dp(6f), dp(6f), fillPaint)

        // 空格键
        val spLeft = padX + sideW + gap * 2f + smallW
        val spRight = w - padX - sideW - gap * 2f - smallW
        rect.set(spLeft, rowTop, spRight, rowBot)
        fillPaint.color = 0xFFFFFFFF.toInt()
        c.drawRoundRect(rect, dp(6f), dp(6f), fillPaint)
        strokePaint.strokeWidth = dp(1.5f)
        strokePaint.color = if (active) WanwenTheme.accent else 0xFFD0D5DD.toInt()
        c.drawRoundRect(rect, dp(6f), dp(6f), strokePaint)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(11.5f)
        textPaint.color = if (active) WanwenTheme.accentText else WanwenTheme.inkSecondary
        c.drawText("×2 空格", (spLeft + spRight) / 2f, (rowTop + rowBot) / 2f + dp(4f), textPaint)
    }

    private fun drawInputAndKeys(c: Canvas, w: Float, h: Float, highlightKeyCol: Int) {
        val padX = dp(12f)
        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(padX, dp(10f), w - padX, dp(34f))
        c.drawRoundRect(rect, dp(7f), dp(7f), fillPaint)

        val cols = 9
        val gap = dp(4f)
        val keyW = (w - padX * 2f - gap * (cols - 1)) / cols
        val rowTop = dp(44f)
        val rowBot = h - dp(10f)
        for (i in 0 until cols) {
            val l = padX + i * (keyW + gap)
            rect.set(l, rowTop, l + keyW, rowBot)
            fillPaint.color = if (i == highlightKeyCol && active) WanwenTheme.accentSoft else 0xFFFFFFFF.toInt()
            c.drawRoundRect(rect, dp(5f), dp(5f), fillPaint)
            if (i == highlightKeyCol && active) {
                strokePaint.strokeWidth = dp(1.2f)
                strokePaint.color = WanwenTheme.accent
                c.drawRoundRect(rect, dp(5f), dp(5f), strokePaint)
            }
        }
    }
}

/**
 * 微信输入法风横向图文单选卡组（适用于 2–3 项可视化选项，如深色模式 / 单手模式）：
 * 选中项使用 1.5dp 品牌绿描边 + 底部绿色勾选圆圈，一点即切。
 */
fun Context.visualRadioCard(
    title: String,
    options: List<Pair<String, View>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
): SquircleCard {
    val card = SquircleCard(this, paddingDp = 16)
    card.addView(text(title, WanwenTheme.rowTitle, WanwenTheme.ink), fullWidth(0))
    val rowBox =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
    options.forEachIndexed { idx, (label, preview) ->
        val selected = idx == selectedIndex
        val item =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                setOnClickListener { onSelect(idx) }
            }
        val frame =
            android.widget.FrameLayout(this).apply {
                background =
                    if (selected) {
                        shape(this@visualRadioCard, 0xFFF2F4F7.toInt(), 12f, 1.5f, WanwenTheme.accent)
                    } else {
                        shape(this@visualRadioCard, 0xFFF2F4F7.toInt(), 12f)
                    }
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(
                    preview,
                    android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(54),
                    ),
                )
            }
        item.addView(frame, fullWidth(0))
        val foot =
            row().apply {
                gravity = Gravity.CENTER
                val dot =
                    android.widget.FrameLayout(this@visualRadioCard).apply {
                        background =
                            if (selected) {
                                shape(this@visualRadioCard, WanwenTheme.accent, 999f)
                            } else {
                                shape(this@visualRadioCard, WanwenTheme.card, 999f, 1.2f, 0xFFD0D5DD.toInt())
                            }
                        if (selected) {
                            addView(
                                iconView(this@visualRadioCard, WanwenIcon.CHECK, 10, 0xFFFFFFFF.toInt()),
                                android.widget.FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER),
                            )
                        }
                    }
                addView(
                    dot,
                    LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(5)
                    },
                )
                addView(
                    text(
                        label,
                        WanwenTheme.caption,
                        if (selected) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                    ),
                )
            }
        item.addView(foot, fullWidth(dp(8)))
        rowBox.addView(
            item,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(10)
            },
        )
    }
    card.addView(rowBox, fullWidth(dp(12)))
    return card
}
