/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.PopupWindow
import android.widget.Scroller
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.wanwen.predict.EnglishTypingAssist
import com.osfans.trime.wanwen.ui2.WanwenTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** 横向流式加载上限：单次组合最多自动展开这么多条，更多仍可点右侧展开网格 */
internal const val CANDIDATE_STREAM_LIMIT = 80
private const val NEURAL_SPARKLE_RADIUS_DP = 3.4f
private const val NEURAL_SPARKLE_GAP_DP = 2.5f
private const val GRAM_BAR_W_DP = 1.2f
private const val GRAM_BAR_GAP_DP = 0.95f
private const val GRAM_BAR_TOTAL_W_DP = GRAM_BAR_W_DP * 3f + GRAM_BAR_GAP_DP * 2f
private const val GRAM_BAR_MAX_H_DP = 4.9f
private const val GRAM_BADGE_GAP_DP = 3.0f
private const val GRAM_BADGE_COLOR_LIGHT = 0xFF4E82E6.toInt()
private const val GRAM_BADGE_COLOR_DARK = 0xFF7AB0FF.toInt()

/**
 * 自绘候选栏：左起第一个像素就是候选，没有方案胶囊、没有「拼音 / 英文」占位文字。
 *
 * - 高 [WanwenSpec.CANDIDATE_BAR_HEIGHT_DP] = 58dp（外层槽位组合时 76dp）；无候选时整条显示提示语，**高度不塌**
 * - 候选 20sp，按内容实测宽度装箱：一屏放得下几条就显示几条，**放不下的横滑**（不裁、不缩字号）。
 *   v5-C 之前的做法是「全排出来 + 右缘裁掉」，长候选会出现「人… 人… 人…」整排截断；
 *   现在**永不出现被裁的候选**：单条比整行还长时它按整行宽省略（物理极限）。
 *   4 个四字词 @20sp 在 411dp 上确实塞不进一行（343dp 预算 / 4×98dp），所以给横滑，
 *   而不是把内距压到 3dp 硬塞——后者会让字挤成一条。
 * - 右侧 44dp 触区：`⌄` 弹出微信式候选网格；收起键盘在顶栏
 */
/** 长按候选词弹出的快捷操作：以词定字（首字/末字）与删除用户词/联想词 */
enum class CandidateAction {
    FIRST_CHAR,
    LAST_CHAR,
    DELETE,
}

/**
 * 候选栏右缘渐隐 / 裁剪的几何与缓存键（纯 Kotlin，JVM 单测可直接覆盖）。
 *
 * 文字裁剪区与右缘蒙版统一对齐到 `expandRect.left - itemGap`：旧实现裁剪到
 * `expandRect.left`、蒙版却从 `expandRect.left - itemGap` 开始，末尾候选字探出蒙版外
 * 出现「中间糊白、最右又变黑」的断层。缓存键同时包含右边界与当前主题画布色
 * `COLOR_KEYBOARD_CANVAS`，深浅色切换时不会残留旧底色块。
 */
internal object CandidateBarFadeGeometry {
    const val NO_SHADER_KEY = Long.MIN_VALUE

    fun clipRight(
        expandLeft: Float,
        itemGap: Float,
    ): Float = expandLeft - itemGap

    fun fadeLeft(
        right: Float,
        fadeWidth: Float,
    ): Float = right - fadeWidth

    fun shaderKey(
        bound: Float,
        canvasColor: Int,
    ): Long = (bound.toRawBits().toLong() shl 32) or (canvasColor.toLong() and 0xFFFFFFFFL)
}

/**
 * 候选栏底沿快打防误触判定（纯 Kotlin，JVM 单测可直接覆盖）。
 *
 * 刚输入字母/九键数字后的短时间窗内（[windowMs]），手指打顶排 Q–P（或数字行）往上飘蹭到
 * 候选栏底沿 [guardBandPx] 死区时，忽略整次点按以免半截词误上屏；上方主区域与超时点按照常通过。
 */
internal object CandidateTapGuard {
    fun isBottomEdgeGuardHit(
        y: Float,
        viewHeight: Float,
        guardBandPx: Float,
        nowMs: Long,
        lastTypingTapMs: Long,
        windowMs: Long,
    ): Boolean {
        if (lastTypingTapMs <= 0L || viewHeight <= 0f || guardBandPx <= 0f || windowMs <= 0L) return false
        val elapsed = nowMs - lastTypingTapMs
        if (elapsed < 0L || elapsed >= windowMs) return false
        return y >= viewHeight - guardBandPx
    }
}

