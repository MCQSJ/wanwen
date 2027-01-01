/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.ui2.GlassSurfaceDrawable
import com.osfans.trime.wanwen.ui2.WanwenTheme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** 满幅面板的固定量（dp）：标题栏 / 底栏 / 安全线 / 返回钮 / 格 */
internal object PanelSpec {
    /** 标题栏高 */
    const val HEADER = 52f

    /** 底栏高 */
    const val FOOTER = 44f

    /** 面板左右安全线 */
    const val SIDE = 12f

    /** 返回钮视觉直径（命中仍是 48dp；圆底从 40 收到 36，标题栏更轻） */
    const val VISUAL = 36f

    /** 返回钮命中 */
    const val HIT = 48f

    /** 内容区内距 */
    const val INNER = 12f

    /** 格子间隙 */
    const val GAP = 6f

    /** 格高（菜单 / 键盘选择）：84–96 之间取 84（两行 + 标题栏在键盘区里放得下） */
    const val CELL_H = 84f

    /** 格圆角 */
    const val CELL_R = 16f
}

/**
 * 菜单 / 文字编辑 / 键盘选择共用的**满幅面板**外壳（IA §1.1）。
 *
 * 三条硬口径（这是本轮要修的那个「矮白卡」）：
 * 1. **外层直接铺 `surface.canvas`，从顶栏下沿一直铺到键盘底**——不再套一张白色圆角卡；
 *    1–2 行内容也照样铺满，绝不允许「白色小卡片 + 下方大片空白」；
 * 2. 版式固定三段：**标题栏（返回 + 标题 + 右侧动作）+ 内容 + 底栏**，三段一起构成整块面板；
 * 3. 内容多了在**内容区**里滚，面板本身不缩、不越界。
 *
 * 返回钮统一左上、视觉 40dp（命中 48），与面板 / 符号 / 表情同一落点。
 */
