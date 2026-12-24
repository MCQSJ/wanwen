/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.ui2.WanwenTheme

import android.animation.ValueAnimator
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
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.min

/**
 * 符号面板：**左侧 72dp 分类栏 + 右侧 4 列大格**（IA §7 / 组件系统 `PanelRail`）。
 *
 * 口径：
 * - 17 类全量（[SymbolCatalog] 是唯一数据源，纯数据、单测逐类断言非空）；
 * - 左栏 72dp、行高 44dp、选中整行浅绿底 + 深绿字，类多时**栏内可滚**；
 * - 右侧 4 列大格（不是 8 列小格）：格高 52dp、格宽按可用宽度均分，竖向可滚；
 * - 第 0 页「常用」顶部先摆一行「最近」（[SymbolHistory]，最多 24 条）；没有记录就不画；
 * - 内容由 [PanelPagerView] 承载，切类时直接换页（不做全屏飞入）；
 * - 回主键盘只保留标题栏左上返回：数字键盘底排已有 ABC，符号页不再另占一条 44dp 栏。
 */
class SymbolPanel(
    context: Context,
    private val onInsert: (String) -> Unit,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density

    /** H1：当前触感档位（服务层下发到标题栏 / 分类栏 / 符号格） */
    var hapticMode: HapticMode = HapticMode.MEDIUM
        set(value) {
            if (field == value) return
            field = value
            headerView.hapticMode = value
            rail.hapticMode = value
        }

    /** 左上返回 / 右端收起 / 退格：面板盖住顶部槽位后，这些动作由面板自己的标题栏给 */
    var onBack: (() -> Unit)? = null
    var onHide: (() -> Unit)? = null
    var onBackspace: (() -> Unit)? = null
        set(value) {
            field = value
            headerView.onBackspace = value
        }

    private val headerView =
        ImePanelHeader(context, "符号").apply {
            onBack = { this@SymbolPanel.onBack?.invoke() }
            onHide = { this@SymbolPanel.onHide?.invoke() }
        }

    private val rail = SymbolRail(context)
    private val pager = PanelPagerView(context)
    private var bottomInsetPx = 0

    override fun dispatchSetPressed(pressed: Boolean) = Unit

    fun refreshTheme() {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        headerView.refreshTheme()
        rail.refreshTheme()
        pager.invalidateAllPages()
        invalidate()
    }

    private fun dp(value: Float): Int = (value * density).toInt()

    init {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        isClickable = true
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            rail,
            LinearLayout.LayoutParams(dp(WanwenSpec.PANEL_RAIL_W_DP), ViewGroup.LayoutParams.MATCH_PARENT),
        )
        // 不再画生硬的 1dp 竖分割线：左栏纯白 / 内容区浅灰，用轻微面差分层
        row.addView(pager, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    headerView,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PanelSpec.HEADER)),
                )
                // 内容直接吃满剩余高度；不再加底部 44dp ABC 栏，避免无谓压缩网格。
                addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            }
        addView(column, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        rail.titles = SymbolCatalog.CATEGORIES.map { it.title }
        rail.onSelect = { index -> select(index) }
        pager.buildPage = { index -> buildPage(index) }
        pager.onPageSelected = { index -> rail.setSelection(index) }
        pager.setPageCount(SymbolCatalog.pageCount)
        rail.setSelection(COMMON_INDEX)
        pager.select(COMMON_INDEX, animate = false)
    }

    /** A1：左右两栏与滚动页都吃同一个底部安全区，列表可滚进安全区底部 */
    fun setBottomInset(px: Int) {
        if (bottomInsetPx == px) return
        bottomInsetPx = px
        rail.setPadding(0, 0, 0, px)
        pager.invalidateAllPages()
    }

    /** 切到某一类 */
    fun select(index: Int) {
        if (index !in 0 until SymbolCatalog.pageCount) return
        rail.setSelection(index)
        pager.select(index, animate = false)
    }

    /** 面板重新露出来时刷新「常用」顶部的最近行（只变内容，不换页） */
    override fun onVisibilityChanged(
        changedView: View,
        visibility: Int,
    ) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView !== this || visibility != View.VISIBLE) return
        pager.invalidatePage(COMMON_INDEX)
        if (pager.currentPage() == COMMON_INDEX) {
            pager.select(COMMON_INDEX, animate = false)
        }
    }

    private fun buildPage(index: Int): View =
        if (index == COMMON_INDEX) buildCommonPage() else buildGrid(SymbolCatalog.page(index).symbols)

    /** 常用页 = 最近行（有记录才显示）+ 全部常用符号（4 列可滚） */
    private fun buildCommonPage(): View {
        val recent = SymbolHistory.recent(context).take(SymbolCatalog.RECENT_MAX)
        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(GAP).toInt(), 0, 0)
            }
        if (recent.isNotEmpty()) {
            val recentCell = dp(44f)
            column.addView(sectionLabel("最近"))
            val recentRow =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
            for ((i, symbol) in recent.withIndex()) {
                recentRow.addView(
                    cell(symbol),
                    LinearLayout.LayoutParams(recentCell, recentCell).apply {
                        if (i > 0) marginStart = dp(GAP)
                    },
                )
            }
            column.addView(
                HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    clipToPadding = false
                    setPadding(dp(SIDE), 0, dp(SIDE), 0)
                    addView(
                        recentRow,
                        ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, recentCell),
                    )
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, recentCell).apply {
                    bottomMargin = dp(GAP)
                },
            )
            column.addView(sectionLabel("常用"))
        }
        // 常用页整页一个纵向滚动：最近行（内部仍可横向滑）和常用网格一起滚，
        // 不再让「最近」固定在顶上、只有下面四列网格单独滚——那会让底部一排被切掉。
        column.addView(
            buildGrid(SymbolCatalog.page(COMMON_INDEX).symbols, scroll = false),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        return ScrollView(context).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(0, 0, 0, bottomInsetPx)
            addView(
                column,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
    }

    private fun sectionLabel(text: String): TextView =
        TextView(context).apply {
            this.text = text
            WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.inkSecondary)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(SIDE).toInt(), dp(4f).toInt(), 0, dp(4f).toInt())
        }

    /** 4 列大格网格：格高 52dp、横缝 8dp、左右内距 12dp；[scroll] = false 时交给外层滚 */
    private fun buildGrid(
        symbols: List<String>,
        scroll: Boolean = true,
    ): View {
        val rows = symbols.chunked(COLUMNS)
        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(SIDE), if (scroll) dp(GAP) else 0, dp(SIDE), dp(GAP) + if (scroll) bottomInsetPx else 0)
            }
        for ((rowIndex, row) in rows.withIndex()) {
            val rowView =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
            for ((i, symbol) in row.withIndex()) {
                rowView.addView(
                    cell(symbol),
                    LinearLayout.LayoutParams(0, dp(CELL_H), 1f).apply {
                        if (i > 0) marginStart = dp(GAP).toInt()
                    },
                )
            }
            // 最后一排不足 4 格：补等宽的透明占位，格子宽度保持一致（不拉伸最后一格）
            repeat(COLUMNS - row.size) {
                rowView.addView(
                    View(context),
                    LinearLayout.LayoutParams(0, dp(CELL_H), 1f).apply { marginStart = dp(GAP).toInt() },
                )
            }
            column.addView(
                rowView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(CELL_H)).apply {
                    if (rowIndex > 0) topMargin = dp(GAP).toInt()
                },
            )
        }
        if (!scroll) return column
        return ScrollView(context).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            addView(
                column,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
    }

    private fun cell(symbol: String): TextView {
        val radius = 8f * density
        val background =
            StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    GradientDrawable().apply {
                        setColor(ImeTheme.sunken)
                        cornerRadius = radius
                    },
                )
                addState(
                    intArrayOf(),
                    GradientDrawable().apply {
                        setColor(ImeTheme.card)
                        cornerRadius = radius
                    },
                )
            }
        return TextView(context).apply {
            text = symbol
            // 常规字重（400）：加粗后细笔画字符（、。｜）互相粘住，反而不好分辨
            WanwenTheme.applyText(this, WanwenTheme.cell, ImeTheme.ink)
            gravity = Gravity.CENTER
            this.background = background
            isClickable = true
            isFocusable = false
            setOnClickListener {
                HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                // 只记账并标记缓存过期：不在连点期间重建当前页，避免滚动位置弹回顶部与移位误触
                SymbolHistory.record(context, symbol)
                onInsert(symbol)
                pager.invalidatePage(COMMON_INDEX)
            }
        }
    }

    private companion object {
        /** 第 0 页是「常用」 */
        const val COMMON_INDEX = 0

        /** 4 列大格 */
        const val COLUMNS = 4

        /** 格高 */
        const val CELL_H = 52f

        /** 左右安全线与格缝 */
        const val SIDE = 12f
        const val GAP = 8f
    }
}

