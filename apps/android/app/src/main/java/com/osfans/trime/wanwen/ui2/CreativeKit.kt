/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * 内容驱动创意组件家族（严格零绿点、零自绘 SVG，全部基于 WanwenTheme token + WanwenIcon + 几何排版）。
 */

/** 统一语义胶囊标签（如「内置」「本地」「订阅」「使用中」「同步异常」），绝不使用圆点 */
fun Context.semanticTag(
    label: String,
    fgColor: Int = WanwenTheme.inkSecondary,
    bgColor: Int = WanwenTheme.sunken,
): TextView =
    TextView(this).apply {
        text = label
        WanwenTheme.applyText(this, WanwenTheme.micro, fgColor)
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(dp(8), dp(2), dp(8), dp(2))
        background = shape(this@semanticTag, bgColor, WanwenTheme.R_PILL)
    }

/** 2 列 Bento 指标仪表盘卡：顶部徽章 + 标题，中部大号等宽读数 + 单位，底部可选副标题 */
fun Context.bentoMetricCard(
    title: String,
    value: String,
    unit: String,
    icon: WanwenIcon,
    color: Int,
    subtitle: String? = null,
    accentValue: Boolean = false,
): SquircleCard {
    val card = SquircleCard(this, paddingDp = 16)
    card.addView(
        row().apply {
            addView(
                jellyBadge(icon, color, sizeDp = 28, iconDp = 16),
                LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginEnd = dp(8)
                },
            )
            addView(
                text(title, WanwenTheme.label, WanwenTheme.inkSecondary).apply { maxLines = 1 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
        },
        fullWidth(0),
    )
    card.addView(
        row().apply {
            addView(
                text(
                    value,
                    WanwenTheme.WanwenNumbers,
                    if (accentValue) WanwenTheme.accentText else WanwenTheme.ink,
                ).apply {
                    tabular()
                    maxLines = 1
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { gravity = Gravity.BOTTOM },
            )
            if (unit.isNotEmpty()) {
                addView(
                    text(unit, WanwenTheme.label, WanwenTheme.inkSecondary),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        gravity = Gravity.BOTTOM
                        marginStart = dp(4)
                        bottomMargin = dp(4)
                    },
                )
            }
        },
        fullWidth(dp(10)),
    )
    if (!subtitle.isNullOrBlank()) {
        card.addView(
            text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary).apply { maxLines = 1 },
            fullWidth(dp(4)),
        )
    }
    return card
}

/** 2×2 宫格入口白卡：顶部徽章 + 可选右上角胶囊或箭头，中部标题 + 精炼读数/副标题 */
fun Context.bentoEntryCard(
    title: String,
    value: String? = null,
    subtitle: String? = null,
    icon: WanwenIcon,
    color: Int,
    pillText: String? = null,
    pillAccent: Boolean = false,
    onClick: (() -> Unit)? = null,
): SquircleCard {
    val card = SquircleCard(this, paddingDp = 15)
    if (onClick != null) {
        card.isClickable = true
        card.isFocusable = true
        card.background = pressable(this, WanwenTheme.card, WanwenTheme.sunken, WanwenTheme.R_CARD)
        card.setOnClickListener { onClick() }
    }
    card.addView(
        row().apply {
            addView(
                jellyBadge(icon, color, sizeDp = 30, iconDp = 17),
                LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
            addView(
                View(this@bentoEntryCard),
                LinearLayout.LayoutParams(0, 1, 1f),
            )
            when {
                !pillText.isNullOrBlank() ->
                    addView(
                        semanticTag(
                            pillText,
                            fgColor = if (pillAccent) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                            bgColor = if (pillAccent) WanwenTheme.accentSoft else WanwenTheme.sunken,
                        ),
                    )
                onClick != null ->
                    addView(iconView(this@bentoEntryCard, WanwenIcon.CHEVRON_RIGHT, 14, WanwenTheme.inkTertiary))
            }
        },
        fullWidth(0),
    )
    card.addView(
        text(title, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        },
        fullWidth(dp(12)),
    )
    if (!value.isNullOrBlank()) {
        card.addView(
            text(value, WanwenTheme.section, WanwenTheme.ink).apply {
                tabular()
                maxLines = 1
            },
            fullWidth(dp(4)),
        )
    }
    if (!subtitle.isNullOrBlank()) {
        card.addView(
            text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            fullWidth(dp(2)),
        )
    }
    return card
}

/** 2 列并排等宽容器 */
fun Context.bentoPairRow(
    left: View,
    right: View,
    gapDp: Int = 12,
): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
        addView(
            left,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(gapDp / 2f)
            },
        )
        addView(
            right,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(gapDp / 2f)
            },
        )
    }

