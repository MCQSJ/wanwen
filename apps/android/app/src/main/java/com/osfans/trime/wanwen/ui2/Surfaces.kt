/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.drawable.DrawableCompat
import kotlin.math.roundToInt

/** 纯白 22dp 零描边卡片，1.5dp 柔和冷灰环境投影 */
open class SquircleCard(
    context: Context,
    paddingDp: Int = WanwenTheme.PAD_CARD,
) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        background = shape(context, WanwenTheme.card, WanwenTheme.R_CARD)
        roundOutline(WanwenTheme.R_CARD)
        elevation = dp(WanwenTheme.ELEV_CARD).toFloat()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineAmbientShadowColor = WanwenTheme.shadowAmbient
            outlineSpotShadowColor = WanwenTheme.shadowSpot
        }
        setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
        clipChildren = false
    }
}

fun View.sectionHeader(text: String): TextView = context.sectionHeader(text)

/** 分组标题：13sp / #7A7E87 / 与页面大标题统一 4dp 左缩进，彻底消除对齐冲突 */
fun Context.sectionHeader(text: String): TextView =
    this.text(text, WanwenTheme.label, WanwenTheme.inkTitle).apply {
        setPadding(dp(4), 0, 0, 0)
    }

/** 顶栏基座：56dp FrameLayout + 5 段丝滑渐隐雾化底，左圆钮 / 正中标题 / 右可选圆钮几何同轴 */
open class HyperTopBar(
    context: Context,
    title: String,
    onBack: (() -> Unit)? = null,
    rightAction: Pair<WanwenIcon, () -> Unit>? = null,
) : FrameLayout(context) {
    val titleView =
        context.text(title, WanwenTheme.section, WanwenTheme.ink).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
    private val inner = FrameLayout(context)

    private var rightButton: View? = null

    init {
        clipChildren = false
        clipToPadding = false
        background =
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    0xFFF5F6F8.toInt(),
                    0xFFF5F6F8.toInt(),
                    0xFFF5F6F8.toInt(),
                    0xFFF5F6F8.toInt(),
                    0xF5F5F6F8.toInt(),
                    0x00F5F6F8,
                ),
            )
        inner.clipChildren = false
        inner.clipToPadding = false
        inner.setPadding(dp(16), 0, dp(16), 0)
        onBack?.let { cb ->
            inner.addView(
                context.hyperCircleButton(WanwenIcon.ARROW_LEFT, "返回", cb),
                LayoutParams(dp(42), dp(42), Gravity.START or Gravity.CENTER_VERTICAL),
            )
        }
        inner.addView(
            titleView,
            LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ).apply {
                marginStart = dp(60)
                marginEnd = dp(60)
            },
        )
        rightAction?.let { (icon, cb) ->
            setRightAction(icon, "更多", cb)
        }
        addView(inner, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(WanwenTheme.H_TOPBAR), Gravity.BOTTOM))
    }

    /** 右上角固定同款 42dp 圆形玻璃按钮（与左上返回按钮严格对称） */
    fun setRightAction(
        icon: WanwenIcon,
        contentDesc: String,
        onClick: () -> Unit,
    ) {
        rightButton?.let { inner.removeView(it) }
        val btn = context.hyperCircleButton(icon, contentDesc, onClick)
        rightButton = btn
        inner.addView(btn, LayoutParams(dp(42), dp(42), Gravity.END or Gravity.CENTER_VERTICAL))
    }

    fun clearRightAction() {
        rightButton?.let { inner.removeView(it) }
        rightButton = null
    }
}

/** 二级页顶栏：HyperTopBar + 动态标题，保持既有页面接口 */
class PageHeader(
    context: Context,
    title: String,
    @Suppress("UNUSED_PARAMETER") source: () -> View,
    onBack: () -> Unit,
) : HyperTopBar(context, title, onBack) {
    var titleText: String
        get() = titleView.text.toString()
        set(value) {
            titleView.text = value
        }

    init {
        // 二级页未滚动时顶栏只留返回圆钮与右侧按钮，正中标题等滚动后再淡入
        titleView.alpha = 0f
    }

    fun applyTopInset(@Suppress("UNUSED_PARAMETER") statusBar: Int) = Unit

    fun refresh() = Unit

    /** HyperOS 滚动折叠进度：0 = 大标题完全可见，1 = 顶栏标题完全淡入 */
    fun setCollapseProgress(t: Float) {
        val p = t.coerceIn(0f, 1f)
        titleView.alpha = p
        titleView.translationY = (1f - p) * dp(6)
    }
}

/**
 * 底部悬浮药丸底栏：双层高光柔光玻璃、62dp、4 等宽 Tab、四周严格等距同心的选中内嵌胶囊。
 *
 * 注意：`pill` 位于 `inner` 内部，坐标系原点已是 `(0, 0)`（已扣除外层 `4dp` padding），
 * 因此 `pill` 必须严格按 `inner.width / inner.height` 排版，绝不再二次叠加 `pad`！
 */
