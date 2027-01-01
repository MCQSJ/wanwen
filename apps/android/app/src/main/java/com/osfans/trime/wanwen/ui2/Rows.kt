/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 标准分组白卡：22dp 零描边、组内不画硬横线；行全部显式 CENTER_VERTICAL 中轴对齐。
 */
open class SettingsGroup(
    context: Context,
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
        setPadding(0, dp(6), 0, dp(6))
        clipChildren = false
    }

    fun addRow(content: View): SettingsGroup = addPaddedRow(content)

    fun addPaddedRow(
        content: View,
        minHeight: Int = WanwenTheme.H_ROW,
    ): SettingsGroup {
        val shell =
            LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(minHeight)
                setPadding(dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2), dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2))
                addView(content, fullWidth())
            }
        addView(shell, fullWidth())
        return this
    }

    private fun addRawRow(row: View): SettingsGroup {
        addView(row, fullWidth())
        return this
    }

    fun addBlock(
        view: View,
        topMargin: Int = WanwenTheme.S3,
    ): SettingsGroup {
        val shell =
            LinearLayout(context).apply {
                setPadding(dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2), dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2))
                addView(view, fullWidth())
            }
        addView(shell, fullWidth(if (childCount > 0) dp(topMargin) else 0))
        return this
    }

    /** alpha77 基座：左可选 32dp 彩色徽章 + 标题/副标题 + 右侧控件，中轴严格对齐 */
    fun addAlignedRow(
        title: String,
        subtitle: String? = null,
        badgeIcon: WanwenIcon? = null,
        badgeColor: Int = WanwenTheme.accent,
        trailing: View? = null,
        subtitleSink: ((TextView) -> Unit)? = null,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val row =
            CenteredRow(context).apply {
                minimumHeight = dp(WanwenTheme.H_ROW)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                if (onClick != null) {
                    isClickable = true
                    isFocusable = true
                    background = pressable(context, 0x00000000, 0x0C141518, 16f)
                    setOnClickListener { onClick() }
                }
            }
        if (badgeIcon != null) {
            row.addView(
                context.jellyBadge(badgeIcon, badgeColor),
                LinearLayout.LayoutParams(dp(WanwenTheme.D_BADGE), dp(WanwenTheme.D_BADGE)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginEnd = dp(14)
                },
            )
        }
        val textCol =
            LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                addView(context.text(title, WanwenTheme.rowTitle, WanwenTheme.ink))
                if (!subtitle.isNullOrBlank() || subtitleSink != null) {
                    val sub =
                        context.text(subtitle.orEmpty(), WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                            visibility = if (subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
                        }
                    subtitleSink?.invoke(sub)
                    addView(
                        sub,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = dp(3) },
                    )
                }
            }
        row.addView(
            textCol,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = dp(12)
            },
        )
        val resolvedTrailing =
            trailing ?: if (onClick != null) {
                iconView(context, WanwenIcon.CHEVRON_RIGHT, WanwenTheme.D_ICON_S, WanwenTheme.inkTertiary)
            } else {
                null
            }
        if (resolvedTrailing != null) {
            row.addView(
                resolvedTrailing,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { gravity = Gravity.CENTER_VERTICAL },
            )
        }
        addView(
            row,
            fullWidth().apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            },
        )
        return row
    }

    /** 统一导航行：左侧徽章 + 标题/副标题 + 右侧可选状态与统一 `>` 箭头（仅用于跳转页面） */
    fun addNavRow(
        title: String,
        subtitle: String? = null,
        badgeIcon: WanwenIcon? = null,
        badgeColor: Int = WanwenTheme.accent,
        status: String? = null,
        statusAccent: Boolean = false,
        statusPill: Boolean = false,
        subtitleSink: ((TextView) -> Unit)? = null,
        onClick: () -> Unit,
    ): LinearLayout =
        addAlignedRow(
            title = title,
            subtitle = subtitle,
            badgeIcon = badgeIcon,
            badgeColor = badgeColor,
            trailing = NavTrailingView(context, status, accent = statusAccent, pill = statusPill),
            subtitleSink = subtitleSink,
            onClick = onClick,
        )

    /** 统一动作行：原地执行操作（检查/测速/下载/重建/导出等），右侧使用胶囊按钮，绝不显示 `>` 箭头 */
    fun addActionRow(
        title: String,
        subtitle: String? = null,
        badgeIcon: WanwenIcon? = null,
        badgeColor: Int = WanwenTheme.accent,
        actionLabel: String,
        primaryAction: Boolean = false,
        destructiveAction: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): LinearLayout =
        addAlignedRow(
            title = title,
            subtitle = subtitle,
            badgeIcon = badgeIcon,
            badgeColor = badgeColor,
            trailing =
                ActionPillView(
                    context,
                    actionLabel,
                    primary = primaryAction,
                    destructive = destructiveAction,
                ).apply {
                    alpha = if (enabled) 1f else 0.45f
                },
            onClick = if (enabled) onClick else null,
        )

    /** 统一原地编辑行：右侧展示当前值（可选）+ 编辑图标，绝不误用 `>` 导航箭头 */
    fun addEditRow(
        title: String,
        subtitle: String? = null,
        value: String? = null,
        badgeIcon: WanwenIcon? = null,
        badgeColor: Int = WanwenTheme.accent,
        subtitleSink: ((TextView) -> Unit)? = null,
        onClick: () -> Unit,
    ): LinearLayout {
        val maxValueW = (resources.displayMetrics.widthPixels * 0.36f).toInt()
        val trailing =
            CenteredRow(context).apply {
                if (!value.isNullOrBlank()) {
                    addView(
                        context.text(value, WanwenTheme.label, WanwenTheme.inkSecondary).apply {
                            tabular()
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            maxWidth = maxValueW
                        },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(6)
                        },
                    )
                }
                addView(
                    iconView(context, WanwenIcon.EDIT, 16, WanwenTheme.inkTertiary),
                    LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
            }
        return addAlignedRow(
            title = title,
            subtitle = subtitle,
            badgeIcon = badgeIcon,
            badgeColor = badgeColor,
            trailing = trailing,
            subtitleSink = subtitleSink,
            onClick = onClick,
        )
    }

    /** 统一带可选彩色徽章的分段选择块 */
    fun addSegmentedBlock(
        title: String,
        subtitle: String? = null,
        badgeIcon: WanwenIcon? = null,
        badgeColor: Int = WanwenTheme.accent,
        items: List<String>,
        selected: Int,
        disabledIndices: Set<Int> = emptySet(),
        onSelect: (Int) -> Unit,
    ): Segmented {
        val seg = Segmented(context).apply { setItems(items, selected, disabledIndices, onSelect) }
        val block =
            LinearLayout(context).apply {
                orientation = VERTICAL
                val header = CenteredRow(context)
                if (badgeIcon != null) {
                    header.addView(
                        context.jellyBadge(badgeIcon, badgeColor),
                        LinearLayout.LayoutParams(dp(WanwenTheme.D_BADGE), dp(WanwenTheme.D_BADGE)).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(14)
                        },
                    )
                }
                val textCol =
                    LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(context.text(title, WanwenTheme.rowTitle, WanwenTheme.ink))
                        if (!subtitle.isNullOrBlank()) {
                            addView(
                                context.text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary),
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ).apply { topMargin = dp(3) },
                            )
                        }
                    }
                header.addView(
                    textCol,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(header, fullWidth())
                addView(seg, fullWidth(dp(WanwenTheme.S2)))
            }
        addBlock(block, topMargin = WanwenTheme.S2)
        return seg
    }

    /** 统一卡片内空态行：徽章图标 + 标题 + 可选副标题 */
    fun addEmptyRow(
        icon: WanwenIcon,
        title: String,
        subtitle: String? = null,
        badgeColor: Int = WanwenTheme.jellySlate,
    ): LinearLayout =
        addAlignedRow(
            title = title,
            subtitle = subtitle,
            badgeIcon = icon,
            badgeColor = badgeColor,
        )

    /** 统一开关行：左侧徽章 + 标题/副标题 + 右侧 WanwenSwitch */
    fun addSwitchRow(
        title: String,
        subtitle: String? = null,
        badgeIcon: WanwenIcon? = null,
        badgeColor: Int = WanwenTheme.accent,
        checked: Boolean,
        enabled: Boolean = true,
        onChange: (Boolean) -> Unit,
    ): WanwenSwitch {
        val sw =
            WanwenSwitch(context).apply {
                isChecked = checked
                isEnabledControl = enabled
                onCheckedChange = onChange
            }
        addAlignedRow(
            title = title,
            subtitle = subtitle,
            badgeIcon = badgeIcon,
            badgeColor = badgeColor,
            trailing = sw,
        )
        return sw
    }

    /** 统一卡片内状态提示块：空字符串时整体 GONE，不留幽灵空白高度 */
    fun addStatusBlock(initialText: String = ""): StatusBlockView {
        val block = StatusBlockView(context, initialText)
        addView(block, fullWidth())
        return block
    }

    fun switchRow(
        title: String,
        checked: Boolean,
        help: String? = null,
        onChange: (Boolean) -> Unit,
    ): WanwenSwitch {
        val sw = WanwenSwitch(context).apply { isChecked = checked }
        sw.onCheckedChange = onChange
        val trailing =
            CenteredRow(context).apply {
                if (help != null) {
                    val helpView =
                        FrameLayout(context).apply {
                            isClickable = true
                            isFocusable = true
                            contentDescription = "$title 说明"
                            setOnClickListener { infoDialog(context, title, help) }
                            addView(
                                iconView(context, WanwenIcon.HELP, 16, WanwenTheme.inkTertiary),
                                FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER),
                            )
                        }
                    addView(helpView, LinearLayout.LayoutParams(dp(40), dp(40)).apply { gravity = Gravity.CENTER_VERTICAL })
                }
                addView(
                    sw,
                    LinearLayout.LayoutParams(dp(WanwenTheme.W_SWITCH), dp(WanwenTheme.H_HIT)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
            }
        val content =
            CenteredRow(context).apply {
                addView(
                    context.text(title, WanwenTheme.rowTitle, WanwenTheme.ink),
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
            }
        addRawRow(rowShell(content, clickable = false))
        return sw
    }

    fun navRow(
        title: String,
        value: String? = null,
        onClick: () -> Unit,
    ): LinearLayout {
        val maxValueW = (resources.displayMetrics.widthPixels * 0.44f).toInt()
        val content =
            CenteredRow(context).apply {
                addView(
                    context.text(title, WanwenTheme.rowTitle, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                if (!value.isNullOrEmpty()) {
                    val tv =
                        context.text(value, WanwenTheme.label, WanwenTheme.inkSecondary).apply {
                            tabular()
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            maxWidth = maxValueW
                        }
                    addView(
                        tv,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginStart = dp(WanwenTheme.S3)
                            marginEnd = dp(WanwenTheme.S2)
                        },
                    )
                }
                addView(
                    iconView(context, WanwenIcon.CHEVRON_RIGHT, WanwenTheme.D_ICON_S, WanwenTheme.inkTertiary),
                    LinearLayout.LayoutParams(dp(WanwenTheme.D_ICON_S), dp(WanwenTheme.D_ICON_S)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
            }
        addRawRow(rowShell(content, clickable = true, onClick = onClick))
        return content
    }

    fun keyValueRow(
        title: String,
        value: String,
    ): LinearLayout {
        val maxValueW = (resources.displayMetrics.widthPixels * 0.52f).toInt()
        val content =
            CenteredRow(context).apply {
                addView(
                    context.text(title, WanwenTheme.body, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(
                    context.text(value, WanwenTheme.label, WanwenTheme.inkSecondary).apply {
                        tabular()
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        maxWidth = maxValueW
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginStart = dp(WanwenTheme.S3)
                    },
                )
            }
        addRawRow(rowShell(content, clickable = false))
        return content
    }

    fun actionRow(
        title: String,
        color: Int = WanwenTheme.accentText,
        onClick: () -> Unit,
    ): LinearLayout {
        val content =
            CenteredRow(context).apply {
                addView(
                    context.text(title, WanwenTheme.rowTitle, color),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
            }
        addRawRow(rowShell(content, clickable = true, onClick = onClick, minHeight = WanwenTheme.H_ROW))
        return content
    }

    fun dangerRow(
        title: String,
        onClick: () -> Unit,
    ): LinearLayout = actionRow(title, WanwenTheme.dangerText, onClick)

    fun listRow(
        icon: WanwenIcon,
        title: String,
        subtitle: String? = null,
        value: String? = null,
        arrow: Boolean = true,
        badgeTint: Int = WanwenTheme.ink,
        badgeBg: Int = WanwenTheme.sunken,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val trailing =
            CenteredRow(context).apply {
                if (!value.isNullOrEmpty()) {
                    addView(
                        context.text(value, WanwenTheme.label, WanwenTheme.inkSecondary).apply {
                            tabular()
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = if (arrow) dp(4) else 0
                        },
                    )
                }
                if (arrow) {
                    addView(
                        iconView(context, WanwenIcon.CHEVRON_RIGHT, WanwenTheme.D_ICON_S, WanwenTheme.inkTertiary),
                        LinearLayout.LayoutParams(dp(WanwenTheme.D_ICON_S), dp(WanwenTheme.D_ICON_S)).apply {
                            gravity = Gravity.CENTER_VERTICAL
                        },
                    )
                }
            }
        return addAlignedRow(
            title = title,
            subtitle = subtitle,
            badgeIcon = icon,
            badgeColor = if (badgeBg == WanwenTheme.sunken) WanwenTheme.jellySlate else badgeBg,
            trailing = if (trailing.childCount > 0) trailing else null,
            onClick = onClick,
        )
    }

    private fun rowShell(
        content: LinearLayout,
        clickable: Boolean,
        onClick: (() -> Unit)? = null,
        minHeight: Int = WanwenTheme.H_ROW,
    ): LinearLayout =
        LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(minHeight)
            setPadding(dp(12), dp(WanwenTheme.S2), dp(12), dp(WanwenTheme.S2))
            layoutParams =
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6)
                    marginEnd = dp(6)
                }
            addView(content, fullWidth())
            if (clickable && onClick != null) {
                isClickable = true
                isFocusable = true
                background = pressable(context, 0x00000000, 0x0C141518, 16f)
                setOnClickListener { onClick() }
            }
        }
}

/** alpha77 标准分组白卡（基座名称对齐规范） */
class HyperCardGroup(context: Context) : SettingsGroup(context)

/** 统一导航行尾部：可选状态文本/胶囊 + 统一尺寸与间距的 `>` 箭头 */
class NavTrailingView(
    context: Context,
    status: String? = null,
    accent: Boolean = false,
    pill: Boolean = false,
) : LinearLayout(context) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (!status.isNullOrBlank()) {
            val tv =
                context.text(
                    status,
                    if (pill) WanwenTheme.caption else WanwenTheme.label,
                    if (accent || pill) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                ).apply {
                    tabular()
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    if (pill) {
                        background = shape(context, WanwenTheme.accentSoft, WanwenTheme.R_PILL)
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                    }
                }
            addView(
                tv,
                LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginEnd = dp(4)
                },
            )
        }
        addView(
            iconView(context, WanwenIcon.CHEVRON_RIGHT, WanwenTheme.D_ICON_S, WanwenTheme.inkTertiary),
            LayoutParams(dp(WanwenTheme.D_ICON_S), dp(WanwenTheme.D_ICON_S)).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )
    }
}

/** 统一动作胶囊尾部：与 WanwenButtonStyle 同源配色 + 按压态（炭黑主色 / 柔和中性灰次色 / 柔红危险色） */
class ActionPillView(
    context: Context,
    label: String,
    primary: Boolean = false,
    destructive: Boolean = false,
) : TextView(context) {
    init {
        text = label
        val fg =
            when {
                destructive -> WanwenTheme.dangerText
                primary -> WanwenTheme.onInk
                else -> WanwenTheme.ink
            }
        val bg =
            when {
                destructive -> WanwenTheme.dangerSoft
                primary -> WanwenTheme.ink
                else -> WanwenTheme.sunken
            }
        val pressedBg =
            when {
                destructive -> WanwenTheme.pressedDanger
                primary -> WanwenTheme.pressedInk
                else -> WanwenTheme.pressedSecondary
            }
        WanwenTheme.applyText(this, WanwenTheme.labelStrong, fg)
        gravity = Gravity.CENTER
        minHeight = dp(32)
        setPadding(dp(14), dp(5), dp(14), dp(5))
        background = pressable(context, bg, pressedBg, WanwenTheme.R_PILL)
    }
}

/** 统一行内图标动作按钮：38dp 圆形按压区 + 18dp 线性图标，替代各页不同尺寸的手搓删除/刷新/编辑钮 */
fun iconActionButton(
    context: Context,
    icon: WanwenIcon,
    contentDesc: String,
    tint: Int = WanwenTheme.inkTertiary,
    onClick: () -> Unit,
): FrameLayout =
    FrameLayout(context).apply {
        val hit = context.dp(38)
        layoutParams = LinearLayout.LayoutParams(hit, hit).apply { gravity = Gravity.CENTER_VERTICAL }
        background = pressable(context, WanwenTheme.transparent, WanwenTheme.sunken, 19f)
        isClickable = true
        isFocusable = true
        contentDescription = contentDesc
        setOnClickListener { onClick() }
        addView(
            iconView(context, icon, 18, tint),
            FrameLayout.LayoutParams(context.dp(18), context.dp(18), Gravity.CENTER),
        )
    }

/** 统一单选列表弹层（带勾选标记），复用 [pickerSheet] */
fun showOptionSheet(
    context: Context,
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
) {
    pickerSheet(context, title, options, selectedIndex, onPick)
}

/** 统一卡片内状态提示块：空态时整体隐藏（GONE），彻底避免多余留白撑高卡片 */
class StatusBlockView(
    context: Context,
    initialText: String = "",
) : LinearLayout(context) {
    private val textView =
        context.text(initialText, WanwenTheme.caption, WanwenTheme.accentText)

    init {
        orientation = VERTICAL
        setPadding(dp(WanwenTheme.PAD_ROW), dp(2), dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2))
        addView(textView, fullWidth())
        visibility = if (initialText.isNotEmpty()) View.VISIBLE else View.GONE
    }

    fun setStatus(text: String) {
        textView.text = text
        visibility = if (text.isNotEmpty()) View.VISIBLE else View.GONE
    }
}

fun Context.keyValueRow(
    label: String,
    value: String,
): LinearLayout =
    row().apply {
        minimumHeight = dp(44)
        addView(
            text(label, WanwenTheme.body, WanwenTheme.inkSecondary).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )
        addView(
            text(value, WanwenTheme.label, WanwenTheme.ink).apply {
                tabular()
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = dp(WanwenTheme.S2)
            },
        )
    }

fun Context.pickerRow(
    title: String,
    value: String,
    onClick: () -> Unit,
): LinearLayout =
    row().apply {
        minimumHeight = dp(WanwenTheme.H_ROW)
        setPadding(dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2), dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        addView(
            text(title, WanwenTheme.body, WanwenTheme.ink),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                gravity = Gravity.CENTER_VERTICAL
            },
        )
        addView(
            text(value, WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = dp(WanwenTheme.S3)
            },
        )
        addView(iconView(this@pickerRow, WanwenIcon.CHEVRON_RIGHT, WanwenTheme.D_ICON_S, WanwenTheme.inkTertiary))
    }
