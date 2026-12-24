/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.osfans.trime.wanwen.ui2.WanwenTheme

/** 顶栏右侧五个核心动作（顺序：键盘选择 · 编辑 · 表情 · 语音 · 收起） */
enum class TopAction(
    val glyph: Glyph,
    val label: String,
) {
    KEYBOARD(Glyph.SYMBOLS, "键盘选择"),
    EDIT(Glyph.EDIT, "编辑"),
    EMOJI(Glyph.EMOJI, "表情"),
    VOICE(Glyph.MIC, "语音"),
    HIDE(Glyph.KEYBOARD_HIDE, "收起"),
}

/**
 * 顶栏：
 * - 常规态：左侧「万」品牌圆标（点它开工具菜单，面板打开时让位给左上返回钮）+ 右侧 5 枚核心动作按钮；
 * - 数字层快捷态（[quickSymbols] 非空且非返回态）：展示高频快捷符号条（`:` `/` `%` `,` `=` `(` `)`）+ 最右「收起」钮，
 *   输入时间/日期/百分比/公式无需跳出数字键盘。
 */
class TopBar(
    context: Context,
) : View(context) {
    /** H1：当前触感档位（服务层在创建 / 设置变化时下发），顶栏点击统一走 HapticEngine TICK */
    var hapticMode: HapticMode = HapticMode.MEDIUM

    /** 点了哪个动作 */
    var onAction: ((TopAction) -> Unit)? = null

    /** 点品牌「万」字打开工具菜单（编辑 / 九宫格 / 剪贴板等低频入口） */
    var onMenu: (() -> Unit)? = null

    /** 点了快捷符号条里的哪一个符号 */
    var onQuickSymbol: ((String) -> Unit)? = null

    /** 非空时（如数字键盘态）在顶栏展示快捷符号条，最右保留「收起」钮 */
    var quickSymbols: List<String> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            pressedIndex = -1
            quickPressedIndex = -1
            invalidate()
        }

    /** 左上返回钮：面板打开时出现 */
    var backVisible: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            backPressed = false
            invalidate()
        }

    var onBack: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val barHeight = dp(WanwenSpec.TOP_BAR_HEIGHT_DP)
    private val buttonSize = dp(WanwenSpec.TOP_BUTTON_SIZE_DP)
    private val iconSize = WanwenSpec.TOP_ICON_DP * density
    private val strokeWidth = WanwenSpec.TOP_ICON_STROKE_DP * density
    private val stepMax = dp(WanwenSpec.TOP_HIT_SIZE_DP).toFloat()
    private val inset = dp(WanwenSpec.TOP_SIDE_INSET_DP)

    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val iconRect = RectF()
    private val pillRect = RectF()
    private val fm = Paint.FontMetrics()

    private val brandPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = WanwenTheme.sp(context, 16f)
            typeface = WanwenTheme.typeface(context, 600)
            color = ImeTheme.accentText
        }

    private val quickPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = WanwenTheme.sp(context, 16f)
            typeface = WanwenTheme.typeface(context, 500)
            color = ImeTheme.ink
        }

    private var pressedIndex = -1
    private var backPressed = false
    private var brandPressed = false
    private val brandLogoDrawable by lazy {
        androidx.core.content.ContextCompat.getDrawable(
            context,
            com.osfans.trime.R.drawable.ic_app_icon_monochrome,
        )?.mutate()
    }
    private var quickPressedIndex = -1

    /** 语音是否可用 */
    var voiceEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val showingQuickStrip: Boolean get() = !backVisible && quickSymbols.isNotEmpty()

    init {
        setBackgroundColor(ImeTheme.keyboardCanvas)
    }

    /** 主题调色板变化后刷新底色、画笔颜色并重绘 */
    fun refreshTheme() {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        brandPaint.color = ImeTheme.accentText
        quickPaint.color = ImeTheme.ink
        invalidate()
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val h =
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                barHeight
            } else {
                MeasureSpec.getSize(heightMeasureSpec)
            }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
    }

    // ---- 落位 ----

    /** 始终为左侧品牌圆标/返回钮预留 52dp，避免 320dp 窄屏下动作图标叠压在「万」标上 */
    private fun step(): Float {
        val count = TopAction.entries.size
        val reserve = 52f * density
        val available = (width - inset - reserve - buttonSize).coerceAtLeast(0f)
        if (count <= 1) return stepMax
        return minOf(stepMax, available / (count - 1)).coerceAtLeast(buttonSize * 0.7f)
    }

    private fun centerX(index: Int): Float {
        val count = TopAction.entries.size
        val s = step()
        val groupRight = width - inset
        val groupLeft = groupRight - (count - 1) * s - buttonSize
        return groupLeft + buttonSize / 2f + index * s
    }

    private fun backCenter(): Pair<Float, Float> = Pair(inset + buttonSize / 2f, height / 2f)

    /** 贴左缘且纵满栏高，保证左上返回钮 / 品牌标 ≥48dp 舒适命中区 */
    private fun leftZoneHit(): RectF {
        val right = (inset + buttonSize + dp(4f)).toFloat()
        return RectF(0f, 0f, right, height.toFloat())
    }

    private fun hitRect(index: Int): RectF {
        val cx = centerX(index)
        val half = step() / 2f
        return RectF((cx - half).coerceAtLeast(0f), 0f, (cx + half).coerceAtMost(width.toFloat()), height.toFloat())
    }

    private fun hideButtonHit(): RectF {
        val right = width.toFloat()
        val left = (width - inset - buttonSize - dp(4f)).coerceAtLeast(0).toFloat()
        return RectF(left, 0f, right, height.toFloat())
    }

    private fun quickSymbolRect(index: Int): RectF {
        val count = quickSymbols.size.coerceAtLeast(1)
        val leftEdge = inset.toFloat()
        val rightEdge = (width - inset - buttonSize - dp(8f)).toFloat().coerceAtLeast(leftEdge + 1f)
        val slotW = (rightEdge - leftEdge) / count
        return RectF(leftEdge + index * slotW, 0f, leftEdge + (index + 1) * slotW, height.toFloat())
    }

    private fun quickSymbolIndexAt(
        x: Float,
        y: Float,
    ): Int {
        if (y < 0f || y > height.toFloat()) return -1
        for (i in quickSymbols.indices) {
            if (quickSymbolRect(i).contains(x, y)) return i
        }
        return -1
    }

    private fun indexAt(
        x: Float,
        y: Float,
    ): Int {
        if (y < 0f || y > height.toFloat()) return -1
        for (index in TopAction.entries.indices) {
            if (hitRect(index).contains(x, y)) return index
        }
        return -1
    }

    // ---- 绘制 ----

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cy = height / 2f

        if (showingQuickStrip) {
            drawQuickStrip(canvas, cy)
            return
        }

        if (backVisible) {
            val (bx, by) = backCenter()
            capPaint.color = if (backPressed) ImeTheme.sunken else ImeTheme.card
            canvas.drawCircle(bx, by, buttonSize / 2f, capPaint)
            iconRect.set(bx - iconSize / 2f, by - iconSize / 2f, bx + iconSize / 2f, by + iconSize / 2f)
            GlyphArt.draw(
                canvas,
                Glyph.CHEVRON_LEFT,
                iconRect,
                if (backPressed) ImeTheme.accentText else ImeTheme.inkSecondary,
                strokeWidth,
                strokePaint,
                capPaint,
            )
        } else {
            val brandCx = inset + buttonSize / 2f
            val brandR = dp(16f).toFloat()
            capPaint.color = if (brandPressed) ImeTheme.accent else ImeTheme.accentSoft
            canvas.drawCircle(brandCx, cy, brandR, capPaint)
            val tint = if (brandPressed) ImeTheme.card else ImeTheme.accentText
            val logo = brandLogoDrawable
            if (logo != null) {
                // 自适应图标 108dp 视口含外圈安全边距，按 1.38× 半径贴合 32dp 圆形徽章
                val half = (brandR * 1.38f).toInt()
                logo.setTint(tint)
                logo.setBounds(
                    (brandCx - half).toInt(),
                    (cy - half).toInt(),
                    (brandCx + half).toInt(),
                    (cy + half).toInt(),
                )
                logo.draw(canvas)
            } else {
                brandPaint.color = tint
                brandPaint.getFontMetrics(fm)
                val baseline = cy - (fm.ascent + fm.descent) / 2f
                canvas.drawText("万", brandCx, baseline, brandPaint)
            }
        }

        for ((index, action) in TopAction.entries.withIndex()) {
            val cx = centerX(index)
            val pressed = index == pressedIndex
            if (pressed) {
                capPaint.color = ImeTheme.sunken
                canvas.drawCircle(cx, cy, buttonSize / 2f + dp(2f), capPaint)
            }
            val ink =
                when {
                    pressed -> ImeTheme.accentText
                    else -> ImeTheme.inkSecondary
                }
            val box = if (pressed) iconSize * PRESS_SCALE else iconSize
            iconRect.set(cx - box / 2f, cy - box / 2f, cx + box / 2f, cy + box / 2f)
            GlyphArt.draw(canvas, action.glyph, iconRect, ink, strokeWidth, strokePaint, capPaint)
        }
    }

    private fun drawQuickStrip(
        canvas: Canvas,
        cy: Float,
    ) {
        val pillH = dp(34f).toFloat()
        val padH = dp(2f).toFloat()
        val radius = dp(7.5f).toFloat()
        quickPaint.getFontMetrics(fm)
        val baseline = cy - (fm.ascent + fm.descent) / 2f

        for ((i, sym) in quickSymbols.withIndex()) {
            val slot = quickSymbolRect(i)
            val pressed = i == quickPressedIndex
            pillRect.set(slot.left + padH, cy - pillH / 2f, slot.right - padH, cy + pillH / 2f)
            capPaint.color = if (pressed) ImeTheme.accentSoft else ImeTheme.card
            canvas.drawRoundRect(pillRect, radius, radius, capPaint)
            quickPaint.color = if (pressed) ImeTheme.accentText else ImeTheme.ink
            canvas.drawText(sym, pillRect.centerX(), baseline, quickPaint)
        }

        // 最右保留收起键盘按钮
        val hideCx = width - inset - buttonSize / 2f
        val hidePressed = pressedIndex == TopAction.HIDE.ordinal
        if (hidePressed) {
            capPaint.color = ImeTheme.sunken
            canvas.drawCircle(hideCx, cy, buttonSize / 2f + dp(2f), capPaint)
        }
        val box = if (hidePressed) iconSize * PRESS_SCALE else iconSize
        iconRect.set(hideCx - box / 2f, cy - box / 2f, hideCx + box / 2f, cy + box / 2f)
        GlyphArt.draw(
            canvas,
            Glyph.KEYBOARD_HIDE,
            iconRect,
            if (hidePressed) ImeTheme.accentText else ImeTheme.inkSecondary,
            strokeWidth,
            strokePaint,
            capPaint,
        )
    }

    // ---- 触控 ----

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (showingQuickStrip) return handleQuickTouch(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (leftZoneHit().contains(event.x, event.y)) {
                    if (backVisible) backPressed = true else brandPressed = true
                    invalidate()
                    return true
                }
                val index = indexAt(event.x, event.y)
                if (index < 0) return false
                pressedIndex = index
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (backPressed) {
                    if (!leftZoneHit().contains(event.x, event.y)) {
                        backPressed = false
                        invalidate()
                    }
                    return true
                }
                if (brandPressed) {
                    if (!leftZoneHit().contains(event.x, event.y)) {
                        brandPressed = false
                        invalidate()
                    }
                    return true
                }
                if (pressedIndex < 0) return false
                val inside = indexAt(event.x, event.y) == pressedIndex
                if (!inside) {
                    pressedIndex = -1
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (backPressed) {
                    backPressed = false
                    invalidate()
                    if (leftZoneHit().contains(event.x, event.y)) {
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                        onBack?.invoke()
                    }
                    return true
                }
                if (brandPressed) {
                    brandPressed = false
                    invalidate()
                    if (leftZoneHit().contains(event.x, event.y)) {
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                        onMenu?.invoke()
                    }
                    return true
                }
                val index = pressedIndex
                pressedIndex = -1
                invalidate()
                if (index >= 0 && indexAt(event.x, event.y) == index) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    onAction?.invoke(TopAction.entries[index])
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = -1
                backPressed = false
                brandPressed = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleQuickTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (hideButtonHit().contains(event.x, event.y)) {
                    pressedIndex = TopAction.HIDE.ordinal
                    invalidate()
                    return true
                }
                val idx = quickSymbolIndexAt(event.x, event.y)
                if (idx < 0) return false
                quickPressedIndex = idx
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (pressedIndex == TopAction.HIDE.ordinal && !hideButtonHit().contains(event.x, event.y)) {
                    pressedIndex = -1
                    invalidate()
                } else if (quickPressedIndex >= 0 && quickSymbolIndexAt(event.x, event.y) != quickPressedIndex) {
                    quickPressedIndex = -1
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (pressedIndex == TopAction.HIDE.ordinal) {
                    pressedIndex = -1
                    invalidate()
                    if (hideButtonHit().contains(event.x, event.y)) {
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                        onAction?.invoke(TopAction.HIDE)
                    }
                    return true
                }
                val idx = quickPressedIndex
                quickPressedIndex = -1
                invalidate()
                if (idx in quickSymbols.indices && quickSymbolIndexAt(event.x, event.y) == idx) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    onQuickSymbol?.invoke(quickSymbols[idx])
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = -1
                quickPressedIndex = -1
                invalidate()
                return true
            }
        }
        return true
    }

    private fun dp(value: Float): Int = (value * density).toInt()

    private companion object {
        const val PRESS_SCALE = 0.96f
    }
}
