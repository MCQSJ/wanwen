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
    CONTEXT_RERANK,
    PREDICTION,
    MIXED_INPUT,
    ENGLISH_SUGGEST,
    ENGLISH_AUTO_CAP,
    DOUBLE_SPACE,
    TRADITIONAL,
    EMOJI_SUGGEST,
}

/** 微缩预览卡底部的从属子开关（如「落点联合纠错」挂在「智能拼写纠错」内） */
data class MiniSubSwitch(
    val title: String,
    val subtitle: String?,
    val checked: Boolean,
    val enabled: Boolean,
    val onChange: (Boolean) -> Unit,
)

/**
 * 微信输入法风微缩示意图开关卡：
 * 纯白 22dp 卡片、无彩色徽章干扰，顶部「标题 + 可选绿色设置胶囊 + 开关」，
 * 下方 72dp 灰白抽象键盘/输入框示意图，可选从属子开关同卡收拢，一眼看懂层级与效果。
 */
fun Context.miniDiagramSwitchCard(
    title: String,
    type: MiniDiagramType,
    checked: Boolean,
    enabled: Boolean = true,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    subtitle: String? = null,
    subSwitches: List<MiniSubSwitch> = emptyList(),
    onChange: (Boolean) -> Unit,
): SquircleCard {
    val card = SquircleCard(this, paddingDp = 16)
    val titleCol =
        column().apply {
            addView(text(title, WanwenTheme.rowTitle, WanwenTheme.ink), fullWidth(0))
            if (!subtitle.isNullOrBlank()) {
                addView(text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(dp(2)))
            }
        }
    val header =
        row().apply {
            addView(
                titleCol,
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
    card.addView(diagram, fixedHeight(this, 72, topMargin = 10))
    subSwitches.forEach { sub ->
        val divider =
            View(this).apply {
                setBackgroundColor(WanwenTheme.line)
            }
        card.addView(divider, fixedHeight(this, 1, topMargin = 12))
        val subRow =
            row().apply {
                val subText =
                    column().apply {
                        addView(
                            text(
                                sub.title,
                                WanwenTheme.body,
                                if (sub.enabled) WanwenTheme.ink else WanwenTheme.inkTertiary,
                            ),
                            fullWidth(0),
                        )
                        if (!sub.subtitle.isNullOrBlank()) {
                            addView(
                                text(
                                    sub.subtitle,
                                    WanwenTheme.caption,
                                    if (sub.enabled) WanwenTheme.inkSecondary else WanwenTheme.inkTertiary,
                                ),
                                fullWidth(dp(2)),
                            )
                        }
                    }
                addView(
                    subText,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(12)
                    },
                )
                val sw =
                    WanwenSwitch(this@miniDiagramSwitchCard).apply {
                        isChecked = sub.checked
                        isEnabledControl = sub.enabled
                        onCheckedChange = sub.onChange
                    }
                addView(
                    sw,
                    LinearLayout.LayoutParams(dp(WanwenTheme.W_SWITCH), dp(WanwenTheme.H_HIT)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
            }
        card.addView(subRow, fullWidth(dp(10)))
    }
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
    private val fm = Paint.FontMetrics()
    private val rect = RectF()

    private fun dp(v: Float) = v * density

    private fun centeredBaseline(cy: Float): Float {
        textPaint.getFontMetrics(fm)
        return cy - (fm.ascent + fm.descent) / 2f
    }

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
            MiniDiagramType.FUZZY -> drawSplitEquals(canvas, w, h, "z   c   s", "zh  ch  sh", "=")
            MiniDiagramType.CORRECTION -> drawCorrection(canvas, w, h)
            MiniDiagramType.CONTEXT_RERANK -> drawCandidateRow(canvas, w, h, "明天去", listOf("公园", "公司", "公开"), 0)
            MiniDiagramType.PREDICTION -> drawCandidateRow(canvas, w, h, "你好 →", listOf("呀", "世界", "吗"), 0)
            MiniDiagramType.MIXED_INPUT -> drawMixedInput(canvas, w, h)
            MiniDiagramType.ENGLISH_SUGGEST -> drawCandidateRow(canvas, w, h, "welc", listOf("welcome", "Welcome"), 0)
            MiniDiagramType.ENGLISH_AUTO_CAP -> drawEnglishAutoCap(canvas, w, h)
            MiniDiagramType.DOUBLE_SPACE -> drawDoubleSpace(canvas, w, h)
            MiniDiagramType.TRADITIONAL -> drawSplitEquals(canvas, w, h, "简体", "繁體", "→")
            MiniDiagramType.EMOJI_SUGGEST -> drawCandidateRow(canvas, w, h, "开心", listOf("开心", "😄", "😊"), 1)
        }
    }

    /** 双白盒对比预览（模糊拼音 z/c/s = zh/ch/sh、简繁转换 简体 → 繁體） */
    private fun drawSplitEquals(c: Canvas, w: Float, h: Float, left: String, right: String, op: String) {
        val pad = dp(12f)
        val midGap = dp(26f)
        val boxW = (w - pad * 2f - midGap) / 2f
        val boxH = h - dp(20f)
        val top = (h - boxH) / 2f

        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(pad, top, pad + boxW, top + boxH)
        c.drawRoundRect(rect, dp(10f), dp(10f), fillPaint)

        val rightLeft = pad + boxW + midGap
        rect.set(rightLeft, top, rightLeft + boxW, top + boxH)
        c.drawRoundRect(rect, dp(10f), dp(10f), fillPaint)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(14.5f)
        textPaint.color = WanwenTheme.inkSecondary
        val baseline = centeredBaseline(h / 2f)
        c.drawText(left, pad + boxW / 2f, baseline, textPaint)
        textPaint.color = if (active) WanwenTheme.ink else WanwenTheme.inkSecondary
        c.drawText(right, rightLeft + boxW / 2f, baseline, textPaint)

        textPaint.color = if (active) WanwenTheme.accent else WanwenTheme.inkTertiary
        c.drawText(op, w / 2f, baseline, textPaint)
    }

    /** 候选胶囊行预览（上下文候选优化 / 联想预测 / 英文联想补全 / 候选表情） */
    private fun drawCandidateRow(
        c: Canvas,
        w: Float,
        h: Float,
        prompt: String,
        pills: List<String>,
        highlightIdx: Int,
    ) {
        val padX = dp(12f)
        // 上排提示栏
        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(padX, dp(9f), w - padX, dp(31f))
        c.drawRoundRect(rect, dp(7f), dp(7f), fillPaint)

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(12.5f)
        textPaint.color = WanwenTheme.inkSecondary
        c.drawText(prompt, dp(20f), centeredBaseline(dp(20f)), textPaint)

        // 下排候选胶囊
        val rowTop = dp(39f)
        val rowBot = h - dp(9f)
        val rowCy = (rowTop + rowBot) / 2f
        val gap = dp(6f)
        var x = padX
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(12.5f)
        pills.forEachIndexed { idx, label ->
            val pillW = (textPaint.measureText(label) + dp(20f)).coerceAtLeast(dp(44f))
            if (x + pillW > w - padX) return@forEachIndexed
            val isHi = idx == highlightIdx && active
            rect.set(x, rowTop, x + pillW, rowBot)
            fillPaint.color = if (isHi) WanwenTheme.accentSoft else 0xFFFFFFFF.toInt()
            c.drawRoundRect(rect, dp(12f), dp(12f), fillPaint)
            if (isHi) {
                strokePaint.strokeWidth = dp(1.1f)
                strokePaint.color = WanwenTheme.accent
                c.drawRoundRect(rect, dp(12f), dp(12f), strokePaint)
            }
            textPaint.color = if (isHi) WanwenTheme.accentText else WanwenTheme.ink
            c.drawText(label, rect.centerX(), centeredBaseline(rowCy), textPaint)
            x += pillW + gap
        }
    }

    /** 智能拼写纠错：输入框展示误按自动纠偏 nihso → 你好 */
    private fun drawCorrection(c: Canvas, w: Float, h: Float) {
        drawInputAndKeys(c, w, h, highlightKeyCol = 4)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(13f)
        val y = centeredBaseline(dp(20f))
        textPaint.color = WanwenTheme.inkTertiary
        c.drawText("nihso", dp(20f), y, textPaint)
        textPaint.color = if (active) WanwenTheme.accent else WanwenTheme.inkTertiary
        c.drawText("→", dp(64f), y, textPaint)
        textPaint.color = WanwenTheme.ink
        c.drawText("你好", dp(82f), y, textPaint)
    }

    /** 中英混输：中文输入态直接敲英文 hello 出英文候选 Hello */
    private fun drawMixedInput(c: Canvas, w: Float, h: Float) {
        drawInputAndKeys(c, w, h, highlightKeyCol = -1)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(13f)
        val y = centeredBaseline(dp(20f))
        textPaint.color = WanwenTheme.ink
        c.drawText("hello", dp(20f), y, textPaint)
        textPaint.color = if (active) WanwenTheme.accent else WanwenTheme.inkTertiary
        c.drawText("→", dp(62f), y, textPaint)
        textPaint.color = WanwenTheme.ink
        c.drawText("Hello", dp(80f), y, textPaint)
    }

    /** 英文句首自动大写：上排 ". Hello"（H 强调色），下排 Shift 键品牌绿高亮 */
    private fun drawEnglishAutoCap(c: Canvas, w: Float, h: Float) {
        val padX = dp(12f)
        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(padX, dp(9f), w - padX, dp(31f))
        c.drawRoundRect(rect, dp(7f), dp(7f), fillPaint)

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(13f)
        val y = centeredBaseline(dp(20f))
        val prefix = ". "
        textPaint.color = WanwenTheme.inkTertiary
        c.drawText(prefix, dp(20f), y, textPaint)
        val px = dp(20f) + textPaint.measureText(prefix)
        textPaint.color = if (active) WanwenTheme.accentText else WanwenTheme.ink
        c.drawText("H", px, y, textPaint)
        val hx = px + textPaint.measureText("H")
        textPaint.color = WanwenTheme.ink
        c.drawText("ello", hx, y, textPaint)

        val rowTop = dp(39f)
        val rowBot = h - dp(9f)
        val gap = dp(4f)
        val shiftW = dp(38f)
        val backW = dp(38f)
        // 高亮 Shift 键
        rect.set(padX, rowTop, padX + shiftW, rowBot)
        fillPaint.color = if (active) WanwenTheme.accentSoft else 0xFFE5E8EE.toInt()
        c.drawRoundRect(rect, dp(5f), dp(5f), fillPaint)
        if (active) {
            strokePaint.strokeWidth = dp(1.2f)
            strokePaint.color = WanwenTheme.accent
            c.drawRoundRect(rect, dp(5f), dp(5f), strokePaint)
        }
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(13f)
        textPaint.color = if (active) WanwenTheme.accentText else WanwenTheme.inkSecondary
        c.drawText("⇧", rect.centerX(), centeredBaseline((rowTop + rowBot) / 2f), textPaint)

        // 中间 7 枚字母骨架
        val midLeft = padX + shiftW + gap
        val midRight = w - padX - backW - gap
        val cols = 7
        val keyW = ((midRight - midLeft) - gap * (cols - 1)) / cols
        fillPaint.color = 0xFFFFFFFF.toInt()
        for (i in 0 until cols) {
            val l = midLeft + i * (keyW + gap)
            rect.set(l, rowTop, l + keyW, rowBot)
            c.drawRoundRect(rect, dp(5f), dp(5f), fillPaint)
        }

        // 退格键骨架
        fillPaint.color = 0xFFE5E8EE.toInt()
        rect.set(w - padX - backW, rowTop, w - padX, rowBot)
        c.drawRoundRect(rect, dp(5f), dp(5f), fillPaint)
    }

    /** 英文双击空格输入句号：输入框显示英文句点 ". " + 底部空格键品牌绿描边 */
    private fun drawDoubleSpace(c: Canvas, w: Float, h: Float) {
        val padX = dp(12f)
        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(padX, dp(9f), w - padX, dp(31f))
        c.drawRoundRect(rect, dp(7f), dp(7f), fillPaint)

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(14f)
        textPaint.color = WanwenTheme.ink
        c.drawText(". ", dp(20f), centeredBaseline(dp(20f)), textPaint)

        val rowTop = dp(39f)
        val rowBot = h - dp(9f)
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

        val spLeft = padX + sideW + gap * 2f + smallW
        val spRight = w - padX - sideW - gap * 2f - smallW
        rect.set(spLeft, rowTop, spRight, rowBot)
        fillPaint.color = if (active) WanwenTheme.accentSoft else 0xFFFFFFFF.toInt()
        c.drawRoundRect(rect, dp(6f), dp(6f), fillPaint)
        strokePaint.strokeWidth = dp(1.3f)
        strokePaint.color = if (active) WanwenTheme.accent else 0xFFD0D5DD.toInt()
        c.drawRoundRect(rect, dp(6f), dp(6f), strokePaint)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(11.5f)
        textPaint.color = if (active) WanwenTheme.accentText else WanwenTheme.inkSecondary
        c.drawText("×2 空格", (spLeft + spRight) / 2f, centeredBaseline((rowTop + rowBot) / 2f), textPaint)
    }

    private fun drawInputAndKeys(c: Canvas, w: Float, h: Float, highlightKeyCol: Int) {
        val padX = dp(12f)
        fillPaint.color = 0xFFFFFFFF.toInt()
        rect.set(padX, dp(9f), w - padX, dp(31f))
        c.drawRoundRect(rect, dp(7f), dp(7f), fillPaint)

        val cols = 9
        val gap = dp(4f)
        val keyW = (w - padX * 2f - gap * (cols - 1)) / cols
        val rowTop = dp(39f)
        val rowBot = h - dp(9f)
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
                        shape(this@visualRadioCard, WanwenTheme.diagramStage, 12f, 1.5f, WanwenTheme.accent)
                    } else {
                        shape(this@visualRadioCard, WanwenTheme.diagramStage, 12f)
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
                                shape(this@visualRadioCard, WanwenTheme.card, 999f, 1.2f, WanwenTheme.diagramOutline)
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
