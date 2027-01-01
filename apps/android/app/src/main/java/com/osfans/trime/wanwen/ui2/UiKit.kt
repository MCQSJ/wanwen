/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** dp */
fun Context.dp(value: Int): Int = WanwenTheme.dp(this, value.toFloat())

/** dp（带小数） */
fun Context.dp(value: Float): Int = WanwenTheme.dp(this, value)

/**
 * dp（View 作用域）。
 *
 * **View 不是 Context**（它只是持有一个 Context），所以在自绘组件里 `dp()` 必须走这一层；
 * 否则会撞上 "receiver type mismatch"。
 */
fun View.dp(value: Int): Int = context.dp(value)

/** dp（View 作用域，带小数） */
fun View.dp(value: Float): Int = context.dp(value)

/** 铺满一行、可带 topMargin 的 LayoutParams */
fun fullWidth(topMargin: Int = 0): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { this.topMargin = topMargin }

/** 定高、铺满一行 */
fun fixedHeight(
    context: Context,
    heightDp: Int,
    topMargin: Int = 0,
): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(heightDp)).apply {
        this.topMargin = context.dp(topMargin)
    }

/** 定宽定高 */
fun sizeOf(
    context: Context,
    widthDp: Int,
    heightDp: Int,
): LinearLayout.LayoutParams = LinearLayout.LayoutParams(context.dp(widthDp), context.dp(heightDp))

/** 竖直排列、不裁投影的容器 */
fun Context.column(): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }

/** 横向行基座：父容器与每个子 View 的 LayoutParams 都强制 CENTER_VERTICAL */
class CenteredRow(context: Context) : LinearLayout(context) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    override fun addView(
        child: View?,
        index: Int,
        params: ViewGroup.LayoutParams?,
    ) {
        if (params is LinearLayout.LayoutParams) {
            params.gravity = Gravity.CENTER_VERTICAL
        }
        super.addView(child, index, params)
    }
}

/** 一行：垂直居中 */
fun Context.row(): LinearLayout = CenteredRow(this)

/** 带字阶的文本 */
fun Context.text(
    value: String,
    style: WanwenTextStyle = WanwenTheme.body,
    color: Int = WanwenTheme.ink,
): TextView =
    TextView(this).apply {
        text = value
        WanwenTheme.applyText(this, style, color)
    }

/** 等宽数字：读数与值统一用这一档，避免「1」比「8」窄导致整列跳动 */
fun TextView.tabular() {
    typeface = Typeface.create(typeface, typeface.style, false)
    runCatching { fontFeatureSettings = "tnum" }
}

/** 圆角实底形状（无描边） */
fun shape(
    context: Context,
    fill: Int,
    radiusDp: Float,
): GradientDrawable =
    GradientDrawable().apply {
        cornerRadius = context.dp(radiusDp).toFloat()
        setColor(fill)
    }

/** 圆角 + 1px 描边（只有「真的需要边界」时用：键帽、输入框焦点） */
fun shape(
    context: Context,
    fill: Int,
    radiusDp: Float,
    strokeDp: Float,
    strokeColor: Int,
): GradientDrawable =
    GradientDrawable().apply {
        cornerRadius = context.dp(radiusDp).toFloat()
        setColor(fill)
        setStroke(context.dp(strokeDp), strokeColor)
    }

/** 按下态：只换填充色，几何不动（卡片与行都不许缩放） */
fun pressable(
    context: Context,
    normal: Int,
    pressed: Int,
    radiusDp: Float,
): StateListDrawable {
    fun s(fill: Int) = shape(context, fill, radiusDp)
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), s(pressed))
        addState(intArrayOf(), s(normal))
    }
}

