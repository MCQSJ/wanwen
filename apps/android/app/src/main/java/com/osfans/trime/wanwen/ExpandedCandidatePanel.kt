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
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.osfans.trime.core.CandidateProto
import kotlin.math.abs

/** 展开选词面板的筛选模式：全部 / 词（≥2 码点）/ 单字（=1 码点） */
enum class CandidateFilterMode(
    val label: String,
) {
    ALL("全部"),
    WORDS("词"),
    CHARS("字"),
}

/** 筛选后保留原始全局索引的候选条目（保证点选/长按映射到 RIME 正确全局序号） */
data class FilteredCandidate(
    val globalIndex: Int,
    val candidate: CandidateProto,
)

/** 展开面板弹性网格里落好位置的一格候选（纯数据，便于单测） */
data class FlexCandidateCell(
    val globalIndex: Int,
    val text: String,
    val comment: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val highlighted: Boolean,
)

/**
 * 展开选词面板的纯 Kotlin 筛选与弹性换行布局算法（零 Android 依赖，可直接 JVM 单测）。
 */
object ExpandedCandidateLogic {
    fun filter(
        list: List<CandidateProto>,
        mode: CandidateFilterMode,
    ): List<FilteredCandidate> {
        if (list.isEmpty()) return emptyList()
        val result = ArrayList<FilteredCandidate>(list.size)
        list.forEachIndexed { idx, cand ->
            val cpCount = cand.text.codePointCount(0, cand.text.length)
            val keep =
                when (mode) {
                    CandidateFilterMode.ALL -> true
                    CandidateFilterMode.WORDS -> cpCount >= 2
                    CandidateFilterMode.CHARS -> cpCount == 1
                }
            if (keep) result += FilteredCandidate(idx, cand)
        }
        return result
    }

    /**
     * 弹性流式换行布局：
     * - 每格至少 [minCellWidth]，长词按真实字宽跨格不截断，超宽单格封顶 [contentWidth]；
     * - 非末行把剩余横向空隙均匀摊回本行各格，右缘整齐；末行保持自然宽度，避免单个字被拉成整行。
     */
    fun layoutRows(
        items: List<FilteredCandidate>,
        highlightedGlobal: Int,
        contentWidth: Float,
        rowHeight: Float,
        gapH: Float,
        gapV: Float,
        minCellWidth: Float,
        measureWidth: (String) -> Float,
    ): Pair<List<FlexCandidateCell>, Float> {
        if (items.isEmpty() || contentWidth <= 0f || rowHeight <= 0f) return emptyList<FlexCandidateCell>() to 0f

        data class Pending(
            val item: FilteredCandidate,
            val naturalW: Float,
        )

        val rows = ArrayList<List<Pending>>()
        var current = ArrayList<Pending>()
        var usedW = 0f

        for (item in items) {
            val natW = measureWidth(item.candidate.text).coerceIn(minCellWidth, contentWidth)
            val needed = if (current.isEmpty()) natW else usedW + gapH + natW
            if (current.isNotEmpty() && needed > contentWidth) {
                rows += current
                current = ArrayList()
                current += Pending(item, natW)
                usedW = natW
            } else {
                current += Pending(item, natW)
                usedW = needed
            }
        }
        if (current.isNotEmpty()) rows += current

        val cells = ArrayList<FlexCandidateCell>(items.size)
        var y = 0f
        rows.forEachIndexed { rowIdx, row ->
            val isLastRow = rowIdx == rows.lastIndex
            val gaps = gapH * (row.size - 1)
            val sumNat = row.fold(0f) { acc, p -> acc + p.naturalW }
            val extra = if (!isLastRow && row.size > 1) ((contentWidth - gaps - sumNat) / row.size).coerceAtLeast(0f) else 0f
            var x = 0f
            for (p in row) {
                val w = (p.naturalW + extra).coerceAtMost(contentWidth - x).coerceAtLeast(1f)
                cells +=
                    FlexCandidateCell(
                        globalIndex = p.item.globalIndex,
                        text = p.item.candidate.text,
                        comment = p.item.candidate.comment,
                        left = x,
                        top = y,
                        width = w,
                        height = rowHeight,
                        highlighted = p.item.globalIndex == highlightedGlobal,
                    )
                x += w + gapH
            }
            y += rowHeight + if (isLastRow) 0f else gapV
        }
        return cells to y
    }
}

/**
 * 原位覆盖键盘区的展开选词面板（alpha79.4）：
 * - 位置与高度严格对齐原键盘区，不向上遮挡聊天记录与正文；
 * - 顶部轻量筛选条（全部 / 词 / 字）+ 长按提示；
 * - 左侧主网格支持顺滑上下滚动与滚到底自动追加；长句逐段拼选时原地刷新不收起；
 * - 右侧贴拇指边缘 3 枚功能键（退格 / 重输 / 收起），就地改错无需来回切面板。
 */