/** 对称左右手落点学习双进度条（无圆点） */
fun Context.calibrationProgressCard(
    title: String,
    icon: WanwenIcon,
    color: Int,
    statusLabel: String,
    statusActive: Boolean,
    leftCount: Int,
    rightCount: Int,
    target: Int,
): SquircleCard {
    val card = SquircleCard(this, paddingDp = 14)
    card.addView(
        row().apply {
            addView(
                jellyBadge(icon, color, sizeDp = 26, iconDp = 15),
                LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginEnd = dp(8)
                },
            )
            addView(
                text(title, WanwenTheme.labelStrong, WanwenTheme.ink).apply { maxLines = 1 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
            addView(
                text(
                    statusLabel,
                    WanwenTheme.caption,
                    if (statusActive) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                ).apply { maxLines = 1 },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { gravity = Gravity.CENTER_VERTICAL },
            )
        },
        fullWidth(0),
    )
    val safeTarget = target.coerceAtLeast(1)
    card.addView(
        progressMeterRow("左", leftCount, safeTarget),
        fullWidth(dp(10)),
    )
    card.addView(
        progressMeterRow("右", rightCount, safeTarget),
        fullWidth(dp(6)),
    )
    return card
}

private fun Context.progressMeterRow(
    side: String,
    count: Int,
    target: Int,
): LinearLayout {
    val done = count >= target
    val ratio = (count.toFloat() / target).coerceIn(0f, 1f)
    return row().apply {
        addView(
            text(side, WanwenTheme.micro, WanwenTheme.inkSecondary),
            LinearLayout.LayoutParams(dp(16), ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(
            SimpleCapsuleProgress(
                this@progressMeterRow,
                ratio = ratio,
                fillColor = if (done) WanwenTheme.accent else WanwenTheme.jellyBlue,
            ),
            LinearLayout.LayoutParams(0, dp(6), 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = dp(4)
                marginEnd = dp(6)
            },
        )
        addView(
            text("$count", WanwenTheme.micro, if (done) WanwenTheme.accentText else WanwenTheme.inkSecondary).apply {
                tabular()
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
    }
}

/** 纯几何圆角进度胶囊条 */
class SimpleCapsuleProgress(
    context: Context,
    var ratio: Float,
    var fillColor: Int = WanwenTheme.accent,
    var trackColor: Int = WanwenTheme.sunken,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = h / 2f
        paint.color = trackColor
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, paint)
        val fw = (w * ratio.coerceIn(0f, 1f))
        if (fw > 0f) {
            paint.color = fillColor
            rect.set(0f, 0f, maxOf(fw, minOf(w, h)), h)
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }
}

/** 资产卡头部（名称 + 语义标签 + 可选右侧控件） */
fun Context.assetCardHeader(
    title: String,
    icon: WanwenIcon,
    badgeColor: Int,
    tagLabel: String? = null,
    tagFg: Int = WanwenTheme.inkSecondary,
    tagBg: Int = WanwenTheme.sunken,
    trailing: View? = null,
): LinearLayout =
    row().apply {
        addView(
            jellyBadge(icon, badgeColor, sizeDp = 32, iconDp = 18),
            LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = dp(12)
            },
        )
        addView(
            column().apply {
                addView(
                    row().apply {
                        addView(
                            text(title, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = if (!tagLabel.isNullOrBlank()) dp(8) else 0
                            },
                        )
                        if (!tagLabel.isNullOrBlank()) {
                            addView(semanticTag(tagLabel, tagFg, tagBg))
                        }
                    },
                )
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = if (trailing != null) dp(10) else 0
            },
        )
        if (trailing != null) {
            addView(
                trailing,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { gravity = Gravity.CENTER_VERTICAL },
            )
        }
    }

/** 资产卡底栏轻操作按钮（如「同步」「删除」） */
fun Context.assetFooterChip(
    label: String,
    icon: WanwenIcon,
    fgColor: Int = WanwenTheme.ink,
    bgColor: Int = WanwenTheme.sunken,
    enabled: Boolean = true,
    onClick: () -> Unit,
): LinearLayout =
    row().apply {
        minimumHeight = dp(32)
        setPadding(dp(12), dp(5), dp(12), dp(5))
        background = pressable(this@assetFooterChip, bgColor, WanwenTheme.lineStrong, WanwenTheme.R_PILL)
        alpha = if (enabled) 1f else 0.45f
        isClickable = enabled
        isFocusable = enabled
        if (enabled) setOnClickListener { onClick() }
        addView(
            iconView(this@assetFooterChip, icon, 14, fgColor),
            LinearLayout.LayoutParams(dp(14), dp(14)).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = dp(5)
            },
        )
        addView(text(label, WanwenTheme.caption, fgColor))
    }

/** 独立圆角键帽瓷砖（表情 / 符号宫格共用，按下 0.92 微缩放回弹） */
fun Context.keycapGridTile(
    label: String,
    textStyle: WanwenTextStyle = WanwenTheme.section,
    onClick: () -> Unit,
): FrameLayout =
    FrameLayout(this).apply {
        val bg =
            GradientDrawable().apply {
                cornerRadius = dp(12f).toFloat()
                setColor(WanwenTheme.sunken)
            }
        background = bg
        isClickable = true
        isFocusable = true
        contentDescription = label
        setOnClickListener { onClick() }
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(70L).start()
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL,
                ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
            }
            false
        }
        addView(
            text(label, textStyle, WanwenTheme.ink).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            },
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            ),
        )
    }

