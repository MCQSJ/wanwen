/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.core.CandidateProto
import timber.log.Timber

/** 悬浮窗口的尺寸口径（dp）。键高与主键盘下限一致，按键手感不因悬浮而降级。 */
/**
 * F2 关闭顺序：先无条件把浮窗从 WindowManager 摘掉，再通知服务收起输入法。
 * 两步分开可避免「无输入会话时 requestHideSelf 不回调 onWindowHidden」导致的孤儿窗。
 */
object FloatingKeyboardClose {
    fun perform(
        hideWindow: () -> Unit,
        hideIme: () -> Unit,
    ) {
        hideWindow()
        hideIme()
    }
}

object FloatingKeyboardSpec {
    /** 窗口离屏幕边缘的默认留白 */
    const val WINDOW_MARGIN_DP = 12f

    /** 边缘留白可调下限 / 上限（dp） */
    const val MIN_MARGIN_DP = 4
    const val MAX_MARGIN_DP = 28

    /** 悬浮键盘缩放比例范围与默认值（下限 0.82 保护按键可读性与防误触热区） */
    const val MIN_SCALE = 0.82f
    const val MAX_SCALE = 1.22f
    const val DEFAULT_SCALE = 1.0f

    /** 悬浮窗内部键区左右与底部的呼吸留白，避免键帽贴死圆角外框并给底部双角缩放抓手留空间 */
    const val INNER_SIDE_PADDING_DP = 6f
    const val INNER_BOTTOM_PADDING_DP = 10f

    /** 底部左右角拖拽缩放热区尺寸（dp） */
    const val RESIZE_HANDLE_TOUCH_DP = 32f

    /** 悬浮窗最小宽度与最小单行键高保护（dp），防止缩小到文字溢出或按键不可点 */
    const val MIN_WINDOW_WIDTH_DP = 300f
    const val MIN_KEY_HEIGHT_DP = 36f

    /** 竖屏手动浮窗的宽度上限：留出左右边距，一眼能看出是浮在上面 */
    const val WINDOW_WIDTH_RATIO = 0.92f

    /**
     * 横屏浮窗的宽度比例 = 屏宽的 58%（搜狗横屏浮窗口径）。
     *
     * 以前横竖屏都按 0.92：横屏上 92% 宽的窗口几乎就是一块全屏键盘，
     * 浮起来没有意义，还挡住正文。横屏要的是「右侧半屏、不贴底」。
     */
    const val LANDSCAPE_WIDTH_RATIO = 0.58f

    /** 横屏浮窗的宽度上限：大平板 / 折叠屏上不再随屏宽线性变大 */
    const val LANDSCAPE_MAX_WIDTH_DP = 520f

    /** 横屏浮窗离屏幕底边的最小留白（不贴边、不压手势条） */
    const val LANDSCAPE_BOTTOM_GAP_DP = 24f

    /** 顶部把手条高度（紧凑精致，避免悬浮窗上方大块空洞） */
    const val HEADER_HEIGHT_DP = 44f

    /** 悬浮窗候选条高度（预留 16dp 拼音行 + 34dp 候选胶囊 + 呼吸留白，防裁剪与重叠） */
    const val CANDIDATE_BAR_HEIGHT_DP = 52f

    /** 窗口圆角（与键帽同一套圆角语言） */
    const val CORNER_RADIUS_DP = 20f

    /** 键高：与 [WanwenSpec.KEY_HEIGHT_MIN_DP] 同值 */
    const val KEY_HEIGHT_DP = 44f

    /**
     * 首次打开时离屏幕底边的距离 = 屏高 × 这个比例（再与 [DEFAULT_BOTTOM_GAP_MIN_DP] 取大）。
     *
     * 为什么不是贴着底边：普通键盘收起后，聊天框 / 表单的输入区就在屏幕底部；
     * 浮窗贴底正好压在输入框上，用户看不见自己打的字。留出约三成屏高，输入框与发送键露在外面。
     */
    const val DEFAULT_BOTTOM_GAP_RATIO = 0.30f

    /** 底部留白的下限（小屏也保证输入框露得出来） */
    const val DEFAULT_BOTTOM_GAP_MIN_DP = 120f

    /** 关掉悬浮键盘时输入法窗口保留的那一条高度（px）：它只负责让输入连接活着 */
    const val IDLE_WINDOW_HEIGHT_PX = 1
}

/** 次要文字（与设置页同一档灰） */
private const val FLOAT_MUTED = 0xFF6B7280.toInt()

/** 开关要做的事；`NONE` = 已经是这个状态，幂等 */
enum class FloatingToggle {
    /** 没有悬浮窗权限：跳系统授权页，不许自己把开关点亮 */
    REQUEST_PERMISSION,

    /** 授权有了、还没显示：真正把窗口加进 WindowManager */
    SHOW,

    /** 正在显示、用户关掉：移除窗口 */
    HIDE,

    /** 状态没变：什么都不做（重复点同一个方向不会重建窗口） */
    NONE,
}

/**
 * 悬浮键盘的判据，全是纯函数（JVM 单测直接跑，不碰 Android 框架）。
 *
 * 两条硬口径：
 * 1. **权限是唯一判据**——没 `SYSTEM_ALERT_WINDOW` 就不许显示成开，本地布尔值不算数；
 * 2. **没有输入连接就不收键**——键按下去不能「看起来打了、其实没上屏」。
 */
object FloatingKeyboardRules {
    /** 开关该不该是开：权限 + 窗口真的在 */
    fun isOn(
        canDrawOverlays: Boolean,
        showing: Boolean,
    ): Boolean = canDrawOverlays && showing