/**
 * 左侧分类栏：72dp 宽、行高 44dp、整行可点，类多时**栏内纵向滚动**。
 *
 * 选中：浅绿底 + 深绿字（组件系统 `PanelRail`）；不画图标——17 类两字标签在 72dp 里已经是最省地方的做法。
 */
private class SymbolRail(
    context: Context,
) : ScrollView(context) {
    var hapticMode: HapticMode = HapticMode.MEDIUM

    private val density = resources.displayMetrics.density

    var titles: List<String> = emptyList()
        set(value) {
            field = value
            rebuild()
        }

    var onSelect: ((Int) -> Unit)? = null

    private var selected = 0
    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        setBackgroundColor(ImeTheme.card)
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun setSelection(index: Int) {
        if (selected == index) return
        selected = index
        for (i in 0 until column.childCount) {
            (column.getChildAt(i) as? TextView)?.let { style(it, i == selected) }
        }
        // 选中项滚进可视区
        val child = column.getChildAt(index) ?: return
        val top = child.top - (height - child.height) / 2
        smoothScrollTo(0, top.coerceAtLeast(0))
    }

    fun refreshTheme() {
        setBackgroundColor(ImeTheme.card)
        for (i in 0 until column.childCount) {
            (column.getChildAt(i) as? TextView)?.let { style(it, i == selected) }
        }
    }

    private fun rebuild() {
        column.removeAllViews()
        titles.forEachIndexed { index, title ->
            val item =
                TextView(context).apply {
                    text = title
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = false
                    setOnClickListener {
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                        select(index)
                    }
                }
            style(item, index == selected)
            column.addView(
                item,
                LayoutParams(LayoutParams.MATCH_PARENT, (RAIL_ROW * density).toInt()),
            )
        }
    }

    private fun select(index: Int) {
        if (index == selected) return
        setSelection(index)
        onSelect?.invoke(index)
    }

    private fun style(
        item: TextView,
        active: Boolean,
    ) {
        WanwenTheme.applyText(item, WanwenTheme.label, if (active) ImeTheme.accentText else ImeTheme.inkSecondary)
        item.setBackgroundColor(if (active) ImeTheme.accentSoft else ImeTheme.card)
    }

    private companion object {
        /** 与 WanwenSpec.PANEL_RAIL_W_DP 同一口径 */
        const val RAIL_ROW = WanwenSpec.PANEL_RAIL_ROW_DP
    }
}