class CandidateBar(
    context: Context,
    private val onSelect: (Int) -> Unit,
    private val onPage: (backward: Boolean) -> Unit,
) : View(context) {
    /**
     * @param index 候选序号
     * @param label 真正画出来的字（只有「单条独占整行」时才可能带省略号）
     * @param comment 引擎附带的错音纠错 / 拼音注释（空 = 不画）
     * @param visual 可见的圆角胶囊
     * @param hit 命中区（整栏高）
     */
    private data class Item(
        val index: Int,
        val label: String,
        val comment: String,
        val visual: RectF,
        val hit: RectF,
    )

    private val density = resources.displayMetrics.density
    private val spUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)

    private val barHeight = dp(WanwenSpec.CANDIDATE_BAR_HEIGHT_DP)
    private val horizontalPadding = dp(WanwenSpec.CANDIDATE_BAR_PADDING_H_DP)
    private val itemPaddingH = dp(WanwenSpec.CANDIDATE_ITEM_PADDING_H_DP)
    private val itemGap = dp(WanwenSpec.CANDIDATE_ITEM_GAP_DP)
    private val actionSize = dp(WanwenSpec.CANDIDATE_ACTION_SIZE_DP)
    private val itemRadius = dp(WanwenSpec.CANDIDATE_ITEM_RADIUS_DP)

    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** 右缘渐隐：一行装不下时把「还有更多」画成渐隐，而不是一条硬切边 */
    private val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fadeWidth = dp(WanwenSpec.CANDIDATE_FADE_WIDTH_DP)
    private var fadeShader: Shader? = null
    private var fadeShaderKey = CandidateBarFadeGeometry.NO_SHADER_KEY

    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
    private val placeholderPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
        }
    private val preeditPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
        }
    private val commentPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            color = ImeTheme.inkSecondary
        }

    private val modePillPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = WanwenTheme.sp(context, 14f)
            typeface = WanwenTheme.typeface(context, 600)
            color = ImeTheme.accentText
        }

    private val modePillStrokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 1.4f * density
            color = ImeTheme.inkSecondary
        }

    private var candidates: List<CandidateProto> = emptyList()
    private var highlighted = 0
    private var neuralItemIndex = -1
    private var neuralItemMedium = false
    private var gramItemIndex = -1
    private val sparklePath = android.graphics.Path()
    private var hasPrevPage = false
    private var hasNextPage = false

    /** 宿主追加候选（横向流式加载）；返回 false = 本次未受理/没有更多，不强挂 pending */
    var onLoadMore: (() -> Boolean)? = null
    private var loadMorePending = false

    /** 没有候选时的提示语；部署失败时换成「词库未就绪」 */
    private var placeholder: String = "输入拼音"

    /**
     * 组合中的字母（如 `ni hao`）：只在**没有候选**的空档里当提示语显示，
     * 高度恒为 [WanwenSpec.CANDIDATE_BAR_HEIGHT_DP]。
     */
    private var preedit: String = ""

    /** 截断后可显示的那段（超长按 [WanwenSpec.PREEDIT_MAX_RATIO] 截断加省略号） */
    private var preeditText: String = ""

    /** 组合串在候选行里实际占的宽度（含与第一条候选之间的间距）；0 = 没有组合 */
    private var preeditWidth: Float = 0f

    /** 候选行的上边界（恒为「槽位底部那 58dp 候选行」的顶边；组合中正好让出拼音行） */
    private var itemRowTop = 0f

    /** 词库正在编译：这一栏改说「正在准备词库…」+ 一条不确定进度条 */
    private var deploying = false
    private var deployStartedAt = 0L

    /** 词库正在编译：驱动基于真实时钟的平滑往返呼吸动画（适配 60/90/120Hz） */
    private val progressRunnable =
        object : Runnable {
            override fun run() {
                if (!deploying) return
                invalidate()
                postOnAnimation(this)
            }
        }

    /** 候选可用宽度（右侧动作钮之外）——排版预算，装箱按它算 */
    private var availableWidth = 0f

    /** 横滑偏移：一行装不下时（如 4 个四字词 @20sp）靠它把后面几条滑出来 */
    private var scrollX = 0f

    /** 当前这一屏最多能滑多远（0 = 不用滑） */
    private var maxScrollX = 0f

    /** 上一次自动对齐的高亮序号：只在换人时滚一次，不跟用户抢 */
    private var lastHighlightForScroll = -1

    /** 按下点与是否已判定为拖动（拖动抬手不选词） */
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var pressedItemIndex = -1
    private var expandPressed = false
    private var modePillPressed = false
    private var longPressFired = false
    private var longPressIndex = -1
    private var actionPopup: PopupWindow? = null
    private val longPressRunnable =
        Runnable {
            val idx = longPressIndex
            if (idx < 0 || dragging || expanded) return@Runnable
            val item = items.firstOrNull { it.index == idx } ?: return@Runnable
            val cand = candidates.getOrNull(idx) ?: return@Runnable
            longPressFired = true
            pressedItemIndex = -1
            invalidate()
            HapticEngine.perform(context, this@CandidateBar, hapticMode, HapticRole.TICK, longPress = true)
            showCandidateActionPopup(this, item.visual.centerX(), cand.text, idx, global = false)
        }
    private var velocityTracker: VelocityTracker? = null
    private val scroller = Scroller(context)
    private var leftFadeShader: LinearGradient? = null
    private var leftFadeShaderKey = CandidateBarFadeGeometry.NO_SHADER_KEY

    private val items = mutableListOf<Item>()
    private val expandRect = RectF()
    private val englishPillRect = RectF()
    private val englishPillHit = RectF()
    private val tmpRectF = RectF()
    private val fm = Paint.FontMetrics()

    /** 排版脏标记：只有候选/拼音/尺寸变化才重新测量装箱，进度条与箭头动画不再每帧重排 */
    private var layoutDirty = true
    private var lastLayoutWidth = -1
    private var lastLayoutHeight = -1
    private var lastLayoutScrollX = Float.NaN
    private var lastLayoutHighlight = -1
    private var lastLayoutNeuralIndex = -1
    private var lastLayoutGramIndex = -1
    private var lastLayoutPillShown = false
    private var lastLayoutRawMode = false
    private var lastLayoutCandidateEmpty = true
    private var cachedRow: CandidateRowLayout.Row? = null
    private var cachedPillTop = 0f
    private var cachedPillBottom = 0f

    /** 英文模式轻胶囊：在组合候选出现时仍可一键切换纯字母模式（悬浮键盘空闲态亦常驻可切） */
    var englishModePillVisible: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            modePillPressed = false
            layoutDirty = true
            invalidate()
        }

    var englishRawMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            modePillPressed = false
            layoutDirty = true
            invalidate()
        }

    var onEnglishModeToggle: (() -> Unit)? = null

    private val showingEnglishPill: Boolean
        get() = englishModePillVisible && !expanded && !deploying

    private fun contentRightEdge(): Float = if (showingEnglishPill) englishPillRect.left else expandRect.left

    private var gridPopup: CandidateGridPopup? = null

    /**
     * 键盘位原地展开宿主（主键盘由 [WanwenImeService] 挂载在键区 FrameLayout 内）；
     * 非空时优先走键盘位原地替换（不遮挡上方聊天/编辑区），为空时（如悬浮键盘）自动回退 [CandidateGridPopup]。
     */
    var inlineExpandHost: ExpandedCandidatePanel? = null

    /** 展开层收起通知（供服务层同步清理返回栈，不留空层） */
    var onExpandDismissed: (() -> Unit)? = null

    /** H1：当前触感档位（服务层下发；展开宫格同步同一档） */
    var hapticMode: HapticMode = HapticMode.MEDIUM
        set(value) {
            if (field == value) return
            field = value
            gridPopup?.hapticMode = value
            inlineExpandHost?.hapticMode = value
        }

    /** 候选字号缩放（85%–125%） */
    var candidateFontScale: Float = WanwenSpec.CANDIDATE_FONT_SCALE_DEFAULT
        set(value) {
            val clamped = value.coerceIn(WanwenSpec.CANDIDATE_FONT_SCALE_MIN, WanwenSpec.CANDIDATE_FONT_SCALE_MAX)
            if (field == clamped) return
            field = clamped
            layoutDirty = true
            gridPopup?.candidateFontScale = clamped
            inlineExpandHost?.candidateFontScale = clamped
            requestLayout()
            invalidate()
        }

    /** 悬浮窗等自带外框容器的宿主设为 true，避免候选栏底色盖住 1dp 左右边框 */
    var transparentBackground: Boolean = false

    /** 主题调色板变化后刷新底色、渐隐缓存及弹层颜色 */
    fun refreshTheme() {
        setBackgroundColor(
            if (transparentBackground || ImeTheme.hasWallpaper) {
                android.graphics.Color.TRANSPARENT
            } else {
                ImeTheme.keyboardCanvas
            },
        )
        commentPaint.color = ImeTheme.inkSecondary
        modePillStrokePaint.color = ImeTheme.line
        fadeShader = null
        fadeShaderKey = CandidateBarFadeGeometry.NO_SHADER_KEY
        leftFadeShader = null
        leftFadeShaderKey = CandidateBarFadeGeometry.NO_SHADER_KEY
        gridPopup?.refreshTheme()
        invalidate()
    }

    /** 展开层是否打开：**自己记账**，不信 PopupWindow 的生命周期（它会被外部触摸先关掉） */
    private var expanded = false

    /** 展开层刚被关掉的时刻：⌄ 上那一次 DOWN 会被 PopupWindow 吃掉，靠它认回来 */
    private var popupDismissedAt = 0L

    /** 这一次按下时展开层是开着的吗——决定 ⌄ 抬手是「收起」还是「展开」 */
    private var downWasExpanded = false

    /** 最近一次字母 / 九键数字按键时刻（uptimeMillis），用于底沿快打防误触 */
    var lastTypingTapAtMs: Long = 0L

    /** 当前按下手势是否已被底沿快打防误触拦截（吞掉整段 MOVE/UP/CANCEL） */
    private var guardIgnoredDown = false

    /**
     * 展开层向宿主「要一段候选」：`(offset, count)` = 从**全局第 offset 条**起取 count 条。
     *
     * 首次展开是 `offset = 0`（宿主取回来后调 [submitExpanded] 建弹层）；
     * 滚到接近底部再要下一段时 offset = 已取条数（回来后调 [appendExpanded] 追加）。
     * 没有宿主时（预览 / 单测）退回「只展示当前这一页」。
     */
    var onExpandRequest: ((offset: Int, count: Int) -> Unit)? = null

    /** 展开层里点上屏：走**全局序号**（跨页），与候选栏的页内序号不是一回事 */
    var onSelectGlobal: ((Int) -> Unit)? = null

    /** 长按候选词动作（首字 / 末字 / 删词）；由服务层处理 */
    var onLongPressAction: ((index: Int, action: CandidateAction, global: Boolean) -> Unit)? = null

    /** 正在等宿主回候选：回来的那一份才弹窗，避免先闪一版再跳 */
    private var expandPending = false

    /** 本次展开每段要几条（首次 = 一屏容量，追加段沿用）：判断「到底了没」也靠它 */
    private var expandSegment = 0

    /** 展开层几何：内距 / 行高（与 [CandidateGridPopup] 同一份令牌） */
    private val expandPadding = dp(WanwenSpec.CANDIDATE_EXPAND_PADDING_DP)
    private val expandRowHeight = dp(WanwenSpec.CANDIDATE_EXPAND_ROW_HEIGHT_DP)

    /**
     * 右侧箭头当前的旋转角（度）：**0 = 收起态画向上**（还能往上展开），
     * **180 = 展开态画向下**（点它收回去）。切换时走 [WanwenSpec.ANIM_ARROW_ROTATE_MS]
     * 的旋转动画，不换图——换图会闪一下。
     */
    private var arrowRotation = 180f

    private var arrowAnimator: ValueAnimator? = null

    /** 候选落位的位移动画（独立于 ViewPropertyAnimator，别和槽位的淡入抢同一个） */

    /** 进/出位移曲线：进 decelerate(0.2,0,0,1)、出 accelerate(0.4,0,1,1) */
    private val decelerate = PathInterpolator(0.2f, 0f, 0f, 1f)

    /** 展开层现在开着吗（服务层按返回键要先关它） */
    val isExpanded: Boolean get() = expanded

    private fun dp(value: Float) = value * density

    private fun sp(value: Float) = value * spUnit

    init {
        // 候选槽 = 实心白：压在视频 / 深色输入框上也不透底（顶栏仍是玻璃，见 TopBar）
        // 槽位现在固定常驻：空闲时不能画成一条突兀的白带，所以候选栏底色跟键盘画布一致；
        // 有候选时文字与选中胶囊自己浮在画布上，视觉上仍是「键盘顶部的一条」。
        setBackgroundColor(WanwenSpec.COLOR_KEYBOARD_CANVAS)
    }

    fun submit(
        newCandidates: List<CandidateProto>,
        newHighlighted: Int,
        hasPrev: Boolean,
        hasNext: Boolean,
        preserveScroll: Boolean = false,
        neuralIndex: Int = -1,
        gramIndex: Int = -1,
        neuralMedium: Boolean = false,
    ) {
        neuralItemIndex = neuralIndex
        neuralItemMedium = neuralMedium
        gramItemIndex = gramIndex
        // 候选表是不是真换了：只比文本，不比对象（同一份列表每次按键都会重新包一遍）
        val changed =
            newCandidates.size != candidates.size ||
                newCandidates.indices.any { newCandidates[it].text != candidates[it].text }
        candidates = newCandidates
        highlighted = newHighlighted
        // 候选换了（新输入 / 上屏 / 联想更新）：横滑回到第一格，用户不该在上一条词的
        // 滚动位置上继续看新候选；流式追加（preserveScroll）只增长列表，绝不动 scrollX
        if (changed && !preserveScroll) {
            scrollX = 0f
            lastHighlightForScroll = -1
        }
        val paging = newCandidates.isNotEmpty()
        hasPrevPage = hasPrev && paging
        hasNextPage = hasNext && paging
        loadMorePending = false
        layoutDirty = true
        invalidate()
        // 候选出现不做位移动画：按键后立刻出字/出候选，动画只会让「跟手」变差
        translationY = 0f
        if (newCandidates.isEmpty()) {
            // 候选表空了 = 上屏完成 / 退格删到没输入 / 组合被清掉：展开层**当场**收掉。
            // 旧实现只在「候选表换了」时刷新内容，空表不触发任何一件事，展开层就一直挂着
            // （主人：「删除了输入候选展开栏没有自己隐藏」）。
            // 正常换候选仍然走下面的原地替换，不折回去——那是另一个已经修过两次的 bug。
            if (expanded || gridPopup != null || inlineExpandHost?.isShowing() == true) dismissExpandedForEmptyComposition()
            return
        }
        // 展开层开着的时候**不许收**：候选表换了就按新表从全局第 0 条重取一段、原地替换。
        // 旧实现这里 `popup.dismiss()`，每敲一个键展开层就被折回去——主人已经为此发过两次火。
        if (changed && (gridPopup?.isShowing() == true || inlineExpandHost?.isShowing() == true)) {
            onExpandRequest?.invoke(0, expandSegment.coerceAtLeast(newCandidates.size))
        }
    }

    /** 服务端追加下一段候选：只拼在尾部，保留当前 scrollX 与高亮 */
    fun appendCandidates(
        more: List<CandidateProto>,
        hasNext: Boolean,
    ) {
        loadMorePending = false
        if (more.isNotEmpty()) {
            candidates = candidates + more
            layoutDirty = true
        }
        hasNextPage = hasNext && candidates.isNotEmpty()
        invalidate()
    }

    /** 列表不够满屏，或离右端不足 1.5 屏时，向宿主流式要下一段（不整页替换） */
    private fun maybeRequestMore() {
        if (loadMorePending || !hasNextPage || candidates.isEmpty() || candidates.size >= CANDIDATE_STREAM_LIMIT) return
        val callback = onLoadMore ?: return
        val nearEnd = maxScrollX - scrollX <= availableWidth * 1.5f
        if (maxScrollX > 0f && !nearEnd) return
        if (callback()) loadMorePending = true
    }

    fun setPlaceholder(text: String?) {
        val normalized = text?.takeIf { it.isNotEmpty() } ?: "输入拼音"
        if (placeholder == normalized) return
        placeholder = normalized
        invalidate()
    }

    /** 组合串：空串 = 没有组合（这一行照旧占位，只是不留预编辑区） */
    fun setPreedit(text: String?) {
        val normalized = text?.takeIf { it.isNotEmpty() } ?: ""
        if (preedit == normalized) return
        val wasEmpty = preedit.isEmpty()
        preedit = normalized
        val nowEmpty = normalized.isEmpty()
        if (wasEmpty != nowEmpty) onComposingChange?.invoke(!nowEmpty)
        // 组合结束（拼音删空 / 上屏清空）= 展开层必须当场收掉。
        // 只靠 submit(空表) 兜不住「本地联想还有几条」的情形：那时候选表非空，
        // submit() 不进空表分支，展开层会留下一个大空卡片。只在「非空 → 空」的跳变里动手，
        // 正常敲键 / 换候选时 preedit 一直非空，展开层仍原地替换、不折回。
        if (!wasEmpty && nowEmpty) dismissExpandedForEmptyComposition()
        layoutDirty = true
        invalidate()
    }

    /** 组合开始 / 结束：宿主据此把候选槽加高或还原（58 ↔ 76dp） */
    var onComposingChange: ((Boolean) -> Unit)? = null

    /**
     * 词库正在编译（部署）：候选栏改说「正在准备词库…」，底部跑一条不确定进度条。
     */
    fun setDeploying(active: Boolean) {
        if (deploying == active) return
        deploying = active
        deployStartedAt = if (active) android.os.SystemClock.uptimeMillis() else 0L
        removeCallbacks(progressRunnable)
        if (active) {
            postOnAnimation(progressRunnable)
        } else {
            invalidate()
        }
    }

    fun dismissPopup() {
        expandPending = false
        actionPopup?.dismiss()
        actionPopup = null
        gridPopup?.dismiss()
        val host = inlineExpandHost
        if (host != null && host.isShowing()) {
            host.hide()
            onGridDismissed()
        }
    }

    /**
     * 组合已经结束，展开层不该还挂着：关窗 + 记账回 collapsed + 箭头归位。
     *
     * 两条路径共用：候选表空了（[submit]）与拼音行变空（[setPreedit]）。
     * 后者是本地联想还有内容时的唯一兜底——那时选表非空，[submit] 不进空表分支。
     * 幂等：没开窗时 `gridPopup?.dismiss()` 是空操作，箭头已在 0° 时动画直接返回。
     */
    private fun dismissExpandedForEmptyComposition() {
        dismissPopup()
        expanded = false
        expandPending = false
        animateArrow(false)
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        // 槽位在组合时会被拉高到 72dp：这里必须吃满父给的高度，
        // 否则拼音行会挤压候选（主人 2026-10-27 指出的色块高度问题）
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            barHeight.toInt()
        }
        setMeasuredDimension(width, h)
    }

    // ---- 布局 ----

    /** 头部截断：长句拼音优先保留末尾正在输入的最新音节，左侧加 `…` */
    private fun ellipsizeStart(
        text: String,
        paint: Paint,
        maxWidth: Float,
    ): String {
        if (text.isEmpty() || maxWidth <= 0f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsisWidth = paint.measureText("…")
        val budget = (maxWidth - ellipsisWidth).coerceAtLeast(0f)
        val count = paint.breakText(text, false, budget, null)
        var start = (text.length - count).coerceIn(0, text.length)
        if (start > 0 && start < text.length && Character.isLowSurrogate(text[start])) start++
        return if (start >= text.length) "…" else "…" + text.substring(start)
    }

    /** 超宽截断：末尾省略（breakText 避免 O(L²) 分配并保护代理对） */
    private fun ellipsize(
        text: String,
        paint: Paint,
        maxWidth: Float,
    ): String {
        if (text.isEmpty() || maxWidth <= 0f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsisWidth = paint.measureText("…")
        val budget = (maxWidth - ellipsisWidth).coerceAtLeast(0f)
        var end = paint.breakText(text, true, budget, null)
        if (end > 0 && end < text.length && Character.isLowSurrogate(text[end])) end--
        return if (end <= 0) "…" else text.substring(0, end) + "…"
    }

    /**
     * 排版：**预算宽度 → 依次放入**（装箱规则见 [CandidateRowLayout]）。
     *
     * 缓存测量结果：只有候选/拼音/尺寸变化才重新测量与装箱；横滑只原地更新坐标，
     * 动画帧（部署进度条 / 箭头旋转）零测量、零对象分配。
     */
    private fun layoutItems() {
        val w = width
        val h = height
        if (w <= 0) return
        val sizeChanged = w != lastLayoutWidth || h != lastLayoutHeight
        val highlightChanged = highlighted != lastLayoutHighlight
        val neuralChanged = neuralItemIndex != lastLayoutNeuralIndex
        val gramChanged = gramItemIndex != lastLayoutGramIndex
        val scrollChanged = scrollX != lastLayoutScrollX
        val pillShownNow = showingEnglishPill
        val candEmptyNow = candidates.isEmpty()
        val pillChanged =
            pillShownNow != lastLayoutPillShown ||
                englishRawMode != lastLayoutRawMode ||
                candEmptyNow != lastLayoutCandidateEmpty
        if (!layoutDirty && !sizeChanged && !highlightChanged && !neuralChanged && !gramChanged && !scrollChanged && !pillChanged) return

        val widthF = w.toFloat()
        val heightF = h.toFloat()
        val pad = horizontalPadding

        if (layoutDirty || sizeChanged || pillChanged || neuralChanged || gramChanged) {
            lastLayoutWidth = w
            lastLayoutHeight = h
            lastLayoutNeuralIndex = neuralItemIndex
            lastLayoutGramIndex = gramItemIndex
            lastLayoutPillShown = pillShownNow
            lastLayoutRawMode = englishRawMode
            lastLayoutCandidateEmpty = candEmptyNow
            layoutDirty = false

            preeditPaint.textSize = sp(WanwenSpec.FONT_PREEDIT_SP)
            val right = widthF - horizontalPadding
            expandRect.set(right - actionSize, 0f, right, heightF)

            val preeditH = dp(WanwenSpec.PREEDIT_LINE_DP)
            val pillH = minOf(dp(WanwenSpec.CANDIDATE_PILL_HEIGHT_DP), (heightF - preeditH - dp(2f)).coerceAtLeast(dp(24f)))
            itemRowTop = CandidateRowGeometry.rowTop(heightF, preeditH, pillH)
            val preeditBudgetTotal = (expandRect.left - itemGap - pad).coerceAtLeast(1f)
            preeditText = if (preedit.isEmpty()) "" else ellipsizeStart(preedit, preeditPaint, preeditBudgetTotal)
            preeditWidth = if (preeditText.isEmpty()) 0f else preeditPaint.measureText(preeditText)
            cachedPillTop =
                CandidateRowGeometry.pillTop(
                    heightF,
                    preeditH,
                    pillH,
                    preeditPresent = preeditText.isNotEmpty(),
                )
            cachedPillBottom = cachedPillTop + pillH

            if (pillShownNow) {
                val modeSize = minOf(dp(34f), pillH + dp(2f))
                val pillRight = if (candEmptyNow) right else expandRect.left
                val pillLeft = (pillRight - modeSize).coerceAtLeast(pad)
                val modeCy = (cachedPillTop + cachedPillBottom) / 2f
                englishPillRect.set(pillLeft, modeCy - modeSize / 2f, pillRight, modeCy + modeSize / 2f)
                val hitRight = if (candEmptyNow) widthF else minOf(pillRight + dp(2f), expandRect.left)
                englishPillHit.set((pillLeft - dp(2f)).coerceAtLeast(0f), 0f, hitRight, heightF)
            } else {
                englishPillRect.setEmpty()
                englishPillHit.setEmpty()
            }

            val budgetRight = contentRightEdge() - itemGap
            val total = (budgetRight - pad).coerceAtLeast(1f)
            val budget = total
            availableWidth = budget

            textPaint.textSize = sp(WanwenSpec.FONT_CANDIDATE_SP * candidateFontScale)

            if (candidates.isEmpty()) {
                cachedRow = null
                items.clear()
                scrollX = 0f
                maxScrollX = 0f
                lastLayoutScrollX = 0f
                lastLayoutHighlight = highlighted
                return
            }

            commentPaint.textSize = sp(10.5f)
            val commentGap = dp(4f)
            val sparkleExtraW = dp(NEURAL_SPARKLE_GAP_DP) + dp(NEURAL_SPARKLE_RADIUS_DP) * 2f
            val gramBadgeExtraW = dp(GRAM_BADGE_GAP_DP) + dp(GRAM_BAR_TOTAL_W_DP)
            val minPillWidth = dp(40f).coerceAtMost(budget)
            val comments = candidates.map { formatComment(it.comment) }
            val row =
                CandidateRowLayout.place(
                    texts = candidates.map { it.text },
                    budget = budget,
                    itemPadding = itemPaddingH,
                    gap = itemGap,
                    measure = { text -> textPaint.measureText(text) },
                    ellipsize = { text, maxWidth -> ellipsize(text, textPaint, maxWidth) },
                    minWidth = minPillWidth,
                    extraWidths =
                        comments.mapIndexed { idx, c ->
                            val cW = if (c.isEmpty()) 0f else commentGap + commentPaint.measureText(c)
                            val badgeW =
                                when (idx) {
                                    neuralItemIndex -> sparkleExtraW
                                    gramItemIndex -> gramBadgeExtraW
                                    else -> 0f
                                }
                            cW + badgeW
                        },
                )
            cachedRow = row
            maxScrollX = CandidateRowLayout.maxScroll(row.contentWidth, budget)
            items.clear()
            for (placed in row.items) {
                items +=
                    Item(
                        index = placed.index,
                        label = placed.label,
                        comment = comments.getOrElse(placed.index) { "" },
                        visual = RectF(),
                        hit = RectF(),
                    )
            }
        }

        val row = cachedRow ?: return
        // 高亮换人时把它滚进可视窗口（用户自己拖动后不再每帧抢回来）
        if (highlighted != lastHighlightForScroll) {
            val target = row.items.firstOrNull { it.index == highlighted }
            if (target != null) {
                val itemLeft = target.left
                val itemRight = target.left + target.width
                if (itemLeft < scrollX) scrollX = itemLeft
                if (itemRight > scrollX + availableWidth) scrollX = itemRight - availableWidth
            }
            lastHighlightForScroll = highlighted
        }
        scrollX = scrollX.coerceIn(0f, maxScrollX)
        lastLayoutScrollX = scrollX
        lastLayoutHighlight = highlighted
        for (i in row.items.indices) {
            val placed = row.items[i]
            val item = items[i]
            val x = pad + placed.left - scrollX
            item.visual.set(x, cachedPillTop, x + placed.width, cachedPillBottom)
            // 命中区从候选行顶边（itemRowTop）开始，点击上方 18dp 拼音行不再误选下方候选
            item.hit.set(x, itemRowTop, x + placed.width, heightF)
        }
        maybeRequestMore()
    }

    // ---- 绘制 ----

    /**
     * 部署进度：极简文案 + 超 3 秒淡入耗时 + 真实时钟余弦往返呼吸条（全量跟随 `ImeTheme` 浅/深/OLED）。
     */
    private fun drawDeployProgress(canvas: Canvas) {
        val elapsed = if (deployStartedAt > 0L) (SystemClock.uptimeMillis() - deployStartedAt).coerceAtLeast(0L) else 0L
        val periodMs = 1500f
        val phase = (elapsed % periodMs.toLong()) / periodMs
        val t = (0.5f - 0.5f * cos(2.0 * PI * phase)).toFloat()
        val segRatio = 0.24f + 0.14f * sin(PI * t).toFloat()

        // 文案（直接左对齐，去掉多余脉动圆点）
        placeholderPaint.textSize = sp(WanwenSpec.FONT_DEPLOY_PROGRESS_SP)
        placeholderPaint.color = ImeTheme.inkSecondary
        placeholderPaint.getFontMetrics(fm)
        val textBaseline = height / 2f - (fm.ascent + fm.descent) / 2f - dp(2f)
        canvas.drawText(
            com.osfans.trime.wanwen.config.DeployRecovery.progressText(elapsed),
            horizontalPadding,
            textBaseline,
            placeholderPaint,
        )

        // 超过 3 秒在右侧淡入极简耗时标签（让用户明确感知进度仍在推进）
        val left = horizontalPadding
        val right = width - horizontalPadding
        if (elapsed >= 3000L && right > left) {
            val secLabel = "${elapsed / 1000L}s"
            val fadeIn = ((elapsed - 3000L) / 400f).coerceIn(0f, 1f)
            placeholderPaint.textSize = sp(WanwenSpec.FONT_DEPLOY_PROGRESS_SP - 1.5f)
            placeholderPaint.color = ImeTheme.inkTertiary
            placeholderPaint.alpha = (fadeIn * 255f).toInt().coerceIn(0, 255)
            val labelW = placeholderPaint.measureText(secLabel)
            canvas.drawText(secLabel, right - labelW, textBaseline, placeholderPaint)
            placeholderPaint.alpha = 255
        }

        // 底部 Material 3 风格往返呼吸进度条
        val barHeight = dp(WanwenSpec.DEPLOY_PROGRESS_BAR_HEIGHT_DP)
        val radius = barHeight / 2f
        val top = height - barHeight - dp(5f)
        if (right <= left) return
        capPaint.color = ImeTheme.line
        tmpRectF.set(left, top, right, top + barHeight)
        canvas.drawRoundRect(tmpRectF, radius, radius, capPaint)
        val segment = (right - left) * segRatio
        val travel = (right - left) - segment
        val segLeft = left + travel * t
        capPaint.color = ImeTheme.accent
        tmpRectF.set(segLeft, top, segLeft + segment, top + barHeight)
        canvas.drawRoundRect(tmpRectF, radius, radius, capPaint)
    }

    /** 在由端侧神经模型改判晋升的候选文字右上角画一颗四芒星微标：高置信/续写为实心 ✦，中置信备选为空心描边 ✧ */ 
    private fun drawNeuralSparkle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        hollow: Boolean = false,
    ) {
        val inner = r * if (hollow) 0.38f else 0.34f
        sparklePath.reset()
        sparklePath.moveTo(cx, cy - r)
        sparklePath.lineTo(cx + inner, cy - inner)
        sparklePath.lineTo(cx + r, cy)
        sparklePath.lineTo(cx + inner, cy + inner)
        sparklePath.lineTo(cx, cy + r)
        sparklePath.lineTo(cx - inner, cy + inner)
        sparklePath.lineTo(cx - r, cy)
        sparklePath.lineTo(cx - inner, cy - inner)
        sparklePath.close()
        capPaint.color = ImeTheme.accentText
        if (hollow) {
            capPaint.style = Paint.Style.STROKE
            capPaint.strokeWidth = dp(1.05f)
            capPaint.strokeJoin = Paint.Join.ROUND
            capPaint.alpha = 220
            canvas.drawPath(sparklePath, capPaint)
            capPaint.style = Paint.Style.FILL
        } else {
            capPaint.alpha = 225
            canvas.drawPath(sparklePath, capPaint)
        }
        capPaint.alpha = 255
    }

    /** 在由 `.gram` 统计语言模型实际改判的候选右上角画一组精致的雾蓝三柱统计微标（与神经薄荷绿四芒星区分） */
    private fun drawGramBars(
        canvas: Canvas,
        left: Float,
        cy: Float,
    ) {
        val barW = dp(GRAM_BAR_W_DP)
        val gap = dp(GRAM_BAR_GAP_DP)
        val maxH = dp(GRAM_BAR_MAX_H_DP)
        val bottom = cy + maxH * 0.5f
        val radius = barW * 0.5f
        capPaint.color = if (ImeTheme.isDark) GRAM_BADGE_COLOR_DARK else GRAM_BADGE_COLOR_LIGHT
        capPaint.alpha = 205
        val heights = floatArrayOf(maxH * 0.52f, maxH, maxH * 0.70f)
        for (i in heights.indices) {
            val x = left + i * (barW + gap)
            tmpRectF.set(x, bottom - heights[i], x + barW, bottom)
            canvas.drawRoundRect(tmpRectF, radius, radius, capPaint)
        }
        capPaint.alpha = 255
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        layoutItems()

        textPaint.getFontMetrics(fm)
        val baseline = (itemRowTop + height) / 2f - (fm.ascent + fm.descent) / 2f

        // 展开时把当前拼音直接放进主行居中对齐右侧收起箭头，避免上方留下大块空白
        if (!expanded) {
            drawPreedit(canvas)
            if (candidates.isEmpty()) {
                if (deploying) drawDeployProgress(canvas) else drawIdleHint(canvas)
            } else {
                val clipRight = CandidateBarFadeGeometry.clipRight(contentRightEdge(), itemGap)
                canvas.save()
                canvas.clipRect(0f, itemRowTop, clipRight, height.toFloat())
                for (item in items) {
                    // 横滑之后左右两侧会有整条在视野外的候选：跳过，不白画
                    if (item.visual.right < 0f || item.visual.left >= clipRight) continue
                    val active = item.index == highlighted
                    val pressed = item.index == pressedItemIndex
                    if (pressed) {
                        capPaint.color = ImeTheme.sunken
                        canvas.drawRoundRect(item.visual, itemRadius, itemRadius, capPaint)
                    } else if (active) {
                        capPaint.color = WanwenSpec.COLOR_CANDIDATE_ACTIVE_BG
                        canvas.drawRoundRect(item.visual, itemRadius, itemRadius, capPaint)
                    }
                    textPaint.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    textPaint.color =
                        if (active || pressed) WanwenSpec.COLOR_CANDIDATE_ACTIVE_TEXT else WanwenSpec.COLOR_CANDIDATE_TEXT
                    val isNeural = item.index == neuralItemIndex
                    val isGram = !isNeural && item.index == gramItemIndex
                    val sparkleR = dp(NEURAL_SPARKLE_RADIUS_DP)
                    val sparkleGap = dp(NEURAL_SPARKLE_GAP_DP)
                    val gramBarW = dp(GRAM_BAR_TOTAL_W_DP)
                    val gramGap = dp(GRAM_BADGE_GAP_DP)
                    val gramHalfH = dp(GRAM_BAR_MAX_H_DP) * 0.5f
                    val badgeW =
                        when {
                            isNeural -> sparkleGap + sparkleR * 2f
                            isGram -> gramGap + gramBarW
                            else -> 0f
                        }
                    val badgeHalfH = if (isNeural) sparkleR else gramHalfH
                    val badgeCy = (baseline + fm.ascent * 0.62f).coerceAtLeast(item.visual.top + badgeHalfH + dp(4f))
                    val drawBadge: (Float) -> Unit = { rightOfContent ->
                        if (isNeural) {
                            drawNeuralSparkle(canvas, rightOfContent + sparkleGap + sparkleR, badgeCy, sparkleR, hollow = neuralItemMedium)
                        } else if (isGram) {
                            drawGramBars(canvas, rightOfContent + gramGap, badgeCy)
                        }
                    }
                    if (item.comment.isEmpty()) {
                        if (isNeural || isGram) {
                            val wordW = textPaint.measureText(item.label)
                            val totalW = wordW + badgeW
                            val startX = item.visual.centerX() - totalW / 2f
                            textPaint.textAlign = Paint.Align.LEFT
                            canvas.drawText(item.label, startX, baseline, textPaint)
                            drawBadge(startX + wordW)
                            textPaint.textAlign = Paint.Align.CENTER
                        } else {
                            textPaint.textAlign = Paint.Align.CENTER
                            canvas.drawText(item.label, item.visual.centerX(), baseline, textPaint)
                        }
                    } else {
                        // 有错音纠错 / 拼音提示注释：主词与小号灰字（及可选模型角标）作为一个视觉整体在胶囊内居中
                        val wordW = textPaint.measureText(item.label)
                        val cGap = dp(4f)
                        commentPaint.textSize = sp(10.5f)
                        val maxCommentW = (item.visual.width() - itemPaddingH * 2f - wordW - cGap - badgeW).coerceAtLeast(0f)
                        val drawnComment =
                            if (maxCommentW >= dp(14f)) ellipsize(item.comment, commentPaint, maxCommentW) else ""
                        if (drawnComment.isEmpty()) {
                            if (isNeural || isGram) {
                                val totalW = wordW + badgeW
                                val startX = item.visual.centerX() - totalW / 2f
                                textPaint.textAlign = Paint.Align.LEFT
                                canvas.drawText(item.label, startX, baseline, textPaint)
                                drawBadge(startX + wordW)
                                textPaint.textAlign = Paint.Align.CENTER
                            } else {
                                textPaint.textAlign = Paint.Align.CENTER
                                canvas.drawText(item.label, item.visual.centerX(), baseline, textPaint)
                            }
                        } else {
                            val commentW = commentPaint.measureText(drawnComment)
                            val contentW = wordW + cGap + commentW
                            val totalW = contentW + badgeW
                            val startX = item.visual.centerX() - totalW / 2f
                            textPaint.textAlign = Paint.Align.LEFT
                            canvas.drawText(item.label, startX, baseline, textPaint)
                            commentPaint.color = if (active) ImeTheme.accentText else ImeTheme.inkSecondary
                            canvas.drawText(drawnComment, startX + wordW + cGap, baseline, commentPaint)
                            drawBadge(startX + contentW)
                            textPaint.textAlign = Paint.Align.CENTER
                        }
                    }
                }
                canvas.restore()
                textPaint.typeface = Typeface.DEFAULT
                drawScrollFade(canvas)
            }
        } else if (preeditText.isNotEmpty()) {
            textPaint.typeface = Typeface.DEFAULT
            textPaint.color = WanwenSpec.COLOR_CANDIDATE_PREEDIT
            textPaint.textAlign = Paint.Align.LEFT
            canvas.save()
            canvas.clipRect(horizontalPadding, 0f, expandRect.left - dp(6f), height.toFloat())
            canvas.drawText(preeditText, horizontalPadding, baseline, textPaint)
            canvas.restore()
        }

        // 英文模式轻胶囊：在英文联想候选右侧 / 浮窗空闲态保持一键可达
        if (showingEnglishPill) drawEnglishModePill(canvas)

        // 无候选时展开是死入口：不画箭头，也不留可点的假热区
        if (candidates.isNotEmpty()) drawActions(canvas)
    }

    private fun drawEnglishModePill(canvas: Canvas) {
        if (englishPillRect.isEmpty) return
        val r = dp(16f)
        if (modePillPressed) {
            capPaint.color = ImeTheme.sunken
            canvas.drawCircle(englishPillRect.centerX(), englishPillRect.centerY(), r, capPaint)
        }
        val ink =
            when {
                modePillPressed -> ImeTheme.accentText
                englishRawMode -> ImeTheme.inkSecondary
                else -> ImeTheme.accentText
            }
        modePillPaint.typeface = WanwenTheme.typeface(context, if (englishRawMode) 500 else 600)
        GlyphArt.drawEnglishModeIcon(
            canvas = canvas,
            cx = englishPillRect.centerX(),
            cy = englishPillRect.centerY(),
            density = density,
            rawMode = englishRawMode,
            color = ink,
            dotColor = ImeTheme.accent,
            textPaint = modePillPaint,
            linePaint = modePillStrokePaint,
        )
    }

    /**
     * 横滑提示：左/右缘 16dp 从透明画布色渐隐到实心画布色（修正旧版 `0x00FFFFFF or ...` 恒白 Bug）。
     */
    private fun drawScrollFade(canvas: Canvas) {
        if (maxScrollX <= 0f || ImeTheme.hasWallpaper) return
        val canvasColor = WanwenSpec.COLOR_KEYBOARD_CANVAS
        val transparentCanvas = canvasColor and 0x00FFFFFF
        // 左缘渐隐：向右滑出首项后柔和过渡，不硬切
        if (scrollX > 0.5f) {
            val lLeft = 0f
            val lRight = fadeWidth
            val key = CandidateBarFadeGeometry.shaderKey(lRight, canvasColor)
            if (leftFadeShader == null || leftFadeShaderKey != key) {
                leftFadeShader =
                    LinearGradient(
                        lLeft,
                        0f,
                        lRight,
                        0f,
                        canvasColor,
                        transparentCanvas,
                        Shader.TileMode.CLAMP,
                    )
                leftFadeShaderKey = key
            }
            fadePaint.shader = leftFadeShader
            canvas.drawRect(lLeft, itemRowTop, lRight, height.toFloat(), fadePaint)
            fadePaint.shader = null
        }
        // 右缘渐隐：右边界与文字裁剪区完全相同（contentRightEdge() - itemGap）
        if (scrollX >= maxScrollX - 0.5f) return
        val right = CandidateBarFadeGeometry.clipRight(contentRightEdge(), itemGap)
        val left = CandidateBarFadeGeometry.fadeLeft(right, fadeWidth)
        if (left >= right) return
        val key = CandidateBarFadeGeometry.shaderKey(right, canvasColor)
        if (fadeShader == null || fadeShaderKey != key) {
            fadeShader =
                LinearGradient(
                    left,
                    0f,
                    right,
                    0f,
                    transparentCanvas,
                    canvasColor,
                    Shader.TileMode.CLAMP,
                )
            fadeShaderKey = key
        }
        fadePaint.shader = fadeShader
        canvas.drawRect(left, itemRowTop, right, height.toFloat(), fadePaint)
        fadePaint.shader = null
    }

    /**
     * 没有候选时这一条写什么：
     * - 正在组合（有拼音串）：显示拼音串本身——用户至少看得到自己打了什么；
     * - 否则：显示占位语（「输入拼音」/「词库未就绪」）。
     */
    private fun drawIdleHint(canvas: Canvas) {
        // 有组合串时由 [drawPreedit] 画，这里只负责「什么都没有」时的占位语
        if (preeditText.isNotEmpty()) return
        placeholderPaint.textSize = sp(WanwenSpec.FONT_PLACEHOLDER_SP)
        placeholderPaint.color = WanwenSpec.COLOR_CANDIDATE_PLACEHOLDER
        val pm = placeholderPaint.fontMetrics
        val baseline = height / 2f - (pm.ascent + pm.descent) / 2f
        canvas.save()
        canvas.clipRect(horizontalPadding, 0f, contentRightEdge() - dp(4f), height.toFloat())
        canvas.drawText(placeholder, horizontalPadding, baseline, placeholderPaint)
        canvas.restore()
    }

    /** 拼音行：候选上方独立一行，灰色小字（微信同款位置） */
    private fun drawPreedit(canvas: Canvas) {
        if (preeditText.isEmpty() || preeditWidth <= 0f) return
        preeditPaint.textSize = sp(WanwenSpec.FONT_PREEDIT_SP)
        preeditPaint.color = WanwenSpec.COLOR_CANDIDATE_PREEDIT
        val pm = preeditPaint.fontMetrics
        val lineCenter = dp(WanwenSpec.PREEDIT_LINE_DP) / 2f
        val baseline = lineCenter - (pm.ascent + pm.descent) / 2f
        canvas.drawText(preeditText, horizontalPadding, baseline, preeditPaint)
    }

    /**
     * 右侧唯一的动作：展开 / 收起更多候选。
     *
     * 展开面板在下方键盘区原位覆盖，因此收起态画**向下**箭头（180°），展开态转到**向上**（0°）表示收起。
     */
    private fun drawActions(canvas: Canvas) {
        val color = if (expandPressed) ImeTheme.accentText else WanwenSpec.COLOR_CANDIDATE_ACTION
        val cy = (itemRowTop + height) / 2f - dp(WanwenSpec.CANDIDATE_ACTION_OPTICAL_DP)
        if (expandPressed) {
            capPaint.color = ImeTheme.sunken
            canvas.drawCircle(expandRect.centerX(), cy, dp(16f), capPaint)
        }
        val glyphBox = dp(WanwenSpec.CANDIDATE_ACTION_ICON_DP)
        tmpRectF.set(
            expandRect.centerX() - glyphBox / 2f,
            cy - glyphBox / 2f,
            expandRect.centerX() + glyphBox / 2f,
            cy + glyphBox / 2f,
        )
        GlyphArt.drawRotated(
            canvas,
            Glyph.CHEVRON_UP,
            tmpRectF,
            color,
            arrowRotation,
        )
    }

    /** 箭头翻转：收起 = 180°（朝下展开），展开 = 0°（朝上收起），120ms */
    private fun animateArrow(expandedNow: Boolean) {
        val target = if (expandedNow) 0f else 180f
        if (arrowRotation == target) return
        arrowAnimator?.cancel()
        arrowAnimator =
            ValueAnimator.ofFloat(arrowRotation, target).apply {
                duration = WanwenSpec.ANIM_ARROW_ROTATE_MS
                interpolator = decelerate
                addUpdateListener {
                    arrowRotation = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollX = scroller.currX.toFloat().coerceIn(0f, maxScrollX)
            maybeRequestMore()
            postInvalidateOnAnimation()
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    // ---- 触控 ----

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) scroller.abortAnimation()
                removeCallbacks(longPressRunnable)
                actionPopup?.dismiss()
                actionPopup = null
                recycleVelocityTracker()
                if (!expanded &&
                    candidates.isNotEmpty() &&
                    CandidateTapGuard.isBottomEdgeGuardHit(
                        y = event.y,
                        viewHeight = height.toFloat(),
                        guardBandPx = dp(WanwenSpec.CANDIDATE_BOTTOM_GUARD_DP),
                        nowMs = SystemClock.uptimeMillis(),
                        lastTypingTapMs = lastTypingTapAtMs,
                        windowMs = WanwenSpec.CANDIDATE_TYPING_GUARD_MS,
                    )
                ) {
                    guardIgnoredDown = true
                    pressedItemIndex = -1
                    expandPressed = false
                    modePillPressed = false
                    return true
                }
                guardIgnoredDown = false
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                downX = event.x
                downY = event.y
                dragging = false
                longPressFired = false
                downWasExpanded =
                    expanded ||
                        SystemClock.uptimeMillis() - popupDismissedAt <=
                        WanwenSpec.CANDIDATE_EXPAND_TOGGLE_GUARD_MS
                modePillPressed = showingEnglishPill && englishPillHit.contains(event.x, event.y)
                expandPressed = !modePillPressed && candidates.isNotEmpty() && expandRect.contains(event.x, event.y)
                pressedItemIndex =
                    if (!expanded && !expandPressed && !modePillPressed) {
                        items.firstOrNull { it.hit.contains(event.x, event.y) }?.index ?: -1
                    } else {
                        -1
                    }
                longPressIndex = pressedItemIndex
                if (pressedItemIndex >= 0 && onLongPressAction != null) {
                    postDelayed(longPressRunnable, 450L)
                }
                if (modePillPressed || expandPressed || pressedItemIndex >= 0) invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (guardIgnoredDown) return true
                velocityTracker?.addMovement(event)
                if (longPressFired) return true
                if (!expanded && (maxScrollX > 0f || hasNextPage || hasPrevPage)) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!dragging &&
                        abs(dx) > dp(WanwenSpec.CANDIDATE_SCROLL_SLOP_DP) &&
                        abs(dx) > abs(dy)
                    ) {
                        dragging = true
                        removeCallbacks(longPressRunnable)
                        pressedItemIndex = -1
                        expandPressed = false
                        modePillPressed = false
                    }
                    if (dragging) {
                        scrollX = (scrollX - dx).coerceIn(0f, maxScrollX)
                        downX = event.x
                        downY = event.y
                        maybeRequestMore()
                        invalidate()
                        return true
                    }
                }
                if (modePillPressed && (!showingEnglishPill || !englishPillHit.contains(event.x, event.y))) {
                    modePillPressed = false
                    invalidate()
                } else if (expandPressed && !expandRect.contains(event.x, event.y)) {
                    expandPressed = false
                    invalidate()
                } else if (pressedItemIndex >= 0) {
                    val still = items.firstOrNull { it.index == pressedItemIndex }?.hit?.contains(event.x, event.y) == true
                    if (!still) {
                        removeCallbacks(longPressRunnable)
                        pressedItemIndex = -1
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (guardIgnoredDown) {
                    guardIgnoredDown = false
                    return true
                }
                removeCallbacks(longPressRunnable)
                val x = event.x
                val y = event.y
                val wasModePillPressed = modePillPressed
                val wasExpandPressed = expandPressed
                val wasPressedItem = pressedItemIndex
                val wasLongPress = longPressFired
                modePillPressed = false
                expandPressed = false
                pressedItemIndex = -1
                longPressFired = false
                longPressIndex = -1
                invalidate()
                if (wasLongPress) {
                    recycleVelocityTracker()
                    return true
                }
                if (dragging) {
                    dragging = false
                    val vx =
                        velocityTracker?.let {
                            it.computeCurrentVelocity(1000)
                            it.xVelocity.toInt()
                        } ?: 0
                    recycleVelocityTracker()
                    if (abs(vx) > dp(80f).toInt() && maxScrollX > 0f) {
                        scroller.fling(scrollX.toInt(), 0, -vx, 0, 0, maxScrollX.toInt(), 0, 0)
                        postInvalidateOnAnimation()
                    }
                    maybeRequestMore()
                    return true
                }
                recycleVelocityTracker()
                if (wasModePillPressed && showingEnglishPill && englishPillHit.contains(x, y)) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    dismissPopup()
                    onEnglishModeToggle?.invoke()
                    return true
                }
                if (candidates.isNotEmpty() && expandRect.contains(x, y) && (wasExpandPressed || downWasExpanded)) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    if (downWasExpanded) dismissPopup() else showGridPopup()
                    downWasExpanded = false
                    return true
                }
                if (expanded) {
                    dismissPopup()
                    return true
                }
                val hit = items.firstOrNull { it.hit.contains(x, y) }
                if (hit != null && (wasPressedItem < 0 || hit.index == wasPressedItem)) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    dismissPopup()
                    onSelect(hit.index)
                    return true
                }
                dismissPopup()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                guardIgnoredDown = false
                removeCallbacks(longPressRunnable)
                dragging = false
                modePillPressed = false
                expandPressed = false
                pressedItemIndex = -1
                longPressFired = false
                longPressIndex = -1
                recycleVelocityTracker()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** 清理 comment 文本：压缩空白并限制长度，避免超长注释撑爆胶囊 */
    private fun formatComment(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.length > 16) trimmed.take(15) + "…" else trimmed
    }

    /** 长按候选词弹出的紧凑操作浮条（首字 / 末字 / 删词） */
    private fun showCandidateActionPopup(
        anchor: View,
        anchorCenterX: Float,
        word: String,
        index: Int,
        global: Boolean,
    ) {
        val listener = onLongPressAction ?: return
        if (!anchor.isAttachedToWindow) return
        actionPopup?.dismiss()
        val actions = ArrayList<Pair<String, CandidateAction>>(3)
        val cpCount = word.codePointCount(0, word.length)
        if (cpCount >= 2) {
            val firstChar = String(Character.toChars(word.codePointAt(0)))
            val lastChar = String(Character.toChars(Character.codePointBefore(word, word.length)))
            actions += "首「$firstChar」" to CandidateAction.FIRST_CHAR
            if (lastChar != firstChar) {
                actions += "末「$lastChar」" to CandidateAction.LAST_CHAR
            }
        }
        actions += "删词" to CandidateAction.DELETE

        val bar =
            android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4f).toInt(), dp(4f).toInt(), dp(4f).toInt(), dp(4f).toInt())
                background =
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(ImeTheme.card)
                        cornerRadius = dp(14f)
                        setStroke(dp(1f).toInt().coerceAtLeast(1), ImeTheme.line)
                    }
            }
        var win: PopupWindow? = null
        actions.forEachIndexed { i, (label, act) ->
            if (i > 0) {
                bar.addView(
                    View(context).apply { setBackgroundColor(ImeTheme.line) },
                    android.widget.LinearLayout.LayoutParams(1, dp(20f).toInt()),
                )
            }
            val color = if (act == CandidateAction.DELETE) ImeTheme.danger else ImeTheme.ink
            val btn =
                android.widget.TextView(context).apply {
                    text = label
                    com.osfans.trime.wanwen.ui2.WanwenTheme.applyText(
                        this,
                        com.osfans.trime.wanwen.ui2.WanwenTheme.labelStrong,
                        color,
                    )
                    gravity = Gravity.CENTER
                    setPadding(dp(12f).toInt(), 0, dp(12f).toInt(), 0)
                    background =
                        com.osfans.trime.wanwen.ui2.pressable(
                            context,
                            android.graphics.Color.TRANSPARENT,
                            ImeTheme.sunken,
                            10f,
                        )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        win?.dismiss()
                        dismissPopup()
                        listener(index, act, global)
                    }
                }
            bar.addView(
                btn,
                android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(38f).toInt(),
                ),
            )
        }
        bar.measure(
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        val popW = bar.measuredWidth
        val popH = bar.measuredHeight
        win =
            PopupWindow(bar, popW, popH, false).apply {
                isOutsideTouchable = true
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                elevation = dp(8f)
                setOnDismissListener { if (actionPopup === this) actionPopup = null }
            }
        val xOff = (anchorCenterX - popW / 2f).toInt().coerceIn(dp(8f).toInt(), (anchor.width - popW - dp(8f).toInt()).coerceAtLeast(0))
        val yOff = -(anchor.height + popH + dp(4f).toInt())
        runCatching { win.showAsDropDown(anchor, xOff, yOff, Gravity.TOP) }
            .onSuccess { actionPopup = win }
            .onFailure { win.dismiss() }
    }

    /** 展开层被关掉（不管是谁关的）：记账回 collapsed，并留下时刻给 ⌄ 的宽限判定 */
    private fun onGridDismissed() {
        expanded = false
        expandPending = false
        popupDismissedAt = SystemClock.uptimeMillis()
        gridPopup = null
        animateArrow(false)
        onExpandDismissed?.invoke()
    }

    /**
     * 首次请求的条数：两行按真实字宽装箱，一条长词可能占半行，给 20 条足够铺满两页；
     * 不够时翻到最后一页会再要一段（[CandidateGridPopup.onNeedMore]）。
     */
    private fun expandPlan(): Int =
        if (candidates.isEmpty() || width <= 0) 0 else WanwenSpec.CANDIDATE_EXPAND_PAGE_SIZE

    private fun showGridPopup() {
        if (candidates.isEmpty()) return
        if (!isAttachedToWindow) return
        val request = onExpandRequest
        if (request != null) {
            // 先记账、再要数据：第一段永远是「从全局第 0 条起」，之后的段由滚动触发追加
            expandPending = true
            expanded = true
            animateArrow(true)
            expandSegment = expandPlan().coerceAtLeast(candidates.size)
            request(0, expandSegment)
            return
        }
        showExpanded(candidates, highlighted, global = false)
    }

    /**
     * 宿主把这一屏要的候选取回来了（**全局序号，从 0 起**）。
     *
     * 回来的晚了（用户已经收起 / 换了输入）就丢掉：`expandPending` 是这条路径的唯一判据。
     */
    fun submitExpanded(
        list: List<CandidateProto>,
        highlightedGlobal: Int,
        hasMore: Boolean? = null,
    ) {
        // 候选是引擎线程取回来的：PopupWindow / ValueAnimator 只能在 Looper 线程跑，
        // 这里自己纠正一次（宿主忘了 post 也不会崩）
        if (Looper.myLooper() != Looper.getMainLooper()) {
            post { submitExpanded(list, highlightedGlobal, hasMore) }
            return
        }
        if (list.isEmpty()) {
            if (expandPending || expanded) dismissExpandedForEmptyComposition()
            return
        }
        if (expandPending) {
            showExpanded(list, highlightedGlobal, global = true, requested = expandSegment, hasMore = hasMore)
            return
        }
        // 展开层开着、候选表又换了：**原地换内容**，不关窗、不折回去
        val host = inlineExpandHost
        if (host != null && host.isShowing()) {
            host.replace(list, highlightedGlobal, expandSegment, hasMore)
            return
        }
        gridPopup?.takeIf { it.isShowing() }?.replace(list, highlightedGlobal, expandSegment, hasMore)
    }

    /**
     * 宿主把「滚到底后追加的那一段」取回来了。
     *
     * [offset] 是这一段在**整条候选流**里的起点：与弹层当前已累积条数不符就丢掉
     * （典型来源：收起后又重新展开，上一段的回包才到）——弹层内部按它做幂等。
     */
    fun appendExpanded(
        offset: Int,
        list: List<CandidateProto>,
        requested: Int,
        hasMore: Boolean? = null,
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            post { appendExpanded(offset, list, requested, hasMore) }
            return
        }
        inlineExpandHost?.takeIf { it.isShowing() }?.append(offset, list, requested, hasMore)
        gridPopup?.append(offset, list, requested, hasMore)
    }

    private fun showExpanded(
        list: List<CandidateProto>,
        selected: Int,
        global: Boolean,
        requested: Int = list.size,
        hasMore: Boolean? = null,
    ) {
        expandPending = false
        if (!isAttachedToWindow) {
            dismissExpandedForEmptyComposition()
            return
        }
        // 同一次展开只留一个弹层：刷新回包万一走到这里，也先把旧的收掉再建
        gridPopup?.onDismiss = null
        gridPopup?.dismiss()
        gridPopup = null
        val host = inlineExpandHost
        if (host != null) {
            host.hapticMode = hapticMode
            host.onSelect = { index ->
                // 键盘位展开：长句逐段选词后保持展开并原地刷新剩余音节；
                // 整句上屏完成由 setPreedit("") / submit(空) 自动收起。
                if (!global) dismissPopup()
                if (global) onSelectGlobal?.invoke(index) ?: onSelect(index) else onSelect(index)
            }
            host.onLongPress =
                if (onLongPressAction != null) {
                    { idx, text, cx ->
                        val barLoc = IntArray(2)
                        getLocationOnScreen(barLoc)
                        val localCx = (cx - barLoc[0]).coerceIn(dp(24f), (width - dp(24f)).coerceAtLeast(dp(24f)))
                        showCandidateActionPopup(this, localCx, text, idx, global = global)
                    }
                } else {
                    null
                }
            host.onNeedMore = { offset, count -> onExpandRequest?.invoke(offset, count) }
            host.onCollapse = { dismissPopup() }
            host.submit(list, selected, requested, hasMore)
            host.show()
            expanded = true
            animateArrow(true)
            return
        }
        val select: (Int) -> Unit = { index ->
            dismissPopup()
            if (global) onSelectGlobal?.invoke(index) ?: onSelect(index) else onSelect(index)
        }
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val maxHeight =
            (loc[1] - dp(WanwenSpec.CANDIDATE_EXPAND_MARGIN_DP) - dp(WanwenSpec.CANDIDATE_EXPAND_TOP_GUARD_DP))
                .coerceAtLeast(0f)
        val popup =
            CandidateGridPopup(
                context = context,
                onSelect = select,
                initialHapticMode = hapticMode,
                onLongPress =
                    if (onLongPressAction != null) {
                        { idx, text, cx ->
                            showCandidateActionPopup(this, cx, text, idx, global = global)
                        }
                    } else {
                        null
                    },
            ).apply {
                this.candidateFontScale = this@CandidateBar.candidateFontScale
                onNeedMore = { offset, count -> onExpandRequest?.invoke(offset, count) }
                submit(list, selected, requested, hasMore)
                onDismiss = ::onGridDismissed
            }
        if (popup.showAbove(this, maxHeight)) {
            gridPopup = popup
            expanded = true
            animateArrow(true)
        } else {
            popup.onDismiss = null
            dismissExpandedForEmptyComposition()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPressRunnable)
        gridPopup?.onDismiss = null
        dismissPopup()
        expanded = false
        expandPending = false
        arrowAnimator?.cancel()
        arrowAnimator = null
        arrowRotation = 180f
        if (!scroller.isFinished) scroller.abortAnimation()
        recycleVelocityTracker()
        removeCallbacks(progressRunnable)
        super.onDetachedFromWindow()
    }
}

