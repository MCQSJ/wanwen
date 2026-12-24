/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.wanwen.WanwenImeService
import com.osfans.trime.wanwen.config.AppUpdateManager
import com.osfans.trime.wanwen.stats.LocalStats
import com.osfans.trime.wanwen.ui2.*

/** 首页：顶部标题与搜索圆钮 + 输入法状态 + 今日输入概览 + 常用快捷 */
class HomeScreen(
    host: AppHost,
) : WanwenScreen(host, "home", isRoot = true) {
    private val stats = LocalStats(ctx)
    private val settings = host.settings

    private val statusCard = HyperCardGroup(ctx)
    private var clipSub: TextView? = null
    private var phraseSub: TextView? = null
    private var updateBanner: HyperCardGroup? = null

    private val todayNumber =
        ctx.text("0", WanwenTheme.WanwenNumbers, WanwenTheme.ink).apply { tabular() }
    private val todaySub =
        ctx.text("活跃 0 秒，暂无速度", WanwenTheme.caption, WanwenTheme.inkSecondary)
    private val weekBars = MiniWeekBars(ctx)

    override fun build() {
        val topBar =
            CenteredRow(ctx).apply {
                clipChildren = false
                clipToPadding = false
                addView(
                    ctx.pageTitle("万文").apply {
                        setPadding(dp(4), 0, 0, 0)
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(
                    ctx.hyperCircleButton(WanwenIcon.SEARCH, "搜索设置项") { host.navigate("search") },
                    LinearLayout.LayoutParams(dp(WanwenTheme.D_TOPBAR_BUTTON), dp(WanwenTheme.D_TOPBAR_BUTTON)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
            }
        column.addView(topBar, fullWidth(0))

        // 0. 后台检测到新版本时的轻量更新横幅（默认 GONE，不阻塞使用，可点「稍后」忽略当前版本）
        val banner = HyperCardGroup(ctx).apply { visibility = View.GONE }
        updateBanner = banner
        column.addView(banner, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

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

        // 2. 输入法状态卡
        column.addView(statusCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

        // 3. 常用快捷（每行 32dp 彩色徽章，副标题 TextViews 可实时刷新）
        column.addView(ctx.sectionHeader("常用快捷"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val quick = HyperCardGroup(ctx)
        quick.addNavRow(
            title = "外观与布局",
            subtitle = "自定义键盘布局与外观样式",
            badgeIcon = WanwenIcon.SLIDERS,
            badgeColor = WanwenTheme.jellyBlue,
        ) { host.navigate("keyboard/appearance") }
        quick.addNavRow(
            title = "剪贴板",
            subtitle = if (settings.clipboardHistoryEnabled) "已存 ${settings.clipboardHistory.size} 条" else "仅当前一条",
            badgeIcon = WanwenIcon.COPY,
            badgeColor = WanwenTheme.jellyAmber,
            subtitleSink = { clipSub = it },
        ) { host.navigate("keyboard/clipboard") }
        quick.addNavRow(
            title = "常用语",
            subtitle = "${settings.phrases.size} 条",
            badgeIcon = WanwenIcon.TEXT_CURSOR,
            badgeColor = WanwenTheme.jellyViolet,
            subtitleSink = { phraseSub = it },
        ) { host.navigate("keyboard/phrases") }
        column.addView(quick, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        refresh()
    }

    override fun onShown() = refresh()

    private fun refresh() {
        val enabled = isEnabledIme()
        val isDefault = enabled && isDefaultIme()
        val statusLabel =
            when {
                !enabled -> "未启用"
                !isDefault -> "未设为默认"
                else -> "已启用"
            }
        statusCard.removeAllViews()
        statusCard.addNavRow(
            title = "万文输入法",
            badgeIcon = WanwenIcon.KEYBOARD,
            badgeColor = WanwenTheme.jellyGreen,
            status = statusLabel,
            statusAccent = isDefault,
            statusPill = false,
        ) {
            if (!enabled || !isDefault) {
                host.activity.startActivity(
                    android.content.Intent(host.activity, com.osfans.trime.wanwen.OnboardingActivity::class.java),
                )
            } else {
                openImeSettings()
            }
        }
        val today = stats.today()
        todayNumber.text = WanwenFormat.number(today.typedChars)
        todaySub.text =
            "活跃 ${WanwenFormat.duration(today.activeMs.toLong())}，" +
                if (today.avgCpm > 0) "平均 ${today.avgCpm} 键/分" else "暂无速度"
        weekBars.setData(stats.recent(7).map { it.typedChars })
        clipSub?.let {
            it.text = if (settings.clipboardHistoryEnabled) "已存 ${settings.clipboardHistory.size} 条" else "仅当前一条"
            it.visibility = TextView.VISIBLE
        }
        phraseSub?.let {
            it.text = "${settings.phrases.size} 条"
            it.visibility = TextView.VISIBLE
        }
        val curCode = AppUpdateManager.currentVersionCode(ctx)
        val foundCode = settings.lastFoundAppVersionCode
        val showUpdate =
            settings.onlineFeaturesEnabled &&
                foundCode > curCode &&
                settings.ignoredAppVersionCode != foundCode
        if (showUpdate) {
            val verLabel = settings.lastFoundAppVersionName.ifBlank { "v$foundCode" }
            val subMsg = settings.lastFoundAppChangelog.ifBlank { "包含功能优化与问题修复，点击查看" }
            updateBanner?.let { banner ->
                banner.removeAllViews()
                banner.addAlignedRow(
                    title = "发现新版本 $verLabel",
                    subtitle = subMsg,
                    badgeIcon = WanwenIcon.DOWNLOAD,
                    badgeColor = WanwenTheme.jellyGreen,
                    subtitleSink = {
                        it.maxLines = 2
                        it.ellipsize = android.text.TextUtils.TruncateAt.END
                    },
                )
                banner.addBlock(
                    row().apply {
                        gravity = Gravity.END
                        addView(
                            ActionPillView(ctx, "稍后").apply {
                                isClickable = true
                                isFocusable = true
                                setOnClickListener {
                                    settings.ignoredAppVersionCode = settings.lastFoundAppVersionCode
                                    banner.visibility = View.GONE
                                }
                            },
                        )
                        addView(
                            ActionPillView(ctx, "查看更新", primary = true).apply {
                                isClickable = true
                                isFocusable = true
                                setOnClickListener { host.navigate("me/updates") }
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { marginStart = dp(8) },
                        )
                    },
                    topMargin = WanwenTheme.S1,
                )
                banner.visibility = View.VISIBLE
            }
        } else {
            updateBanner?.visibility = View.GONE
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