    /**
     * 这次点击该做什么。同一个方向重复点必须落到 [FloatingToggle.NONE]——
     * 否则「关掉再关一次」会重建窗口、位置也跟着回默认。
     */
    fun toggleAction(
        requested: Boolean,
        showing: Boolean,
        canDrawOverlays: Boolean,
    ): FloatingToggle =
        when {
            requested && !canDrawOverlays -> FloatingToggle.REQUEST_PERMISSION
            requested && !showing -> FloatingToggle.SHOW
            requested && showing -> FloatingToggle.NONE
            !requested && showing -> FloatingToggle.HIDE
            else -> FloatingToggle.NONE
        }

    /** 这一个键能不能真的上屏：窗口在 + 有输入连接 */
    fun acceptKey(
        showing: Boolean,
        hasConnection: Boolean,
    ): Boolean = showing && hasConnection

    /** 设置页那一行的说明文字（状态一律从事实反查，不读本地开关） */
    fun statusLine(
        canDrawOverlays: Boolean,
        available: Boolean,
        showing: Boolean,
    ): String =
        when {
            !canDrawOverlays -> "未授权 · 点此授权"
            !available -> "未运行 · 先把万文设为输入法"
            showing -> "已浮在屏幕上 · 拖动顶部把手移动，点 ✕ 关闭"
            else -> "浮在其他应用上方；点进输入框后就能打字"
        }
}

/**
 * 窗口位置的纯算术。
 *
 * 夹取口径：窗口整体留在屏幕内，四周至少留 [margin]；窗口比屏幕还大时退化成 margin，
 * 不返回负数（负数会让窗口跑到屏幕外，用户再也拖不回来）。
 */
object FloatingKeyboardGeometry {
    fun clamp(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        screenWidth: Int,
        screenHeight: Int,
        margin: Int,
    ): IntArray {
        val maxX = (screenWidth - width - margin).coerceAtLeast(margin)
        val maxY = (screenHeight - height - margin).coerceAtLeast(margin)
        return intArrayOf(x.coerceIn(margin, maxX), y.coerceIn(margin, maxY))
    }

    /**
     * 带**安全区**的夹取：可用区域是 `[safeLeft+margin, screenWidth-safeRight-margin]` ×
     * `[safeTop+margin, screenHeight-safeBottom-margin]`（挖孔 / 曲面 / 手势条都不许压）。
     *
     * 与 [clamp] 同一套语义：窗口比可用区还大时退化成左/上边界，不返回负数。
     */
    fun clampInSafeArea(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        screenWidth: Int,
        screenHeight: Int,
        safeLeft: Int,
        safeTop: Int,
        safeRight: Int,
        safeBottom: Int,
        margin: Int,
    ): IntArray {
        val minX = safeLeft + margin
        val minY = safeTop + margin
        val maxX = (screenWidth - width - safeRight - margin).coerceAtLeast(minX)
        val maxY = (screenHeight - height - safeBottom - margin).coerceAtLeast(minY)
        return intArrayOf(x.coerceIn(minX, maxX), y.coerceIn(minY, maxY))
    }

    /** 没存过位置时的落点：水平居中、离底边 [bottomGap] */
    fun defaultPosition(
        width: Int,
        height: Int,
        screenWidth: Int,
        screenHeight: Int,
        margin: Int,
        bottomGap: Int,
    ): IntArray =
        clamp(
            (screenWidth - width) / 2,
            screenHeight - height - bottomGap,
            width,
            height,
            screenWidth,
            screenHeight,
            margin,
        )
}

/**
 * 悬浮窗的尺寸与落点（纯算术，JVM 单测直接断言）。
 *
 * 横竖屏两套口径：横屏要「右侧半屏、不贴底」，竖屏手动浮窗仍可较宽。
 */
object FloatingKeyboardSize {
    /**
     * 窗口宽度（px）。
     *
     * @param landscape 横屏：屏宽 × [FloatingKeyboardSpec.LANDSCAPE_WIDTH_RATIO]，且不超过
     *   [FloatingKeyboardSpec.LANDSCAPE_MAX_WIDTH_DP]；竖屏：屏宽 ×
     *   [FloatingKeyboardSpec.WINDOW_WIDTH_RATIO]
     */
    fun width(
        screenWidthPx: Int,
        landscape: Boolean,
        density: Float,
        marginPx: Int,
        scale: Float = FloatingKeyboardSpec.DEFAULT_SCALE,
    ): Int {
        val safeScale = scale.coerceIn(FloatingKeyboardSpec.MIN_SCALE, FloatingKeyboardSpec.MAX_SCALE)
        val ratio =
            if (landscape) {
                FloatingKeyboardSpec.LANDSCAPE_WIDTH_RATIO
            } else {
                FloatingKeyboardSpec.WINDOW_WIDTH_RATIO
            }
        val cap =
            if (landscape) {
                (FloatingKeyboardSpec.LANDSCAPE_MAX_WIDTH_DP * safeScale * density).toInt()
            } else {
                Int.MAX_VALUE
            }
        val maxAvail = (screenWidthPx - 2 * marginPx).coerceAtLeast(marginPx * 4)
        val target = (screenWidthPx * ratio * safeScale).toInt()
        val minW = minOf(maxAvail, maxOf(marginPx * 4, (FloatingKeyboardSpec.MIN_WINDOW_WIDTH_DP * density).toInt()))
        return minOf(maxAvail, target, cap).coerceAtLeast(minW)
    }