/**
 * 候选胶囊在候选栏里的竖直几何（**纯算术**，JVM 单测直接断言）。
 *
 * 只有一条口径：**拼音行恒预留**。候选栏高度固定 58dp，拼音行 18dp + 胶囊 32dp
 * 正好放得下（余 8dp）；有没有拼音都从 18dp 之下开始排，胶囊 top 恒为 22dp。
 *
 * 旧实现按「有没有拼音」二选一（0 或 18），结果是联想比组合中的候选**高 9dp**——
 * 主人看到的「联想没有拼音时上移、垂直居中在那个框」就是这条。
 */
internal object CandidateRowGeometry {
    /** 候选行上边界：拼音行恒预留，与是否有拼音无关 */
    fun rowTop(
        heightPx: Float,
        preeditLinePx: Float,
        pillPx: Float,
    ): Float = preeditLinePx.coerceAtMost((heightPx - pillPx).coerceAtLeast(0f))

    /**
     * 候选胶囊顶边。
     *
     * [preeditPresent] 是**故意保留的入参**：它只用来在单测里钉住「有没有拼音都得同一条 top」，
     * 实现里不许再拿它分支。真机回归一旦有人把分支写回来，`ImeShellTest` 的用例会转红。
     */
    @Suppress("UNUSED_PARAMETER")
    fun pillTop(
        heightPx: Float,
        preeditLinePx: Float,
        pillPx: Float,
        preeditPresent: Boolean,
    ): Float {
        val rowTop = rowTop(heightPx, preeditLinePx, pillPx)
        val inset = ((heightPx - rowTop - pillPx) / 2f).coerceAtLeast(0f)
        // 拼音有没有都走同一条几何；preeditPresent 只为把这条口径写进签名，供单测对照两态。
        return rowTop + inset
    }
}