/**
 * 页签栏：标题 + **跟手插值**的下划线 + 左上「返回键盘」圆钮。
 *
 * 两种排布，按页签数量自动选：
 * - **放得下**（如表情的 9 个）：等分整行，任何屏宽都不会切字；
 * - **放不下**（符号的 16 个：360dp 屏上等分只剩 18dp 一格）：每格定宽
 *   [MIN_TAB_W_DP]、**横向可拖**，选中页自动滚进可视区。
 *
 * 为什么自绘：原来是一条 `HorizontalScrollView`，页签加起来比屏宽，最后两个被切在屏外，
 * 下划线也只能一跳一跳地换位置。自绘后下划线是**一个浮点数**——手指拖到哪它到哪。
 */
internal class PanelTabStrip(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val spUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)

    var titles: List<String> = emptyList()
        set(value) {
            field = value
            scrollX = 0f
            updateScrollMode()
            invalidate()
        }

    private var selected = 0
    private var fromIndex = 0
    private var toIndex = 0
    private var progress = 0f

    /** 页签放不下时的横向滚动量（px）；放得下时恒为 0 */
    private var scrollX = 0f
    private var scrollable = false

    private var downX = 0f
    private var downScrollX = 0f
    private var dragging = false

    var onSelect: ((Int) -> Unit)? = null

    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = sp(WanwenSpec.FONT_PANEL_TAB_SP)
        }
    private val idlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenSpec.COLOR_TAB_INDICATOR }
    private var fadeAnimator: ValueAnimator? = null

    private val decelerate = PathInterpolator(0.2f, 0f, 0f, 1f)

    private fun dp(value: Float): Float = value * density

    private fun sp(value: Float): Float = value * spUnit

    /** 一格页签放得下的字号：先按标题字数折，再夹到设计字号以内（只降不升） */
    private fun fitTextSize(
        tabWidth: Float,
        length: Int,
    ): Float {
        val byWidth = tabWidth * 0.92f / length.coerceAtLeast(1).toFloat()
        return minOf(sp(WanwenSpec.FONT_PANEL_TAB_SP), byWidth)
    }

    /** 左右留白：页签不再给「返回键盘」让位，整条等分；返回只保留顶栏那一个 */
    private val sidePad: Float
        get() = dp(8f)

    private val tabsWidth: Float
        get() = (width - sidePad * 2f).coerceAtLeast(1f)

    private fun tabWidth(): Float =
        when {
            titles.isEmpty() -> 0f
            scrollable -> dp(MIN_TAB_W_DP)
            else -> tabsWidth / titles.size
        }

    private fun maxScroll(): Float = (tabWidth() * titles.size - tabsWidth).coerceAtLeast(0f)

    /** 放不下就转「定宽 + 横滚」：判据是等分后每格窄于 [MIN_TAB_W_DP]（字会被压到读不出） */
    private fun updateScrollMode() {
        val avail = tabsWidth
        scrollable = titles.isNotEmpty() && avail / titles.size < dp(MIN_TAB_W_DP)
        scrollX = if (scrollable) scrollX.coerceIn(0f, maxScroll()) else 0f
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateScrollMode()
        ensureVisible(selected)
    }

    // 页签整条等分；返回只保留顶栏那一个，页签左侧不再留键盘圆钮
    private fun tabCenter(index: Int): Float = sidePad + tabWidth() * (index + 0.5f) - scrollX

    /** 把第 [index] 格滚进可视区（不做动画：页签位置一变就是「跳」，动画反而慢） */
    private fun ensureVisible(index: Int) {
        if (!scrollable || titles.isEmpty()) return
        val w = tabWidth()
        val center = sidePad + w * (index + 0.5f) - scrollX
        val lo = sidePad + w / 2f
        val hi = width - sidePad - w / 2f
        when {
            center < lo -> scrollX = (scrollX - (lo - center)).coerceAtLeast(0f)
            center > hi -> scrollX = (scrollX + (center - hi)).coerceAtMost(maxScroll())
        }
    }

    /** 点页签 / 点圆钮 */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downScrollX = scrollX
                dragging = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!scrollable) return true
                val dx = downX - event.x
                if (!dragging && abs(dx) > dp(SCROLL_SLOP_DP)) dragging = true
                if (dragging) {
                    scrollX = (downScrollX + dx).coerceIn(0f, maxScroll())
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val wasDragging = dragging
                dragging = false
                if (!wasDragging) handleTap(event.x, event.y)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return true
            }
        }
        return true
    }

    private fun handleTap(
        x: Float,
        y: Float,
    ) {
        if (titles.isEmpty()) return
        val local = x + scrollX - sidePad
        if (local < 0f) return
        val index = (local / tabWidth()).toInt().coerceIn(0, titles.size - 1)
        onSelect?.invoke(index)
    }

    fun setSelection(index: Int) {
        fadeAnimator?.cancel()
        selected = index
        fromIndex = index
        toIndex = index
        progress = 0f
        ensureVisible(index)
        invalidate()
    }

    /** 从 [from] 拖向 [to]，进度 [t]（0–1）：下划线连续移动，不等松手 */
    fun setSwipe(
        from: Int,
        to: Int,
        t: Float,
    ) {
        fadeAnimator?.cancel()
        fromIndex = from
        toIndex = to
        progress = t.coerceIn(0f, 1f)
        // 拖到哪，页签栏就跟到哪：目标页必须露出来（否则拖过去以后看不出翻到哪一类了）
        ensureVisible(if (progress >= 0.5f) to else from)
        invalidate()
    }

    /** 落位：下划线从当前位置滑到目标页签（220ms decelerate），不再「跳」 */
    fun animateSelection(index: Int) {
        fadeAnimator?.cancel()
        val startFrom = fromIndex
        val startTo = toIndex
        val startProgress = progress
        val endIndex = index
        fadeAnimator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = WanwenSpec.PANEL_PAGE_ANIM_MS
                interpolator = decelerate
                addUpdateListener {
                    val k = it.animatedValue as Float
                    // 起点：从当前插值位置收束到目标（先把 from→to 的插值折算成等效位置）
                    val startPos = startFrom + (startTo - startFrom) * startProgress
                    val pos = startPos + (endIndex - startPos) * k
                    fromIndex = pos.toInt()
                    toIndex = min(fromIndex + 1, titles.size - 1)
                    progress = pos - fromIndex
                    invalidate()
                }
                start()
            }
        selected = index
        ensureVisible(index)
    }

    private val indicatorRect = RectF()
    private val tabFm = Paint.FontMetrics()

    override fun onDetachedFromWindow() {
        fadeAnimator?.cancel()
        fadeAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (titles.isEmpty()) return

        val tabW = tabWidth()
        val posFrom = fromIndex
        val posTo = toIndex
        val indicatorX = tabCenter(posFrom) + (tabCenter(posTo) - tabCenter(posFrom)) * progress

        // 页签只画在左右留白之内，滚动时不会压到屏幕边缘
        canvas.save()
        canvas.clipRect(sidePad, 0f, width - sidePad, height.toFloat())
        // 标题：离下划线越近越「选中」（颜色插值 + 过半加粗），不是非黑即白地跳
        for ((index, title) in titles.withIndex()) {
            val center = tabCenter(index)
            if (center + tabW < sidePad || center - tabW > width - sidePad) continue
            val distance = abs(indicatorX - center)
            val weight = (1f - distance / tabW).coerceIn(0f, 1f)
            textPaint.color = ColorUtils.blendARGB(WanwenSpec.COLOR_TAB_IDLE, WanwenSpec.COLOR_TAB_ACTIVE, weight)
            textPaint.typeface =
                if (weight > 0.5f) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            // 页签多时每格只剩约 34dp：字号按格宽收，宁可小一号也不许切字。
            textPaint.textSize = fitTextSize(tabW, title.length)
            textPaint.getFontMetrics(tabFm)
            val baseline = height / 2f - (tabFm.ascent + tabFm.descent) / 2f
            canvas.drawText(title, center, baseline, textPaint)
        }
        textPaint.typeface = android.graphics.Typeface.DEFAULT
        textPaint.textSize = sp(WanwenSpec.FONT_PANEL_TAB_SP)

        // 下划线：一个浮点位置，跟着手指走
        val markerW = dp(WanwenSpec.PANEL_TAB_INDICATOR_WIDTH_DP)
        val markerH = dp(WanwenSpec.PANEL_TAB_MARK_HEIGHT_DP)
        val top = height - markerH
        idlePaint.color = WanwenSpec.COLOR_TAB_INDICATOR
        indicatorRect.set(indicatorX - markerW / 2f, top, indicatorX + markerW / 2f, top + markerH)
        canvas.drawRoundRect(
            indicatorRect,
            markerH / 2f,
            markerH / 2f,
            idlePaint,
        )
        canvas.restore()
    }

    private companion object {
        /** 页签放不下时每格的定宽（两字 14sp ≈ 28dp + 左右各 3dp）：再窄就要压字号了 */
        const val MIN_TAB_W_DP = 34f

        /** 页签栏上的横拖判定：超过 4dp 才算「滚页签」，否则按点选处理 */
        const val SCROLL_SLOP_DP = 4f
    }
}

