/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

/** 42dp 圆形玻璃操作钮：高光玻璃材质 + 0.94 按压缩放（80ms） */
fun Context.hyperCircleButton(
    icon: WanwenIcon,
    contentDesc: String,
    onClick: () -> Unit,
): FrameLayout {
    val size = dp(WanwenTheme.D_TOPBAR_BUTTON)
    return FrameLayout(this).apply {
        layoutParams = FrameLayout.LayoutParams(size, size)
        background = GlassSurfaceDrawable(this@hyperCircleButton, size / 2f)
        elevation = dp(8f).toFloat()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineAmbientShadowColor = 0x12101828
            outlineSpotShadowColor = 0x1E101828
        }
        isClickable = true
        isFocusable = true
        this.contentDescription = contentDesc
        setOnClickListener { onClick() }
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80L).start()
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL,
                -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80L).start()
                }
            }
            false
        }
        addView(
            iconView(this@hyperCircleButton, icon, 20, WanwenTheme.ink),
            FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER),
        )
    }
}

/** 32dp HyperOS 风格纯色圆角徽章 + 18dp 纯白实心面型图标（无渐变、无内描边） */
fun Context.jellyBadge(
    icon: WanwenIcon,
    color: Int,
    sizeDp: Int = WanwenTheme.D_BADGE,
    iconDp: Int = 18,
): FrameLayout =
    FrameLayout(this).apply {
        layoutParams =
            LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
        val radius = dp(sizeDp * 0.285f).toFloat()
        background =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(color)
            }
        val iv =
            android.widget.ImageView(this@jellyBadge).apply {
                setImageDrawable(hyperGlyphDrawable(this@jellyBadge, icon, Color.WHITE, filled = true))
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        addView(
            iv,
            FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER),
        )
    }

/** 行内下拉尾部：当前值 + ⌄⌃ 双折线箭头 */
fun Context.dropdownTrailing(valueView: TextView): LinearLayout =
    row().apply {
        addView(
            valueView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = dp(4)
            },
        )
        addView(
            ChevronUpDownView(this@dropdownTrailing, WanwenTheme.inkTertiary),
            LinearLayout.LayoutParams(dp(16), dp(16)).apply { gravity = Gravity.CENTER_VERTICAL },
        )
    }

/** 行内下拉：原位弹出 18dp 圆角纯白菜单 */
fun Context.showHyperMenu(
    anchor: View,
    options: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
) {
    val menu = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18f).toFloat()
                setColor(WanwenTheme.card)
                setStroke(dp(1), 0x0F101828)
            }
        elevation = dp(8f).toFloat()
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }
    var popup: PopupWindow? = null
    options.forEachIndexed { index, label ->
        val item = row().apply {
            minimumHeight = dp(46)
            setPadding(dp(14), 0, dp(12), 0)
            background = pressable(this@showHyperMenu, WanwenTheme.card, WanwenTheme.sunken, 13f)
            isClickable = true
            isFocusable = true
            addView(
                text(label, WanwenTheme.body, WanwenTheme.ink),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
            if (index == selected) {
                addView(
                    iconView(this@showHyperMenu, WanwenIcon.CHECK, 16, WanwenTheme.accent),
                    LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginStart = dp(8)
                    },
                )
            }
            setOnClickListener {
                popup?.dismiss()
                onPick(index)
            }
        }
        menu.addView(item, LinearLayout.LayoutParams(dp(196), dp(46)))
    }
    popup =
        PopupWindow(
            menu,
            dp(208),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true,
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8f).toFloat()
            showAsDropDown(anchor, -dp(4), dp(4))
        }
}

/** 一键下拉行：可选 32dp 彩色徽章 + 标题/副标题 + 当前值 ⌄⌃ */
fun Context.hyperDropdownRow(
    title: String,
    value: String,
    options: List<String>,
    selected: Int,
    badgeIcon: WanwenIcon? = null,
    badgeColor: Int = WanwenTheme.jellyBlue,
    subtitle: String? = null,
    onPick: (Int) -> Unit,
): LinearLayout {
    val valueView = text(value, WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() }
    val trailing = dropdownTrailing(valueView)
    val row =
        row().apply {
            minimumHeight = dp(WanwenTheme.H_ROW)
            setPadding(dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2), dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2))
            isClickable = true
            isFocusable = true
            background = pressable(context, WanwenTheme.card, 0x0C141518, 12f)
            if (badgeIcon != null) {
                addView(
                    jellyBadge(badgeIcon, badgeColor),
                    LinearLayout.LayoutParams(dp(WanwenTheme.D_BADGE), dp(WanwenTheme.D_BADGE)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(14)
                    },
                )
            }
            val textCol =
                LinearLayout(this@hyperDropdownRow).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(title, WanwenTheme.rowTitle, WanwenTheme.ink))
                    if (!subtitle.isNullOrBlank()) {
                        addView(
                            text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary),
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { topMargin = dp(3) },
                        )
                    }
                }
            addView(
                textCol,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
            addView(
                trailing,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { gravity = Gravity.CENTER_VERTICAL },
            )
            setOnClickListener { showHyperMenu(this, options, selected) { idx -> onPick(idx) } }
        }
    return row
}

/** 行内下拉的双折线箭头 ⌄⌃（Canvas 几何，不依赖字体） */
class ChevronUpDownView(
    context: Context,
    color: Int,
) : View(context) {
    private val paint =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(1.6f).toFloat()
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val topY = h * 0.14f
        val botY = h * 0.86f
        val arm = w * 0.24f
        val mid = h * 0.5f
        // 上折线
        canvas.drawLine(cx - arm, topY + arm, cx, topY, paint)
        canvas.drawLine(cx, topY, cx + arm, topY + arm, paint)
        // 下折线
        canvas.drawLine(cx - arm, botY - arm, cx, botY, paint)
        canvas.drawLine(cx, botY, cx + arm, botY - arm, paint)
    }
}
