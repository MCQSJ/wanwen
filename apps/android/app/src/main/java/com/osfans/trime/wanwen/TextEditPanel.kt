/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.osfans.trime.wanwen.ui2.WanwenTheme
import kotlin.math.roundToInt

/** 文字编辑面板的一格动作 */
enum class EditAction {
    LEFT,
    RIGHT,
    UP,
    DOWN,
    TOGGLE_SELECT,
    SELECT_ALL,
    CLEAR_ALL,
    POLISH,
    COPY,
    CUT,
    PASTE,
    DELETE,
    LINE_START,
    LINE_END,
    UNDO,
    REDO,
}

/**
 * 按住重复的节拍（纯算术，JVM 单测直接断言）。
 *
 * - 按住 **350ms** 后先触发一次；
 * - 之后每 **80ms** 一次；
 * - 松手 / 手指移出格子 / ACTION_CANCEL 立刻停；
 * - **只有四个方向键**重复。
 */
internal object HoldRepeat {
    const val FIRST_DELAY_MS = 350L
    const val INTERVAL_MS = 80L

    fun repeats(action: EditAction): Boolean =
        when (action) {
            EditAction.LEFT, EditAction.RIGHT, EditAction.UP, EditAction.DOWN -> true
            else -> false
        }

    fun delayFor(n: Int): Long = FIRST_DELAY_MS + (n - 1).coerceAtLeast(0) * INTERVAL_MS

    fun countAt(heldMs: Long): Int =
        if (heldMs < FIRST_DELAY_MS) 0 else ((heldMs - FIRST_DELAY_MS) / INTERVAL_MS).toInt() + 1

    fun firesOnRelease(repeatsFired: Boolean): Boolean = !repeatsFired
}

/**
 * 「文字编辑」面板：**整块铺满键盘区**，现代圆角键帽（9dp）与主次两色层级。
 *
 * - 左侧 3×3（约 62% 宽）：四向 + 中心「选择」纯白主键帽；选择态变浅绿底 + brand 绿；
 *   四角辅助键（行首 / 行尾 / 撤销 / 重做）用浅灰功能键 `#D5D9E0` + 中灰字；
 * - 右侧 2×2（约 38% 宽）：全选 / 复制 / 剪切 / 粘贴 大方格，单格高度充足；
 * - 底栏三等分：删除（浅灰功能色）/ 全部清空（红字、浅红按压）/ AI润色（品牌绿字 + 图标）。
 */
