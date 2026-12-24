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
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 表情面板：8 个分类（笑脸 · 人物 · 动物 · 食物 · 活动 · 旅行 · 物品 · 符号），
 * 外加置顶的「最近」（最多 [WanwenSpec.EMOJI_RECENT_MAX] 个，落 SharedPreferences）。
 *
 * 口径（v5-C 与符号面板同一套）：
 * - 标题栏 [ImePanelHeader]：左上返回（40dp 视觉 / 48dp 命中 / 16dp 图标）+ 右端「收起键盘」，
 *   与菜单 / 编辑 / 键盘选择面板同一落点；页签行在它下面，不再重复返回钮
 * - 页签栏 [PanelTabStrip]：9 个页签等分整行（原来那条横滑条把最后两个切在屏外），
 *   下划线跟手插值
 * - 内容 [PanelPagerView]：左右跟手翻页，松手按位移 / 速度落位
 * - 每类 ≥ [WanwenSpec.EMOJI_PER_CATEGORY_MIN] 个，8 列网格整行居中；单元格 44×44dp，emoji 28sp
 * - 点一下上屏并记进「最近」；面板不关（表情也是连点场景）
 */
class EmojiPanel(
    context: Context,
    private val onInsert: (String) -> Unit,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density

    /** H1：当前触感档位（服务层下发到标题栏 / 页签 / 表情格） */
    var hapticMode: HapticMode = HapticMode.MEDIUM
        set(value) {
            if (field == value) return
            field = value
            headerView.hapticMode = value
            strip.hapticMode = value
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
        ImePanelHeader(context, "表情").apply {
            onBack = { this@EmojiPanel.onBack?.invoke() }
            onHide = { this@EmojiPanel.onHide?.invoke() }
        }

    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val strip = EmojiTabStrip(context)
    private val pager = PanelPagerView(context)
    private var bottomInsetPx = 0

    private var recent: MutableList<String> = loadRecent()
    private var selected = 0
    private var programmaticSelect = false

    override fun dispatchSetPressed(pressed: Boolean) = Unit

    fun refreshTheme() {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        headerView.refreshTheme()
        strip.setBackgroundColor(ImeTheme.card)
        strip.invalidate()
        pager.invalidateAllPages()
        invalidate()
    }

    private fun dp(value: Float): Int = (value * density).toInt()

    init {
        setBackgroundColor(if (ImeTheme.hasWallpaper) android.graphics.Color.TRANSPARENT else ImeTheme.keyboardCanvas)
        isClickable = true
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            headerView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PanelSpec.HEADER)),
        )
        column.addView(pager, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // 9 个分类图标页签移到面板底部：单手拇指可达，顶部更通透
        column.addView(
            strip,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)),
        )
        addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        strip.titles = allCategories().map { it.first }
        strip.onSelect = { index -> select(index) }
        pager.buildPage = { index -> buildPage(allCategories().getOrNull(index)?.second.orEmpty()) }
        pager.onPageSelected = { index ->
            selected = index
            if (!programmaticSelect) strip.animateSelection(index)
        }
        pager.onSwipe = { from, to, t -> strip.setSwipe(from, to, t) }
        pager.setPageCount(allCategories().size)
        strip.setSelection(0)
    }

    /** A1：底部图标栏容器加 paddingBottom（底色延伸到底），内容滚动页也留出安全区 */
    fun setBottomInset(px: Int) {
        if (bottomInsetPx == px) return
        bottomInsetPx = px
        (strip.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            lp.height = dp(48f) + px
            strip.layoutParams = lp
        }
        strip.setPadding(0, 0, 0, px)
        pager.invalidateAllPages()
    }

    fun onShown() {
        pager.invalidatePage(0)
        select(if (recent.isEmpty()) FIRST_CATEGORY_INDEX else 0)
    }

    /** 「最近」+ 8 个分类；最近为空时也保留这一页，只是显示空态提示 */
    private fun allCategories(): List<Pair<String, List<String>>> = listOf("最近" to recent.toList()) + CATEGORIES

    /** 切到某一页（0 = 最近） */
    fun select(index: Int) {
        if (index !in allCategories().indices) return
        selected = index
        strip.setSelection(index)
        programmaticSelect = true
        try {
            pager.select(index, animate = false)
        } finally {
            programmaticSelect = false
        }
    }

    private fun buildPage(emojis: List<String>): View {
        if (emojis.isEmpty()) {
            return FrameLayout(context).apply {
                addView(
                    TextView(context).apply {
                        text = "还没有用过的表情"
                        textSize = WanwenSpec.FONT_PANEL_EMPTY_TITLE_SP
                        setTextColor(ImeTheme.inkTertiary)
                        gravity = Gravity.CENTER
                    },
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
        }
        // 360dp 窄屏改 7 列，≥380dp 保持 8 列，配合左右 12dp 安全线和等分列宽彻底杜绝裁切与末行居中悬浮
        val screenDp = resources.displayMetrics.widthPixels / density
        val cols = if (screenDp < 380f) 7 else WanwenSpec.PANEL_CELLS_PER_ROW
        val gapPx = dp(6f)
        val sidePx = dp(PanelSpec.SIDE)
        val cellH = dp(WanwenSpec.EMOJI_CELL_SIZE_DP)
        val list =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(sidePx, gapPx, sidePx, gapPx)
            }
        val chunks = emojis.chunked(cols)
        chunks.forEachIndexed { rowIdx, row ->
            val rowView =
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
            for ((i, emoji) in row.withIndex()) {
                rowView.addView(
                    cell(emoji),
                    LinearLayout.LayoutParams(0, cellH, 1f).apply {
                        if (i > 0) marginStart = gapPx
                    },
                )
            }
            // 末行不足 cols 时补透明占位，保证与上方行严格左对齐
            repeat(cols - row.size) {
                rowView.addView(
                    View(context),
                    LinearLayout.LayoutParams(0, cellH, 1f).apply { marginStart = gapPx },
                )
            }
            list.addView(
                rowView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cellH).apply {
                    if (rowIdx > 0) topMargin = gapPx
                },
            )
        }
        return ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(0, 0, 0, bottomInsetPx)
            addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun cell(emoji: String): TextView {
        val radius = dp(12f).toFloat()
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
            text = emoji
            textSize = WanwenSpec.FONT_EMOJI_SP
            gravity = Gravity.CENTER
            setTextColor(ImeTheme.ink)
            this.background = background
            isClickable = true
            isFocusable = false
            setOnClickListener {
                HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                onInsert(emoji)
                rememberRecent(emoji)
            }
        }
    }

    // ---- 最近使用（落 SharedPreferences）----

    private fun loadRecent(): MutableList<String> {
        val raw = prefs.getString(KEY_RECENT, null) ?: return mutableListOf()
        return raw.split(SEPARATOR).filter { it.isNotBlank() }.take(WanwenSpec.EMOJI_RECENT_MAX).toMutableList()
    }

    private fun rememberRecent(emoji: String) {
        recent.remove(emoji)
        recent.add(0, emoji)
        while (recent.size > WanwenSpec.EMOJI_RECENT_MAX) recent.removeAt(recent.size - 1)
        prefs.edit().putString(KEY_RECENT, recent.joinToString(SEPARATOR)).apply()
        // 只作废缓存，连点期间不立即重建「最近」页，防止滚动跳顶与手指下表情移位
        pager.invalidatePage(0)
    }

    private companion object {
        /** 第一个真实分类（「最近」占 0）；「最近」为空时打开面板就落在这里 */
        const val FIRST_CATEGORY_INDEX = 1

        const val PREFS_NAME = "wanwen_emoji_recent"
        const val KEY_RECENT = "recent"
        const val SEPARATOR = "\u001F"

        /**
         * 八个分类，每类 64–80 个。
         *
         * 主人原话「少了表情功能」——上一版总共才 4 组 100 出头，翻两屏就到底了。
         */
        val CATEGORIES: List<Pair<String, List<String>>> =
            listOf(
                "笑脸" to
                    listOf(
                        "😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂",
                        "🙂", "🙃", "🫠", "😉", "😊", "😇", "🥰", "😍",
                        "🤩", "😘", "😗", "☺️", "😚", "😙", "🥲", "😋",
                        "😛", "😜", "🤪", "😝", "🤑", "🤗", "🤭", "🫢",
                        "🫣", "🤫", "🤔", "🫡", "🤐", "🤨", "😐", "😑",
                        "😶", "🫥", "😏", "😒", "🙄", "😬", "🤥", "😌",
                        "😔", "😪", "🤤", "😴", "😷", "🤒", "🤕", "🤢",
                        "🤮", "🤧", "🥵", "🥶", "🥴", "😵", "🤯", "🥳",
                    ),
                "人物" to
                    listOf(
                        "👋", "🤚", "🖐️", "✋", "🖖", "🫱", "🫲", "🫳",
                        "🫴", "👌", "🤌", "🤏", "✌️", "🤞", "🫰", "🤟",
                        "🤘", "🤙", "👈", "👉", "👆", "👇", "☝️", "🫵",
                        "👍", "👎", "✊", "👊", "🤛", "🤜", "👏", "🙌",
                        "🫶", "👐", "🤲", "🤝", "🙏", "💅", "🤳", "💪",
                        "🦾", "🦵", "🦶", "👂", "🦻", "👃", "🧠", "🫀",
                        "🫁", "🦷", "🦴", "👀", "👁️", "👅", "👄", "🫦",
                        "👶", "🧒", "👦", "👧", "🧑", "👨", "👩", "🧓",
                    ),
                "动物" to
                    listOf(
                        "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼",
                        "🐨", "🐯", "🦁", "🐮", "🐷", "🐸", "🐵", "🐔",
                        "🐧", "🐦", "🐤", "🦆", "🦅", "🦉", "🦇", "🐺",
                        "🐗", "🐴", "🦄", "🐝", "🐛", "🦋", "🐌", "🐞",
                        "🐜", "🕷️", "🕸️", "🦂", "🐢", "🐍", "🦎", "🦖",
                        "🦕", "🐙", "🦑", "🦐", "🦞", "🦀", "🐡", "🐠",
                        "🐟", "🐬", "🐳", "🐋", "🦈", "🐊", "🐅", "🐆",
                        "🦓", "🦍", "🐘", "🦛", "🦏", "🐪", "🦒", "🦘",
                    ),
                "食物" to
                    listOf(
                        "🍏", "🍎", "🍐", "🍊", "🍋", "🍌", "🍉", "🍇",
                        "🍓", "🫐", "🍈", "🍒", "🍑", "🥭", "🍍", "🥥",
                        "🥝", "🍅", "🍆", "🥑", "🥦", "🥬", "🥒", "🌶️",
                        "🌽", "🥕", "🧄", "🧅", "🥔", "🍠", "🥐", "🍞",
                        "🥖", "🥨", "🥞", "🧈", "🍳", "🧀", "🥓", "🥩",
                        "🍗", "🍖", "🌭", "🍔", "🍟", "🍕", "🥪", "🌮",
                        "🥗", "🍝", "🍜", "🍲", "🍛", "🍣", "🍱", "🥟",
                        "🍤", "🍚", "🍡", "🍧", "🍨", "🍦", "🍰", "🎂",
                    ),
                "活动" to
                    listOf(
                        "⚽", "🏀", "🏈", "⚾", "🥎", "🎾", "🏐", "🏉",
                        "🥏", "🎱", "🏓", "🏸", "🏒", "🏑", "🥍", "🏏",
                        "🥅", "⛳", "🪁", "🏹", "🎣", "🤿", "🥊", "🥋",
                        "🎽", "🛹", "🛼", "🛷", "⛸️", "🥌", "🎿", "⛷️",
                        "🏂", "🪂", "🏋️", "🤼", "🤸", "🤺", "🤾", "🏌️",
                        "🏇", "🧘", "🏄", "🏊", "🤽", "🚣", "🧗", "🚵",
                        "🚴", "🏆", "🥇", "🥈", "🥉", "🏅", "🎖️", "🎗️",
                        "🎪", "🤹", "🎭", "🎨", "🎬", "🎤", "🎧", "🎼",
                    ),
                "旅行" to
                    listOf(
                        "🚗", "🚕", "🚙", "🚌", "🚎", "🏎️", "🚓", "🚑",
                        "🚒", "🚐", "🛻", "🚚", "🚜", "🛴", "🚲", "🛵",
                        "🏍️", "🛺", "🚨", "🚔", "🚍", "🚘", "🚖", "🚡",
                        "🚠", "🚟", "🚃", "🚋", "🚞", "🚝", "🚄", "🚅",
                        "🚈", "🚂", "🚆", "🚇", "🚊", "🚉", "✈️", "🛫",
                        "🛬", "🛩️", "🛰️", "🚀", "🛸", "🚁", "🛶", "⛵",
                        "🚤", "🛥️", "🛳️", "⛴️", "🚢", "⚓", "⛽", "🚧",
                        "🚦", "🚥", "🗺️", "🗿", "🗽", "🗼", "🏰", "🏯",
                    ),
                "物品" to
                    listOf(
                        "⌚", "📱", "📲", "💻", "⌨️", "🖥️", "🖨️", "🖱️",
                        "🕹️", "💽", "💾", "💿", "📀", "📼", "📷", "📸",
                        "📹", "🎥", "📽️", "📞", "☎️", "📟", "📠", "📺",
                        "📻", "🎙️", "🧭", "⏱️", "⏲️", "⏰", "🕰️", "⌛",
                        "⏳", "📡", "🔋", "🔌", "💡", "🔦", "🕯️", "🧯",
                        "💸", "💵", "💰", "💳", "🧾", "💎", "⚖️", "🧰",
                        "🔧", "🔨", "⚒️", "🛠️", "⛏️", "🔩", "⚙️", "🧱",
                        "🧲", "🔪", "⚔️", "🛡️", "🔮", "📿", "🔭", "🔬",
                    ),
                "符号" to
                    listOf(
                        "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍",
                        "🤎", "💔", "❣️", "💕", "💞", "💓", "💗", "💖",
                        "💘", "💝", "💟", "♥️", "♦️", "♣️", "♠️", "🔴",
                        "🟠", "🟡", "🟢", "🔵", "🟣", "🟤", "⚫", "⚪",
                        "🟥", "🟧", "🟨", "🟩", "🟦", "🟪", "🟫", "⬛",
                        "⬜", "🔶", "🔷", "🔸", "🔹", "🔺", "🔻", "💠",
                        "✨", "⭐", "🌟", "💫", "⚡", "☄️", "💥", "🔥",
                        "🌈", "☀️", "⛅", "☁️", "🌧️", "❄️", "🌊", "💧",
                    ),
            )
    }
}