open class ImePanelScaffold(
    context: Context,
    title: String,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density

    /** H1：当前触感档位（服务层下发到所有面板，返回点 / 右上按钮 / 自定义动作统一走它） */
    var hapticMode: HapticMode = HapticMode.MEDIUM
        set(value) {
            if (field == value) return
            field = value
            backButton.hapticMode = value
            hideButton.hapticMode = value
            for (i in 0 until headerActions.childCount) {
                (headerActions.getChildAt(i) as? PanelIconButton)?.hapticMode = value
            }
            onHapticModeChanged(value)
        }

    protected open fun onHapticModeChanged(mode: HapticMode) = Unit

    /** 返回 */
    var onBack: (() -> Unit)? = null

    /**
     * 右上「收起键盘」。与符号 / 表情面板标题栏上的同一枚按钮、同一尺寸
     * （36dp 圆底 / 16dp 图标 / 48dp 命中）。
     *
     * 菜单 / 编辑 / 键盘选择是**满幅面板**，会盖住顶栏那条槽；没有它，用户在面板里
     * 只能先返回再收起键盘，多一步（T-213）。
     */
    var onHide: (() -> Unit)? = null
        set(value) {
            field = value
            val show = value != null
            hideButton.visibility = if (show) View.VISIBLE else View.GONE
            (headerActions.layoutParams as? LayoutParams)?.let { lp ->
                lp.rightMargin = if (show) dp(PanelSpec.SIDE + PanelSpec.HIT) else dp(PanelSpec.SIDE)
                headerActions.layoutParams = lp
            }
        }

    /** 标题栏右侧的动作槽（可为空） */
    protected val headerActions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    /** 右上「收起键盘」：与符号 / 表情面板同一落点（36dp 圆底 / 16dp 图标 / 48dp 命中） */
    private val hideButton =
        PanelIconButton(context).apply {
            glyph = Glyph.KEYBOARD_HIDE
            iconDp = WanwenSpec.TOP_ICON_DP
            contentDescription = "收起键盘"
            visibility = View.GONE
            onTap = { onHide?.invoke() }
        }

    /** 内容区：子类往这里加东西 */
    protected val body = FrameLayout(context)

    /** A1：底部安全区（px），root 不再加 padding，由面板自己消化 */
    private var bottomInsetPx = 0
    private var footerHeightDp = PanelSpec.FOOTER

    protected fun setFooterHeightDp(heightDp: Float) {
        footerHeightDp = heightDp
        (footer.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.height = dp(footerHeightDp) + bottomInsetPx
            footer.layoutParams = lp
        }
    }

    open fun setBottomInset(px: Int) {
        if (bottomInsetPx == px) return
        bottomInsetPx = px
        footer.setPadding(0, 0, 0, px)
        (footer.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.height = dp(footerHeightDp) + px
            footer.layoutParams = lp
        }
        onBottomInset(px)
    }

    /** 子类把底部安全区传给内部滚动 / 网格容器 */
    protected open fun onBottomInset(px: Int) = Unit

    private val footer = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // 默认隐藏：没调用 setFooter() 的面板（如宫格菜单）不再白白浪费 44dp 底部空区
        visibility = View.GONE
    }

    private val titleView =
        TextView(context).apply {
            text = title
            WanwenTheme.applyText(this, WanwenTheme.section, ImeTheme.ink)
        }

    private val backButton = BackDot(context)

    /** 顶栏正中槽：子类可放玻璃分段条等替代静态标题（放上后隐藏原左对齐标题） */
    private val headerCenter = FrameLayout(context)

    protected fun setHeaderCenter(view: View?) {
        headerCenter.removeAllViews()
        titleView.visibility = if (view == null) View.VISIBLE else View.GONE
        if (view == null) return
        headerCenter.addView(
            view,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
    }

    private var footerHintView: TextView? = null

    init {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)

        val header =
            FrameLayout(context).apply {
                addView(
                    backButton,
                    LayoutParams(dp(PanelSpec.HIT).toInt(), dp(PanelSpec.HIT).toInt(), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                        leftMargin = dp(PanelSpec.SIDE - (PanelSpec.HIT - PanelSpec.VISUAL) / 2f).toInt()
                    },
                )
                addView(
                    titleView,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.CENTER_VERTICAL)
                        .apply { leftMargin = dp(PanelSpec.SIDE + PanelSpec.HIT + 4f).toInt() },
                )
                addView(
                    headerCenter,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
                )
                addView(
                    headerActions,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.END or Gravity.CENTER_VERTICAL)
                        // 右侧给「收起键盘」留出 48dp 命中位，标题栏动作不会压到它上面
                        .apply { rightMargin = dp(PanelSpec.SIDE + PanelSpec.HIT).toInt() },
                )
                addView(
                    hideButton,
                    LayoutParams(dp(PanelSpec.HIT).toInt(), dp(PanelSpec.HIT).toInt(), Gravity.END or Gravity.CENTER_VERTICAL)
                        .apply { rightMargin = dp(PanelSpec.SIDE - (PanelSpec.HIT - PanelSpec.VISUAL) / 2f).toInt() },
                )
            }

        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    header,
                    LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(PanelSpec.HEADER).toInt()),
                )
                addView(body, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
                addView(
                    footer,
                    LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(PanelSpec.FOOTER).toInt()),
                )
            }
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        backButton.onTap = { onBack?.invoke() }
        isClickable = true
    }

    override fun dispatchSetPressed(pressed: Boolean) = Unit

    /** 主题 / 深色 / OLED / 壁纸切换后刷新支架外观（子类可覆写刷新各自内容） */
    open fun refreshTheme() {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        titleView.setTextColor(ImeTheme.ink)
        footerHintView?.setTextColor(ImeTheme.inkSecondary)
        backButton.invalidate()
        hideButton.invalidate()
        invalidateTree(body)
        invalidate()
    }

    private fun invalidateTree(view: View) {
        view.invalidate()
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                invalidateTree(view.getChildAt(i))
            }
        }
    }

    /** 底栏换内容（调用后才显示底栏，不调用则不占高度） */
    protected fun setFooter(view: View) {
        footer.removeAllViews()
        footer.visibility = View.VISIBLE
        footer.addView(
            view,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                leftMargin = dp(PanelSpec.SIDE)
                rightMargin = dp(PanelSpec.SIDE)
            },
        )
    }

    protected fun setFooterHint(text: String) {
        val tv =
            TextView(context).apply {
                this.text = text
                WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.inkSecondary)
                gravity = Gravity.CENTER_VERTICAL
            }
        footerHintView = tv
        setFooter(tv)
    }

    protected fun dp(value: Float): Int = (value * density).toInt()


    /** 左上返回：40dp 圆钮 + 20dp 图标，命中 48 */
    private class BackDot(
        context: Context,
    ) : View(context) {
        var onTap: (() -> Unit)? = null
        var hapticMode: HapticMode = HapticMode.MEDIUM
        private val density = resources.displayMetrics.density
        private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        private val box = RectF()
        private var pressed = false
        private var glass: GlassSurfaceDrawable? = null
        private var glassDark: Boolean? = null

        init {
            isClickable = true
            isFocusable = false
        }

        private fun applyPressScale(on: Boolean) {
            animate().cancel()
            animate()
                .scaleX(if (on) 0.9f else 1f)
                .scaleY(if (on) 0.9f else 1f)
                .setDuration(if (on) 70L else 130L)
                .start()
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = dp(PanelSpec.VISUAL) / 2f
            val dark = ImeTheme.isDark
            if (glass == null || glassDark != dark) {
                glassDark = dark
                glass = GlassSurfaceDrawable(context, r, dark = dark)
            }
            glass?.let { d ->
                d.setBounds((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
                d.draw(canvas)
            }
            if (pressed) {
                capPaint.color = if (dark) 0x33FFFFFF else 0x1A000000
                canvas.drawCircle(cx, cy, r, capPaint)
            }
            val icon = dp(WanwenSpec.PANEL_BACK_ICON_DP)
            box.set(cx - icon / 2f, cy - icon / 2f, cx + icon / 2f, cy + icon / 2f)
            GlyphArt.draw(
                canvas,
                Glyph.CHEVRON_LEFT,
                box,
                if (pressed) ImeTheme.accentText else ImeTheme.ink,
                1.75f * density,
                strokePaint,
                capPaint,
            )
        }

        override fun setPressed(pressed: Boolean) {
            super.setPressed(pressed)
            if (this.pressed != pressed) {
                this.pressed = pressed
                applyPressScale(pressed)
                invalidate()
            }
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
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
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

        private fun dp(value: Float): Int = (value * density).toInt()
    }
}

/** 满幅网格里的一格：数据驱动（图标 + 文字 + 业务对象 + 可选「当前」勾） */
class ImeCell(
    val glyph: Glyph?,
    val label: String,
    val payload: Any,
    val checked: Boolean = false,
)

/**
 * 4 列、格高 88dp 的**满幅网格**（菜单 / 键盘选择共用）。
 *
 * 数据驱动：条目从 `submit(items)` 进来，几行由条目数决定；装不下时网格自己滚。
 * 格：白卡 + 16 圆角 + 图标 24 + 文字 13；选中（当前项）用浅绿底 + 右上勾。
 */
class ImeCellGrid(
    context: Context,
    columns: Int = 4,
) : RecyclerView(context) {
    var onPick: ((ImeCell) -> Unit)? = null

    private val cellAdapter = Adapter()
    private val gap = (PanelSpec.GAP * resources.displayMetrics.density).toInt()
    private val cellH = (PanelSpec.CELL_H * resources.displayMetrics.density).toInt()
    private val inner = (PanelSpec.INNER * resources.displayMetrics.density).toInt()
    private var bottomInset = 0

    fun setBottomInset(px: Int) {
        if (bottomInset == px) return
        bottomInset = px
        setPadding(inner, gap, inner, gap + px)
    }

    init {
        layoutManager = GridLayoutManager(context, columns)
        adapter = cellAdapter
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        setPadding(inner, gap, inner, gap)
        addItemDecoration(Gap(gap))
    }

    fun submit(items: List<ImeCell>) {
        cellAdapter.items = items
        cellAdapter.notifyDataSetChanged()
    }

    private inner class Adapter : RecyclerView.Adapter<Adapter.Holder>() {
        var items: List<ImeCell> = emptyList()

        inner class Holder(val cell: CellView) : RecyclerView.ViewHolder(cell)

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): Holder = Holder(CellView(parent.context).apply { onTap = { onPick?.invoke(it) } })

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(
            holder: Holder,
            position: Int,
        ) {
            holder.cell.bind(items[position])
        }
    }

    private inner class CellView(
        context: Context,
    ) : View(context) {
        var onTap: ((ImeCell) -> Unit)? = null
        private val density = resources.displayMetrics.density
        private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        private val iconBox = RectF()
        private val labelPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = WanwenTheme.sp(context, WanwenTheme.label.sizeSp)
                typeface = WanwenTheme.typeface(context, 500)
            }
        private val bg =
            GradientDrawable().apply {
                cornerRadius = (PanelSpec.CELL_R * density)
                setColor(ImeTheme.card)
            }
        private var item: ImeCell? = null
        private var pressed = false

        init {
            background = bg
            isClickable = true
        }

        fun bind(value: ImeCell) {
            item = value
            bg.setColor(if (value.checked) ImeTheme.accentSoft else ImeTheme.card)
            invalidate()
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), cellH)
        }

        override fun setPressed(pressed: Boolean) {
            super.setPressed(pressed)
            if (this.pressed != pressed) {
                this.pressed = pressed
                bg.setColor(
                    when {
                        pressed -> ImeTheme.sunken
                        item?.checked == true -> ImeTheme.accentSoft
                        else -> ImeTheme.card
                    },
                )
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val value = item ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            val ink = if (value.checked) ImeTheme.accentText else ImeTheme.ink
            val iconSize = 24f * density
            val labelH = labelPaint.fontMetrics.let { -it.ascent + it.descent }
            val gap = 6f * density
            val blockH = if (value.label.isEmpty()) iconSize else iconSize + gap + labelH
            val top = (h - blockH) / 2f
            value.glyph?.let {
                val left = (w - iconSize) / 2f
                iconBox.set(left, top, left + iconSize, top + iconSize)
                GlyphArt.draw(canvas, it, iconBox, ink, 1.75f * density, strokePaint, capPaint)
            }
            if (value.label.isNotEmpty()) {
                labelPaint.color = ink
                val fm = labelPaint.fontMetrics
                val baseline = top + iconSize + gap + (-fm.ascent)
                val maxW = (w - 8f * density).coerceAtLeast(1f)
                val shown =
                    if (labelPaint.measureText(value.label) <= maxW) {
                        value.label
                    } else {
                        val ellW = labelPaint.measureText("…")
                        val count = labelPaint.breakText(value.label, true, (maxW - ellW).coerceAtLeast(0f), null)
                        if (count <= 0) "…" else value.label.substring(0, count) + "…"
                    }
                canvas.drawText(shown, w / 2f, baseline, labelPaint)
            }
            if (value.checked) {
                // 当前项：右上角一枚 16dp 的勾（不占文字位置）
                val box = 16f * density
                val inset = 8f * density
                iconBox.set(w - box - inset, inset, w - inset, inset + box)
                GlyphArt.draw(canvas, Glyph.CHECK, iconBox, ImeTheme.accentText, 2f * density, strokePaint, capPaint)
            }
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
                    if (inside) item?.let { onTap?.invoke(it) }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isPressed = false
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun dp(value: Float): Int = (value * density).toInt()
    }

    /** 等宽列间距公式：所有列卡片像素级严格等宽，彻底消除最右一列多宽 6dp 的 Bug */
    private class Gap(
        private val px: Int,
    ) : ItemDecoration() {
        override fun getItemOffsets(
            outRect: android.graphics.Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val position = parent.getChildAdapterPosition(view)
            val span = (parent.layoutManager as? GridLayoutManager)?.spanCount ?: 4
            val col = position % span
            outRect.left = col * px / span
            outRect.right = px - (col + 1) * px / span
            outRect.top = 0
            outRect.bottom = px
        }
    }
}