/**
 * 收起态候选横排的装箱（**纯算术**，JVM 单测直接断言）。
 *
 * 为什么抽出来：候选能不能「放得下 4 条」是主人反复问的读数，靠肉眼看截图判定不可靠。
 * 这里只做一件事——给定每条文字的真实宽度与预算，算出每条的位置与整行内容宽度；
 * 内容比预算宽时由调用方横滑（[maxScroll]）。
 *
 * 口径与 `CandidateBar.layoutItems` 完全同源：`内容宽 = 文字宽 + 左右内距`，
 * 条与条之间一个 [gap]；单条超过整行预算时按整行省略（物理极限，不是裁剪）。
 */
internal object CandidateRowLayout {
    /** 一条的位置（内容坐标系，未减横滑偏移） */
    data class Placed(
        val index: Int,
        val left: Float,
        val width: Float,
        val label: String,
    )

    data class Row(
        val items: List<Placed>,
        val contentWidth: Float,
    )

    fun place(
        texts: List<String>,
        budget: Float,
        itemPadding: Float,
        gap: Float,
        measure: (String) -> Float,
        ellipsize: (String, Float) -> String,
        minWidth: Float = 0f,
        extraWidths: List<Float> = emptyList(),
    ): Row {
        if (texts.isEmpty() || budget <= 0f) return Row(emptyList(), 0f)
        val items = ArrayList<Placed>(texts.size)
        var cursor = 0f
        texts.forEachIndexed { index, text ->
            val extra = extraWidths.getOrElse(index) { 0f }.coerceAtLeast(0f)
            var width = maxOf(measure(text) + extra + itemPadding * 2f, minWidth)
            var label = text
            if (width > budget) {
                width = budget
                label = ellipsize(text, (budget - itemPadding * 2f).coerceAtLeast(1f))
            }
            items += Placed(index, cursor, width, label)
            cursor += width + gap
        }
        return Row(items, (cursor - gap).coerceAtLeast(0f))
    }

