/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.wanwen.WanwenImeService
import com.osfans.trime.wanwen.stats.LocalStats
import com.osfans.trime.wanwen.ui2.*

/** 首页：搜索设置栏 + 输入法状态 + 今日输入概览（深绿高对比）+ 图文快捷 + 试用输入 */
class HomeScreen(
    host: AppHost,
) : WanwenScreen(host, "home", isRoot = true) {
    private val stats = LocalStats(ctx)
    private val settings = host.settings

    private val statusText = ctx.text("未启用", WanwenTheme.labelStrong, WanwenTheme.inkSecondary)
    private val statusPill =
        ctx.row().apply {
            background = shape(ctx, WanwenTheme.sunken, WanwenTheme.R_PILL)
            setPadding(dp(12), 0, dp(12), 0)
            minimumHeight = dp(28)
            addView(statusText)
        }
    private val todayNumber =
        ctx.text("0", WanwenTheme.WanwenNumbers, WanwenTheme.ink).apply { tabular() }
    private val todaySub =
        ctx.text("活跃 0 秒，暂无速度", WanwenTheme.caption, WanwenTheme.inkSecondary)
    private val weekBars = MiniWeekBars(ctx)
    private var appearanceSub: TextView? = null
    private var clipSub: TextView? = null
    private var phraseSub: TextView? = null

    override fun build() {
        column.addView(ctx.pageTitle("万文"), fullWidth(0))

        // 顶部搜索设置项胶囊（HyperOS 设置页观感）
        val searchStyle = WanwenTextStyle(14f, 20f, 400)
        val searchRow =
            row().apply {
                minimumHeight = dp(44)
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(ctx, 0xFFE9ECF0.toInt(), 0xFFDFE3E9.toInt(), WanwenTheme.R_PILL)
                isClickable = true
                isFocusable = true
                contentDescription = "搜索设置项"
                setOnClickListener { host.navigate("search") }
                addView(
                    iconView(ctx, WanwenIcon.SEARCH, 18, 0xFF7A7E87.toInt()),
                    LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(10)
                    },
                )
                addView(
                    ctx.text("搜索设置项", searchStyle, 0xFF7A7E87.toInt()),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
            }
        column.addView(searchRow, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 1. 今日输入概览卡置顶（纯白珠光极简卡片，品牌翠绿仅作今日柱状点缀）
        val today = SquircleCard(ctx)
        today.addView(
            row().apply {
                addView(
                    ctx.text("今日输入", WanwenTheme.labelStrong, WanwenTheme.inkSecondary),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(
                    iconView(ctx, WanwenIcon.CHEVRON_RIGHT, 16, WanwenTheme.inkTertiary),
                    LinearLayout.LayoutParams(dp(16), dp(16)).apply { gravity = Gravity.CENTER_VERTICAL },
                )
            },
            fullWidth(0),
        )
        today.addView(
            row().apply {
                addView(
                    todayNumber,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { gravity = Gravity.BOTTOM },
                )
                addView(
                    ctx.text("字", WanwenTheme.label, WanwenTheme.inkSecondary),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        gravity = Gravity.BOTTOM
                        marginStart = dp(4)
                        topMargin = dp(4)
                    },
                )
            },
            fullWidth(dp(6)),
        )
        today.addView(todaySub, fullWidth(dp(2)))
        today.addView(weekBars, fullWidth(dp(14)))
        today.isClickable = true
        today.isFocusable = true
        today.setOnClickListener { host.navigate("stats") }
        column.addView(today, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

        // 2. 输入法状态卡（置于绿卡下方）
        val statusCard = SquircleCard(ctx)
        val statusRow =
            row().apply {
                minimumHeight = dp(48)
                isClickable = true
                isFocusable = true
                background = pressable(ctx, WanwenTheme.card, 0x0C141518, 14f)
                setOnClickListener {
                    if (!isEnabledIme() || !isDefaultIme()) {
                        host.activity.startActivity(
                            android.content.Intent(host.activity, com.osfans.trime.wanwen.OnboardingActivity::class.java),
                        )
                    } else {
                        openImeSettings()
                    }
                }
                addView(
                    ctx.jellyBadge(WanwenIcon.KEYBOARD, WanwenTheme.jellyGreen, 32, 18),
                    LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(12)
                    },
                )
                addView(
                    ctx.text("万文输入法", WanwenTheme.section, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(statusPill)
            }
        statusCard.addView(statusRow, fullWidth(0))
        column.addView(statusCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

        // 3. 常用快捷（每行 32dp 彩色徽章，副标题 TextViews 可实时刷新）
        column.addView(ctx.sectionHeader("常用快捷"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val quick = HyperCardGroup(ctx)
        quick.addAlignedRow(
            title = "键盘外观与高度",
            subtitle = "键高 ${settings.keyboardHeightDp}dp",
            badgeIcon = WanwenIcon.SLIDERS,
            badgeColor = WanwenTheme.jellyBlue,
            subtitleSink = { appearanceSub = it },
        ) { host.navigate("keyboard/appearance") }
        quick.addAlignedRow(
            title = "剪贴板",
            subtitle = if (settings.clipboardHistoryEnabled) "已存 ${settings.clipboardHistory.size} 条" else "仅当前一条",
            badgeIcon = WanwenIcon.COPY,
            badgeColor = WanwenTheme.jellyAmber,
            subtitleSink = { clipSub = it },
        ) { host.navigate("keyboard/clipboard") }
        quick.addAlignedRow(
            title = "常用短语",
            subtitle = "${settings.phrases.size} 条",
            badgeIcon = WanwenIcon.TEXT_CURSOR,
            badgeColor = WanwenTheme.jellyViolet,
            subtitleSink = { phraseSub = it },
        ) { host.navigate("keyboard/phrases") }
        column.addView(quick, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 4. 试用手感输入卡：左铅笔图标 + 50dp 舒适输入框，不再是割裂的「标题 + 灰条」
        val trialCard = SquircleCard(ctx, paddingDp = 10)
        val trialField =
            WanwenTextField(ctx).apply {
                hint = "轻触这里试用万文输入法…"
                contentDescription = "输入体验测试"
                layoutParams =
                    LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    }
            }
        val trialRow =
            row().apply {
                minimumHeight = dp(50)
                addView(
                    iconView(ctx, WanwenIcon.EDIT, 20, WanwenTheme.inkTitle),
                    LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginStart = dp(6)
                        marginEnd = dp(10)
                    },
                )
                addView(trialField)
            }
        trialCard.addView(trialRow, fullWidth(0))
        column.addView(trialCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        refresh()
    }

    override fun onShown() = refresh()

    private fun refresh() {
        val enabled = isEnabledIme()
        val isDefault = enabled && isDefaultIme()
        statusText.text =
            when {
                !enabled -> "未启用"
                !isDefault -> "未设为默认"
                else -> "已启用"
            }
        statusText.setTextColor(if (isDefault) WanwenTheme.accentText else WanwenTheme.inkSecondary)
        statusPill.background = shape(ctx, if (isDefault) WanwenTheme.accentSoft else WanwenTheme.sunken, WanwenTheme.R_PILL)
        val today = stats.today()
        todayNumber.text = WanwenFormat.number(today.typedChars)
        todaySub.text =
            "活跃 ${WanwenFormat.duration(today.activeMs.toLong())}，" +
                if (today.avgCpm > 0) "平均 ${today.avgCpm} 键/分" else "暂无速度"
        weekBars.setData(stats.recent(7).map { it.typedChars })
        appearanceSub?.let {
            it.text = "键高 ${settings.keyboardHeightDp}dp"
            it.visibility = TextView.VISIBLE
        }
        clipSub?.let {
            it.text = if (settings.clipboardHistoryEnabled) "已存 ${settings.clipboardHistory.size} 条" else "仅当前一条"
            it.visibility = TextView.VISIBLE
        }
        phraseSub?.let {
            it.text = "${settings.phrases.size} 条"
            it.visibility = TextView.VISIBLE
        }
    }

    private fun openImeSettings() {
        runCatching { host.activity.startActivity(WanwenAppUi.imeSettingsIntent()) }
    }

    private fun isEnabledIme(): Boolean {
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
        return runCatching {
            imm.enabledInputMethodList.any {
                it.packageName == ctx.packageName && it.serviceName == WanwenImeService::class.java.name
            }
        }.getOrDefault(false)
    }

    private fun isDefaultIme(): Boolean {
        val current =
            runCatching {
                android.provider.Settings.Secure.getString(
                    ctx.contentResolver,
                    android.provider.Settings.Secure.DEFAULT_INPUT_METHOD,
                )
            }.getOrNull().orEmpty()
        return current == "${ctx.packageName}/${WanwenImeService::class.java.name}"
    }
}