/**
 * 共享玻璃圆钮网格（菜单 / 键盘选择共用）：
 * - 每格为 58dp 圆形 GlassSurfaceDrawable（与返回钮 / 顶栏圆钮材质完全一致）；
 * - 按压缩放 0.92f + 柔和叠色 + HapticRole.TICK 触感反馈；
 * - 选中态：圆外 2.5dp 品牌薄荷绿描边环 + accentText 图标与标题。
 */
class GlassCircleGrid(
    context: Context,
    columns: Int = 4,
) : RecyclerView(context) {
    var onPick: ((ImeCell) -> Unit)? = null
    var hapticMode: HapticMode = HapticMode.MEDIUM

    private val cellAdapter = Adapter()
    private val density = resources.displayMetrics.density
    private val cellH = (108f * density).toInt()
    private var bottomInset = 0

    fun setBottomInset(px: Int) {
        if (bottomInset == px) return
        bottomInset = px
        setPadding(
            (10f * density).toInt(),
            (8f * density).toInt(),
            (10f * density).toInt(),
            (8f * density).toInt() + px,
        )
    }

    init {
        layoutManager = GridLayoutManager(context, columns)
        adapter = cellAdapter
        clipToPadding = false
        clipChildren = false
        overScrollMode = OVER_SCROLL_NEVER
        setPadding(
            (10f * density).toInt(),
            (8f * density).toInt(),
            (10f * density).toInt(),
            (8f * density).toInt(),
        )
    }

    fun submit(items: List<ImeCell>) {
        cellAdapter.items = items
        cellAdapter.notifyDataSetChanged()
    }

    private inner class Adapter : RecyclerView.Adapter<Adapter.Holder>() {
        var items: List<ImeCell> = emptyList()

        inner class Holder(val cell: CircleCell) : RecyclerView.ViewHolder(cell)

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): Holder = Holder(CircleCell(parent.context).apply { onTap = { onPick?.invoke(it) } })

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(
            holder: Holder,
            position: Int,
        ) {
            holder.cell.bind(items[position])
        }
    }

    private inner class CircleCell(
        context: Context,
    ) : View(context) {
        var onTap: ((ImeCell) -> Unit)? = null
        private val density = resources.displayMetrics.density
        private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        private val iconBox = RectF()
        private val labelPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = WanwenTheme.sp(context, 12f)
            }
        private val selectedFace = WanwenTheme.typeface(context, 600)
        private val normalFace = WanwenTheme.typeface(context, 500)
        private var cell: ImeCell? = null
        private var pressed = false
        private var glass: GlassSurfaceDrawable? = null
        private var glassDark: Boolean? = null

        init {
            isClickable = true
            isFocusable = false
        }

        private fun applyPressScale(on: Boolean) {
            animate().cancel()
            animate()
                .scaleX(if (on) 0.92f else 1f)
                .scaleY(if (on) 0.92f else 1f)
                .setDuration(if (on) 70L else 130L)
                .start()
        }

        fun bind(value: ImeCell) {
            cell = value
            invalidate()
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), cellH)
        }

        override fun setPressed(pressed: Boolean) {
            super.setPressed(pressed)
            if (this.pressed != pressed) {
                this.pressed = pressed
                applyPressScale(pressed)
                invalidate()
            }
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
                        cell?.let {
                            HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                            onTap?.invoke(it)
                        }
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

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val value = cell ?: return
            val w = width.toFloat()
            val cx = w / 2f
            val radius = 29f * density
            val cy = (10f * density) + radius
            val dark = ImeTheme.isDark
            val accent = value.checked
            val ink =
                if (accent) {
                    ImeTheme.accentText
                } else {
                    ImeTheme.inkSecondary
                }

            if (glass == null || glassDark != dark) {
                glassDark = dark
                glass = GlassSurfaceDrawable(context, radius, dark = dark)
            }
            glass?.let { d ->
                d.setBounds((cx - radius).toInt(), (cy - radius).toInt(), (cx + radius).toInt(), (cy + radius).toInt())
                d.draw(canvas)
            }

            if (pressed) {
                capPaint.color = if (dark) 0x33FFFFFF else 0x1A000000
                canvas.drawCircle(cx, cy, radius, capPaint)
            }

            if (accent) {
                strokePaint.color = ImeTheme.accent
                strokePaint.strokeWidth = 2.5f * density
                canvas.drawCircle(cx, cy, radius + 1.25f * density, strokePaint)
            }

            value.glyph?.let { glyph ->
                val iconSize = 26f * density
                iconBox.set(cx - iconSize / 2f, cy - iconSize / 2f, cx + iconSize / 2f, cy + iconSize / 2f)
                strokePaint.color = ink
                strokePaint.strokeWidth = 1.8f * density
                GlyphArt.draw(canvas, glyph, iconBox, ink, 1.8f * density, strokePaint, capPaint)
            }

            if (value.label.isNotEmpty()) {
                labelPaint.color = ink
                labelPaint.typeface = if (accent) selectedFace else normalFace
                val fm = labelPaint.fontMetrics
                val baseline = (cy + radius + 8f * density) - fm.ascent
                val maxW = (w - 8f * density).coerceAtLeast(1f)
                val text = value.label
                val shown =
                    if (labelPaint.measureText(text) <= maxW) {
                        text
                    } else {
                        val ellW = labelPaint.measureText("…")
                        val count = labelPaint.breakText(text, true, (maxW - ellW).coerceAtLeast(0f), null)
                        if (count <= 0) "…" else text.substring(0, count) + "…"
                    }
                canvas.drawText(shown, cx, baseline, labelPaint)
            }
        }
    }
}