class BottomNav(
    context: Context,
    @Suppress("UNUSED_PARAMETER") source: () -> View,
) : FrameLayout(context) {
    private val inner = FrameLayout(context)
    private val row =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
    private val pillBg =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(0x16101828)
            setStroke(dp(0.5f).coerceAtLeast(1), 0x18FFFFFF)
        }
    private val pill = View(context).apply { background = pillBg }
    private val tabIcons = mutableListOf<WanwenIcon>()
    private val icons = mutableListOf<android.widget.ImageView>()
    private val labels = mutableListOf<TextView>()
    private var selected = 0
    private var items = 0
    private var pillAnimator: ValueAnimator? = null

    init {
        clipChildren = false
        clipToPadding = false
        background = GlassSurfaceDrawable(context, dp(30f).toFloat(), hasBlurBackdrop = true)
        roundOutline(30f)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        addView(inner, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        inner.addView(
            row,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    fun setItems(
        specs: List<Pair<WanwenIcon, String>>,
        selected: Int,
        onSelect: (Int) -> Unit,
    ) {
        this.selected = selected
        items = specs.size
        tabIcons.clear()
        icons.clear()
        labels.clear()
        row.removeAllViews()
        inner.removeAllViews()
        inner.addView(pill, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        inner.addView(
            row,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        specs.forEachIndexed { index, (icon, label) ->
            tabIcons += icon
            val iv =
                android.widget.ImageView(context).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    isClickable = false
                    isFocusable = false
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            val tv =
                context.text(label, WanwenTheme.micro, WanwenTheme.inkSecondary).apply {
                    gravity = Gravity.CENTER
                }
            icons += iv
            labels += tv
            val item =
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    contentDescription = label
                    setOnClickListener {
                        choose(index)
                        onSelect(index)
                    }
                    addView(iv, LinearLayout.LayoutParams(dp(22), dp(22)).apply { gravity = Gravity.CENTER_HORIZONTAL })
                    addView(
                        tv,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            topMargin = dp(2)
                        },
                    )
                }
            row.addView(
                item,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
        }
        paintSelection()
        requestLayout()
    }

    fun select(index: Int) {
        choose(index.coerceIn(0, (items - 1).coerceAtLeast(0)))
    }

    private fun choose(index: Int) {
        if (selected == index) return
        selected = index
        paintSelection()
        animatePill()
    }

    private fun paintSelection() {
        icons.forEachIndexed { i, iv ->
            val active = i == selected
            val tint = if (active) WanwenTheme.ink else 0xFF555963.toInt()
            iv.setImageDrawable(hyperGlyphDrawable(context, tabIcons[i], tint, filled = active))
            labels[i].setTextColor(tint)
            labels[i].typeface = WanwenTheme.typeface(context, if (active) 600 else 500)
        }
    }

    override fun onLayout(
        changed: Boolean,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ) {
        super.onLayout(changed, l, t, r, b)
        layoutPillImmediate()
    }

    private fun layoutPillImmediate() {
        if (items == 0) return
        val iw = inner.width.toFloat()
        val ih = inner.height.toFloat()
        if (iw <= 0f || ih <= 0f) return
        val slot = iw / items
        val insetX = dp(1f).toFloat()
        val pillW = (slot - insetX * 2f).coerceAtLeast(0f)
        val maxX = (iw - pillW).coerceAtLeast(0f)
        val targetX = (insetX + slot * selected).coerceIn(0f, maxX)
        pillBg.cornerRadius = ih / 2f
        pillAnimator?.cancel()
        pillAnimator = null
        pill.translationX = 0f
        pill.layout(
            targetX.roundToInt(),
            0,
            (targetX + pillW).roundToInt(),
            ih.roundToInt(),
        )
    }

    override fun onDetachedFromWindow() {
        pillAnimator?.cancel()
        pillAnimator = null
        super.onDetachedFromWindow()
    }

    private fun animatePill() {
        val iw = inner.width.toFloat()
        val ih = inner.height.toFloat()
        if (items == 0 || iw <= 0f || ih <= 0f) return
        val slot = iw / items
        val insetX = dp(1f).toFloat()
        val pillW = (slot - insetX * 2f).coerceAtLeast(0f)
        val maxX = (iw - pillW).coerceAtLeast(0f)
        val target = (insetX + slot * selected).coerceIn(0f, maxX)
        val baseLeft = pill.left.toFloat()
        val currentX = baseLeft + pill.translationX
        val ms = WanwenTheme.duration(context, WanwenTheme.T_PAGE)
        pillAnimator?.cancel()
        if (ms == 0L) {
            pill.translationX = target - baseLeft
            return
        }
        pillAnimator =
            ValueAnimator.ofFloat(currentX, target).apply {
                duration = ms
                interpolator = OvershootInterpolator(0.55f)
                addUpdateListener {
                    val x = (it.animatedValue as Float).coerceIn(0f, maxX)
                    pill.translationX = x - baseLeft
                }
                start()
            }
    }

    fun setDocked(@Suppress("UNUSED_PARAMETER") docked: Boolean) = Unit

    fun refresh() = Unit
}

fun View.pageTitle(text: String): TextView = context.pageTitle(text)

/** 根页大标题：与分组标题统一 4dp 左缩进，一屏只出现一处 */
fun Context.pageTitle(text: String): TextView =
    this.text(text, WanwenTheme.display, WanwenTheme.ink).apply {
        setPadding(dp(4), dp(WanwenTheme.S2), 0, dp(WanwenTheme.S4))
    }