    /** 需要横滑多远才能看到最后一条；0 = 一屏放得下 */
    fun maxScroll(
        contentWidth: Float,
        budget: Float,
    ): Float = (contentWidth - budget).coerceAtLeast(0f)

    /** 一屏完整可见的条数（含部分可见的最后一条不算） */
    fun visibleCount(
        row: Row,
        budget: Float,
    ): Int = row.items.count { it.left + it.width <= budget + 0.01f }
}

/**
 * 展开层的分页与视口几何（**纯算术**，JVM 单测直接断言）。
 *
 * 为什么要抽出来：主人报「候选经常没有翻页按钮」，而这件事只有两个可判定的原因——
 * ① 一页容量算出来比引擎给的条数还大（单字 20sp 时每行 9 条、三行 27 条，首段只取 20 条
 * → 永远一页）；② 视口高度被夹小，44dp 翻页条和第三行叠在一起。肉眼看截图判不出来。
 */
internal object CandidateGridLayout {
    /** 一格：页内坐标（左上角相对弹层），[index] 是整条候选流里的序号 */
    data class Cell(
        val index: Int,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = right - left
    }

    /** 一个矩形（翻页条命中盒） */
    data class Box(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }

    /**
     * 按格宽装箱分页：一行放不下换行，行满换页。与原实现逐行等价（不改行为）。
     *
     * @param widths 每格的**最终宽度**（文字宽 + 左右内距，已缩到不超过 [maxWidth]）
     */
    fun place(
        widths: List<Float>,
        maxWidth: Float,
        rows: Int,
        padding: Float,
        rowHeight: Float,
        gap: Float,
    ): List<List<Cell>> {
        if (widths.isEmpty() || maxWidth <= 0f || rows <= 0) return emptyList()
        val out = ArrayList<List<Cell>>()
        var page = ArrayList<Cell>()
        var row = 0
        var x = padding

        fun flushPage() {
            if (page.isNotEmpty()) out += page
            page = ArrayList()
            row = 0
            x = padding
        }

        widths.forEachIndexed { index, raw ->
            val width = raw.coerceAtMost(maxWidth)
            if (row >= rows) flushPage()
            if (x + width > padding + maxWidth) {
                if (row == rows - 1) {
                    flushPage()
                } else {
                    row++
                    x = padding
                }
            }
            val top = padding + row * rowHeight
            page += Cell(index, x, top, x + width, top + rowHeight)
            x += width + gap
        }
        if (page.isNotEmpty()) out += page
        return out
    }