class ExpandedCandidatePanel(
    context: Context,
) : LinearLayout(context) {
    var hapticMode: HapticMode = HapticMode.MEDIUM
        set(value) {
            field = value
            gridView.hapticMode = value
        }

    var onSelect: ((globalIndex: Int) -> Unit)? = null
    var onLongPress: ((globalIndex: Int, text: String, screenCenterX: Float) -> Unit)? = null
    var onNeedMore: ((offset: Int, count: Int) -> Unit)? = null
    var onBackspace: (() -> Unit)? = null
    var onClear: (() -> Unit)? = null
    var onCollapse: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private var candidates: List<CandidateProto> = emptyList()
    private var highlightedGlobal: Int = 0
    private var segmentSize: Int = WanwenSpec.CANDIDATE_EXPAND_PAGE_SIZE
    private var hasMore: Boolean = false
    private var loadingMore: Boolean = false
    private var filterMode: CandidateFilterMode = CandidateFilterMode.ALL

    private val filterViews = LinkedHashMap<CandidateFilterMode, TextView>()
    private val gridView = ExpandedCandidateGridView(context)
    private val scrollView =
        object : ScrollView(context) {
            override fun onScrollChanged(
                l: Int,
                t: Int,
                oldl: Int,
                oldt: Int,
            ) {
                super.onScrollChanged(l, t, oldl, oldt)
                maybeRequestMore()
            }
        }

    init {
        orientation = VERTICAL
        setBackgroundColor(WanwenSpec.COLOR_KEYBOARD_CANVAS)
        visibility = GONE
        isClickable = true
        isFocusable = true
        setPadding(dp(8), dp(4), dp(8), dp(6))

        // 1. 顶部筛选条（34dp）：左「全部 / 词 / 字」，右轻量长按提示
        val topRow =
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), 0, dp(2), dp(6))
            }
        val pillGroup =
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background =
                    GradientDrawable().apply {
                        setColor(0x12141518)
                        cornerRadius = dpF(14f)
                    }
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
        CandidateFilterMode.entries.forEach { mode ->
            val tv =
                TextView(context).apply {
                    text = mode.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(3), dp(12), dp(3))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (filterMode != mode) {
                            HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                            filterMode = mode
                            updateFilterPills()
                            applyFilteredToGrid(resetScroll = true)
                            maybeRequestMore()
                        }
                    }
                }
            filterViews[mode] = tv
            pillGroup.addView(tv, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        topRow.addView(pillGroup, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val hintView =
            TextView(context).apply {
                text = "长按候选可取单字或删除"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(ImeTheme.inkTertiary)
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
        topRow.addView(
            hintView,
            LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            },
        )
        addView(topRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 2. 主体区：左弹性滚动网格（weight=1）+ 右侧拇指功能列（54dp）
        val bodyRow =
            LinearLayout(context).apply {
                orientation = HORIZONTAL
            }
        gridView.onSelectCell = { idx -> onSelect?.invoke(idx) }
        gridView.onLongPressCell = { idx, text, cx -> onLongPress?.invoke(idx, text, cx) }
        scrollView.apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                gridView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        bodyRow.addView(
            scrollView,
            LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(6)
            },
        )

        val actionRail =
            LinearLayout(context).apply {
                orientation = VERTICAL
            }
        actionRail.addView(
            railIconButton(Glyph.BACKSPACE, "退格") { onBackspace?.invoke() },
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(6) },
        )
        actionRail.addView(
            railTextButton("重输") { onClear?.invoke() },
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(6) },
        )
        actionRail.addView(
            railTextButton("返回") { onCollapse?.invoke() },
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        bodyRow.addView(actionRail, LayoutParams(dp(54), ViewGroup.LayoutParams.MATCH_PARENT))

        addView(bodyRow, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        updateFilterPills()
    }

    fun isShowing(): Boolean = visibility == VISIBLE

    fun show() {
        if (visibility == VISIBLE) return
        animate().cancel()
        alpha = 0f
        visibility = VISIBLE
        animate().alpha(1f).setDuration(140L).start()
    }

    fun hide() {
        if (visibility == GONE) return
        animate().cancel()
        visibility = GONE
        alpha = 1f
        candidates = emptyList()
        filterMode = CandidateFilterMode.ALL
        updateFilterPills()
        gridView.setItems(emptyList(), -1)
        scrollView.scrollTo(0, 0)
    }

    fun submit(
        list: List<CandidateProto>,
        selected: Int,
        requested: Int,
    ) {
        candidates = list
        highlightedGlobal = selected
        segmentSize = requested.coerceAtLeast(WanwenSpec.CANDIDATE_EXPAND_PAGE_SIZE)
        hasMore = requested > 0 && list.size >= requested
        loadingMore = false
        filterMode = CandidateFilterMode.ALL
        updateFilterPills()
        applyFilteredToGrid(resetScroll = true)
        post { maybeRequestMore() }
    }

    /** 展开中候选换新（如长句逐段选词后剩余音节刷新）：原地刷新，保持展开不闪烁 */
    fun replace(
        list: List<CandidateProto>,
        selected: Int,
        requested: Int,
    ) {
        candidates = list
        highlightedGlobal = selected
        segmentSize = requested.coerceAtLeast(WanwenSpec.CANDIDATE_EXPAND_PAGE_SIZE)
        hasMore = requested > 0 && list.size >= requested
        loadingMore = false
        applyFilteredToGrid(resetScroll = true)
        post { maybeRequestMore() }
    }

    fun append(
        offset: Int,
        list: List<CandidateProto>,
        requested: Int,
    ) {
        if (offset != candidates.size) return
        loadingMore = false
        if (list.isEmpty()) {
            hasMore = false
            return
        }
        val merged = ArrayList<CandidateProto>(candidates.size + list.size)
        merged += candidates
        merged += list
        candidates = merged
        hasMore = requested > 0 && list.size >= requested
        applyFilteredToGrid(resetScroll = false)
        post { maybeRequestMore() }
    }

    private fun applyFilteredToGrid(resetScroll: Boolean) {
        val filtered = ExpandedCandidateLogic.filter(candidates, filterMode)
        gridView.setItems(filtered, highlightedGlobal)
        if (resetScroll) scrollView.scrollTo(0, 0)
    }

    private fun maybeRequestMore() {
        if (!isShowing() || !hasMore || loadingMore) return
        val contentH = gridView.height
        val viewH = scrollView.height
        if (viewH <= 0) return
        val nearBottom = contentH <= viewH + dp(48) || (scrollView.scrollY + viewH >= contentH - dp(72))
        if (nearBottom) {
            loadingMore = true
            onNeedMore?.invoke(candidates.size, segmentSize)
        }
    }

    private fun updateFilterPills() {
        filterViews.forEach { (mode, tv) ->
            val active = mode == filterMode
            tv.setTextColor(if (active) ImeTheme.accentText else ImeTheme.inkSecondary)
            tv.paint.isFakeBoldText = active
            tv.background =
                if (active) {
                    GradientDrawable().apply {
                        setColor(0xFFFFFFFF.toInt())
                        cornerRadius = dpF(12f)
                    }
                } else {
                    null
                }
        }
    }

    private fun railBackground(): StateListDrawable {
        val r = dpF(10f)
        val normal =
            GradientDrawable().apply {
                setColor(0xFFD5D9E0.toInt())
                cornerRadius = r
            }
        val pressed =
            GradientDrawable().apply {
                setColor(0xFFC3C8D1.toInt())
                cornerRadius = r
            }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    private fun railTextButton(
        label: String,
        onClick: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(ImeTheme.ink)
            gravity = Gravity.CENTER
            background = railBackground()
            isClickable = true
            isFocusable = true
            setOnClickListener {
                HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                onClick()
            }
        }

    private fun railIconButton(
        glyph: Glyph,
        desc: String,
        onClick: () -> Unit,
    ): View =
        object : View(context) {
            private val box = RectF()
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)

            init {
                contentDescription = desc
                background = railBackground()
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    onClick()
                }
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val s = dpF(20f)
                val cx = width / 2f
                val cy = height / 2f
                box.set(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f)
                GlyphArt.draw(canvas, glyph, box, ImeTheme.ink, 1.8f * density, strokePaint, capPaint)
            }
        }

    private fun dp(v: Int): Int = (v * density).toInt()

    private fun dpF(v: Float): Float = v * density
}