/** 带上下圆角衔接的单列虚拟列表卡项背景（顶部圆角 / 中间平角 / 底部圆角 / 独立全圆角，可选按压态） */
fun Context.groupedItemBackground(
    isFirst: Boolean,
    isLast: Boolean,
    radiusDp: Float = WanwenTheme.R_CARD,
    clickable: Boolean = false,
): android.graphics.drawable.Drawable {
    val r = dp(radiusDp).toFloat()
    val tl = if (isFirst) r else 0f
    val tr = if (isFirst) r else 0f
    val br = if (isLast) r else 0f
    val bl = if (isLast) r else 0f
    val radii = floatArrayOf(tl, tl, tr, tr, br, br, bl, bl)
    val normal =
        GradientDrawable().apply {
            setColor(WanwenTheme.card)
            cornerRadii = radii
        }
    if (!clickable) return normal
    val pressed =
        GradientDrawable().apply {
            setColor(0xFFEAECEF.toInt())
            cornerRadii = radii
        }
    return android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pressed)
        addState(intArrayOf(), normal)
    }
}

/** 可选可视化选择卡（带选中翡翠描边 + 右上角 CHECK 徽章） */
fun Context.visualChoiceCard(
    label: String,
    selected: Boolean,
    preview: View,
    previewHeightDp: Int = 52,
    onClick: () -> Unit,
): FrameLayout {
    val inner =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(6))
            addView(
                preview,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(previewHeightDp)),
            )
            addView(
                text(
                    label,
                    WanwenTheme.caption,
                    if (selected) WanwenTheme.accentText else WanwenTheme.ink,
                ).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                },
            )
        }
    return FrameLayout(this).apply {
        background =
            GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(if (selected) WanwenTheme.accentSoft else WanwenTheme.card)
                setStroke(
                    if (selected) dp(2f).coerceAtLeast(2) else dp(1f).coerceAtLeast(1),
                    if (selected) WanwenTheme.accent else WanwenTheme.lineStrong,
                )
            }
        addView(inner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (selected) {
            val badge =
                FrameLayout(this@visualChoiceCard).apply {
                    background =
                        GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(WanwenTheme.accent)
                        }
                    addView(
                        iconView(this@visualChoiceCard, WanwenIcon.CHECK, 11, WanwenTheme.onInk),
                        FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER),
                    )
                }
            addView(
                badge,
                FrameLayout.LayoutParams(dp(17), dp(17), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(5)
                    marginEnd = dp(5)
                },
            )
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }
}