    /**
     * 视口里放得下几行：**先扣掉上下内距与 44dp 翻页条**，剩下的才是网格的高度。
     *
     * 旧实现固定画三行、翻页条按弹层底边摆，视口被夹小时第三行压在翻页条上；
     * 现在行数跟着视口走，翻页条永远单独占一条 44dp。
     */
    fun visibleRows(
        viewportHeight: Float,
        padding: Float,
        rowHeight: Float,
        toolbar: Float,
        maxRows: Int,
    ): Int {
        val room = viewportHeight - padding * 2f - toolbar
        if (room < rowHeight) return 1
        return (room / rowHeight).toInt().coerceIn(1, maxRows.coerceAtLeast(1))
    }

    /**
     * 弹层视口高度：需要多少给多少，但不超过上方可用空间 [maxHeight]。
     *
     * 下限是「上下内距 + 一行 + 翻页条」——再小就没有可点的翻页条了；宁可让窗口顶出屏幕，
     * 也不把唯一的翻页入口裁掉（横屏全屏输入法时才会触发这条下限）。
     */
    fun viewportHeight(
        needed: Float,
        maxHeight: Float,
        padding: Float,
        rowHeight: Float,
        toolbar: Float,
    ): Int {
        val minHeight = padding * 2f + rowHeight + toolbar
        return needed.coerceAtMost(maxHeight.coerceAtLeast(minHeight)).toInt()
    }