class TextEditPanel(
    context: Context,
) : ImePanelScaffold(context, "编辑") {
    var onAction: ((EditAction) -> Unit)? = null

    /** 选择模式：方向键带 SHIFT；中心「选择中」与四向键同步高亮浅绿 */
    var selecting: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            selectTile.active = value
            selectTile.setLabelText(if (value) "选择中" else "选择")
            directionTiles.forEach { it.active = value }
        }

    private val gapPx = dp(PanelSpec.GAP)

    private val selectTile =
        ImeTile(context, null, "选择", labelSp = 12f, style = EditTileStyle.PRIMARY).apply {
            hapticModeProvider = { hapticMode }
            onTap = { onAction?.invoke(EditAction.TOGGLE_SELECT) }
        }

    private val directionTiles = mutableListOf<ImeTile>()

    init {
        onBack = { close() }

        val upTile = directionTile(Glyph.CHEVRON_UP, EditAction.UP)
        val leftTile = directionTile(Glyph.CHEVRON_LEFT, EditAction.LEFT)
        val rightTile = directionTile(Glyph.CHEVRON_RIGHT, EditAction.RIGHT)
        val downTile = directionTile(Glyph.CHEVRON_DOWN, EditAction.DOWN)

        val pad =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    padRow(
                        listOf(
                            cornerTile("行首", EditAction.LINE_START),
                            upTile,
                            cornerTile("行尾", EditAction.LINE_END),
                        ),
                    ),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                        bottomMargin = gapPx
                    },
                )
                addView(
                    padRow(listOf(leftTile, selectTile, rightTile)),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                        bottomMargin = gapPx
                    },
                )
                addView(
                    padRow(
                        listOf(
                            cornerTile("撤销", EditAction.UNDO),
                            downTile,
                            cornerTile("重做", EditAction.REDO),
                        ),
                    ),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                )
            }

        val ops =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val rows =
                    listOf(
                        listOf(
                            Triple(Glyph.SELECT_ALL, "全选", EditAction.SELECT_ALL),
                            Triple(Glyph.COPY, "复制", EditAction.COPY),
                        ),
                        listOf(
                            Triple(Glyph.CUT, "剪切", EditAction.CUT),
                            Triple(Glyph.PASTE, "粘贴", EditAction.PASTE),
                        ),
                    )
                rows.forEachIndexed { rowIndex, rowItems ->
                    val rowView =
                        LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                        }
                    rowItems.forEachIndexed { colIndex, (glyph, label, action) ->
                        rowView.addView(
                            ImeTile(
                                context,
                                glyph,
                                label,
                                labelSp = 12f,
                                iconDp = 20f,
                                style = EditTileStyle.PRIMARY,
                            ).apply {
                                hapticModeProvider = { hapticMode }
                                onTap = { onAction?.invoke(action) }
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                                if (colIndex > 0) marginStart = gapPx
                            },
                        )
                    }
                    addView(
                        rowView,
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                            if (rowIndex > 0) topMargin = gapPx
                        },
                    )
                }
            }

        val sidePad = dp(PanelSpec.INNER)
        val content =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(sidePad, gapPx, sidePad, gapPx)
                // 主控 62% / 操作 38%
                addView(pad, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 62f))
                addView(
                    ops,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 38f).apply {
                        marginStart = gapPx
                    },
                )
            }
        body.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val footerItems =
            listOf(
                FooterSpec(Glyph.TRASH, "删除", EditAction.DELETE, EditFooterStyle.FUNCTION),
                FooterSpec(Glyph.CLOSE, "清空", EditAction.CLEAR_ALL, EditFooterStyle.DANGER),
                FooterSpec(Glyph.PLUGIN, "AI 助手", EditAction.POLISH, EditFooterStyle.ACCENT),
            )
        val footer =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                footerItems.forEachIndexed { index, item ->
                    addView(
                        EditFooterButton(context, item.glyph, item.label, item.style).apply {
                            hapticModeProvider = { hapticMode }
                            onTap = { onAction?.invoke(item.action) }
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                            if (index < footerItems.lastIndex) marginEnd = dp(PanelSpec.GAP)
                        },
                    )
                }
            }
        setFooter(footer)
        visibility = View.GONE
    }

    private data class FooterSpec(
        val glyph: Glyph,
        val label: String,
        val action: EditAction,
        val style: EditFooterStyle,
    )

    /** 方向盘一行三格 */
    private fun padRow(views: List<View?>): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            for ((index, view) in views.withIndex()) {
                addView(
                    view ?: View(context),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (index < views.lastIndex) marginEnd = gapPx
                    },
                )
            }
        }

    private fun cornerTile(
        label: String,
        action: EditAction,
    ): ImeTile =
        ImeTile(context, null, label, labelSp = 12f, style = EditTileStyle.FUNCTION).apply {
            hapticModeProvider = { hapticMode }
            onTap = { onAction?.invoke(action) }
        }

    private fun directionTile(
        glyph: Glyph,
        action: EditAction,
    ): ImeTile =
        ImeTile(context, glyph, "", style = EditTileStyle.PRIMARY).apply {
            hapticModeProvider = { hapticMode }
            onTap = { onAction?.invoke(action) }
            repeat = HoldRepeat.repeats(action)
            directionTiles += this
        }

    fun open() {
        if (visibility == VISIBLE) return
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(WanwenTheme.T_FADE).start()
    }

    fun close() {
        if (visibility != VISIBLE) return
        animate().cancel()
        visibility = GONE
        alpha = 1f
    }

    fun isOpen(): Boolean = visibility == VISIBLE

    override fun refreshTheme() {
        super.refreshTheme()
        refreshTree(this)
    }

    private fun refreshTree(view: View) {
        when (view) {
            is ImeTile -> view.refreshTheme()
            is EditFooterButton -> view.refreshTheme()
            is ViewGroup -> {
                for (i in 0 until view.childCount) {
                    refreshTree(view.getChildAt(i))
                }
            }
        }
    }
}

/** 编辑面板格子：主键帽（纯白）或辅助功能键（浅灰 #D5D9E0） */
enum class EditTileStyle {
    PRIMARY,
    FUNCTION,
}