    /**
     * 没存过位置时的落点。
     *
     * 横屏：**贴右**（`screenWidth − width − margin`）、离底边至少 24dp；
     * 竖屏：水平居中、离底边 [bottomGap]（老的 30% 屏高口径）。
     */
    fun defaultPosition(
        width: Int,
        height: Int,
        screenWidth: Int,
        screenHeight: Int,
        margin: Int,
        bottomGap: Int,
        alignRight: Boolean,
    ): IntArray =
        FloatingKeyboardGeometry.clamp(
            if (alignRight) screenWidth - width - margin else (screenWidth - width) / 2,
            screenHeight - height - bottomGap,
            width,
            height,
            screenWidth,
            screenHeight,
            margin,
        )
}

/** 悬浮窗权限的唯一判据。API 23 以下没有分应用开关，装了就有。 */object FloatingKeyboardPermission {
    fun canDraw(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }
}

/**
 * 设置页 → 输入法服务 的唯一通道。
 *
 * 两侧在同一个进程（manifest 里没有 `android:process`），所以直接持有服务实例，
 * 不绕广播、也不起第二个窗口管理器。服务没起来（还没被系统绑定 / 被切走）时
 * [isAvailable] = false，设置页据此显示「未运行」，不假装成功。
 */
object FloatingKeyboardBridge {
    @Volatile
    private var service: WanwenImeService? = null

    /** 服务上线 / 下线时通知设置页那一行重读状态（否则会停在「未运行」） */
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun attach(service: WanwenImeService) {
        this.service = service
        notifyChanged()
    }

    fun detach(service: WanwenImeService) {
        if (this.service === service) this.service = null
        notifyChanged()
    }

    private fun notifyChanged() {
        for (listener in listeners) listener()
    }

    fun isAvailable(): Boolean = service != null

    fun isShowing(): Boolean = service?.isFloatingKeyboardShown() == true

    /** 真正加窗口；没权限 / 服务不在 / 系统拒绝都返回 false（调用方必须把开关弹回去） */
    fun show(): Boolean = service?.showFloatingKeyboard() == true

    fun hide() {
        service?.hideFloatingKeyboard(byUser = true)
    }

    /** 设置页「重置触控校准」入口：同步重置主键盘与浮窗的 EMA 落点偏移 */
    fun resetTouchCalibration(): Boolean {
        val svc = service ?: return false
        svc.resetTouchCalibration()
        return true
    }

    /** 读取运行中主键盘的实时拇指落点校准状态（供设置页展示学习数据） */
    fun touchCalibrationState(): com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State? =
        service?.touchCalibrationState()
}

/**
 * 悬浮键盘窗口：`WindowManager` + `TYPE_APPLICATION_OVERLAY` 的独立窗，**不是** PopupWindow。
 *
 * 三条与普通输入法窗口的差别：
 * - `FLAG_NOT_FOCUSABLE`：不抢焦点，光标留在原来的输入框里，点键时输入框不会失焦；
 * - 键面是同一个 [KeyboardView] + 同一个 [KeyLayout]，按键回调直接交给服务——
 *   走的还是 `dispatchKey` → `commitText` / `InputConnection` 那条链路，不是另一套假键盘；
 * - 顶部 36dp 把手是拖动区，✕ 关闭；位置写回 `WanwenSettings`，再开时恢复并夹进屏幕。
 */