    /** 翻页条两枚箭头的命中盒：各 44×44，贴左右内距、贴弹层底边 */
    fun pager(
        width: Float,
        height: Float,
        padding: Float,
        toolbar: Float,
    ): Pair<Box, Box> {
        val top = height - toolbar
        return Box(padding, top, padding + toolbar, height) to
            Box(width - padding - toolbar, top, width - padding, height)
    }

    /**
     * 现在该不该向宿主再要一段候选。
     *
     * 判据只有一条：**当前停在最后一页，而且宿主说还有**。单页时也算「最后一页」——
     * 这正是单字候选（一页 27 条 > 首段 20 条）永远不出翻页按钮的那条缝。
     */
    fun needsMore(
        pageCount: Int,
        pageIndex: Int,
        hasMore: Boolean,
        loading: Boolean,
    ): Boolean = hasMore && !loading && pageCount > 0 && pageIndex >= pageCount - 1
}

/**
 * 「⌄」弹出的候选浮层：**固定三行 + 横向翻页**。
 *
 * 主人拍的口径（2026-11-10 更新：按主流输入法，20sp、**三行**）：
 * - 只三行，不竖向滚动；左右箭头（44dp 命中）或左右滑动翻页；点空白收起；
 * - 一页能放几条由**文字真实宽度**决定（逐条量宽、三行装箱），不留空格也不截断；
 * - 超长词句先缩字号到 11sp，仍超宽就 `textScaleX` 横向压缩——一个字都不省，
 *   允许它独占一行；
 * - 只有一页时不画翻页条；上屏序号仍是**全局序号**（列表从全局第 0 条累积）。
 */
