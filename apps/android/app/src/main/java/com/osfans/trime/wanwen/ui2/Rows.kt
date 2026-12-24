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
                setPadding(dp(18), dp(12), dp(18), dp(12))
                if (onClick != null) {
                    isClickable = true
                    isFocusable = true
                    background = pressable(context, 0x00000000, 0x0C141518, 12f)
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
        addView(row, fullWidth())
        return row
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
            setPadding(dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2), dp(WanwenTheme.PAD_ROW), dp(WanwenTheme.S2))
            addView(content, fullWidth())
            if (clickable && onClick != null) {
                isClickable = true
                isFocusable = true
                background = pressable(context, WanwenTheme.card, 0x0C141518, 12f)
                setOnClickListener { onClick() }
            }
        }
}

/** alpha77 标准分组白卡（基座名称对齐规范） */
class HyperCardGroup(context: Context) : SettingsGroup(context)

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