class FloatingKeyboardWindow(
    private val context: Context,
    private val settings: WanwenSettings,
    private val onKey: (Key) -> Unit,
    private val onSelectCandidate: (Int) -> Unit,
    private val onPage: (backward: Boolean) -> Unit,
    private val onClose: () -> Unit,
    private val onVoiceUnavailable: () -> Unit,
    private val onHideIme: () -> Unit = onClose,
    private val onCursorSlide: (Int) -> Boolean = { false },
    private val onT9RailPick: (String) -> Unit = {},
    private val onLoadMore: () -> Boolean = { false },
) {
    /** keyboardContainer 已提供左右 6dp 内距，悬浮键盘自身不再叠加 sideDp，避免窄窗双重挤占 */
    private fun floatingGeometry(): KbdGeometry =
        settings.geometry.copy(sideDp = 0f, contentFraction = 1f, contentSide = 0)

    private val density = context.resources.displayMetrics.density
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val keyboard =
        KeyboardView(
            context = context,
            hapticMode = settings.hapticMode,
            onKey = onKey,
            // 气泡浮层在主键盘那边；悬浮窗没有地方摆它，关掉而不是画在半空
            onBubble = { _, _ -> },
            // 语音层挂的是输入法主窗口，悬浮窗里没有那块画布：明确说一句，不摆哑按钮
            onVoiceStart = {
                onVoiceUnavailable()
                false
            },
        ).apply {
            layout = KeyLayout.letters
            geometry = floatingGeometry()
            bubbleEnabled = false
            deformEnabled = settings.deformEnabled
            touchEnhance = settings.touchEnhance
            misTouchGuardEnabled = settings.touchGuard
            this.onCursorSlide = onCursorSlide
            this.onT9RailPick = onT9RailPick
        }

    private val candidateBar =
        CandidateBar(
            context = context,
            onSelect = onSelectCandidate,
            onPage = onPage,
        ).apply {
            transparentBackground = true
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            this.onLoadMore = onLoadMore
        }

    private val hint =
        TextView(context).apply {
            text = "先点输入框"
            com.osfans.trime.wanwen.ui2.WanwenTheme.applyText(
                this,
                com.osfans.trime.wanwen.ui2.WanwenTheme.labelStrong,
                ImeTheme.ink,
            )
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            background =
                GradientDrawable().apply {
                    cornerRadius = dp(16f).toFloat()
                    setColor(com.osfans.trime.wanwen.ui2.WanwenTheme.toastSurface)
                }
            visibility = View.GONE
        }

    /** 失去输入连接时盖住键区拦截触摸，避免键帽亮按下态/震动却不上屏 */
    private val inputBlocker =
        View(context).apply {
            isClickable = true
            isFocusable = false
            visibility = View.GONE
        }

    private val headerTitle =
        TextView(context).apply {
            text = "悬浮键盘"
            com.osfans.trime.wanwen.ui2.WanwenTheme.applyText(
                this,
                com.osfans.trime.wanwen.ui2.WanwenTheme.caption,
                ImeTheme.inkSecondary,
            )
            setPadding(dp(4f), 0, 0, 0)
        }

    private val keyboardContainer =
        FrameLayout(context).apply {
            val side = dp(FloatingKeyboardSpec.INNER_SIDE_PADDING_DP)
            val bottom = dp(FloatingKeyboardSpec.INNER_BOTTOM_PADDING_DP)
            setPadding(side, 0, side, bottom)
            addView(keyboard, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(inputBlocker, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

    val root =
        FrameLayout(context).apply {
            background =
                GradientDrawable().apply {
                    cornerRadius = dp(FloatingKeyboardSpec.CORNER_RADIUS_DP).toFloat()
                    setColor(ImeTheme.keyboardCanvas)
                    setStroke(dp(1f).coerceAtLeast(1), ImeTheme.lineStrong)
                }
            clipToOutline = true
            elevation = dp(12f).toFloat()
        }

    private var params: WindowManager.LayoutParams? = null

    /** T9 左列合并槽：与主键盘同一份标点/音节列表 */
    fun setT9Rail(
        items: List<String>,
        selected: String? = null,
    ) {
        keyboard.setT9Rail(items, selected)
    }

    /** 窗口现在真的挂在 WindowManager 上（唯一真相，开关与按键都读它） */
    var isShowing: Boolean = false
        private set

    private var dragStartX = 0
    private var dragStartY = 0
    private var dragDownRawX = 0f
    private var dragDownRawY = 0f
    private var dragged = false

    /** 上一次配置的朝向：旋到横屏时把窗口重新贴右（竖屏存下的位置对横屏没意义） */
    private var lastLandscape = false

    private val headerDivider = View(context).apply { setBackgroundColor(ImeTheme.line) }
    private var dockButton: PanelIconButton? = null
    private var hideButton: PanelIconButton? = null
    private var dragHandleView: DragHandleView? = null
    private var leftResizeView: CornerResizeHandleView? = null
    private var rightResizeView: CornerResizeHandleView? = null

    init {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            buildHeader(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(FloatingKeyboardSpec.HEADER_HEIGHT_DP)),
        )
        column.addView(
            headerDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1),
        )
        // 悬浮窗采用紧凑 42dp 候选槽，减少上方空白占用
        column.addView(
            candidateBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(FloatingKeyboardSpec.CANDIDATE_BAR_HEIGHT_DP),
            ),
        )
        column.addView(
            keyboardContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyboardHeightPx()),
        )
        root.addView(
            column,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        // 底部左右双角缩放抓手：横屏右停靠时拖左下角最顺手，竖屏/左停靠时拖右下角最顺手
        val handleSize = dp(FloatingKeyboardSpec.RESIZE_HANDLE_TOUCH_DP)
        val leftResize =
            CornerResizeHandleView(context, isLeft = true).apply {
                contentDescription = "拖拽左下角调整大小"
            }.also { leftResizeView = it }
        val rightResize =
            CornerResizeHandleView(context, isLeft = false).apply {
                contentDescription = "拖拽右下角调整大小"
            }.also { rightResizeView = it }
        root.addView(
            leftResize,
            FrameLayout.LayoutParams(handleSize, handleSize, Gravity.BOTTOM or Gravity.START),
        )
        root.addView(
            rightResize,
            FrameLayout.LayoutParams(handleSize, handleSize, Gravity.BOTTOM or Gravity.END),
        )
        attachResize(leftResize, isLeft = true)
        attachResize(rightResize, isLeft = false)
        // 提示条贴在「把手 + 候选区」那一条上，不压按键：按键此时本来就不可用，
        // 但压在上面会让人以为键盘坏了；放在状态区才读得懂
        root.addView(
            hint,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ).apply { topMargin = dp(FloatingKeyboardSpec.HEADER_HEIGHT_DP) },
        )
    }

    // ---- 组装 ----

    private fun currentScale(): Float = settings.floatingScale

    private fun currentMarginPx(): Int = dp(settings.floatingMarginDp)

    /**
     * 键区高度（px）：按当前实际行数（4 或 5 行）与缩放比例动态计算，
     * 加上底部内边距，确保 5 行数字行/密码键盘不压扁，横屏同时受最大屏高占比约束。
     */
    private fun keyboardHeightPx(scale: Float = currentScale()): Int {
        val rows = keyboard.layout.rowCount.coerceIn(4, 5)
        val keyH = maxOf(FloatingKeyboardSpec.MIN_KEY_HEIGHT_DP, FloatingKeyboardSpec.KEY_HEIGHT_DP * scale)
        val nominal =
            dp(
                rows * keyH +
                    WanwenSpec.KEYBOARD_TOP_PADDING_DP +
                    (rows - 1) * WanwenSpec.KEY_GAP_V_DP +
                    WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP +
                    FloatingKeyboardSpec.INNER_BOTTOM_PADDING_DP,
            )
        if (!isLandscape()) return nominal
        val screen = screenSizePx()
        // 横屏悬浮键盘保证单行键高下限（≥34dp），上限不超过屏高 56%，避免把键帽压扁成 22dp 导致字母掉出键帽
        val minArea =
            dp(
                rows * 34f +
                    WanwenSpec.KEYBOARD_TOP_PADDING_DP +
                    (rows - 1) * WanwenSpec.KEY_GAP_V_DP +
                    WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP +
                    FloatingKeyboardSpec.INNER_BOTTOM_PADDING_DP,
            )
        val maxArea = (screen[1] * 0.56f).toInt().coerceAtLeast(minArea)
        return nominal.coerceIn(minArea, maxArea)
    }

    private fun windowHeightPx(scale: Float = currentScale()): Int =
        keyboardHeightPx(scale) + dp(FloatingKeyboardSpec.HEADER_HEIGHT_DP) + 1 + dp(FloatingKeyboardSpec.CANDIDATE_BAR_HEIGHT_DP)

    private fun isLandscape(): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun buildHeader(): View {
        val headerFrame = FrameLayout(context)
        val header =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), 0, dp(4f), 0)
            }
        header.addView(
            headerTitle,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        // 右侧双按钮（均 44×44dp 命中 + 按压态）：还原停靠键盘 / 一键收起输入法
        val dock =
            PanelIconButton(context).apply {
                glyph = Glyph.KEYBOARD
                iconDp = 16f
                contentDescription = "停靠回底部"
                hapticMode = settings.hapticMode
                onTap = { onClose() }
            }.also { dockButton = it }
        val hide =
            PanelIconButton(context).apply {
                glyph = Glyph.CLOSE
                iconDp = 16f
                contentDescription = "关闭键盘"
                hapticMode = settings.hapticMode
                onTap = {
                    FloatingKeyboardClose.perform(
                        hideWindow = { this@FloatingKeyboardWindow.hide() },
                        hideIme = onHideIme,
                    )
                }
            }.also { hideButton = it }
        header.addView(dock, LinearLayout.LayoutParams(dp(36f), dp(36f)))
        header.addView(hide, LinearLayout.LayoutParams(dp(36f), dp(36f)))
        headerFrame.addView(
            header,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        val dragHandle = DragHandleView(context).also { dragHandleView = it }
        headerFrame.addView(
            dragHandle,
            FrameLayout.LayoutParams(dp(56f), dp(24f), Gravity.CENTER),
        )
        attachDrag(header)
        attachDrag(dragHandle)
        return headerFrame
    }

    // ---- 拖动 ----

    private fun attachDrag(handle: View) {
        val slopPx = dp(6f).toFloat()
        handle.setOnTouchListener { _, event ->
            val p = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = p.x
                    dragStartY = p.y
                    dragDownRawX = event.rawX
                    dragDownRawY = event.rawY
                    dragged = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - dragDownRawX
                    val dy = event.rawY - dragDownRawY
                    if (!dragged && (kotlin.math.abs(dx) > slopPx || kotlin.math.abs(dy) > slopPx)) {
                        dragged = true
                    }
                    if (dragged) {
                        moveTo(
                            dragStartX + dx.toInt(),
                            dragStartY + dy.toInt(),
                        )
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragged) savePosition()
                    dragged = false
                    true
                }

                else -> false
            }
        }
    }

    private fun attachResize(
        handle: CornerResizeHandleView,
        isLeft: Boolean,
    ) {
        var startRawX = 0f
        var startScale = FloatingKeyboardSpec.DEFAULT_SCALE
        var startWidth = 0
        var startRight = 0
        var startX = 0
        var startY = 0
        var liveScale = FloatingKeyboardSpec.DEFAULT_SCALE

        handle.setOnTouchListener { _, event ->
            val p = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startScale = currentScale()
                    liveScale = startScale
                    startWidth = p.width.coerceAtLeast(1)
                    startX = p.x
                    startY = p.y
                    startRight = p.x + p.width
                    handle.active = true
                    headerTitle.text = "缩放 ${(liveScale * 100f).toInt()}%"
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = if (isLeft) startRawX - event.rawX else event.rawX - startRawX
                    val candidateScale =
                        (startScale * ((startWidth + dx) / startWidth.toFloat()))
                            .coerceIn(FloatingKeyboardSpec.MIN_SCALE, FloatingKeyboardSpec.MAX_SCALE)
                    liveScale = candidateScale
                    val screen = screenSizePx()
                    val margin = currentMarginPx()
                    val landscape = isLandscape()
                    val newWidth = FloatingKeyboardSize.width(screen[0], landscape, density, margin, candidateScale)
                    val newKeyH = keyboardHeightPx(candidateScale)
                    val newHeight = windowHeightPx(candidateScale)
                    syncKeyboardContainerHeight(newKeyH)
                    val rawX = if (isLeft) startRight - newWidth else startX
                    val safe = safeInsetsPx()
                    val pos =
                        FloatingKeyboardGeometry.clampInSafeArea(
                            rawX, startY, newWidth, newHeight, screen[0], screen[1],
                            safe[0], safe[1], safe[2], safe[3], margin,
                        )
                    p.width = newWidth
                    p.height = newHeight
                    p.x = pos[0]
                    p.y = pos[1]
                    headerTitle.text = "缩放 ${(candidateScale * 100f).toInt()}%"
                    runCatching { windowManager.updateViewLayout(root, p) }
                        .onFailure { Timber.w(it, "floating resize failed") }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handle.active = false
                    headerTitle.text = "悬浮键盘"
                    settings.floatingScale = liveScale
                    savePosition()
                    true
                }

                else -> false
            }
        }
    }

    private fun syncKeyboardContainerHeight(targetPx: Int) {
        (keyboardContainer.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.height != targetPx) {
                lp.height = targetPx
                keyboardContainer.layoutParams = lp
            }
        }
    }

    /** 布局行数变化或设置页调整缩放/边距后，实时重算浮窗宽高与安全区夹取 */
    private fun refreshWindowMetrics() {
        val p = params ?: return
        val screen = screenSizePx()
        val margin = currentMarginPx()
        val landscape = isLandscape()
        val scale = currentScale()
        val newWidth = FloatingKeyboardSize.width(screen[0], landscape, density, margin, scale)
        val newKeyH = keyboardHeightPx(scale)
        val newHeight = windowHeightPx(scale)
        syncKeyboardContainerHeight(newKeyH)
        val safe = safeInsetsPx()
        val pos =
            FloatingKeyboardGeometry.clampInSafeArea(
                p.x, p.y, newWidth, newHeight, screen[0], screen[1],
                safe[0], safe[1], safe[2], safe[3], margin,
            )
        if (p.width == newWidth && p.height == newHeight && p.x == pos[0] && p.y == pos[1]) return
        p.width = newWidth
        p.height = newHeight
        p.x = pos[0]
        p.y = pos[1]
        runCatching { windowManager.updateViewLayout(root, p) }
            .onFailure { Timber.w(it, "floating refresh failed") }
    }

    private fun moveTo(
        x: Int,
        y: Int,
    ) {
        val p = params ?: return
        val screen = screenSizePx()
        val safe = safeInsetsPx()
        val pos =
            FloatingKeyboardGeometry.clampInSafeArea(
                x,
                y,
                p.width,
                p.height,
                screen[0],
                screen[1],
                safe[0],
                safe[1],
                safe[2],
                safe[3],
                currentMarginPx(),
            )
        if (p.x == pos[0] && p.y == pos[1]) return
        p.x = pos[0]
        p.y = pos[1]
        runCatching { windowManager.updateViewLayout(root, p) }
            .onFailure { Timber.w(it, "floating move failed") }
    }

    private fun savePosition() {
        val p = params ?: return
        settings.floatingX = p.x
        settings.floatingY = p.y
        Timber.d("floating position saved: ${p.x},${p.y}")
    }

    // ---- 显示 / 隐藏 ----

    fun show(hasConnection: Boolean): Boolean {
        if (isShowing) {
            setConnection(hasConnection)
            return true
        }
        val screen = screenSizePx()
        val margin = currentMarginPx()
        val landscape = isLandscape()
        val scale = currentScale()
        val width = FloatingKeyboardSize.width(screen[0], landscape, density, margin, scale)
        val keyH = keyboardHeightPx(scale)
        syncKeyboardContainerHeight(keyH)
        val height = windowHeightPx(scale)
        val p =
            WindowManager.LayoutParams(
                width,
                height,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
        val savedX = settings.floatingX
        val savedY = settings.floatingY
        val safe = safeInsetsPx()
        val pos =
            if (savedX >= 0 && savedY >= 0) {
                FloatingKeyboardGeometry.clampInSafeArea(
                    savedX, savedY, width, height, screen[0], screen[1],
                    safe[0], safe[1], safe[2], safe[3], margin,
                )
            } else {
                val raw =
                    FloatingKeyboardSize.defaultPosition(
                        width,
                        height,
                        screen[0],
                        screen[1],
                        margin,
                        bottomGap = defaultBottomGap(screen[1], landscape, safe[3]),
                        alignRight = landscape,
                    )
                FloatingKeyboardGeometry.clampInSafeArea(
                    raw[0], raw[1], width, height, screen[0], screen[1],
                    safe[0], safe[1], safe[2], safe[3], margin,
                )
            }
        p.x = pos[0]
        p.y = pos[1]
        lastLandscape = landscape
        val added =
            runCatching { windowManager.addView(root, p) }
                .onFailure { Timber.w(it, "floating addView failed") }
                .isSuccess
        if (!added) return false
        params = p
        isShowing = true
        setConnection(hasConnection)
        Timber.d("floating shown: ${width}x$height at ${p.x},${p.y} scale=$scale margin=$margin type=${p.type}")
        return true
    }

    fun hide() {
        if (!isShowing) return
        savePosition()
        runCatching { windowManager.removeView(root) }
            .onFailure { Timber.w(it, "floating removeView failed") }
        params = null
        isShowing = false
        Timber.d("floating hidden")
    }

    /** 旋屏 / 分屏：窗口尺寸按新屏幕重算，位置重新夹一遍，不留在屏幕外 */
    fun onConfigurationChanged() {
        val p = params ?: return
        val screen = screenSizePx()
        val margin = currentMarginPx()
        val landscape = isLandscape()
        val scale = currentScale()
        p.width = FloatingKeyboardSize.width(screen[0], landscape, density, margin, scale)
        val keyH = keyboardHeightPx(scale)
        syncKeyboardContainerHeight(keyH)
        p.height = windowHeightPx(scale)
        val safe = safeInsetsPx()
        val turnedLandscape = landscape && !lastLandscape
        val pos =
            if (turnedLandscape) {
                // 旋到横屏：竖屏存下的位置对横屏没意义，按「右侧半屏、不贴底」重新摆
                FloatingKeyboardSize.defaultPosition(
                    p.width,
                    p.height,
                    screen[0],
                    screen[1],
                    margin,
                    bottomGap = defaultBottomGap(screen[1], landscape = true, safeBottom = safe[3]),
                    alignRight = true,
                )
            } else {
                FloatingKeyboardGeometry.clampInSafeArea(
                    p.x, p.y, p.width, p.height, screen[0], screen[1],
                    safe[0], safe[1], safe[2], safe[3], margin,
                )
            }
        p.x = pos[0]
        p.y = pos[1]
        lastLandscape = landscape
        runCatching { windowManager.updateViewLayout(root, p) }
        Timber.d("floating reconfigured: ${p.width}x${p.height} at ${p.x},${p.y} landscape=$landscape")
    }

    // ---- 状态 ----

    /**
     * 输入连接变了：没连接时键盘压暗、中心显示「先点输入框」，并且**真拒键**
     * （拒在服务那一层，见 [WanwenImeService.dispatchFloatingKey]）。
     */
    fun setConnection(has: Boolean) {
        val usable = FloatingKeyboardRules.acceptKey(isShowing, has)
        hint.visibility = if (isShowing && !has) View.VISIBLE else View.GONE
        inputBlocker.visibility = if (isShowing && !has) View.VISIBLE else View.GONE
        keyboard.alpha = if (usable) 1f else 0.45f
        candidateBar.alpha = if (usable) 1f else 0.45f
    }

    fun submit(
        rows: List<CandidateProto>,
        highlighted: Int,
        hasPrev: Boolean,
        hasNext: Boolean,
        preserveScroll: Boolean = false,
    ) {
        if (!isShowing) return
        candidateBar.submit(rows, highlighted, hasPrev, hasNext, preserveScroll)
    }

    fun setPreedit(text: String?) {
        if (!isShowing) return
        candidateBar.setPreedit(text)
    }

    fun setDeploying(active: Boolean) {
        if (!isShowing) return
        candidateBar.setDeploying(active)
    }

    fun setShiftVisual(
        armed: Boolean,
        locked: Boolean,
    ) {
        keyboard.setShiftVisual(armed, locked)
    }

    var layout: KeyLayout
        get() = keyboard.layout
        set(value) {
            val oldRows = keyboard.layout.rowCount
            keyboard.layout = value
            if (isShowing && oldRows != value.rowCount) {
                refreshWindowMetrics()
            }
        }

    var onExpandRequest: ((offset: Int, count: Int) -> Unit)?
        get() = candidateBar.onExpandRequest
        set(value) {
            candidateBar.onExpandRequest = value
        }

    var onSelectGlobal: ((Int) -> Unit)?
        get() = candidateBar.onSelectGlobal
        set(value) {
            candidateBar.onSelectGlobal = value
        }

    var onLongPressAction: ((index: Int, action: CandidateAction, global: Boolean) -> Unit)?
        get() = candidateBar.onLongPressAction
        set(value) {
            candidateBar.onLongPressAction = value
        }

    var onExpandDismissed: (() -> Unit)?
        get() = candidateBar.onExpandDismissed
        set(value) {
            candidateBar.onExpandDismissed = value
        }

    fun setEnterKey(
        isAction: Boolean,
        label: String,
    ) {
        keyboard.enterIsAction = isAction
        keyboard.enterLabel = label
    }

    /** 中 / 英：浮窗上的「中英」键要跟着主键盘一起变色，不然两边说法不一致 */
    var asciiMode: Boolean
        get() = keyboard.asciiMode
        set(value) {
            keyboard.asciiMode = value
        }

    /** 主题调色板变化后刷新浮窗外观 */
    fun refreshTheme() {
        root.background =
            GradientDrawable().apply {
                cornerRadius = dp(FloatingKeyboardSpec.CORNER_RADIUS_DP).toFloat()
                setColor(ImeTheme.keyboardCanvas)
                setStroke(dp(1f).coerceAtLeast(1), ImeTheme.lineStrong)
            }
        headerDivider.setBackgroundColor(ImeTheme.line)
        headerTitle.setTextColor(ImeTheme.inkSecondary)
        hint.setTextColor(ImeTheme.ink)
        hint.background =
            GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(ImeTheme.card)
            }
        dockButton?.invalidate()
        hideButton?.invalidate()
        dragHandleView?.refreshTheme()
        leftResizeView?.invalidate()
        rightResizeView?.invalidate()
        keyboard.refreshTheme()
        candidateBar.refreshTheme()
        root.invalidate()
    }

    /** 设置页改了触感 / 几何 / 外观 / 悬浮缩放或边距：悬浮窗实时同步，不必关掉重开 */
    fun applySettings(
        shuangpinHints: Map<Char, String>? = null,
        traditionalMode: Boolean? = null,
    ) {
        val mode = settings.hapticMode
        keyboard.hapticMode = mode
        dockButton?.hapticMode = mode
        hideButton?.hapticMode = mode
        candidateBar.hapticMode = mode
        if (traditionalMode != null) {
            keyboard.traditionalMode = traditionalMode
        }
        keyboard.geometry = floatingGeometry()
        keyboard.deformEnabled = settings.deformEnabled
        keyboard.touchEnhance = settings.touchEnhance
        keyboard.misTouchGuardEnabled = settings.touchGuard
        keyboard.keySoundEnabled = settings.keySoundEnabled
        keyboard.keyFontScale = settings.keyFontScale
        keyboard.keyFontWeight = settings.keyFontWeight
        keyboard.keyCapStyle = settings.keyCapStyle
        keyboard.letterCaseFollowShift = settings.letterCaseFollowShift
        keyboard.showKeyCornerHints = settings.showKeyCornerHints
        if (shuangpinHints != null) {
            keyboard.shuangpinHints = shuangpinHints
        }
        candidateBar.candidateFontScale = settings.candidateFontScale
        refreshTheme()
        if (isShowing) refreshWindowMetrics()
    }

    /**
     * 动态偏置（实验）：浮窗用的是同一套 [KeyboardView] + 手势层，开关与偏置表必须同步过来，
     * 否则同一个输入框在主键盘与浮窗上会是两种手感。
     */
    fun applyTouchBias(
        enabled: Boolean,
        scene: Boolean,
        biasDp: FloatArray,
        t9DigitBiasDp: FloatArray = com.osfans.trime.wanwen.touch.PointerTracker.NO_DIGIT_BIAS,
    ) {
        keyboard.applyTouchBias(enabled, scene, biasDp, t9DigitBiasDp)
    }

    fun applyTypingContext(
        composingActive: Boolean,
        asciiMode: Boolean,
        englishWordLen: Int,
        t9Mode: Boolean,
        t9Composing: Boolean,
    ) {
        keyboard.applyTypingContext(composingActive, asciiMode, englishWordLen, t9Mode, t9Composing)
    }

    var onDeleteSwipe: ((com.osfans.trime.wanwen.touch.BackspaceSwipePhase, Int, Boolean) -> Unit)?
        get() = keyboard.onDeleteSwipe
        set(value) {
            keyboard.onDeleteSwipe = value
        }

    var onCalibrationUpdated: ((com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State) -> Unit)?
        get() = keyboard.onCalibrationUpdated
        set(value) {
            keyboard.onCalibrationUpdated = value
        }

    fun calibrationState(): com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State = keyboard.calibrationState()

    fun applyTouchCalibration(state: com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator.State?) {
        keyboard.applyTouchCalibration(state)
    }

    /** 落点校准：浮窗与主键盘共用同一套手势层，清样本 / 重置 / 退格 / 上屏都要同步转发 */
    fun clearTouchPending() {
        keyboard.clearTouchPending()
    }

    fun resetTouchCalibration() {
        keyboard.resetTouchCalibration()
    }

    fun onBackspacePressed() {
        keyboard.onBackspacePressed()
    }

    fun onCharCommitted() {
        keyboard.onCharCommitted()
    }

    // ---- 工具 ----

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    /** 安全区（px）：系统栏 + 挖孔，浮窗不许压到它们上面 */
    private fun safeInsetsPx(): IntArray {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val insets = windowManager.currentWindowMetrics.windowInsets
                val types = android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
                val i = insets.getInsetsIgnoringVisibility(types)
                return intArrayOf(i.left, i.top, i.right, i.bottom)
            }.onFailure { Timber.w(it, "floating insets unavailable") }
        }
        return intArrayOf(0, 0, 0, 0)
    }

    private fun screenSizePx(): IntArray {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val bounds = windowManager.currentWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return intArrayOf(bounds.width(), bounds.height())
                }
            }
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return intArrayOf(metrics.widthPixels, metrics.heightPixels)
    }

    /**
     * 首次打开的底部留白。
     *
     * 竖屏：屏高 × 30%，不低于 120dp（聊天框与发送键要露出来）；
     * 横屏：至少 24dp，且不压底部安全区（手势条）。横屏不再用 30% —— 屏本来就矮，
     * 30% 会把浮窗顶到屏幕上半截去。
     */
    private fun defaultBottomGap(
        screenHeight: Int,
        landscape: Boolean,
        safeBottom: Int,
    ): Int =
        if (landscape) {
            maxOf(dp(FloatingKeyboardSpec.LANDSCAPE_BOTTOM_GAP_DP), safeBottom + dp(FloatingKeyboardSpec.LANDSCAPE_BOTTOM_GAP_DP))
        } else {
            maxOf(
                dp(FloatingKeyboardSpec.DEFAULT_BOTTOM_GAP_MIN_DP),
                (screenHeight * FloatingKeyboardSpec.DEFAULT_BOTTOM_GAP_RATIO).toInt(),
            )
        }

    private fun dp(value: Float): Int = (value * density).toInt()

    private fun dp(value: Int): Int = (value * density).toInt()

    /** 顶部居中柔光短横线拖拽抓手：36dp × 4dp，inkTertiary 45% 透明 */
    private class DragHandleView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = ImeTheme.alphaOver(0.48f, ImeTheme.inkTertiary)
            }

        fun refreshTheme() {
            paint.color = ImeTheme.alphaOver(0.48f, ImeTheme.inkTertiary)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = 36f * density
            val h = 4f * density
            val left = (width - w) / 2f
            val top = (height - h) / 2f
            canvas.drawRoundRect(left, top, left + w, top + h, h / 2f, h / 2f, paint)
        }
    }

    /** 底部左右角圆弧缩放抓手：跟随 20dp 外框圆角绘制柔和弧线，拖动时亮起强调色 */
    private class CornerResizeHandleView(
        context: Context,
        private val isLeft: Boolean,
    ) : View(context) {
        private val density = resources.displayMetrics.density
        private val arcRect = android.graphics.RectF()
        private val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 2.5f * density
            }
        var active: Boolean = false
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            paint.color = if (active) ImeTheme.accent else ImeTheme.alphaOver(0.55f, ImeTheme.inkTertiary)
            val inset = 5.5f * density
            val r = 13f * density
            val d = r * 2f
            if (isLeft) {
                arcRect.set(inset, height - inset - d, inset + d, height - inset)
                canvas.drawArc(arcRect, 102f, 66f, false, paint)
            } else {
                arcRect.set(width - inset - d, height - inset - d, width - inset, height - inset)
                canvas.drawArc(arcRect, 12f, 66f, false, paint)
            }
        }
    }
}
