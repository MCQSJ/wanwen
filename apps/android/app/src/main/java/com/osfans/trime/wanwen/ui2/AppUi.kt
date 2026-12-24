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
                            0xFFF5F6F8.toInt(),
                            0xFFF5F6F8.toInt(),
                            0xE8F5F6F8.toInt(),
                            0x88F5F6F8.toInt(),
                            0x00F5F6F8,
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

    /** HyperOS 折叠大标题与防状态栏重叠雾化蒙版：一级根页与二级页统一丝滑联动 */
    private fun updateCollapseTitle() {
        val dist = dp(44).toFloat().coerceAtLeast(1f)
        val t = (scroll.scrollY / dist).coerceIn(0f, 1f)
        if (isRoot) {
            rootTopScrim?.alpha = (scroll.scrollY / dp(28).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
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
        FrameLayout(hostActivity).apply {
            setBackgroundColor(WanwenTheme.canvas)
            clipChildren = false
        }
    private val navHalo = GlassHaloShadowView(hostActivity, 30f)
    private val navBlur =
        NavBackdropView(hostActivity).apply {
            visibility = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) View.VISIBLE else View.GONE
            roundOutline(30f)
        }
    private val nav =
        BottomNav(hostActivity) { rootHost }
    private val navWrap =
        FrameLayout(hostActivity).apply {
            clipChildren = false
            roundOutline(30f)
            addView(
                navBlur,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            addView(
                nav,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
    private val roots = arrayOfNulls<WanwenScreen>(4)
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
            LayoutParams(dp(286), dp(NAV_HEIGHT_DP)).apply {
                gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
            },
        )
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
            val bleed = dp(GlassHaloShadowView.HALO_BLEED_DP)
            (navWrap.layoutParams as? LayoutParams)?.let { lp ->
                lp.width = dockW
                lp.bottomMargin = dockBottom
                lp.height = dockH
                navWrap.layoutParams = lp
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
        switchRoot(0)
    }

    // ---- 根页 ----

    override fun switchRoot(index: Int) {
        val target = index.coerceIn(0, 3)
        roots.forEachIndexed { i, screen ->
            if (i == target) {
                if (screen == null) {
                    roots[i] =
                        createRoot(i).also {
                            it.onScrolled = {
                                nav.refresh()
                                scheduleNavBackdrop()
                            }
                            it.mount()
                            rootHost.addView(it, matchParent())
                        }
                    if (stack.isEmpty()) roots[i]?.applyInsets(statusBar, rootBottomInset())
                }
                roots[i]?.visibility = View.VISIBLE
            } else {
                screen?.visibility = View.GONE
            }
        }
        // 二级页开着时切根页：先把栈清掉，返回语义才是「回到所选根页」
        while (stack.isNotEmpty()) {
            rootHost.removeView(stack.removeLast())
        }
        roots[target]?.onShown()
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

    override fun navigate(route: String) {
        if (stack.lastOrNull()?.route == route) return
        val existingIdx = stack.indexOfFirst { it.route == route }
        if (existingIdx >= 0) {
            while (stack.size > existingIdx + 1) {
                rootHost.removeView(stack.removeLast())
            }
            stack.lastOrNull()?.onShown()
            updateChrome()
            return
        }
        if (SettingsCatalog.page(route) == null) return
        val screen = cache[route] ?: createScreen(route)?.also { it.mount() } ?: return
        cache[route] = screen
        screen.animate().cancel()
        screen.isClickable = true
        if (screen.parent == null) rootHost.addView(screen, matchParent())
        screen.applyInsets(statusBar, subBottomInset())
        stack.addLast(screen)
        screen.onShown()
        val ms = WanwenTheme.duration(context, WanwenTheme.T_PAGE)
        if (ms > 0L) {
            screen.alpha = 0f
            screen.translationX = dp(28).toFloat()
            screen.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(ms)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                .start()
        } else {
            screen.alpha = 1f
            screen.translationX = 0f
        }
        updateChrome()
    }

    override fun back(): Boolean {
        val top = stack.removeLastOrNull() ?: return false
        top.animate().cancel()
        roots[currentRootIndex()]?.visibility = View.VISIBLE
        (stack.lastOrNull() ?: roots[currentRootIndex()])?.onShown()
        updateChrome()
        val ms = WanwenTheme.duration(context, 160L)
        if (ms > 0L) {
            top.animate()
                .alpha(0f)
                .translationX(dp(24).toFloat())
                .setDuration(ms)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.4f))
                .withEndAction {
                    top.alpha = 1f
                    top.translationX = 0f
                    if (top !in stack) rootHost.removeView(top)
                    if (stack.isEmpty() && navWrap.visibility == View.VISIBLE) {
                        navWrap.post { captureNavBackdrop() }
                    }
                }
                .start()
        } else {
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
                switchRoot(0)
                navigate("stats")
                return
            }
            route == "home" || route.startsWith("home/") -> switchRoot(0)
            route == "keyboard" || route.startsWith("keyboard/") -> switchRoot(1)
            route == "extensions" || route.startsWith("extensions/") -> switchRoot(2)
            route == "me" || route == "me/sync" || route.startsWith("me/") -> switchRoot(3)
        }
        if (route != "home" && route != "keyboard" && route != "extensions" && route != "me") {
            navigate(route)
        }
    }

    private fun currentRootIndex(): Int {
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
        }
        // 键盘收起后仅通知 onImeClosed（默认只刷新根页，绝不让搜索页反向重新弹键盘）
        if (lastImeOpen && !imeOpen) {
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
        val intent =
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mime
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "application/zip", mime))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        runCatching { activity.startActivityForResult(intent, REQ_PICK) }
            .onFailure {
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
        val w = navWrap.width
        val h = navWrap.height
        if (w <= 0 || h <= 0) return
        lastBlurMs = android.os.SystemClock.uptimeMillis()
        val navLoc = IntArray(2)
        val rootLoc = IntArray(2)
        navWrap.getLocationInWindow(navLoc)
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
            route == "keyboard/keys" -> KeysScreen(this)
            route == "keyboard/touch" || route == "keyboard/keys/touch" -> TouchScreen(this)
            route == "keyboard/layout" -> LayoutScreen(this)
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
            route == "me/background" -> BackgroundRunScreen(this)
            route == "extensions/lua" -> LuaToolsScreen(this)
            route == "me/advanced" -> AdvancedScreen(this)
            route == "me/dicts" -> DictsScreen(this)
            route == "me/dicts/base" -> BaseDictScreen(this)
            route == "me/dicts/assoc" -> AssocDictScreen(this)
            route == "me/dicts/user" -> UserDictScreen(this)
            route == "me/extensions" -> ExtensionsScreen(this)
            route == "me/models" -> ModelsScreen(this)
            route == "me/autofill" -> AutofillScreen(this)
            route == "me/about" -> AboutScreen(this)
            route == "me/about/license" -> LicenseScreen(this)
            route == "me/about/font" -> FontScreen(this)
            route == "me/about/privacy" -> PrivacyScreen(this)
            route == "me/about/logs" -> LogsScreen(this)
            else -> null
        }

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
                isAppearanceLightStatusBars = true
                isAppearanceLightNavigationBars = true
            }
        }
    }
}