/**
 * 表情面板底部图标页签：9 项等分，极简线框图标；选中项用品牌绿 + 底部小圆点指示。
 * 与 Pager 的跟手滑动同步：setSwipe(from,to,t) 仅记录并重绘。
 */
internal class EmojiTabStrip(
    context: Context,
) : View(context) {
    var hapticMode: HapticMode = HapticMode.MEDIUM

    private val density = resources.displayMetrics.density
    private val stroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.75f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val fill =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
    private val iconRect = RectF()
    private val tabIcons =
        listOf(
            PhIcon.CLOCK,
            PhIcon.SMILEY,
            PhIcon.USER,
            PhIcon.PAW_PRINT,
            PhIcon.FORK_KNIFE,
            PhIcon.BASKETBALL,
            PhIcon.PAPER_PLANE_TILT,
            PhIcon.PACKAGE,
            PhIcon.SPARKLE,
        )
    private var pressedIndex = -1
    private var selected = 0

    var titles: List<String> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    var onSelect: ((Int) -> Unit)? = null

    init {
        setBackgroundColor(ImeTheme.card)
        isClickable = true
    }

    fun setSelection(index: Int) {
        if (selected == index) return
        selected = index
        invalidate()
    }

    fun animateSelection(index: Int) {
        selected = index
        invalidate()
    }

    fun setSwipe(
        from: Int,
        to: Int,
        t: Float,
    ) {
        // 页签高亮以落位为准，滑动期间只做重绘（图标本身已是跟随 Pager 的页面切换）
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val n = titles.size
        if (n <= 0) return
        val w = width.toFloat()
        val h = (height - paddingBottom).toFloat().coerceAtLeast(0f)
        val cell = w / n
        stroke.color = ImeTheme.line
        stroke.strokeWidth = 1f * density
        canvas.drawLine(0f, 0.5f * density, w, 0.5f * density, stroke)
        for (i in 0 until n) {
            val cx = cell * (i + 0.5f)
            val cy = h * 0.5f - 2f * density
            val active = i == selected
            val color = if (active) ImeTheme.accentText else ImeTheme.inkSecondary
            val side = 18f * density
            iconRect.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f)
            GlyphArt.drawPhosphor(canvas, tabIcons.getOrElse(i) { PhIcon.SPARKLE }, iconRect, color)
            if (active) {
                fill.color = color
                canvas.drawCircle(cx, h - 7f * density, 1.7f * density, fill)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val n = titles.size
        if (n <= 0) return super.onTouchEvent(event)
        val idx = ((event.x / width.coerceAtLeast(1)) * n).toInt().coerceIn(0, n - 1)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedIndex = idx
                return true
            }
            MotionEvent.ACTION_MOVE -> return true
            MotionEvent.ACTION_UP -> {
                val inside = event.x >= 0 && event.x <= width && event.y >= 0 && event.y <= height
                val hit = if (inside) idx else -1
                pressedIndex = -1
                if (hit >= 0) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    onSelect?.invoke(hit)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = -1
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