/** 编辑底栏按钮样式 */
enum class EditFooterStyle {
    FUNCTION,
    DANGER,
    ACCENT,
}

/** 格子内的排版纯算术：给 JVM 单测直接断言图标 / 文字不贴边 */
internal object ImeTileLayout {
    const val MIN_SIDE_PAD_DP = 5f

    fun iconSize(
        tileHeight: Float,
        iconMax: Float,
        labelHeight: Float,
        gap: Float,
        minSidePad: Float = MIN_SIDE_PAD_DP,
    ): Float {
        if (tileHeight <= 0f || iconMax <= 0f) return 0f
        if (labelHeight <= 0f) return minOf(iconMax, tileHeight)
        val room = tileHeight - labelHeight - gap - 2f * minSidePad
        return minOf(iconMax, room).coerceAtLeast(0f)
    }

    fun blockTop(
        tileHeight: Float,
        blockHeight: Float,
    ): Float = (tileHeight - blockHeight) / 2f
}

/** 现代圆角键帽：图标（可空）+ 文字（可空），9dp 圆角，按下凹面，[active] 浅绿 + 深绿 */
class ImeTile(
    context: Context,
    private val glyph: Glyph?,
    initialLabel: String,
    labelSp: Float? = null,
    private val iconDp: Float = 22f,
    private val style: EditTileStyle = EditTileStyle.PRIMARY,
) : FrameLayout(context) {
    /** H1：由所属面板提供当前触感档位 */
    var hapticModeProvider: () -> HapticMode = { HapticMode.MEDIUM }
    private var label: String = initialLabel

    fun setLabelText(text: String) {
        if (label == text) return
        label = text
        invalidate()
    }

    var onTap: (() -> Unit)? = null
    var repeat: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private var repeating = false
    private var repeatsFired = false

    private val repeatTick =
        object : Runnable {
            override fun run() {
                if (!repeating) return
                repeatsFired = true
                onTap?.invoke()
                handler.postDelayed(this, HoldRepeat.INTERVAL_MS)
            }
        }

    var active: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            refreshBg()
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val bg =
        GradientDrawable().apply {
            cornerRadius = 9f * density
            setColor(fillColor())
        }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val labelPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = WanwenTheme.sp(context, labelSp ?: WanwenTheme.label.sizeSp)
            typeface = WanwenTheme.typeface(context, 500)
        }
    private val iconBox = RectF()

    init {
        background = bg
        isClickable = true
    }

    private fun fillColor(): Int =
        if (style == EditTileStyle.FUNCTION) ImeTheme.functionCap else ImeTheme.card

    private fun fillPressed(): Int =
        if (style == EditTileStyle.FUNCTION) ImeTheme.functionCapPressed else ImeTheme.sunken

    private fun baseInk(): Int =
        if (style == EditTileStyle.FUNCTION) ImeTheme.inkSecondary else ImeTheme.ink

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        refreshBg()
        invalidate()
    }

    internal fun refreshTheme() {
        refreshBg()
        invalidate()
    }

    private fun refreshBg() {
        bg.setColor(
            when {
                isPressed -> fillPressed()
                active -> ImeTheme.accentSoft
                else -> fillColor()
            },
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val ink = if (active) ImeTheme.accentText else baseInk()
        val w = width.toFloat()
        val h = height.toFloat()
        val fm = labelPaint.fontMetrics
        val labelH = if (label.isEmpty()) 0f else -fm.ascent + fm.descent
        val gap = if (glyph != null && label.isNotEmpty()) 3f * density else 0f
        val iconSize =
            if (glyph == null) {
                0f
            } else {
                ImeTileLayout.iconSize(
                    tileHeight = h,
                    iconMax = iconDp * density,
                    labelHeight = labelH,
                    gap = gap,
                    minSidePad = ImeTileLayout.MIN_SIDE_PAD_DP * density,
                )
            }
        val blockH = iconSize + gap + labelH
        val top = ImeTileLayout.blockTop(h, blockH)
        glyph?.let {
            iconBox.set(w / 2f - iconSize / 2f, top, w / 2f + iconSize / 2f, top + iconSize)
            if (it == Glyph.TRASH) iconBox.offset(-1f * density, 0f)
            GlyphArt.draw(canvas, it, iconBox, ink, 1.75f * density, strokePaint, capPaint)
        }
        if (label.isNotEmpty()) {
            labelPaint.color = ink
            canvas.drawText(label, w / 2f, top + iconSize + gap - fm.ascent, labelPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                startRepeat()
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
                    HapticEngine.perform(context, this, hapticModeProvider(), HapticRole.TICK)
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

    private fun startRepeat() {
        repeatsFired = false
        if (!repeat) return
        repeating = true
        handler.postDelayed(repeatTick, HoldRepeat.FIRST_DELAY_MS)
    }

    private fun stopRepeat() {
        if (!repeating) return
        repeating = false
        handler.removeCallbacks(repeatTick)
    }

    override fun onDetachedFromWindow() {
        stopRepeat()
        super.onDetachedFromWindow()
    }
}

/**
 * 编辑底栏三等分按钮：9dp 圆角、图标 + 文字居中、无发丝边。
 *
 * - FUNCTION：浅灰底 + 主墨（「删除」）
 * - DANGER：白底 + 红字，按下浅红底（「全部清空」）
 * - ACCENT：白底 + 品牌绿字 / 图标，按下浅绿底（「AI润色」）
 */
class EditFooterButton(
    context: Context,
    private val glyph: Glyph,
    private val label: String,
    private val style: EditFooterStyle,
) : View(context) {
    /** H1：由所属面板提供当前触感档位 */
    var hapticModeProvider: () -> HapticMode = { HapticMode.MEDIUM }
    var onTap: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val bg =
        GradientDrawable().apply {
            cornerRadius = 14f * density
            setColor(fill())
        }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            textSize = 13f * resources.displayMetrics.scaledDensity
            typeface = WanwenTheme.typeface(context, 500)
        }
    private val iconBox = RectF()
    private var pressed = false

    init {
        background = bg
        isClickable = true
        isFocusable = false
        contentDescription = label
    }

    private fun fill(): Int =
        when (style) {
            EditFooterStyle.FUNCTION -> ImeTheme.functionCap
            EditFooterStyle.DANGER, EditFooterStyle.ACCENT -> ImeTheme.card
        }

    private fun fillPressed(): Int =
        when (style) {
            EditFooterStyle.FUNCTION -> ImeTheme.functionCapPressed
            EditFooterStyle.DANGER -> ImeTheme.dangerSoft
            EditFooterStyle.ACCENT -> ImeTheme.accentSoft
        }

    private fun ink(): Int =
        when (style) {
            EditFooterStyle.FUNCTION -> ImeTheme.ink
            EditFooterStyle.DANGER -> ImeTheme.danger
            EditFooterStyle.ACCENT -> ImeTheme.accentText
        }

    private fun inkPressed(): Int =
        when (style) {
            EditFooterStyle.FUNCTION -> ImeTheme.ink
            EditFooterStyle.DANGER -> ImeTheme.danger
            EditFooterStyle.ACCENT -> ImeTheme.accentText
        }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        if (this.pressed != pressed) {
            this.pressed = pressed
            refresh()
        }
    }

    internal fun refreshTheme() {
        refresh()
    }

    private fun refresh() {
        bg.setColor(if (pressed) fillPressed() else fill())
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val ink = if (pressed) inkPressed() else ink()
        textPaint.color = ink
        val iconSize = 15f * density
        val gap = 6f * density
        val textW = textPaint.measureText(label)
        val totalW = iconSize + gap + textW
        val startX = cx - totalW / 2f
        iconBox.set(startX, cy - iconSize / 2f, startX + iconSize, cy + iconSize / 2f)
        GlyphArt.draw(canvas, glyph, iconBox, ink, 1.75f * density, strokePaint, capPaint)
        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, startX + iconSize + gap, baseline, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val inside = event.x >= 0 && event.y >= 0 && event.x <= width && event.y <= height
                if (isPressed != inside) isPressed = inside
                return true
            }
            MotionEvent.ACTION_UP -> {
                val inside = event.x >= 0 && event.y >= 0 && event.x <= width && event.y <= height
                isPressed = false
                if (inside) {
                    HapticEngine.perform(context, this, hapticModeProvider(), HapticRole.TICK)
                    onTap?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