/** 圆角 outline：投影按真实圆角画，子 View 也被圆角裁掉 */
fun View.roundOutline(radiusDp: Float) {
    val radiusPx = WanwenTheme.dpF(context, radiusDp)
    outlineProvider =
        object : ViewOutlineProvider() {
            override fun getOutline(
                view: View,
                outline: Outline,
            ) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
    clipToOutline = true
}

/** 精致圆角图标徽章（34dp 柔底 + 18dp 线性图标），全 App 入口统一质感 */
fun iconBadge(
    context: Context,
    icon: WanwenIcon,
    tint: Int = WanwenTheme.ink,
    bg: Int = WanwenTheme.sunken,
    sizeDp: Int = 34,
    iconDp: Int = 18,
    radiusDp: Float = 10f,
): FrameLayout =
    FrameLayout(context).apply {
        background = shape(context, bg, radiusDp)
        addView(
            iconView(context, icon, iconDp, tint),
            FrameLayout.LayoutParams(context.dp(iconDp), context.dp(iconDp), Gravity.CENTER),
        )
        layoutParams = LinearLayout.LayoutParams(context.dp(sizeDp), context.dp(sizeDp))
    }

/** 发丝分隔线（只在相邻行之间；首行无上边、末行无下边由调用方保证） */
fun Context.hairline(startInsetDp: Int = WanwenTheme.PAD_ROW): View =
    View(this).apply {
        setBackgroundColor(WanwenTheme.line)
        layoutParams =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                marginStart = dp(startInsetDp)
                marginEnd = dp(startInsetDp)
            }
    }

/** 可点整行的公共部分 */
fun View.clickableRow(
    radiusDp: Float = 0f,
    onPress: (() -> Unit)? = null,
) {
    isClickable = true
    isFocusable = true
    if (radiusDp > 0f) {
        background = pressable(context, WanwenTheme.card, WanwenTheme.sunken, radiusDp)
    }
    if (onPress != null) setOnClickListener { onPress() }
}

/**
 * 主按钮：黑底白字。
 *
 * 一屏只允许一个主行动；文字 2–4 字；高度 48、圆角 16。
 */
fun wanwenButton(
    context: Context,
    label: String,
    style: WanwenButtonStyle = WanwenButtonStyle.PRIMARY,
    onClick: () -> Unit,
): TextView =
    TextView(context).apply {
        text = label
        WanwenTheme.applyText(this, WanwenTheme.label, style.ink)
        gravity = Gravity.CENTER
        minHeight = context.dp(WanwenTheme.H_CONTROL)
        isClickable = true
        isFocusable = true
        isAllCaps = false
        setPadding(context.dp(WanwenTheme.S4), 0, context.dp(WanwenTheme.S4), 0)
        when (style) {
            WanwenButtonStyle.PRIMARY -> {
                background = pressable(context, WanwenTheme.ink, WanwenTheme.pressedInk, WanwenTheme.R_CONTROL)
            }

            WanwenButtonStyle.SECONDARY -> {
                background = pressable(context, WanwenTheme.card, WanwenTheme.sunken, WanwenTheme.R_CONTROL)
                roundOutline(WanwenTheme.R_CONTROL)
                elevation = context.dp(WanwenTheme.ELEV_CARD).toFloat()
            }

            WanwenButtonStyle.TERTIARY -> {
                setTextColor(WanwenTheme.inkSecondary)
                background = pressable(context, WanwenTheme.transparent, WanwenTheme.sunken, WanwenTheme.R_CONTROL)
                minHeight = context.dp(WanwenTheme.H_HIT)
            }

            WanwenButtonStyle.DESTRUCTIVE -> {
                background = pressable(context, WanwenTheme.dangerSoft, WanwenTheme.pressedDanger, WanwenTheme.R_CONTROL)
            }
        }
        if (style == WanwenButtonStyle.DESTRUCTIVE) setTextColor(WanwenTheme.dangerText)
        setOnClickListener { onClick() }
        layoutParams = fixedHeight(context, WanwenTheme.H_CONTROL)
    }

/** 按钮的四种角色：主 / 次 / 文字 / 破坏 */
enum class WanwenButtonStyle(
    val ink: Int,
) {
    PRIMARY(WanwenTheme.onInk),
    SECONDARY(WanwenTheme.ink),
    TERTIARY(WanwenTheme.inkSecondary),
    DESTRUCTIVE(WanwenTheme.dangerText),
}

/** 纯文字按钮：只用于取消 / 恢复默认 */
fun textButton(
    context: Context,
    label: String,
    color: Int = WanwenTheme.inkSecondary,
    onClick: () -> Unit,
): TextView =
    wanwenButton(context, label, WanwenButtonStyle.TERTIARY) {
        onClick()
    }.apply { setTextColor(color) }

