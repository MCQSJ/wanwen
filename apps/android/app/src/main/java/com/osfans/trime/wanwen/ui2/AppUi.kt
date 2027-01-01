/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.rime.RimeCompat
import com.osfans.trime.wanwen.ui2.model.SettingsCatalog
import com.osfans.trime.wanwen.ui2.pages.*

/** 屏幕能对宿主做的事：导航、提示、设置读写；不直接碰 Activity 的内部状态 */
interface AppHost {
    val activity: Activity

    fun navigate(route: String)

    /** 支持根页（home / keyboard / me）与子路由的统一跳转入口 */
    fun openRoute(route: String)

    fun back(): Boolean

    fun toast(text: String)

    /** 切到根页：0 首页 / 1 键盘 / 2 我的 */
    fun switchRoot(index: Int)

    val settings: WanwenSettings

    /** 打开系统文件选择器；选中后回调 uri（取消不回调） */
    fun pickFile(
        mime: String,
        onPicked: (android.net.Uri) -> Unit,
    )
}

/**
 * 一屏的骨架：滚动内容 + （二级页）玻璃顶栏 + 安全区内距。
 *
 * 根页用大标题，二级页用左上返回 + 标题；标题不重复出现在内容里。
 */
abstract class WanwenScreen(
    protected val host: AppHost,
    val route: String,
    val isRoot: Boolean,
    title: String = "",
) : FrameLayout(host.activity) {
    protected val ctx: Context = host.activity
    protected val scroll =
        ScrollView(host.activity).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(WanwenTheme.canvas)
        }
    protected val column = host.activity.column()
    private val header: PageHeader? =
        if (isRoot) {
            null
        } else {
            PageHeader(host.activity, title, { scroll }) { host.back() }
        }
    private var statusBar = -1
    private var bottomInset = -1
    private var headerHeight = 0
    private val collapsedTitle: android.widget.TextView? =
        if (isRoot) {
            null
        } else {
            host.activity.pageTitle(title).apply {
                pivotX = 0f
                pivotY = 0f
                setPadding(dp(WanwenTheme.PAD_PAGE) + dp(4), dp(4), dp(WanwenTheme.PAD_PAGE), dp(8))
            }
        }
    private val rootTopScrim: View? =
        if (!isRoot) {
            null
        } else {
            View(host.activity).apply {
                alpha = 0f
                isClickable = false
                isFocusable = false
                background =
                    android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            WanwenTheme.canvas,
                            WanwenTheme.canvas,
                            (0xE8 shl 24) or (WanwenTheme.canvas and 0x00FFFFFF),
                            (0x88 shl 24) or (WanwenTheme.canvas and 0x00FFFFFF),
                            WanwenTheme.canvas and 0x00FFFFFF,
                        ),
                    )
            }
        }

    init {
        setBackgroundColor(WanwenTheme.canvas)
        column.setPadding(dp(WanwenTheme.PAD_PAGE), dp(WanwenTheme.S2), dp(WanwenTheme.PAD_PAGE), 0)
        if (collapsedTitle != null) {
            // 大标题放在列外层：wrapper 不再重复加 PAD_PAGE，避免二级页内容被双倍边距挤窄
            val wrapper =
                android.widget.LinearLayout(host.activity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    clipChildren = false
                    clipToPadding = false
                }
            wrapper.addView(
                collapsedTitle,
                android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            wrapper.addView(
                column,
                android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            scroll.addView(
                wrapper,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        } else {
            scroll.addView(
                column,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        addView(
            scroll,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        if (header != null) {
            addView(
                header,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(WanwenTheme.H_TOPBAR)).apply {
                    gravity = android.view.Gravity.TOP
                },
            )
        }
        if (rootTopScrim != null) {
            addView(
                rootTopScrim,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                    gravity = android.view.Gravity.TOP
                },
            )
        }
        // 滚动发生在 ScrollView 上，通知宿主重取样底部毛玻璃导航并驱动顶部标题折叠/雾化蒙版
        scroll.viewTreeObserver.addOnScrollChangedListener {
            header?.refresh()
            updateCollapseTitle()
            onScrolled?.invoke()
        }
        scroll.post { updateCollapseTitle() }
    }

    /** 可选的 RecyclerView 虚拟滚动容器（启用后自动隐藏 ScrollView，共用折叠顶栏与安全区） */
    protected var virtualRecycler: androidx.recyclerview.widget.RecyclerView? = null
    private var virtualScrollOffset = 0

    /** HyperOS 折叠大标题与防状态栏重叠雾化蒙版：一级根页与二级页统一丝滑联动 */
    private fun updateCollapseTitle() {
        val offset = if (virtualRecycler != null) virtualScrollOffset else scroll.scrollY
        updateCollapseTitleForOffset(offset)
    }

    private fun updateCollapseTitleForOffset(scrollOffset: Int) {
        val dist = dp(44).toFloat().coerceAtLeast(1f)
        val t = (scrollOffset / dist).coerceIn(0f, 1f)
        if (isRoot) {
            rootTopScrim?.alpha = (scrollOffset / dp(28).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
            val rootTitle = column.getChildAt(0) as? android.widget.TextView
            rootTitle?.let { tv ->
                tv.pivotX = 0f
                tv.pivotY = 0f
                tv.alpha = 1f - t
                tv.translationY = -dp(8).toFloat() * t
                val scale = 1f - 0.03f * t
                tv.scaleX = scale
                tv.scaleY = scale
            }
            return
        }
        val h = header ?: return
        h.setCollapseProgress(t)
        collapsedTitle?.let { tv ->
            tv.alpha = 1f - t
            tv.translationY = -dp(10).toFloat() * t
            val scale = 1f - 0.04f * t
            tv.scaleX = scale
            tv.scaleY = scale
        }
    }

    /** 将二级页切换为 RecyclerView 虚拟滚动宿主（无嵌套 ScrollView，复用 HyperOS 折叠顶栏与安全区） */
    protected fun attachVirtualList(rv: androidx.recyclerview.widget.RecyclerView) {
        virtualRecycler?.let { removeView(it) }
        virtualRecycler = rv
        virtualScrollOffset = 0
        scroll.visibility = View.GONE
        collapsedTitle?.visibility = View.GONE
        rv.clipToPadding = false
        rv.setBackgroundColor(WanwenTheme.canvas)
        val topPad = (if (headerHeight > 0) headerHeight else dp(WanwenTheme.H_TOPBAR)) + dp(WanwenTheme.S2)
        val botPad = if (bottomInset >= 0) bottomInset else 0
        rv.setPadding(dp(WanwenTheme.PAD_PAGE), topPad, dp(WanwenTheme.PAD_PAGE), botPad)
        rv.addOnScrollListener(
            object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                override fun onScrolled(
                    recyclerView: androidx.recyclerview.widget.RecyclerView,
                    dx: Int,
                    dy: Int,
                ) {
                    virtualScrollOffset = (virtualScrollOffset + dy).coerceAtLeast(0)
                    if (recyclerView.computeVerticalScrollOffset() == 0) {
                        virtualScrollOffset = 0
                    }
                    header?.refresh()
                    updateCollapseTitleForOffset(virtualScrollOffset)
                    this@WanwenScreen.onScrolled?.invoke()
                }
            },
        )
        addView(
            rv,
            0,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    protected fun setVirtualHeaderTitleView(tv: android.widget.TextView?) {
        tv?.pivotX = 0f
        tv?.pivotY = 0f
    }

    internal var onScrolled: (() -> Unit)? = null

    private var mounted = false

    /**
     * 铺内容。
     *
     * **不能放在构造函数里调 `build()`**：Kotlin 先跑父类构造，子类的属性这时还是 null，
     * 一 `addView` 就崩「Cannot add a null child view」。由宿主在创建完实例后显式挂载。
     */
    fun mount() {
        if (mounted) return
        mounted = true
        build()
    }

    /** 子类在这里铺页面内容（只允许用 ui2 组件与 token） */
    protected abstract fun build()

    /** 二级页右上角固定同款圆形按钮（如导入 `+`），不随列表滚动 */
    protected fun setTopBarAction(
        icon: WanwenIcon,
        contentDesc: String,
        onClick: () -> Unit,
    ) {
        header?.setRightAction(icon, contentDesc, onClick)
    }

    /** 页面重新可见时刷新真实值（登录回来 / 别的页面改过设置） */
    open fun onShown() = Unit

    /** 软键盘收起时回调：仅根页默认刷新，避免搜索页等子页反向重新弹起键盘 */
    open fun onImeClosed() {
        if (isRoot) onShown()
    }

    fun applyInsets(
        statusBarPx: Int,
        bottomPx: Int,
    ) {
        if (statusBarPx == statusBar && bottomPx == bottomInset) return
        statusBar = statusBarPx
        bottomInset = bottomPx
        if (isRoot) {
            rootTopScrim?.let { scrim ->
                (scrim.layoutParams as? LayoutParams)?.let { lp ->
                    lp.height = statusBarPx + dp(36)
                    scrim.layoutParams = lp
                }
            }
            column.setPadding(
                dp(WanwenTheme.PAD_PAGE),
                dp(WanwenTheme.S2) + statusBarPx,
                dp(WanwenTheme.PAD_PAGE),
                bottomPx,
            )
            scroll.post { updateCollapseTitle() }
        } else {
            headerHeight = dp(WanwenTheme.H_TOPBAR) + statusBarPx
            header?.let {
                (it.layoutParams as? LayoutParams)?.let { lp ->
                    lp.height = headerHeight
                    it.layoutParams = lp
                }
                it.applyTopInset(statusBarPx)
            }
            scroll.setPadding(0, headerHeight, 0, 0)
            column.setPadding(
                dp(WanwenTheme.PAD_PAGE),
                dp(WanwenTheme.S2),
                dp(WanwenTheme.PAD_PAGE),
                bottomPx,
            )
            virtualRecycler?.setPadding(
                dp(WanwenTheme.PAD_PAGE),
                headerHeight + dp(WanwenTheme.S2),
                dp(WanwenTheme.PAD_PAGE),
                bottomPx,
            )
            scroll.post { updateCollapseTitle() }
        }
    }

    /** 内容换过之后（异步加载完）把滚动位置与玻璃都对齐一次 */
    protected fun refreshHeader() {
        header?.refresh()
        updateCollapseTitle()
    }
}

/**
 * App 壳：根页（首页 / 键盘 / 我的）+ 二级页栈 + 悬浮底部导航。
 *
 * 三条硬规则：
 * 1. **不用 ViewPager2**：底部导航横滑会和二级页里的滑动打架，根页只做显隐；
 * 2. 根页与二级页的 View 都缓存，切回来滚动位置还在（重建会丢）；
 * 3. 二级页隐藏底部导航，返回逐层（系统返回先退二级页，再退到首页）。
 */
class WanwenAppUi(
    hostActivity: Activity,
    private val onLogin: () -> Unit,
    private val onLoggedOut: () -> Unit,
) : FrameLayout(hostActivity),
    AppHost {
    override val activity: Activity = hostActivity
    override val settings: WanwenSettings = WanwenSettings(activity)

    private val rootHost =
        SwipeRootHost(hostActivity).apply {
            setBackgroundColor(WanwenTheme.canvas)
            clipChildren = false
        }

    /** 根页横向跟手滑动宿主：仅在无二级页时接管明显横向手势，实时联动底栏液态玻璃胶囊 */
    private inner class SwipeRootHost(
        context: android.content.Context,
    ) : FrameLayout(context) {
        private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var lastMoveX = 0f
        private var downY = 0f
        private var dragging = false
        private var startIdx = 0
        private var neighborIdx = -1
        private var velocityTracker: android.view.VelocityTracker? = null

        override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
            if (stack.isNotEmpty()) return false
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    lastMoveX = ev.x
                    downY = ev.y
                    dragging = false
                    startIdx = currentRootIndex()
                    neighborIdx = -1
                    velocityTracker?.recycle()
                    velocityTracker = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (kotlin.math.abs(dx) > touchSlop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) {
                        dragging = true
                        lastMoveX = ev.x
                        return true
                    }
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL,
                -> {
                    velocityTracker?.recycle()
                    velocityTracker = null
                    dragging = false
                }
            }
            return false
        }

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (stack.isNotEmpty() || !dragging) return super.onTouchEvent(event)
            val w = width.toFloat().coerceAtLeast(1f)
            velocityTracker?.addMovement(event)
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_MOVE -> {
                    val rawDx = event.x - downX
                    val wantDir = if (rawDx < 0f) 1 else -1
                    val candidate = startIdx + wantDir
                    val curView = roots[startIdx] ?: return true
                    if (candidate in 0..3) {
                        if (neighborIdx != candidate) {
                            if (neighborIdx in 0..3 && neighborIdx != startIdx) {
                                roots[neighborIdx]?.apply {
                                    translationX = 0f
                                    visibility = View.GONE
                                }
                            }
                            neighborIdx = candidate
                            ensureRootMounted(candidate)
                            roots[candidate]?.visibility = View.VISIBLE
                        }
                        curView.translationX = rawDx
                        roots[candidate]?.translationX = if (wantDir > 0) w + rawDx else -w + rawDx
                        val stepDx = event.x - lastMoveX
                        lastMoveX = event.x
                        nav.setDragFraction(
                            (startIdx - rawDx / w).coerceIn(0f, 3f),
                            velocityHint = stepDx * 0.4f,
                            isExternal = true,
                        )
                    } else {
                        if (neighborIdx in 0..3 && neighborIdx != startIdx) {
                            roots[neighborIdx]?.apply {
                                translationX = 0f
                                visibility = View.GONE
                            }
                            neighborIdx = -1
                        }
                        curView.translationX = rawDx * 0.28f
                        val stepDx = event.x - lastMoveX
                        lastMoveX = event.x
                        nav.setDragFraction(startIdx.toFloat(), velocityHint = stepDx * 0.12f, isExternal = true)
                    }
                    return true
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL,
                -> {
                    val rawDx = event.x - downX
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null
                    dragging = false

                    val curView = roots[startIdx]
                    val target = neighborIdx
                    val thresholdDx = w * 0.22f
                    val thresholdVx = 600f * resources.displayMetrics.density
                    val commit =
                        event.actionMasked == android.view.MotionEvent.ACTION_UP &&
                            target in 0..3 &&
                            (kotlin.math.abs(rawDx) > thresholdDx || (kotlin.math.abs(vx) > thresholdVx && rawDx * vx > 0f))

                    if (commit && curView != null) {
                        val nextView = roots[target]
                        val curEnd = if (target > startIdx) -w else w
                        curView.animate().cancel()
                        nextView?.animate()?.cancel()
                        curView.animate()
                            .translationX(curEnd)
                            .setDuration(180L)
                            .setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
                            .withEndAction {
                                curView.translationX = 0f
                                nextView?.translationX = 0f
                                switchRootInternal(target, animate = false)
                            }
                            .start()
                        nextView?.animate()
                            ?.translationX(0f)
                            ?.setDuration(180L)
                            ?.setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
                            ?.start()
                        nav.endExternalDrag(target)
                    } else {
                        curView?.animate()?.cancel()
                        curView?.animate()
                            ?.translationX(0f)
                            ?.setDuration(180L)
                            ?.setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
                            ?.start()
                        if (target in 0..3 && target != startIdx) {
                            val nextView = roots[target]
                            val backEnd = if (target > startIdx) w else -w
                            nextView?.animate()?.cancel()
                            nextView?.animate()
                                ?.translationX(backEnd)
                                ?.setDuration(180L)
                                ?.setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
                                ?.withEndAction {
                                    nextView.translationX = 0f
                                    nextView.visibility = View.GONE
                                }
                                ?.start()
                        }
                        nav.endExternalDrag(startIdx)
                    }
                    neighborIdx = -1
                    return true
                }
            }
            return true
        }
    }
    private val navHalo = GlassHaloShadowView(hostActivity, 30f)
    private val navBlur =
        NavBackdropView(hostActivity).apply {
            visibility = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) View.VISIBLE else View.GONE
            roundOutline(30f)
        }
    private val nav =
        BottomNav(hostActivity) { rootHost }
    private val liquidLens = LiquidGlassLens(hostActivity)
    private val navWrap =
        FrameLayout(hostActivity).apply {
            clipChildren = false
            clipToPadding = false
            addView(
                navBlur,
                LayoutParams(dp(286), dp(NAV_HEIGHT_DP)).apply {
                    gravity = android.view.Gravity.CENTER
                },
            )
            addView(
                nav,
                LayoutParams(dp(286), dp(NAV_HEIGHT_DP)).apply {
                    gravity = android.view.Gravity.CENTER
                },
            )
        }
    private val roots = arrayOfNulls<WanwenScreen>(4)
    private var activeRootIndex = -1
    private val stack = ArrayDeque<WanwenScreen>()
    private val cache = LinkedHashMap<String, WanwenScreen>()

    private var statusBar = 0
    private var lastImeOpen = false
    private var systemBottom = 0
    private var imeBottom = 0
    private var sideInset = 0
    private var pendingPick: ((android.net.Uri) -> Unit)? = null
    private val blurHandler = Handler(Looper.getMainLooper())
    private var blurScheduled = false
    private var lastBlurMs = 0L
    private val blurRefresh =
        Runnable {
            blurScheduled = false
            captureNavBackdrop()
        }

    init {
        // 兼容层要拿 context/path；输入法先起来时这里是幂等空操作
        RimeCompat.init(hostActivity)
        setBackgroundColor(WanwenTheme.canvas)
        clipChildren = false
        addView(
            rootHost,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        addView(
            navHalo,
            LayoutParams(dp(286 + 36), dp(NAV_HEIGHT_DP + 36)).apply {
                gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
            },
        )
        addView(
            navWrap,
            LayoutParams(dp(286 + NAV_LENS_BLEED_DP * 2), dp(NAV_HEIGHT_DP + NAV_LENS_BLEED_DP * 2)).apply {
                gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
            },
        )
        nav.useHardwareLens = liquidLens.isSupported
        nav.onLiquidLensUpdate = { cx, cy, hw, hh, r, intensity ->
            liquidLens.applyTo(navWrap, nav.left + cx, nav.top + cy, hw, hh, r, intensity)
        }
        nav.setItems(
            listOf(
                WanwenIcon.HOME to "首页",
                WanwenIcon.KEYBOARD to "输入",
                WanwenIcon.LAYERS to "扩展",
                WanwenIcon.USER to "我的",
            ),
            0,
        ) { index -> switchRoot(index) }

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            statusBar = bars.top
            systemBottom = bars.bottom
            imeBottom = ime.bottom
            sideInset = maxOf(bars.left, bars.right)
            rootHost.setPadding(bars.left, 0, bars.right, 0)
            val docked = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            nav.setDocked(docked)
            val dockW = minOf(resources.displayMetrics.widthPixels - dp(64) - bars.left - bars.right, dp(286))
            val dockH = dp(NAV_HEIGHT_DP)
            val dockBottom = dp(12) + bars.bottom
            val lensBleed = dp(NAV_LENS_BLEED_DP)
            val bleed = dp(GlassHaloShadowView.HALO_BLEED_DP)
            (navWrap.layoutParams as? LayoutParams)?.let { lp ->
                lp.width = dockW + lensBleed * 2
                lp.height = dockH + lensBleed * 2
                lp.bottomMargin = (dockBottom - lensBleed).coerceAtLeast(0)
                navWrap.layoutParams = lp
            }
            (navBlur.layoutParams as? LayoutParams)?.let { lp ->
                lp.width = dockW
                lp.height = dockH
                lp.gravity = android.view.Gravity.CENTER
                navBlur.layoutParams = lp
            }
            (nav.layoutParams as? LayoutParams)?.let { lp ->
                lp.width = dockW
                lp.height = dockH
                lp.gravity = android.view.Gravity.CENTER
                nav.layoutParams = lp
            }
            (navHalo.layoutParams as? LayoutParams)?.let { lp ->
                lp.width = dockW + bleed * 2
                lp.height = dockH + bleed * 2
                lp.bottomMargin = (dockBottom - bleed).coerceAtLeast(0)
                navHalo.layoutParams = lp
            }

            updateChrome()
            applyInsetsToScreens()
            insets
        }
        ViewCompat.requestApplyInsets(this)
        switchRootInternal(0, animate = false)
    }

    // ---- 根页 ----

    private fun ensureRootMounted(index: Int): WanwenScreen {
        val target = index.coerceIn(0, 3)
        roots[target]?.let { return it }
        return createRoot(target).also {
            it.onScrolled = {
                nav.refresh()
                scheduleNavBackdrop()
            }
            it.mount()
            rootHost.addView(it, matchParent())
            if (stack.isEmpty()) it.applyInsets(statusBar, rootBottomInset())
            roots[target] = it
        }
    }

    override fun switchRoot(index: Int) {
        switchRootInternal(index, animate = true)
    }

    private fun switchRootInternal(
        index: Int,
        animate: Boolean,
    ) {
        val target = index.coerceIn(0, 3)
        val prevIdx = activeRootIndex
        val hadStack = stack.isNotEmpty()
        val nextScreen = ensureRootMounted(target)
        if (stack.isEmpty()) nextScreen.applyInsets(statusBar, rootBottomInset())

        // 二级页开着时切根页：先把栈清掉，返回语义才是「回到所选根页」
        while (stack.isNotEmpty()) {
            val removed = stack.removeLast()
            resetViewTransform(removed)
            rootHost.removeView(removed)
        }

        activeRootIndex = target
        val prevScreen = if (prevIdx in 0..3 && prevIdx != target) roots[prevIdx] else null
        val ms = if (animate && !hadStack && prevScreen != null) WanwenTheme.duration(context, 220L) else 0L

        if (ms > 0L && prevScreen != null) {
            roots.forEachIndexed { i, screen ->
                if (screen == null) return@forEachIndexed
                if (i != target && i != prevIdx) {
                    resetViewTransform(screen)
                    screen.visibility = View.GONE
                }
            }
            val dir = if (target > prevIdx) 1f else -1f
            val shift = dp(24).toFloat()

            prevScreen.animate().cancel()
            prevScreen.visibility = View.VISIBLE
            prevScreen.animate()
                .alpha(0f)
                .translationX(-dir * shift)
                .scaleX(0.992f)
                .scaleY(0.992f)
                .setDuration(ms)
                .setInterpolator(pageInterpolator)
                .withEndAction {
                    if (activeRootIndex != prevIdx) {
                        resetViewTransform(prevScreen)
                        prevScreen.visibility = View.GONE
                    }
                }
                .start()

            nextScreen.animate().cancel()
            nextScreen.visibility = View.VISIBLE
            nextScreen.bringToFront()
            nextScreen.alpha = 0f
            nextScreen.translationX = dir * shift
            nextScreen.scaleX = 0.992f
            nextScreen.scaleY = 0.992f
            nextScreen.animate()
                .alpha(1f)
                .translationX(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(ms)
                .setInterpolator(pageInterpolator)
                .withEndAction {
                    if (activeRootIndex == target) {
                        resetViewTransform(nextScreen)
                        if (navWrap.visibility == View.VISIBLE) {
                            navWrap.post { captureNavBackdrop() }
                        }
                    }
                }
                .start()
        } else {
            roots.forEachIndexed { i, screen ->
                resetViewTransform(screen)
                if (i == target) {
                    screen?.visibility = View.VISIBLE
                } else {
                    screen?.visibility = View.GONE
                }
            }
        }
        nextScreen.onShown()
        nav.select(target)
        updateChrome()
    }

    private fun createRoot(index: Int): WanwenScreen =
        when (index) {
            0 -> HomeScreen(this)
            1 -> InputScreen(this)
            2 -> ExtensionsRootScreen(this)
            else -> MeScreen(this, onLogin, onLoggedOut)
        }

    // ---- 二级页 ----

    private val pageInterpolator = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private fun resetViewTransform(view: View?) {
        if (view == null) return
        view.animate().cancel()
        view.alpha = 1f
        view.translationX = 0f
        view.scaleX = 1f
        view.scaleY = 1f
    }

    override fun navigate(route: String) {
        if (stack.lastOrNull()?.route == route) return
        val existingIdx = stack.indexOfFirst { it.route == route }
        if (existingIdx >= 0) {
            while (stack.size > existingIdx + 1) {
                val removed = stack.removeLast()
                resetViewTransform(removed)
                rootHost.removeView(removed)
            }
            resetViewTransform(stack.lastOrNull())
            stack.lastOrNull()?.onShown()
            updateChrome()
            return
        }
        if (SettingsCatalog.page(route) == null && !route.startsWith("me/dicts/topic/")) return
        val prevView: View? = stack.lastOrNull() ?: roots[currentRootIndex()]
        val screen = cache[route] ?: createScreen(route)?.also { it.mount() } ?: return
        cache[route] = screen
        resetViewTransform(screen)
        screen.isClickable = true
        if (screen.parent == null) rootHost.addView(screen, matchParent())
        screen.applyInsets(statusBar, subBottomInset())
        stack.addLast(screen)
        screen.onShown()
        val ms = WanwenTheme.duration(context, 280L)
        val slideW = (rootHost.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
        if (ms > 0L) {
            screen.alpha = 0f
            screen.translationX = (slideW * 0.24f).coerceAtLeast(dp(64).toFloat())
            screen.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(ms)
                .setInterpolator(pageInterpolator)
                .start()
            prevView?.let { under ->
                under.animate().cancel()
                under.animate()
                    .translationX(-(slideW * 0.08f).coerceAtLeast(dp(20).toFloat()))
                    .scaleX(0.985f)
                    .scaleY(0.985f)
                    .alpha(0.92f)
                    .setDuration(ms)
                    .setInterpolator(pageInterpolator)
                    .start()
            }
        } else {
            resetViewTransform(screen)
        }
        updateChrome()
    }

    override fun back(): Boolean {
        val top = stack.removeLastOrNull() ?: return false
        top.animate().cancel()
        val underView: View? = stack.lastOrNull() ?: roots[currentRootIndex()]
        roots[currentRootIndex()]?.visibility = View.VISIBLE
        (stack.lastOrNull() ?: roots[currentRootIndex()])?.onShown()
        updateChrome()
        val ms = WanwenTheme.duration(context, 240L)
        val slideW = (rootHost.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
        if (ms > 0L) {
            top.animate()
                .alpha(0f)
                .translationX((slideW * 0.24f).coerceAtLeast(dp(64).toFloat()))
                .setDuration(ms)
                .setInterpolator(pageInterpolator)
                .withEndAction {
                    resetViewTransform(top)
                    if (top !in stack) rootHost.removeView(top)
                    if (stack.isEmpty() && navWrap.visibility == View.VISIBLE) {
                        navWrap.post { captureNavBackdrop() }
                    }
                }
                .start()
            underView?.let { under ->
                under.animate().cancel()
                under.animate()
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(ms)
                    .setInterpolator(pageInterpolator)
                    .withEndAction {
                        if (under === (stack.lastOrNull() ?: roots[currentRootIndex()])) {
                            resetViewTransform(under)
                        }
                    }
                    .start()
            }
        } else {
            resetViewTransform(top)
            resetViewTransform(underView)
            rootHost.removeView(top)
            if (stack.isEmpty() && navWrap.visibility == View.VISIBLE) {
                navWrap.post { captureNavBackdrop() }
            }
        }
        return true
    }

    /** 打开一个路由（IME 菜单 / 设置页搜索等入口共用）：先切到所属根页，再压二级页 */
    override fun openRoute(route: String) {
        when {
            route == "stats" -> {
                switchRootInternal(0, animate = false)
                navigate("stats")
                return
            }
            route == "home" || route.startsWith("home/") -> switchRootInternal(0, animate = false)
            route == "extensions" ||
                route.startsWith("extensions/") ||
                route.startsWith("me/dicts") ||
                route.startsWith("me/models") ||
                route == "me/extensions" ||
                route == "keyboard/ai" ||
                route.startsWith("keyboard/voice") ||
                route == "keyboard/clipboard" ||
                route == "keyboard/phrases" ||
                route == "keyboard/emoji" ||
                route == "keyboard/symbols" -> switchRootInternal(2, animate = false)
            route == "keyboard" || route.startsWith("keyboard/") -> switchRootInternal(1, animate = false)
            route == "me" || route == "me/sync" || route.startsWith("me/") -> switchRootInternal(3, animate = false)
        }
        if (route != "home" && route != "keyboard" && route != "extensions" && route != "me") {
            navigate(route)
        }
    }

    private fun currentRootIndex(): Int {
        if (activeRootIndex in 0..3) return activeRootIndex
        val idx = roots.indexOfFirst { it != null && it.visibility == View.VISIBLE }
        return if (idx in 0..3) idx else 0
    }

    private fun updateChrome() {
        val detail = stack.isNotEmpty()
        // 软键盘弹起时收起悬浮底部导航，避免压住搜索结果列表
        val imeOpen = imeBottom > systemBottom + dp(48)
        val navVis = if (detail || imeOpen) View.GONE else View.VISIBLE
        navWrap.visibility = navVis
        navHalo.visibility = navVis
        if (navVis == View.VISIBLE) {
            nav.refresh()
            navWrap.post { captureNavBackdrop() }
        } else {
            liquidLens.clear(navWrap)
        }
        // 键盘收起后自动让 EditText 失焦（消除绿色选中框残留），并通知 onImeClosed
        if (lastImeOpen && !imeOpen) {
            val focused = activity.currentFocus
            if (focused is android.widget.EditText) {
                focused.clearFocus()
            }
            (stack.lastOrNull() ?: roots[currentRootIndex()])?.onImeClosed()
        }
        lastImeOpen = imeOpen
    }

    /** 回到前台 / 登录返回时重读当前页的真实值 */
    fun refreshCurrent() {
        val top = stack.lastOrNull()
        if (top != null) {
            top.onShown()
        } else {
            roots[currentRootIndex()]?.onShown()
            if (navWrap.visibility == View.VISIBLE) {
                navWrap.post { captureNavBackdrop() }
            }
        }
    }

    override fun toast(text: String) {
        WanwenToast.show(activity, text)
    }

    override fun pickFile(
        mime: String,
        onPicked: (android.net.Uri) -> Unit,
    ) {
        pendingPick = onPicked
        val candidates = ArrayList<Intent>(3)
        if (mime.startsWith("image/")) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                candidates +=
                    Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                        type = "image/*"
                    }
            }
            candidates +=
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = mime
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
        }
        candidates +=
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mime
                if (!mime.startsWith("image/")) {
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "application/zip", mime))
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        var launched = false
        for (intent in candidates) {
            if (runCatching { activity.startActivityForResult(intent, REQ_PICK) }.isSuccess) {
                launched = true
                break
            }
        }
        if (!launched) {
            pendingPick = null
            toast("打不开文件选择器")
        }
    }

    /** Activity 转发过来的结果；返回 true 表示这次结果由本层消费 */
    fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ): Boolean {
        if (requestCode != REQ_PICK) return false
        val callback = pendingPick
        pendingPick = null
        val uri = data?.data
        if (callback != null && resultCode == Activity.RESULT_OK && uri != null) callback(uri)
        return true
    }

    // ---- 内距 ----

    /**
     * 根页底部要让出的高度：导航自身 + 与内容的间距（S6）+ 系统手势条。
     *
     * 竖屏导航还浮在 S3 处，所以再多让 S3。
     * 两种方向**都必须含间距**——只让导航高度的话，滚到底时最后一行正好贴着玻璃条；
     * 间距取 S6 而不是 S4：卡片自带 2dp 投影会压进留白，让 16dp 实测只剩 14dp。
     */
    private fun rootBottomInset(): Int {
        val imeOpen = imeBottom > systemBottom + dp(48)
        if (imeOpen) return dp(WanwenTheme.S6) + imeBottom
        return dp(WanwenTheme.ROOT_BOTTOM_MIN) + systemBottom
    }

    private fun scheduleNavBackdrop() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val now = android.os.SystemClock.uptimeMillis()
        val elapsed = now - lastBlurMs
        if (elapsed >= 16L) {
            captureNavBackdrop()
        } else if (!blurScheduled) {
            blurScheduled = true
            blurHandler.postDelayed(blurRefresh, (16L - elapsed).coerceAtLeast(1L))
        }
    }

    /** 1/4 降采样实时截取 Dock 下方页面区域，交给独立模糊层随滚更新 */
    private fun captureNavBackdrop() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (navWrap.visibility != View.VISIBLE) return
        val w = navBlur.width
        val h = navBlur.height
        if (w <= 0 || h <= 0) return
        lastBlurMs = android.os.SystemClock.uptimeMillis()
        val navLoc = IntArray(2)
        val rootLoc = IntArray(2)
        navBlur.getLocationInWindow(navLoc)
        rootHost.getLocationInWindow(rootLoc)
        val dx = navLoc[0] - rootLoc[0]
        val dy = navLoc[1] - rootLoc[1]
        if (dx < 0 || dy < 0) return
        runCatching { navBlur.captureFrom(rootHost, dx, dy, w, h) }
    }

    private fun subBottomInset(): Int = dp(WanwenTheme.S6) + maxOf(systemBottom, imeBottom)

    private fun applyInsetsToScreens() {
        roots.forEach { screen ->
            screen?.applyInsets(statusBar, rootBottomInset())
        }
        stack.forEach { it.applyInsets(statusBar, subBottomInset()) }
    }

    override fun onDetachedFromWindow() {
        blurHandler.removeCallbacks(blurRefresh)
        super.onDetachedFromWindow()
    }

    private fun matchParent(): LayoutParams =
        LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    // ---- 页面工厂 ----

    private fun createScreen(route: String): WanwenScreen? =
        when {
            route == "search" -> SearchScreen(this)
            route == "stats" -> StatsScreen(this)
            route == "keyboard/appearance" -> AppearanceScreen(this)
            route == "keyboard/topbar" -> TopBarScreen(this)
            route == "keyboard/keys" -> KeysScreen(this)
            route == "keyboard/touch" || route == "keyboard/keys/touch" -> TouchScreen(this)
            route == "keyboard/layout" -> LayoutScreen(this)
            route == "keyboard/form" -> KeyboardFormScreen(this)
            route == "keyboard/gestures" -> GesturesSecurityScreen(this)
            route == "keyboard/smart" -> SmartScreen(this)
            route == "keyboard/voice" || route == "keyboard/ai" -> AiServiceScreen(this, route)
            route == "keyboard/voice/plugins" -> VoicePluginsScreen(this)
            route == "keyboard/content" -> ContentScreen(this)
            route == "keyboard/emoji" -> EmojiPanelScreen(this)
            route == "keyboard/clipboard" -> ClipboardScreen(this)
            route == "keyboard/phrases" -> PhrasesScreen(this)
            route == "keyboard/symbols" -> SymbolsScreen(this)
            route == "keyboard/floating" -> FloatingScreen(this)
            route == "me/sync" -> SyncSettingsScreen(this)
            route == "me/backup" -> BackupScreen(this)
            route == "me/updates" -> OnlineUpdateScreen(this)
            route == "me/background" -> BackgroundRunScreen(this)
            route == "extensions/lua" -> LuaToolsScreen(this)
            route == "me/advanced" -> AdvancedScreen(this)
            route == "me/dicts" -> DictsScreen(this)
            route == "me/dicts/base" -> BaseDictScreen(this)
            route == "me/dicts/common-assoc" -> CommonAssocDictScreen(this)
            route == "me/dicts/assoc" -> AssocDictScreen(this)
            route == "me/dicts/user" -> UserDictScreen(this)
            route == "me/dicts/store" -> DictStoreScreen(this)
            route.startsWith("me/dicts/topic/") ->
                BuiltinTopicDictScreen(this, route.removePrefix("me/dicts/topic/"))
            route == "me/extensions" -> ExtensionsScreen(this)
            route == "me/models" -> ModelsScreen(this)
            route == "me/models/store" -> ModelStoreScreen(this)
            route == "me/autofill" -> AutofillScreen(this)
            route == "me/about" -> AboutScreen(this)
            route == "me/about/license" -> LicenseScreen(this)
            route == "me/about/font" -> FontScreen(this)
            route == "me/about/privacy" -> PrivacyScreen(this)
            route == "me/about/logs" -> LogsScreen(this)
            else -> null
        }

    /** 当前正在显示的路由（用于主题切换或系统深浅色重建时原地恢复） */
    fun currentRoute(): String? = stack.lastOrNull()?.route ?: roots.getOrNull(currentRootIndex())?.route

    /** 系统返回：先退二级页；已在根页且不是首页 → 回首页；否则交回 Activity */
    fun handleBack(): Boolean {
        if (stack.isNotEmpty()) {
            back()
            return true
        }
        if (currentRootIndex() != 0) {
            switchRoot(0)
            return true
        }
        return false
    }

    /** 切到首页（顶栏对外的「设置」入口就落键盘页） */
    fun routeFromIntent(extra: String?): Boolean {
        if (extra.isNullOrBlank()) return false
        openRoute(extra)
        return true
    }

    companion object {
        /** 从输入法菜单跳过来时带的路由，如 `keyboard/smart` / `me/about` */
        const val EXTRA_ROUTE = "extra_route"

        /** 底部导航高度：竖屏悬浮胶囊与横屏贴底整条同高，页面内距按它算 */
        private const val NAV_HEIGHT_DP = 60

        /** 拖拽时液态玻璃水滴向底栏四周浮出的透明溢出留白 */
        private const val NAV_LENS_BLEED_DP = 10

        /** 文件选择器的请求码（MainActivity 转发结果用） */
        const val REQ_PICK = 4301

        /** 系统输入法设置页 */
        fun imeSettingsIntent(): Intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)

        /** 悬浮窗授权页 */
        fun overlayIntent(packageName: String): Intent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName"))
            } else {
                Intent(Settings.ACTION_SETTINGS)
            }

        /** 系统自动填充设置（Android 8+ 有专门入口，否则落到设置首页） */
        fun autofillIntent(): Intent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE)
            } else {
                Intent(Settings.ACTION_SETTINGS)
            }

        /** 打开系统自动填充设置页（逐级兜底，确保绝不点击无反应；返回 true 表示直达专属页） */
        fun openAutofillSettings(context: android.content.Context): Boolean {
            val specific =
                buildList {
                    if (Build.VERSION.SDK_INT >= 34) {
                        add(Intent("android.settings.CREDENTIAL_PROVIDER_SETTINGS"))
                    }
                    add(Intent("android.settings.AUTOFILL_SETTINGS"))
                }
            for (intent in specific) {
                if (runCatching { context.startActivity(intent) }.isSuccess) {
                    return true
                }
            }
            val fallbacks =
                listOf(
                    Intent(Settings.ACTION_SECURITY_SETTINGS),
                    Intent(Settings.ACTION_SETTINGS),
                )
            for (intent in fallbacks) {
                if (runCatching { context.startActivity(intent) }.isSuccess) {
                    return false
                }
            }
            return false
        }

        /** 透明状态栏 / 手势条（小白条沉浸适配）：页面自己处理内距 */
        fun makeEdgeToEdge(activity: Activity) {
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(activity.window, false)
            @Suppress("DEPRECATION")
            run {
                activity.window.statusBarColor = WanwenTheme.canvas
                activity.window.navigationBarColor = android.graphics.Color.TRANSPARENT
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                activity.window.isNavigationBarContrastEnforced = false
            }
            androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                val lightBars = !WanwenTheme.isDark
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
        }
    }
}