/**
 * 跟手翻页容器：当前页 1:1 跟着手指走，相邻页一起推进来；松手按位移 / 速度判定翻页或回弹。
 *
 * 三个槽位（左 / 中 / 右）常驻，翻页后重排槽位；页 View 有缓存，来回翻不会反复重建。
 */
internal class PanelPagerView(context: Context) : FrameLayout(context) {
    private val density = resources.displayMetrics.density

    private val slots = arrayOfNulls<View>(3)
    private val cache = HashMap<Int, View>()

    private var pageCount = 0
    private var current = 0
    private var offset = 0f

    private var downX = 0f
    private var downY = 0f
    private var velocityTracker: android.view.VelocityTracker? = null
    private var dragging = false

    private var animator: ValueAnimator? = null
    private val decelerate = PathInterpolator(0.2f, 0f, 0f, 1f)

    var buildPage: ((Int) -> View)? = null
    var onPageSelected: ((Int) -> Unit)? = null

    /** 拖动过程中回报「从哪页拖向哪页、进度多少」，页签栏靠它插值 */
    var onSwipe: ((from: Int, to: Int, t: Float) -> Unit)? = null

    private fun dp(value: Float): Float = value * density

    private val slop = dp(WanwenSpec.PANEL_SWIPE_LOCK_DP)
    private val flingPx = dp(WanwenSpec.PANEL_PAGE_FLING_DP_PER_S)