private class CandidateGridPopup(
    context: Context,
    private val onSelect: (Int) -> Unit,
    private val onLongPress: ((index: Int, text: String, centerX: Float) -> Unit)? = null,
    initialHapticMode: HapticMode = HapticMode.MEDIUM,
) : View(context) {
    var hapticMode: HapticMode = initialHapticMode

    var candidateFontScale: Float = WanwenSpec.CANDIDATE_FONT_SCALE_DEFAULT
        set(value) {
            val clamped = value.coerceIn(WanwenSpec.CANDIDATE_FONT_SCALE_MIN, WanwenSpec.CANDIDATE_FONT_SCALE_MAX)
            if (field == clamped) return
            field = clamped
            textPaint.textSize = sp(WanwenSpec.FONT_CANDIDATE_GRID_SP * clamped)
            layoutPages()
            invalidate()
        }

    fun refreshTheme() {
        background =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(ImeTheme.candidateSurface)
                cornerRadius = dpF(WanwenSpec.CANDIDATE_EXPAND_RADIUS_DP)
                setStroke(dpF(1f).toInt().coerceAtLeast(1), ImeTheme.line)
            }
        pagerPaint.color = ImeTheme.inkSecondary
        gridCommentPaint.color = ImeTheme.inkSecondary
        invalidate()
    }
    private val density = resources.displayMetrics.density
    private val spUnit = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)

    private val rowHeight = dp(WanwenSpec.CANDIDATE_EXPAND_ROW_HEIGHT_DP)
    private val padding = dp(WanwenSpec.CANDIDATE_EXPAND_PADDING_DP)
    private val radius = dpF(WanwenSpec.CANDIDATE_ITEM_RADIUS_DP)
    private val textInset = dpF(WanwenSpec.CANDIDATE_GRID_CELL_INSET_DP)
    private val gap = dpF(WanwenSpec.CANDIDATE_ITEM_GAP_DP)
    private val toolbarHeight = dp(WanwenSpec.CANDIDATE_PAGER_HEIGHT_DP)

    /** 固定三行：一页三行，横向翻页 */
    private val rows = WanwenSpec.CANDIDATE_EXPAND_ROWS

    /** 当前视口实际放得下的行数（≤ [rows]）：翻页条 44dp 先扣掉，行数跟着可用高度走 */
    private var visibleRows = WanwenSpec.CANDIDATE_EXPAND_ROWS

    private var candidates: List<CandidateProto> = emptyList()
    private var highlighted = 0
    private var segmentSize = 0
    private var loadingMore = false
    private var hasMore = true
    private var consecutiveEmptyAppends = 0

    var onNeedMore: ((offset: Int, count: Int) -> Unit)? = null

    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }
    private val pagerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = WanwenSpec.COLOR_CANDIDATE_ACTION
        }

    private data class Cell(
        val rect: RectF,
        val index: Int,
        val label: String,
        val textSize: Float,
        val scaleX: Float,
        val comment: String = "",
    )

    /** 分好页的格子；页内最多 [WanwenSpec.CANDIDATE_EXPAND_ROWS] 行，格宽按文字真实宽度算，不截断 */
    private var pages: List<List<Cell>> = emptyList()
    private var pageIndex = 0

    private val prevRect = RectF()
    private val nextRect = RectF()

    private var popup: PopupWindow? = null
    private var popupWidth = 0
    private var viewportHeight = 0

    private var downX = 0f
    private var downY = 0f

    var onDismiss: (() -> Unit)? = null

    private fun dp(value: Float): Int = (value * density).toInt()
    private fun dpF(value: Float): Float = value * density
    private fun sp(value: Float) = value * spUnit

    init {
        background =
            android.graphics.drawable.GradientDrawable().apply {
                // 展开层**实心**（不假玻璃）：它盖在键盘上方，半透明会把下层键帽透出来；
                // 白卡 + 1dp 发丝边，与键盘的分界靠这条线，不靠更重的投影。
                setColor(WanwenSpec.COLOR_CANDIDATE_SURFACE)
                cornerRadius = dpF(WanwenSpec.CANDIDATE_EXPAND_RADIUS_DP)
                setStroke(dpF(1f).toInt().coerceAtLeast(1), ImeTheme.line)
            }
        textPaint.textSize = sp(WanwenSpec.FONT_CANDIDATE_GRID_SP)
    }

    private fun pageCount(): Int = pages.size.coerceAtLeast(1)

    fun submit(
        list: List<CandidateProto>,
        selected: Int,
        requested: Int,
        hasMoreHint: Boolean? = null,
    ) {
        candidates = list
        highlighted = selected
        segmentSize = requested
        hasMore = hasMoreHint ?: (requested > 0 && list.size >= requested)
        loadingMore = false
        consecutiveEmptyAppends = 0
        pageIndex = 0
        layoutPages()
        invalidate()
        // 单字候选在 3 行里能摆 27 条，而首段只取 20 条 ⇒ 恒为一页、没有翻页按钮。
        // 停在最后一页且宿主说还有时就补一段，翻页条才有出现的条件（一页到底则照旧不画）。
        requestMoreIfNeeded()
    }

    /** 追加一段：`offset` 必须等于当前已累积条数（收起后旧回包直接丢） */
    fun append(
        offset: Int,
        list: List<CandidateProto>,
        requested: Int,
        hasMoreHint: Boolean? = null,
    ) {
        if (offset != candidates.size) return
        loadingMore = false
        val decision =
            ExpandedCandidateLogic.decideAppend(
                appendedSize = list.size,
                requested = requested,
                hasMoreHint = hasMoreHint,
                prevEmptyAppends = consecutiveEmptyAppends,
            )
        consecutiveEmptyAppends = decision.consecutiveEmptyAppends
        hasMore = decision.hasMore
        if (list.isEmpty()) {
            if (decision.shouldRequestMore) requestMoreIfNeeded()
            return
        }
        val merged = ArrayList<CandidateProto>(candidates.size + list.size)
        merged += candidates
        merged += list
        candidates = merged
        layoutPages()
        invalidate()
        if (decision.shouldRequestMore) requestMoreIfNeeded()
    }

    fun replace(
        list: List<CandidateProto>,
        selected: Int,
        requested: Int,
        hasMoreHint: Boolean? = null,
    ) {
        candidates = list
        highlighted = selected
        segmentSize = requested
        hasMore = hasMoreHint ?: (requested > 0 && list.size >= requested)
        loadingMore = false
        consecutiveEmptyAppends = 0
        // 新候选表始终回到第 1 页，不再停留在上一组候选的旧页码
        pageIndex = 0
        pressedCellIndex = -1
        layoutPages()
        invalidate()
        requestMoreIfNeeded()
    }

    private val gridFm = Paint.FontMetrics()
    private val gridTmpRect = RectF()
    private var pressedCellIndex = -1
    private var gridMoved = false

    fun showAbove(
        anchor: View,
        maxHeightPx: Float,
    ): Boolean {
        val screenWidth = anchor.width
        if (screenWidth <= 0) return false
        popupWidth = screenWidth - padding * 2
        val needed = padding * 2f + rows * rowHeight + toolbarHeight
        var viewport =
            CandidateGridLayout.viewportHeight(
                needed = needed,
                maxHeight = maxHeightPx,
                padding = padding.toFloat(),
                rowHeight = rowHeight.toFloat(),
                toolbar = toolbarHeight.toFloat(),
            )
        visibleRows =
            CandidateGridLayout.visibleRows(
                viewportHeight = viewport.toFloat(),
                padding = padding.toFloat(),
                rowHeight = rowHeight.toFloat(),
                toolbar = toolbarHeight.toFloat(),
                maxRows = rows,
            )
        // 行数少了就不留空：视口收到「内距 + 实际行数 + 翻页条」，翻页条永远在底边
        viewport = (padding * 2f + visibleRows * rowHeight + toolbarHeight).toInt().coerceAtMost(viewport)
        viewportHeight = viewport
        layoutPages()
        // 宽度到这里才第一次可用（submit 时 popupWidth=0，量不出页）；量出单页就补一段
        requestMoreIfNeeded()
        val win =
            PopupWindow(this, popupWidth, viewportHeight, false).apply {
                isOutsideTouchable = false
                setBackgroundDrawable(null)
                elevation = dpF(8f)
                setOnDismissListener {
                    candidates = emptyList()
                    pages = emptyList()
                    pageIndex = 0
                    onDismiss?.invoke()
                }
            }
        val yOff = -(viewportHeight + anchor.height + dp(WanwenSpec.CANDIDATE_EXPAND_MARGIN_DP))
        val shown =
            runCatching { win.showAsDropDown(anchor, padding, yOff, Gravity.TOP) }
                .onFailure { win.dismiss() }
                .isSuccess
        if (!shown) return false
        popup = win
        invalidate()
        return true
    }

    fun isShowing(): Boolean = popup?.isShowing == true

    fun dismiss() {
        removeCallbacks(gridLongPressRunnable)
        candidates = emptyList()
        pages = emptyList()
        pageIndex = 0
        popup?.dismiss()
        popup = null
    }

    /** 量完一格的文字参数：真正的矩形由 [CandidateGridLayout.place] 算，纯算术可单测 */
    private data class CellMeta(
        val index: Int,
        val text: String,
        val comment: String,
        val textSize: Float,
        val scaleX: Float,
        val width: Float,
    )

    private val gridCommentPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = ImeTheme.inkSecondary
        }

    private var gridLongPressFired = false
    private val gridLongPressRunnable =
        Runnable {
            val idx = pressedCellIndex
            if (idx < 0 || gridMoved) return@Runnable
            val cell = pages.getOrNull(pageIndex)?.firstOrNull { it.index == idx } ?: return@Runnable
            val cb = onLongPress ?: return@Runnable
            gridLongPressFired = true
            pressedCellIndex = -1
            invalidate()
            HapticEngine.perform(context, this, hapticMode, HapticRole.TICK, longPress = true)
            cb(idx, cell.label, cell.rect.centerX() + padding)
        }

    /**
     * 按行分页：按文字**真实宽度**装箱，不量两遍、不截断。
     *
     * - 一行装不下就换行，行满就翻页；行数由视口决定（[visibleRows]，翻页条 44dp 单独占一条）；
     * - 正常字号放不下（超长词句）先缩字号到下限，仍放不下就 `textScaleX` 横向压缩，
     *   **一个字都不省**——这就是「允许最多占 1 行一个字词」。
     */
    private fun layoutPages() {
        pages = emptyList()
        if (popupWidth <= 0 || candidates.isEmpty()) return
        val maxWidth = (popupWidth - padding * 2f).coerceAtLeast(1f)
        val maxTextWidth = (maxWidth - textInset * 2f).coerceAtLeast(1f)
        val baseSize = sp(WanwenSpec.FONT_CANDIDATE_GRID_SP * candidateFontScale)
        val minSize = sp(WanwenSpec.CANDIDATE_GRID_MIN_FONT_SP * candidateFontScale)
        textPaint.textScaleX = 1f

        val metas = ArrayList<CellMeta>(candidates.size)
        candidates.forEachIndexed { index, candidate ->
            var size = baseSize
            textPaint.textSize = size
            var textWidth = textPaint.measureText(candidate.text)
            while (textWidth > maxTextWidth && size > minSize) {
                size = (size * 0.94f).coerceAtLeast(minSize)
                textPaint.textSize = size
                textWidth = textPaint.measureText(candidate.text)
            }
            val scaleX = if (textWidth > maxTextWidth) (maxTextWidth / textWidth).coerceAtMost(1f) else 1f
            val minCellWidth = minOf(dpF(44f), maxWidth)
            val comment = candidate.comment.trim().let { if (it.length > 14) it.take(13) + "…" else it }
            val cellWidth = (textWidth * scaleX + textInset * 2f).coerceIn(minCellWidth, maxWidth)
            metas += CellMeta(index, candidate.text, comment, size, scaleX, cellWidth)
        }

        val placed =
            CandidateGridLayout.place(
                widths = metas.map { it.width },
                maxWidth = maxWidth,
                rows = visibleRows,
                padding = padding.toFloat(),
                rowHeight = rowHeight.toFloat(),
                gap = gap,
            )
        pages =
            placed.map { page ->
                page.map { box ->
                    val meta = metas[box.index]
                    Cell(
                        RectF(box.left, box.top, box.right, box.bottom),
                        meta.index,
                        meta.text,
                        meta.textSize,
                        meta.scaleX,
                        meta.comment,
                    )
                }
            }
    }

    private fun requestMoreIfNeeded() {
        if (!CandidateGridLayout.needsMore(pages.size, pageIndex, hasMore, loadingMore)) return
        val callback = onNeedMore ?: return
        loadingMore = true
        callback(candidates.size, segmentSize)
    }

    private fun turnPage(delta: Int) {
        val next = (pageIndex + delta).coerceIn(0, pages.size - 1)
        if (next == pageIndex) return
        pageIndex = next
        invalidate()
        requestMoreIfNeeded()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (pages.isEmpty() && candidates.isNotEmpty()) layoutPages()
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())

        val page = pages.getOrNull(pageIndex).orEmpty()
        for (cell in page) {
            val active = cell.index == highlighted
            val pressed = cell.index == pressedCellIndex
            if (pressed) {
                capPaint.color = ImeTheme.sunken
                canvas.drawRoundRect(cell.rect, radius, radius, capPaint)
            } else if (active) {
                capPaint.color = WanwenSpec.COLOR_CANDIDATE_ACTIVE_BG
                canvas.drawRoundRect(cell.rect, radius, radius, capPaint)
            }
            textPaint.textSize = cell.textSize
            textPaint.textScaleX = cell.scaleX
            textPaint.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textPaint.color =
                if (active) WanwenSpec.COLOR_CANDIDATE_ACTIVE_TEXT else WanwenSpec.COLOR_CANDIDATE_TEXT
            textPaint.getFontMetrics(gridFm)
            if (cell.comment.isEmpty()) {
                val baseline = cell.rect.centerY() - (gridFm.ascent + gridFm.descent) / 2f
                canvas.drawText(cell.label, cell.rect.centerX(), baseline, textPaint)
            } else {
                val baseline = cell.rect.centerY() - dpF(4f) - (gridFm.ascent + gridFm.descent) / 2f
                canvas.drawText(cell.label, cell.rect.centerX(), baseline, textPaint)
                gridCommentPaint.textSize = sp(9.5f)
                gridCommentPaint.color = if (active) ImeTheme.accentText else ImeTheme.inkSecondary
                gridCommentPaint.getFontMetrics(gridFm)
                val cBaseline = cell.rect.bottom - dpF(3f) - gridFm.descent
                canvas.drawText(cell.comment, cell.rect.centerX(), cBaseline, gridCommentPaint)
            }
        }
        textPaint.textScaleX = 1f

        // 底部翻页条：左右箭头 + 页码。只有一页时不画，省得看着像禁用。
        if (pages.size > 1) {
            val cy = height - toolbarHeight / 2f
            val arrowBox = dpF(10f)
            // 命中盒 44×44（toolbarHeight = 44）：箭头图形小，但手指要能稳稳点中
            val (prevBox, nextBox) =
                CandidateGridLayout.pager(
                    width = width.toFloat(),
                    height = height.toFloat(),
                    padding = padding.toFloat(),
                    toolbar = toolbarHeight.toFloat(),
                )
            prevRect.set(prevBox.left, prevBox.top, prevBox.right, prevBox.bottom)
            nextRect.set(nextBox.left, nextBox.top, nextBox.right, nextBox.bottom)
            pagerPaint.color = if (pageIndex > 0) WanwenSpec.COLOR_CANDIDATE_ACTION else WanwenSpec.COLOR_CANDIDATE_ACTION_DISABLED
            gridTmpRect.set(prevRect.centerX() - arrowBox, cy - arrowBox, prevRect.centerX() + arrowBox, cy + arrowBox)
            GlyphArt.drawRotated(
                canvas,
                Glyph.CHEVRON_LEFT,
                gridTmpRect,
                pagerPaint.color,
                0f,
            )
            pagerPaint.color =
                if (pageIndex < pages.size - 1) WanwenSpec.COLOR_CANDIDATE_ACTION else WanwenSpec.COLOR_CANDIDATE_ACTION_DISABLED
            gridTmpRect.set(nextRect.centerX() - arrowBox, cy - arrowBox, nextRect.centerX() + arrowBox, cy + arrowBox)
            GlyphArt.drawRotated(
                canvas,
                Glyph.CHEVRON_RIGHT,
                gridTmpRect,
                pagerPaint.color,
                0f,
            )
            pagerPaint.color = WanwenSpec.COLOR_CANDIDATE_ACTION
            pagerPaint.textSize = sp(WanwenSpec.FONT_CANDIDATE_PAGER_SP)
            pagerPaint.getFontMetrics(gridFm)
            canvas.drawText(
                "${pageIndex + 1} / ${pages.size}",
                width / 2f,
                cy - (gridFm.ascent + gridFm.descent) / 2f,
                pagerPaint,
            )
        } else {
            // 一页时不留可点的旧热区（换页后条数变少，残留矩形会吃掉格子的点按）
            prevRect.setEmpty()
            nextRect.setEmpty()
        }
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(gridLongPressRunnable)
                downX = event.x
                downY = event.y
                gridMoved = false
                gridLongPressFired = false
                pressedCellIndex =
                    pages.getOrNull(pageIndex)?.firstOrNull { it.rect.contains(event.x, event.y) }?.index ?: -1
                if (pressedCellIndex >= 0) {
                    if (onLongPress != null) postDelayed(gridLongPressRunnable, 450L)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (gridLongPressFired) return true
                val dx = event.x - downX
                val dy = event.y - downY
                if (kotlin.math.abs(dx) > dpF(12f) || kotlin.math.abs(dy) > dpF(12f)) {
                    gridMoved = true
                    removeCallbacks(gridLongPressRunnable)
                }
                if (pressedCellIndex >= 0) {
                    val still = pages.getOrNull(pageIndex)?.firstOrNull { it.index == pressedCellIndex }?.rect?.contains(event.x, event.y) == true
                    if (!still || gridMoved) {
                        removeCallbacks(gridLongPressRunnable)
                        pressedCellIndex = -1
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(gridLongPressRunnable)
                val wasLongPress = gridLongPressFired
                gridLongPressFired = false
                val downCell = pressedCellIndex
                pressedCellIndex = -1
                invalidate()
                if (wasLongPress) return true
                val dx = event.x - downX
                val dy = event.y - downY
                if (pages.size > 1 && kotlin.math.abs(dx) > dpF(24f) && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                    turnPage(if (dx < 0) 1 else -1)
                    return true
                }
                if (pages.size > 1 && prevRect.contains(event.x, event.y)) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    turnPage(-1)
                    return true
                }
                if (pages.size > 1 && nextRect.contains(event.x, event.y)) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    turnPage(1)
                    return true
                }
                // 点在翻页条区域内（但略偏离左右箭头）：不意外关窗
                if (pages.size > 1 && event.y >= height - toolbarHeight) {
                    return true
                }
                val hit = pages.getOrNull(pageIndex)?.firstOrNull { it.rect.contains(event.x, event.y) }
                if (hit != null && !gridMoved && (downCell < 0 || hit.index == downCell)) {
                    HapticEngine.perform(context, this, hapticMode, HapticRole.TICK)
                    dismiss()
                    onSelect(hit.index)
                    return true
                }
                if (!gridMoved) dismiss()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(gridLongPressRunnable)
                pressedCellIndex = -1
                gridMoved = false
                gridLongPressFired = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
