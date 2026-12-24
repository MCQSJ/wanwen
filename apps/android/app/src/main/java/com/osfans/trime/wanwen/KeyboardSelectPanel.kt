/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.wanwen.ui2.WanwenTheme
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** 键盘选择面板里的一项：**只列真实可用**（没有实现的项不进列表，不画假卡） */
enum class KbdOption(
    val glyph: Glyph,
    val label: String,
) {
    PINYIN(Glyph.KEYBOARD, "26 键拼音"),
    NINE(Glyph.SYMBOLS, "9 键拼音"),
    ENGLISH(Glyph.LANG, "英文"),
    FLOATING(Glyph.EDIT, "悬浮键盘"),
}

/** 键盘选择面板选完之后要做什么（服务层执行） */
interface KbdSelectHost {
    fun onPickKbd(option: KbdOption)

    fun onOpenSystemImePicker()

    fun onFloatingState(): Boolean
}

/**
 * 键盘选择面板：**满幅** 4 列「大白圆图标」网格（现代选择器样式）。
 *
 * - 只摆核心模式：26 键拼音 / 9 键拼音 / 英文 / 悬浮键盘（4 列正好 1 整行）；
 * - 每项：纯白圆形底（58dp）+ 居中线框图标 + 下方居中短标题；
 * - 当前项：圆外 2.5dp 品牌薄荷绿描边环，图标与文字同步 accentText；未选中 inkSecondary；
 * - 右上角地球图标就地打开系统输入法选择器（去掉底部拦路横栏）。
 */
class KeyboardSelectPanel(
    context: Context,
    private val host: KbdSelectHost,
) : ImePanelScaffold(context, "键盘选择") {
    private val density = resources.displayMetrics.density
    private val grid = KbdCircleGrid(context).apply { onPick = { option -> host.onPickKbd(option) } }

    init {
        onBack = { close() }
        body.addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // 方案 A：地球图标放标题栏右上角，系统输入法切换不再占底部一条横栏
        headerActions.addView(
            PanelIconButton(context).apply {
                glyph = Glyph.LANG
                iconDp = 18f
                contentDescription = "切换输入法"
                onTap = { host.onOpenSystemImePicker() }
            },
            LinearLayout.LayoutParams((48f * density).toInt(), LayoutParams.MATCH_PARENT),
        )
        visibility = View.GONE
        refresh()
    }

    override fun setBottomInset(px: Int) {
        super.setBottomInset(px)
        grid.setBottomInset(px)
    }

    override fun onHapticModeChanged(mode: HapticMode) {
        grid.hapticMode = mode
    }

    /** 按当前状态重画勾选（每次打开 / 切完键盘后调） */
    fun refresh(
        layoutId: String = "",
        ascii: Boolean = false,
    ) {
        val floating = host.onFloatingState()
        val items =
            KbdOption.entries.map { option ->
                val checked =
                    when (option) {
                        KbdOption.PINYIN -> layoutId == KeyLayout.letters.id && !ascii
                        KbdOption.NINE -> layoutId == KeyLayout.t9.id && !ascii
                        KbdOption.ENGLISH -> layoutId == KeyLayout.letters.id && ascii
                        KbdOption.FLOATING -> floating
                    }
                KbdCell(option, checked)
            }
        grid.submit(items)
    }

    fun open(
        layoutId: String,
        ascii: Boolean,
    ) {
        if (visibility == VISIBLE) return
        refresh(layoutId, ascii)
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

    private data class KbdCell(
        val option: KbdOption,
        val checked: Boolean,
    )

    /** 现代大白圆图标卡片网格：4 列、每格 58dp 白圆 + 线框图标 + 短标题 */
    private class KbdCircleGrid(
        context: Context,
    ) : RecyclerView(context) {
        var onPick: ((KbdOption) -> Unit)? = null
        var hapticMode: HapticMode = HapticMode.MEDIUM
        private val cellAdapter = Adapter()
        private val density = resources.displayMetrics.density
        private val cellH = (108f * density).toInt()
        private var bottomInset = 0

        fun setBottomInset(px: Int) {
            if (bottomInset == px) return
            bottomInset = px
            setPadding((10f * density).toInt(), (8f * density).toInt(), (10f * density).toInt(), (8f * density).toInt() + px)
        }

        init {
            layoutManager = GridLayoutManager(context, COLUMNS)
            adapter = cellAdapter
            clipToPadding = false
            overScrollMode = OVER_SCROLL_NEVER
            setPadding((10f * density).toInt(), (8f * density).toInt(), (10f * density).toInt(), (8f * density).toInt())
        }

        fun submit(items: List<KbdCell>) {
            cellAdapter.items = items
            cellAdapter.notifyDataSetChanged()
        }

        private inner class Adapter : RecyclerView.Adapter<Adapter.Holder>() {
            var items: List<KbdCell> = emptyList()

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
            var onTap: ((KbdOption) -> Unit)? = null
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
                    textSize = 12f * density
                    typeface = Typeface.DEFAULT
                }
            private var cell: KbdCell? = null

            init {
                isClickable = true
                setOnClickListener {
                    cell?.let {
                        HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                        onTap?.invoke(it.option)
                    }
                }
            }

            fun bind(value: KbdCell) {
                cell = value
                invalidate()
            }

            override fun onMeasure(
                widthMeasureSpec: Int,
                heightMeasureSpec: Int,
            ) {
                setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), cellH)
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val value = cell ?: return
                val w = width.toFloat()
                val h = height.toFloat()
                val cx = w / 2f
                val radius = 29f * density
                val cy = (10f * density) + radius
                val accent = value.checked
                val ink = if (accent) ImeTheme.accentText else ImeTheme.inkSecondary

                // 纯白圆底
                capPaint.color = ImeTheme.card
                canvas.drawCircle(cx, cy, radius, capPaint)

                // 选中：圆外 2.5dp 品牌薄荷绿环
                if (accent) {
                    strokePaint.color = ImeTheme.accent
                    strokePaint.strokeWidth = 2.5f * density
                    canvas.drawCircle(cx, cy, radius + 1.25f * density, strokePaint)
                }

                // 居中线框图标
                val iconSize = 26f * density
                iconBox.set(cx - iconSize / 2f, cy - iconSize / 2f, cx + iconSize / 2f, cy + iconSize / 2f)
                strokePaint.color = ink
                strokePaint.strokeWidth = 1.8f * density
                GlyphArt.draw(canvas, value.option.glyph, iconBox, ink, 1.8f * density, strokePaint, capPaint)

                // 下方居中短标题
                labelPaint.color = ink
                val fm = labelPaint.fontMetrics
                val baseline = (cy + radius + 8f * density) - fm.ascent
                val maxW = (w - 8f * density).coerceAtLeast(1f)
                val text = value.option.label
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

        private companion object {
            const val COLUMNS = 4
        }
    }
}
