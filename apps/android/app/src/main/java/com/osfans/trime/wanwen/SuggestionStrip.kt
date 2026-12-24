/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import com.osfans.trime.wanwen.ui2.GlassSurfaceDrawable
import com.osfans.trime.wanwen.ui2.WanwenTheme

/**
 * 候选槽里的「剪贴板 / 撤销」悬浮玻璃胶囊条。
 *
 * 与工具栏、候选栏、系统内联凭据同住 [SlotBar] 58dp 固定槽，优先级由 [SlotPolicy] 仲裁：
 * `覆盖层隐藏 > 候选 / 编译 > 撤销条 > 系统凭据填充 (INLINE) > 剪贴板提示 > 空闲联想 > 工具栏`。
 *
 * 剪贴板条仅弹一次（粘贴、点叉、8 秒超时、开始打字、收起键盘任一发生即标为已读并收起）；
 * 粘贴后切为「已粘贴 N 字 · 撤销」，撤销窗口 4 秒。所有计时与状态由服务层控制。
 */
class SuggestionStrip(
    context: Context,
) : View(context) {
    enum class Mode { NONE, CLIPBOARD, UNDO }

    var onPaste: (() -> Unit)? = null
    var onDismiss: (() -> Unit)? = null
    var onUndo: (() -> Unit)? = null

    private var mode = Mode.NONE
    private var message = ""
    private var displayLabel = ""
    private var actionText = "粘贴"
    private var isCode = false
    private var downTarget: PressTarget = PressTarget.NONE
    private var pressed: PressTarget = PressTarget.NONE
    private var glass: GlassSurfaceDrawable? = null
    private var glassDark: Boolean? = null

    private enum class PressTarget { NONE, ACTION, DISMISS }

    private val density = resources.displayMetrics.density
    private val spUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)

    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ImeTheme.ink
            textSize = sp(14f)
            typeface = WanwenTheme.typeface(context, 400)
        }
    private val actionPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = sp(12.5f)
            textAlign = Paint.Align.CENTER
            typeface = WanwenTheme.typeface(context, 600)
        }
    private val actionBg =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val dismissPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ImeTheme.inkTertiary
            style = Paint.Style.STROKE
            strokeWidth = dp(1.7f)
            strokeCap = Paint.Cap.ROUND
        }

    private val cardRect = RectF()
    private val actionRect = RectF()
    private val dismissRect = RectF()
    private val iconRect = RectF()

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        visibility = GONE
    }

    private fun dp(value: Float) = value * density

    private fun sp(value: Float) = value * spUnit

    fun showClipboard(
        text: String,
        preview: String,
        label: String = "粘贴",
    ) {
        mode = Mode.CLIPBOARD
        isCode = label == "验证码"
        actionText = if (label == "撤回删除") "撤回" else "粘贴"
        val clean = preview.ifBlank { text.take(12) }
        message = if (isCode) "验证码 · $clean" else clean
        layoutRects()
        updateDisplayLabel()
        contentDescription =
            if (label == "撤回删除") {
                "已删除：$message，可撤回"
            } else {
                "剪贴板：$message，可粘贴"
            }
        visibility = VISIBLE
        requestLayout()
        invalidate()
    }

    fun showUndo(charCount: Int) {
        mode = Mode.UNDO
        isCode = false
        actionText = "撤销"
        message = "已粘贴 $charCount 字"
        layoutRects()
        updateDisplayLabel()
        contentDescription = "$message，可撤销"
        visibility = VISIBLE
        requestLayout()
        invalidate()
    }

    fun hide() {
        if (mode == Mode.NONE) return
        mode = Mode.NONE
        isCode = false
        actionText = "粘贴"
        message = ""
        displayLabel = ""
        downTarget = PressTarget.NONE
        pressed = PressTarget.NONE
        visibility = GONE
        invalidate()
    }

    val isActive: Boolean get() = mode != Mode.NONE

    /** 当前模式（服务层据此决定撤销窗口 / 剪贴板窗口） */
    val currentMode: Mode get() = mode

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (WanwenSpec.CANDIDATE_BAR_HEIGHT_DP * density).toInt()
        setMeasuredDimension(width, height)
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutRects()
        updateDisplayLabel()
    }

    private fun layoutRects() {
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        cardRect.set(dp(12f), dp(6f), w - dp(12f), h - dp(6f))
        val cy = cardRect.centerY()
        val right = cardRect.right - dp(8f)
        val actionW = dp(58f)
        val actionH = dp(30f)
        val close = dp(32f)
        if (mode == Mode.CLIPBOARD) {
            dismissRect.set(right - close, cy - close / 2f, right, cy + close / 2f)
            actionRect.set(dismissRect.left - dp(4f) - actionW, cy - actionH / 2f, dismissRect.left - dp(4f), cy + actionH / 2f)
        } else {
            dismissRect.setEmpty()
            actionRect.set(right - dp(2f) - actionW, cy - actionH / 2f, right - dp(2f), cy + actionH / 2f)
        }
        iconRect.set(cardRect.left + dp(12f), cy - dp(8f), cardRect.left + dp(28f), cy + dp(8f))
    }

    private fun updateDisplayLabel() {
        if (message.isEmpty() || width <= 0) {
            displayLabel = message
            return
        }
        val textLeft = iconRect.right + dp(8f)
        val textRight = actionRect.left - dp(10f)
        val available = (textRight - textLeft).coerceAtLeast(1f)
        displayLabel = ellipsize(message, available)
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == Mode.NONE) return
        val dark = ImeTheme.isDark
        if (glass == null || glassDark != dark) {
            glassDark = dark
            glass = GlassSurfaceDrawable(context, dp(16f), dark = dark)
        }
        glass?.let {
            it.setBounds(
                cardRect.left.toInt(),
                cardRect.top.toInt(),
                cardRect.right.toInt(),
                cardRect.bottom.toInt(),
            )
            it.draw(canvas)
        }

        // 左侧图标：验证码高亮品牌翠绿，普通内容与撤销使用次级色
        GlyphArt.draw(canvas, Glyph.CLIPBOARD, iconRect, if (isCode) ImeTheme.accentText else ImeTheme.inkSecondary)

        val textLeft = iconRect.right + dp(8f)
        textPaint.color = ImeTheme.ink
        canvas.drawText(displayLabel, textLeft, cardRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)

        // 右侧动作胶囊：「粘贴」使用主题强调色实心胶囊，「撤销 / 撤回」使用柔绿底绿字
        val primarySolid = mode == Mode.CLIPBOARD && actionText == "粘贴"
        actionBg.color = if (primarySolid) ImeTheme.accent else ImeTheme.accentSoft
        actionBg.alpha = if (pressed == PressTarget.ACTION) 185 else 255
        canvas.drawRoundRect(actionRect, actionRect.height() / 2f, actionRect.height() / 2f, actionBg)
        actionPaint.color = if (primarySolid) ImeTheme.onAccent else ImeTheme.accentText
        canvas.drawText(
            actionText,
            actionRect.centerX(),
            actionRect.centerY() - (actionPaint.descent() + actionPaint.ascent()) / 2f,
            actionPaint,
        )

        if (mode == Mode.CLIPBOARD) {
            val cx = dismissRect.centerX()
            val cy = dismissRect.centerY()
            val r = dp(4.5f)
            dismissPaint.color = ImeTheme.inkTertiary
            dismissPaint.alpha = if (pressed == PressTarget.DISMISS) 140 else 255
            canvas.drawLine(cx - r, cy - r, cx + r, cy + r, dismissPaint)
            canvas.drawLine(cx + r, cy - r, cx - r, cy + r, dismissPaint)
        }
    }

    private fun ellipsize(
        text: String,
        maxWidth: Float,
    ): String {
        if (textPaint.measureText(text) <= maxWidth) return text
        val ellipsisWidth = textPaint.measureText("…")
        val budget = (maxWidth - ellipsisWidth).coerceAtLeast(0f)
        var count = textPaint.breakText(text, true, budget, null)
        // 避开 UTF-16 低代理码元，避免截断 emoji
        if (count > 0 && count < text.length && Character.isLowSurrogate(text[count])) {
            count--
        }
        return if (count <= 0) "…" else text.substring(0, count) + "…"
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (mode == Mode.NONE) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTarget = targetOf(event.x, event.y)
                pressed = downTarget
                if (downTarget != PressTarget.NONE) {
                    isPressed = true
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (downTarget == PressTarget.NONE) return true
                val next = if (targetOf(event.x, event.y) == downTarget) downTarget else PressTarget.NONE
                if (next != pressed) {
                    pressed = next
                    invalidate()
                }
            }

            MotionEvent.ACTION_UP -> {
                val target = targetOf(event.x, event.y)
                val fired = downTarget != PressTarget.NONE && target == downTarget
                val toRun = if (fired) downTarget else PressTarget.NONE
                downTarget = PressTarget.NONE
                pressed = PressTarget.NONE
                isPressed = false
                invalidate()
                when (toRun) {
                    PressTarget.ACTION -> if (mode == Mode.CLIPBOARD) onPaste?.invoke() else onUndo?.invoke()
                    PressTarget.DISMISS -> onDismiss?.invoke()
                    PressTarget.NONE -> Unit
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                downTarget = PressTarget.NONE
                pressed = PressTarget.NONE
                isPressed = false
                invalidate()
                return true
            }
        }
        return true
    }

    private fun targetOf(
        x: Float,
        y: Float,
    ): PressTarget =
        when {
            mode == Mode.CLIPBOARD && dismissRect.contains(x, y) -> PressTarget.DISMISS
            actionRect.contains(x, y) -> PressTarget.ACTION
            mode == Mode.CLIPBOARD && cardRect.contains(x, y) && x < dismissRect.left -> PressTarget.ACTION
            else -> PressTarget.NONE
        }
}
