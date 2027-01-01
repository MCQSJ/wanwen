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
                    WanwenTheme.canvas,
                    WanwenTheme.canvas,
                    WanwenTheme.canvas,
                    WanwenTheme.canvas,
                    (0xF5 shl 24) or (WanwenTheme.canvas and 0x00FFFFFF),
                    WanwenTheme.canvas and 0x00FFFFFF,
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
 * 注意：选中胶囊在 [inner] 的 `dispatchDraw` 中直接按浮点坐标与拉伸比例绘制，
 * 不依赖子 View 布局，彻底杜绝指示器 width=0 丢失与 `setTypeface` 触发的闪烁。
 */
class BottomNav(
    context: Context,
    @Suppress("UNUSED_PARAMETER") source: () -> View,
) : FrameLayout(context) {
    private val pillBg = LiquidGlassPillDrawable(context)
    private var pillFraction = 0f
    private var currentStretchX = 1f
    private var currentStretchY = 1f
    private var liquidIntensity = 0f
    var useHardwareLens: Boolean = false
    var onLiquidLensUpdate: ((cx: Float, cy: Float, halfW: Float, halfH: Float, radius: Float, intensity: Float) -> Unit)? = null

    private val inner =
        object : FrameLayout(context) {
            init {
                clipChildren = false
                clipToPadding = false
            }

            override fun dispatchDraw(canvas: android.graphics.Canvas) {
                if (items > 0 && width > 0 && height > 0) {
                    val iw = width.toFloat()
                    val ih = height.toFloat()
                    val slot = iw / items
                    val insetX = dp(1f).toFloat()
                    val basePillW = (slot - insetX * 2f).coerceAtLeast(1f)
                    val clamped = pillFraction.coerceIn(0f, (items - 1).toFloat())
                    val centerX = insetX + slot * clamped + basePillW / 2f
                    val centerY = ih / 2f
                    val drawW = (basePillW * currentStretchX).coerceAtMost(iw)
                    val drawH = ih * currentStretchY
                    val pad = dp(4f).toFloat()
                    val left = (centerX - drawW / 2f).coerceIn(-pad, (iw - drawW + pad).coerceAtLeast(-pad))
                    val top = centerY - drawH / 2f
                    pillBg.setCornerRadius(drawH / 2f)
                    pillBg.setLiquidIntensity(if (useHardwareLens) 0f else liquidIntensity)
                    pillBg.alpha =
                        if (useHardwareLens) {
                            ((1f - liquidIntensity) * 255f).roundToInt().coerceIn(0, 255)
                        } else {
                            255
                        }
                    pillBg.setBounds(
                        left.roundToInt(),
                        top.roundToInt(),
                        (left + drawW).roundToInt(),
                        (top + drawH).roundToInt(),
                    )
                    pillBg.draw(canvas)
                    if (useHardwareLens) {
                        onLiquidLensUpdate?.invoke(
                            this@BottomNav.paddingLeft + left + drawW / 2f,
                            this@BottomNav.paddingTop + top + drawH / 2f,
                            drawW / 2f,
                            drawH / 2f,
                            drawH / 2f,
                            liquidIntensity,
                        )
                    }
                }
                super.dispatchDraw(canvas)
            }
        }
    private val row =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
    private val tabIcons = mutableListOf<WanwenIcon>()
    private val icons = mutableListOf<android.widget.ImageView>()
    private val labels = mutableListOf<TextView>()
    private var selected = 0
    private var items = 0
    private var pillAnimator: ValueAnimator? = null
    private var scaleAnimator: ValueAnimator? = null
    private var onSelectCallback: ((Int) -> Unit)? = null
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var dragDownX = 0f
    private var lastDragX = 0f
    private var isDragging = false
    private var externalDragging = false
    private var dragIndex = -1
    private var lastVisualSelected = -1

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
        this.pillFraction = selected.toFloat()
        this.lastVisualSelected = selected
        this.onSelectCallback = onSelect
        items = specs.size
        tabIcons.clear()
        icons.clear()
        labels.clear()
        row.removeAllViews()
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
        paintSelection(selected)
        inner.invalidate()
    }

    fun select(index: Int) {
        choose(index.coerceIn(0, (items - 1).coerceAtLeast(0)))
    }

    /** 供根页左右滑动手势与底栏自身拖动共用：实时移动液态玻璃胶囊并按位移产生水滴拉长 */
    fun setDragFraction(
        fraction: Float,
        velocityHint: Float = 0f,
        isExternal: Boolean = false,
    ) {
        if (items <= 0) return
        val iw = inner.width.toFloat().coerceAtLeast(1f)
        if (isExternal) externalDragging = true
        val clamped = fraction.coerceIn(0f, (items - 1).toFloat())
        val slot = iw / items
        pillAnimator?.cancel()
        pillAnimator = null
        scaleAnimator?.cancel()
        scaleAnimator = null
        pillFraction = clamped
        liquidIntensity += (1f - liquidIntensity) * 0.45f
        val normSpeed = (kotlin.math.abs(velocityHint) / slot * 0.65f).coerceIn(0f, 0.22f)
        val desiredSX = 1.08f + normSpeed
        val desiredSY = (1.30f - (desiredSX - 1f) * 0.22f).coerceIn(1.22f, 1.32f)
        currentStretchX += (desiredSX - currentStretchX) * 0.35f
        currentStretchY += (desiredSY - currentStretchY) * 0.35f
        val nearest = clamped.roundToInt().coerceIn(0, items - 1)
        if (nearest != lastVisualSelected) {
            lastVisualSelected = nearest
            paintSelection(nearest)
        }
        inner.invalidate()
    }

    /** 结束来自根页滑页的联动拖动并弹性吸附至目标格 */
    fun endExternalDrag(targetIndex: Int) {
        externalDragging = false
        val target = targetIndex.coerceIn(0, (items - 1).coerceAtLeast(0))
        selected = target
        lastVisualSelected = target
        releaseLiquidScale()
        paintSelection(target)
        animateTo(target)
    }

    private fun releaseLiquidScale() {
        val startSX = currentStretchX
        val startSY = currentStretchY
        val startLiq = liquidIntensity
        scaleAnimator?.cancel()
        val ms = WanwenTheme.duration(context, 260L)
        if (ms == 0L) {
            currentStretchX = 1f
            currentStretchY = 1f
            liquidIntensity = 0f
            inner.invalidate()
            return
        }
        scaleAnimator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = ms
                interpolator = OvershootInterpolator(1.05f)
                addUpdateListener {
                    val p = it.animatedValue as Float
                    currentStretchX = startSX + (1f - startSX) * p
                    currentStretchY = startSY + (1f - startSY) * p
                    liquidIntensity = (startLiq * (1f - p)).coerceIn(0f, 1f)
                    inner.invalidate()
                }
                start()
            }
    }

    override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (items <= 1) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                dragDownX = ev.x
                lastDragX = ev.x
                isDragging = false
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.abs(ev.x - dragDownX) > touchSlop) {
                    isDragging = true
                    lastDragX = ev.x
                    dragIndex = selected
                    lastVisualSelected = selected
                    parent?.requestDisallowInterceptTouchEvent(true)
                    scaleAnimator?.cancel()
                    liquidIntensity += (1f - liquidIntensity) * 0.35f
                    inner.invalidate()
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (items <= 1) return super.onTouchEvent(event)
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!isDragging && kotlin.math.abs(event.x - dragDownX) > touchSlop) {
                    isDragging = true
                    lastDragX = event.x
                    dragIndex = selected
                    lastVisualSelected = selected
                    scaleAnimator?.cancel()
                    liquidIntensity += (1f - liquidIntensity) * 0.35f
                    inner.invalidate()
                }
                if (isDragging) {
                    val iw = inner.width.toFloat().coerceAtLeast(1f)
                    val slot = iw / items
                    val localX = event.x - paddingLeft
                    val frac = ((localX - slot / 2f) / slot).coerceIn(0f, (items - 1).toFloat())
                    val stepDx = event.x - lastDragX
                    lastDragX = event.x
                    setDragFraction(frac, velocityHint = stepDx, isExternal = false)
                    val nearest = frac.roundToInt().coerceIn(0, items - 1)
                    if (nearest != dragIndex) {
                        dragIndex = nearest
                        com.osfans.trime.wanwen.HapticEngine.perform(
                            context,
                            this,
                            com.osfans.trime.wanwen.HapticMode.SLIGHT,
                            com.osfans.trime.wanwen.HapticRole.TICK,
                        )
                    }
                    return true
                }
            }
            android.view.MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    val target = dragIndex.coerceIn(0, items - 1)
                    isDragging = false
                    dragIndex = -1
                    lastVisualSelected = target
                    releaseLiquidScale()
                    if (target != selected) {
                        selected = target
                        paintSelection(target)
                        animateTo(target)
                        onSelectCallback?.invoke(target)
                    } else {
                        paintSelection(target)
                        animateTo(target)
                    }
                    return true
                }
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    isDragging = false
                    dragIndex = -1
                    lastVisualSelected = selected
                    releaseLiquidScale()
                    paintSelection(selected)
                    animateTo(selected)
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    private fun choose(index: Int) {
        if (selected == index) {
            paintSelection(index)
            if (!isDragging && !externalDragging) animateTo(index)
            return
        }
        selected = index
        lastVisualSelected = index
        paintSelection(index)
        animateTo(index)
    }

    private fun paintSelection(activeIndex: Int = selected) {
        icons.forEachIndexed { i, iv ->
            val active = i == activeIndex
            val tint = if (active) WanwenTheme.ink else WanwenTheme.dockInactiveInk
            iv.setImageDrawable(hyperGlyphDrawable(context, tabIcons[i], tint, filled = active))
            labels[i].setTextColor(tint)
            labels[i].typeface = WanwenTheme.typeface(context, if (active) 600 else 500)
        }
    }

    override fun onDetachedFromWindow() {
        pillAnimator?.cancel()
        pillAnimator = null
        scaleAnimator?.cancel()
        scaleAnimator = null
        if (useHardwareLens) onLiquidLensUpdate?.invoke(0f, 0f, 0f, 0f, 0f, 0f)
        super.onDetachedFromWindow()
    }

    private fun animateTo(targetIndex: Int) {
        val target = targetIndex.toFloat()
        val start = pillFraction
        val ms = WanwenTheme.duration(context, WanwenTheme.T_PAGE)
        pillAnimator?.cancel()
        if (ms == 0L || kotlin.math.abs(target - start) < 0.001f) {
            pillFraction = target
            inner.invalidate()
            return
        }
        pillAnimator =
            ValueAnimator.ofFloat(start, target).apply {
                duration = ms
                interpolator = OvershootInterpolator(0.55f)
                addUpdateListener {
                    pillFraction = it.animatedValue as Float
                    inner.invalidate()
                }
                start()
            }
    }

    fun setDocked(@Suppress("UNUSED_PARAMETER") docked: Boolean) = Unit

    fun refresh() = inner.invalidate()
}

fun View.pageTitle(text: String): TextView = context.pageTitle(text)

/** 根页大标题：与分组标题统一 4dp 左缩进，一屏只出现一处 */
fun Context.pageTitle(text: String): TextView =
    this.text(text, WanwenTheme.display, WanwenTheme.ink).apply {
        setPadding(dp(4), dp(WanwenTheme.S2), 0, dp(WanwenTheme.S4))
    }