/** Chip：筛选与轻选择，32 高、全圆、选中＝浅绿底 + 深绿字 */
fun chip(
    context: Context,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
): TextView =
    TextView(context).apply {
        text = label
        WanwenTheme.applyText(
            this,
            WanwenTheme.label,
            if (selected) WanwenTheme.accentText else WanwenTheme.inkSecondary,
        )
        gravity = Gravity.CENTER
        minHeight = context.dp(32)
        setPadding(context.dp(WanwenTheme.S3), 0, context.dp(WanwenTheme.S3), 0)
        background =
            shape(
                context,
                if (selected) WanwenTheme.accentSoft else WanwenTheme.sunken,
                WanwenTheme.R_PILL,
            )
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

/**
 * 文本输入：凹面 48 高、圆角 16、无描边；聚焦时内描边 1px 墨色。
 *
 * 占位符用 `inkSunken`（5.29:1）——tertiary 在 `sunken` 上只有 2.35:1，读不出来。
 */
class WanwenTextField(
    context: Context,
) : EditText(context) {
    init {
        WanwenTheme.applyText(this, WanwenTheme.body, WanwenTheme.ink)
        setHintTextColor(WanwenTheme.inkTitle)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        minimumHeight = dp(48)
        includeFontPadding = false
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        background =
            android.graphics.drawable.StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_focused),
                    shape(context, WanwenTheme.card, 14f, 1.5f, WanwenTheme.accent),
                )
                addState(
                    intArrayOf(),
                    shape(context, WanwenTheme.sunken, 14f, 1f, WanwenTheme.lineStrong),
                )
            }
    }

    /** 失焦或按下回车时才写盘，打字过程中不动设置 */
    fun onCommit(block: (String) -> Unit) {
        setOnFocusChangeListener { _, focused -> if (!focused) block(text.toString()) }
        setOnEditorActionListener { _, _, _ ->
            block(text.toString())
            false
        }
    }

    fun number(): WanwenTextField =
        apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            tabular()
        }

    fun asPassword(): WanwenTextField =
        apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
}

/** 空态用的「图标 + 一句标题 + 一个动作」：不写三行说明 */
class EmptyState(
    context: Context,
    icon: WanwenIcon,
    title: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, dp(WanwenTheme.S6), 0, dp(WanwenTheme.S6))
        addView(iconView(context, icon, WanwenTheme.D_ICON_L, WanwenTheme.inkTertiary))
        addView(
            context.text(title, WanwenTheme.section, WanwenTheme.inkSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(WanwenTheme.S3), 0, 0)
            },
        )
        if (action != null && onAction != null) {
            addView(
                textButton(context, action, WanwenTheme.accentText) { onAction() },
                LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(WanwenTheme.H_HIT)).apply {
                    topMargin = dp(WanwenTheme.S2)
                },
            )
        }
    }
}

/** 一行说明 + 右侧读数（图表卡片的标题行） */
fun Context.cardHeader(
    title: String,
    value: String? = null,
): LinearLayout =
    row().apply {
        addView(
            text(title, WanwenTheme.section, WanwenTheme.ink),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (value != null) {
            addView(
                text(value, WanwenTheme.caption, WanwenTheme.inkSecondary).apply { tabular() },
            )
        }
    }

// ---- View 作用域的转发：组件里 `this` 是 View 而不是 Context，helper 要能直接调 ----

fun View.row(): LinearLayout = context.row()

fun View.column(): LinearLayout = context.column()

fun View.text(
    value: String,
    style: WanwenTextStyle = WanwenTheme.body,
    color: Int = WanwenTheme.ink,
): TextView = context.text(value, style, color)

fun View.hairline(startInsetDp: Int = WanwenTheme.PAD_ROW): View = context.hairline(startInsetDp)

/** 一条细圆角轨道（滑杆 / 分布条共用）：只画，不接手势 */
internal fun drawTrack(
    canvas: Canvas,
    paint: Paint,
    rect: RectF,
    color: Int,
) {
    paint.color = color
    val r = rect.height() / 2f
    canvas.drawRoundRect(rect, r, r, paint)
}

/** 把 View 加进竖向容器并给上边距（dp → px） */
fun LinearLayout.add(
    child: View,
    topMarginDp: Int,
) {
    addView(child, fullWidth(dp(topMarginDp)))
}

/** 整行可点 + 按下反馈的 FrameLayout（缩略图行 / 入口卡用） */
fun Context.pressableFrame(radiusDp: Float): FrameLayout =
    FrameLayout(this).apply {
        background = pressable(this@pressableFrame, WanwenTheme.card, WanwenTheme.sunken, radiusDp)
        roundOutline(radiusDp)
        isClickable = true
        isFocusable = true
    }