/** 内部自绘弹性候选网格：白底圆角砖块、44dp 舒适行高、支持点选与 450ms 长按 */
private class ExpandedCandidateGridView(
    context: Context,
) : View(context) {
    var hapticMode: HapticMode = HapticMode.MEDIUM
    var onSelectCell: ((globalIndex: Int) -> Unit)? = null
    var onLongPressCell: ((globalIndex: Int, text: String, screenCenterX: Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val spUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val rowHeight = dpF(44f)
    private val gapH = dpF(6f)
    private val gapV = dpF(6f)
    private val minCellW = dpF(52f)
    private val cellInsetH = dpF(12f)
    private val cellRadius = dpF(10f)

    private var items: List<FilteredCandidate> = emptyList()
    private var highlightedGlobal: Int = -1
    private var cells: List<FlexCandidateCell> = emptyList()
    private var contentHeight: Float = 0f

    private var pressedCell: FlexCandidateCell? = null
    private var downX = 0f
    private var downY = 0f
    private var longPressFired = false

    private val longPressRunnable =
        Runnable {
            val cell = pressedCell ?: return@Runnable
            longPressFired = true
            HapticEngine.perform(context, this, hapticMode, HapticRole.TICK, longPress = true)
            val loc = IntArray(2)
            getLocationOnScreen(loc)
            onLongPressCell?.invoke(cell.globalIndex, cell.text, loc[0] + cell.left + cell.width / 2f)
        }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14101828 }
    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val highlightBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenSpec.COLOR_CANDIDATE_ACTIVE_BG }
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE3E7EE.toInt() }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 16.5f * spUnit
            color = ImeTheme.ink
        }
    private val emptyPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 13.5f * spUnit
            color = ImeTheme.inkTertiary
        }
    private val fm = Paint.FontMetrics()
    private val tmpRect = RectF()

    fun setItems(
        newItems: List<FilteredCandidate>,
        newHighlightedGlobal: Int,
    ) {
        items = newItems
        highlightedGlobal = newHighlightedGlobal
        pressedCell = null
        removeCallbacks(longPressRunnable)
        relayout(width.toFloat())
        requestLayout()
        invalidate()
    }

    private fun relayout(availW: Float) {
        if (availW <= 0f) {
            cells = emptyList()
            contentHeight = 0f
            return
        }
        val (laidOut, totalH) =
            ExpandedCandidateLogic.layoutRows(
                items = items,
                highlightedGlobal = highlightedGlobal,
                contentWidth = availW,
                rowHeight = rowHeight,
                gapH = gapH,
                gapV = gapV,
                minCellWidth = minCellW,
                measureWidth = { text -> textPaint.measureText(text) + cellInsetH * 2f },
            )
        cells = laidOut
        contentHeight = totalH + dpF(8f)
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        relayout(w.toFloat())
        val h = contentHeight.toInt().coerceAtLeast(dpF(96f).toInt())
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cells.isEmpty()) {
            emptyPaint.getFontMetrics(fm)
            val cy = height / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText("当前筛选下暂无候选", width / 2f, cy, emptyPaint)
            return
        }
        textPaint.getFontMetrics(fm)
        val textCenterOffset = -(fm.ascent + fm.descent) / 2f
        for (cell in cells) {
            val isPressed = pressedCell === cell
            if (!cell.highlighted) {
                tmpRect.set(cell.left, cell.top + dpF(1f), cell.left + cell.width, cell.top + cell.height + dpF(1f))
                canvas.drawRoundRect(tmpRect, cellRadius, cellRadius, shadowPaint)
            }

            tmpRect.set(cell.left, cell.top, cell.left + cell.width, cell.top + cell.height)
            val bg =
                when {
                    isPressed -> pressedPaint
                    cell.highlighted -> highlightBgPaint
                    else -> tilePaint
                }
            canvas.drawRoundRect(tmpRect, cellRadius, cellRadius, bg)

            textPaint.isFakeBoldText = cell.highlighted
            textPaint.color =
                if (cell.highlighted || isPressed) WanwenSpec.COLOR_CANDIDATE_ACTIVE_TEXT else ImeTheme.ink
            val maxTextW = (cell.width - dpF(8f)).coerceAtLeast(1f)
            val measured = textPaint.measureText(cell.text)
            textPaint.textScaleX = if (measured > maxTextW) (maxTextW / measured).coerceAtLeast(0.7f) else 1f
            canvas.drawText(cell.text, tmpRect.centerX(), tmpRect.centerY() + textCenterOffset, textPaint)
            textPaint.textScaleX = 1f
            textPaint.isFakeBoldText = false
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                longPressFired = false
                pressedCell = findCell(event.x, event.y)
                if (pressedCell != null) {
                    postDelayed(longPressRunnable, 450L)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                    removeCallbacks(longPressRunnable)
                    if (pressedCell != null) {
                        pressedCell = null
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                val target = pressedCell
                pressedCell = null
                invalidate()
                if (!longPressFired && target != null && findCell(event.x, event.y) === target) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    onSelectCell?.invoke(target.globalIndex)
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                pressedCell = null
                longPressFired = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    private fun findCell(
        x: Float,
        y: Float,
    ): FlexCandidateCell? =
        cells.firstOrNull { x >= it.left && x <= it.left + it.width && y >= it.top && y <= it.top + it.height }

    private fun dpF(v: Float): Float = v * density
}