    /** 丢掉页缓存（「最近」这种内容会变的页，重排前必须叫一次） */
    fun invalidatePage(page: Int) {
        cache.remove(page)
    }

    /** 底部安全区变化：整页重建（各页 ScrollView 的 paddingBottom 跟着变） */
    fun invalidateAllPages() {
        cache.clear()
        rebuild()
    }

    fun setPageCount(count: Int) {
        if (pageCount == count) return
        pageCount = count
        cache.clear()
        current = current.coerceIn(0, (count - 1).coerceAtLeast(0))
        rebuild()
    }

    fun select(
        page: Int,
        animate: Boolean,
    ) {
        if (page !in 0 until pageCount) return
        animator?.cancel()
        offset = 0f
        current = page
        rebuild()
        if (!animate) onPageSelected?.invoke(page)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun rebuild() {
        removeAllViews()
        // 限制缓存上限（最多保留当前页及相邻共 5 页），避免长时间切页导致数百个子 View 永久驻留
        if (cache.size > 5) {
            val iterator = cache.keys.iterator()
            while (iterator.hasNext()) {
                val p = iterator.next()
                if (abs(p - current) > 2) iterator.remove()
            }
        }
        // 三个槽位**永远都在**（边界上放一个透明占位）：槽位与子 View 的下标一一对应，
        // 翻到第一页 / 最后一页时相邻位也不会错位
        for (slot in 0 until 3) {
            val page = current + slot - 1
            val view =
                if (page in 0 until pageCount) {
                    cache.getOrPut(page) { buildPage?.invoke(page) ?: View(context) }
                } else {
                    View(context)
                }
            (view.parent as? ViewGroup)?.removeView(view)
            slots[slot] = view
            addView(
                view,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        requestLayout()
    }

    override fun onLayout(
        changed: Boolean,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ) {
        val w = r - l
        val h = b - t
        var slot = 0
        for (childIndex in 0 until childCount) {
            val child = getChildAt(childIndex)
            child.layout(0, 0, w, h)
            child.translationX = (slot - 1) * w + offset
            slot++
        }
    }

    private fun applyOffset() {
        var slot = 0
        for (childIndex in 0 until childCount) {
            getChildAt(childIndex).translationX = (slot - 1) * width + offset
            slot++
        }
    }

    /** 相邻页存在吗（到边界就没有） */
    private fun hasNeighbour(dir: Int): Boolean = current + dir in 0 until pageCount

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                recycleVelocityTracker()
                velocityTracker = android.view.VelocityTracker.obtain().apply { addMovement(ev) }
                dragging = false
                animator?.cancel()
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                if (!dragging) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (abs(dx) > slop && abs(dx) > abs(dy) * 1.3f) {
                        // 子 View（如「最近」行 HorizontalScrollView）还能朝该方向横滚时不抢手势
                        val currentView = slots[1]
                        if (currentView != null && canChildScrollHorizontally(currentView, -dx.toInt(), ev.x, ev.y)) {
                            return false
                        }
                        dragging = true
                        return true
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                recycleVelocityTracker()
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        velocityTracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                // 到头了还往那边拖：跟手比例降到 0.32，给一点反馈但明显拖不动
                val resist =
                    when {
                        dx < 0f && !hasNeighbour(1) -> WanwenSpec.PANEL_PAGE_EDGE_RESISTANCE
                        dx > 0f && !hasNeighbour(-1) -> WanwenSpec.PANEL_PAGE_EDGE_RESISTANCE
                        else -> 1f
                    }
                offset = dx * resist
                applyOffset()
                val dir = if (offset < 0f) 1 else -1
                val target = current + dir
                if (target in 0 until pageCount) {
                    onSwipe?.invoke(current, target, (abs(offset) / width.coerceAtLeast(1)).coerceIn(0f, 1f))
                } else {
                    onSwipe?.invoke(current, current, 0f)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                dragging = false
                val vx =
                    velocityTracker?.let {
                        it.computeCurrentVelocity(1000)
                        it.xVelocity
                    } ?: 0f
                recycleVelocityTracker()
                val widthF = width.coerceAtLeast(1).toFloat()
                val passed = abs(offset) > widthF * WanwenSpec.PANEL_PAGE_SETTLE_RATIO
                val fling = abs(vx) >= flingPx
                // fling 触发时按速度方向决定翻页方向，避免先右拉再快速左甩翻错页
                val dir =
                    when {
                        fling -> if (vx < 0f) 1 else -1
                        offset < 0f -> 1
                        else -> -1
                    }
                if ((passed || fling) && hasNeighbour(dir)) {
                    settle(dir)
                } else {
                    settle(0)
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                recycleVelocityTracker()
                settle(0)
                return true
            }
        }
        return true
    }

    /** 收尾：dir = 1 下一页、-1 上一页、0 回弹 */
    private fun settle(dir: Int) {
        val widthF = width.coerceAtLeast(1).toFloat()
        val targetOffset = -dir * widthF
        val start = offset
        val distance = abs(targetOffset - start)
        val duration = (WanwenSpec.PANEL_PAGE_ANIM_MS * (distance / widthF).coerceIn(0.35f, 1f)).toLong()
        animator?.cancel()
        animator =
            ValueAnimator.ofFloat(start, targetOffset).apply {
                this.duration = duration
                interpolator = decelerate
                addUpdateListener {
                    offset = it.animatedValue as Float
                    applyOffset()
                    if (dir != 0) {
                        val t = (abs(offset) / widthF).coerceIn(0f, 1f)
                        val to = current + dir
                        if (to in 0 until pageCount) onSwipe?.invoke(current, to, t)
                    }
                }
                withEnd {
                    if (dir != 0) {
                        current = (current + dir).coerceIn(0, pageCount - 1)
                        offset = 0f
                        rebuild()
                        onPageSelected?.invoke(current)
                    } else {
                        offset = 0f
                        applyOffset()
                        onSwipe?.invoke(current, current, 0f)
                    }
                }
                start()
            }
    }

    /** 只在动画自然完成（未被 cancel）时执行回调：cancel 也会触发 onAnimationEnd，绝不能错切页 */
    private fun ValueAnimator.withEnd(action: () -> Unit) {
        addListener(
            object : android.animation.AnimatorListenerAdapter() {
                private var canceled = false

                override fun onAnimationCancel(animation: android.animation.Animator) {
                    canceled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!canceled) action()
                }
            },
        )
    }

    fun currentPage(): Int = current

    private fun canChildScrollHorizontally(
        view: View,
        direction: Int,
        x: Float,
        y: Float,
    ): Boolean {
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (child.visibility != VISIBLE) continue
                val localX = x + view.scrollX - child.left
                val localY = y + view.scrollY - child.top
                if (localX >= 0f && localX < child.width && localY >= 0f && localY < child.height) {
                    if (canChildScrollHorizontally(child, direction, localX, localY)) return true
                }
            }
        }
        return view is HorizontalScrollView && view.canScrollHorizontally(direction)
    }
}
