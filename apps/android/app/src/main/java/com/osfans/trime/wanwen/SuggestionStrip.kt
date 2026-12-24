/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View

/**
 * 候选槽里的「剪贴板 / 撤销」条。
 *
 * 它和候选栏同高、同槽，但**不塞进 CandidateBar 内部**：候选栏的滑动、翻页、展开
 * 各自有状态，把一个会自己计时的条塞进去会把「手指在候选上滑」和「点粘贴」混在一起。
 * 这里做成 SlotBar 的第三个视图，优先级：
 *
 * ```
 * 系统内联凭据 > 撤销 > 剪贴板 > 候选 / 工具栏
 * ```
 *
 * 剪贴板条只显示一次（服务层用哈希记已提示），8 秒或任意按键后消失；粘贴后切成
 * 「已粘贴 N 字 · 撤销」，撤销窗口 4 秒。所有计时由服务层控制，这个 View 只负责画和点。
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
    private var downTarget: PressTarget = PressTarget.NONE
    private var pressed: PressTarget = PressTarget.NONE

    private enum class PressTarget { NONE, ACTION, DISMISS }

    private val density = resources.displayMetrics.density
    private val spUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)

    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ImeTheme.ink
            textSize = sp(15f)
            isAntiAlias = true
        }
    private val actionPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ImeTheme.accentText
            textSize = sp(13f)
            textAlign = Paint.Align.CENTER
        }
    private val actionBg =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ImeTheme.accentSoft
            style = Paint.Style.FILL
        }
    private val dismissPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ImeTheme.inkTertiary
            style = Paint.Style.STROKE
            strokeWidth = dp(1.8f)
            strokeCap = Paint.Cap.ROUND
        }

    private val actionRect = RectF()
    private val dismissRect = RectF()
    private val iconRect = RectF()

    init {
        // 剪贴板条是压在键盘上的实体面，不是玻璃：旧版 68% 白会透出下面的键帽，
        // Android 又没有真正的 backdrop blur，视觉上只剩「半透明」。
        // 剪贴板条不要用纯白：它只是槽里的一条提示，白底会在暖灰键区上切出一条突兀的白带。
        // 用 sunken 的浅灰面，和候选 / 工具栏区分但不抢眼。
        setBackgroundColor(ImeTheme.sunken)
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
        val clean = preview.ifBlank { text.take(12) }
        message = if (label == "验证码") "验证码 · $clean" else clean
        updateDisplayLabel()
        contentDescription = "剪贴板：$message，可粘贴"
        visibility = VISIBLE
        requestLayout()
        invalidate()
    }

    fun showUndo(charCount: Int) {
        mode = Mode.UNDO
        message = "已粘贴 $charCount 字"
        updateDisplayLabel()
        contentDescription = "$message，可撤销"
        visibility = VISIBLE
        requestLayout()
        invalidate()
    }

    fun hide() {
        if (mode == Mode.NONE) return
        mode = Mode.NONE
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
        val pad = dp(16f)
        val actionW = dp(64f)
        val actionH = dp(32f)
        val close = dp(40f)
        val right = w - pad
        actionRect.set(right - close - dp(8f) - actionW, (h - actionH) / 2f, right - close - dp(8f), (h + actionH) / 2f)
        dismissRect.set(right - close, (h - close) / 2f, right, (h + close) / 2f)
        iconRect.set(pad, (h - dp(16f)) / 2f, pad + dp(16f), (h + dp(16f)) / 2f)
        updateDisplayLabel()
    }

    private fun updateDisplayLabel() {
        if (message.isEmpty() || width <= 0) {
            displayLabel = message
            return
        }
        val textLeft = iconRect.right + dp(12f)
        val textRight = if (mode == Mode.CLIPBOARD) actionRect.left - dp(8f) else actionRect.left - dp(12f)
        val available = (textRight - textLeft).coerceAtLeast(1f)
        displayLabel = ellipsize(message, available)
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == Mode.NONE) return
        val h = height.toFloat()

        // 左侧图标：剪贴板 / 撤销都用同一个 16dp 轮廓，避免再引入一套图标语言
        drawClipboardIcon(canvas)

        val textLeft = iconRect.right + dp(12f)
        textPaint.color = ImeTheme.ink
        canvas.drawText(displayLabel, textLeft, h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)

        // 右侧主行动
        actionBg.alpha = if (pressed == PressTarget.ACTION) 180 else 255
        canvas.drawRoundRect(actionRect, actionRect.height() / 2f, actionRect.height() / 2f, actionBg)
        canvas.drawText(
            if (mode == Mode.CLIPBOARD) "粘贴" else "撤销",
            actionRect.centerX(),
            actionRect.centerY() - (actionPaint.descent() + actionPaint.ascent()) / 2f,
            actionPaint,
        )

        if (mode == Mode.CLIPBOARD) {
            val cx = dismissRect.centerX()
            val cy = dismissRect.centerY()
            val r = dp(5f)
            dismissPaint.alpha = if (pressed == PressTarget.DISMISS) 140 else 255
            canvas.drawLine(cx - r, cy - r, cx + r, cy + r, dismissPaint)
            canvas.drawLine(cx + r, cy - r, cx - r, cy + r, dismissPaint)
        }
    }

    private fun drawClipboardIcon(canvas: Canvas) {
        // 用全 App 同一套 Lucide 线性图标；旧版手绘的「方身 + 短夹子」比例偏长，
        // 在 16dp 上看起来像一条竖着的纸条。这里让图标自己按 24×24 视框缩放。
        GlyphArt.draw(canvas, Glyph.CLIPBOARD, iconRect, ImeTheme.inkTertiary)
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
            actionRect.contains(x, y) -> PressTarget.ACTION
            mode == Mode.CLIPBOARD && dismissRect.contains(x, y) -> PressTarget.DISMISS
            else -> PressTarget.NONE
        }
}
