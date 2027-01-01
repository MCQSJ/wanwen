/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.wanwen.Glyph
import com.osfans.trime.wanwen.ImeTheme
import com.osfans.trime.wanwen.TopBar
import com.osfans.trime.wanwen.TopBarAction
import com.osfans.trime.wanwen.TopBarPolicy
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.ui2.*

/**
 * 顶栏工具栏自定义页（路由 `keyboard/topbar`）：
 * - 顶部实时预览条（直接复用真实 [TopBar] 渲染，随深浅色同步）；
 * - 「已显示」卡片：上移 / 下移排序 + 移除（`HIDE` 固定最右不可移除）；
 * - 「可添加」卡片：14 项动作池剩余按钮一键添加（总上限 6 枚）；
 * - 「恢复默认」一键回到 `[键盘选择, 编辑, 表情, 语音, 收起]`。
 */
class TopBarScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/topbar", isRoot = false, title = "顶栏工具栏") {
    private val settings = WanwenSettings(ctx)
    private lateinit var previewBar: TopBar

    override fun build() {
        previewBar =
            TopBar(ctx).apply {
                isClickable = false
                isFocusable = false
                isEnabled = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun actionIcon(action: TopBarAction): WanwenIcon =
        when (action) {
            TopBarAction.KEYBOARD -> WanwenIcon.LAYOUT_GRID
            TopBarAction.EDIT -> WanwenIcon.EDIT
            TopBarAction.EMOJI -> WanwenIcon.SMILE
            TopBarAction.VOICE -> WanwenIcon.MIC
            TopBarAction.CLIPBOARD -> WanwenIcon.COPY
            TopBarAction.PHRASE -> WanwenIcon.MESSAGE_TEXT
            TopBarAction.SYMBOL -> WanwenIcon.SYMBOLS
            TopBarAction.ONE_HAND -> WanwenIcon.ONE_HAND
            TopBarAction.FLOATING -> WanwenIcon.FLOATING
            TopBarAction.TRADITIONAL -> WanwenIcon.TRANSLATE
            TopBarAction.AI_ASSIST -> WanwenIcon.BOT
            TopBarAction.APPEARANCE -> WanwenIcon.PALETTE
            TopBarAction.SETTINGS -> WanwenIcon.SETTINGS
            TopBarAction.HIDE -> WanwenIcon.CHEVRON_DOWN
        }

    private fun actionColor(action: TopBarAction): Int =
        when (action) {
            TopBarAction.KEYBOARD -> WanwenTheme.jellyBlue
            TopBarAction.EDIT -> WanwenTheme.jellySlate
            TopBarAction.EMOJI -> WanwenTheme.jellyCoral
            TopBarAction.VOICE -> WanwenTheme.jellyGreen
            TopBarAction.CLIPBOARD -> WanwenTheme.jellyAmber
            TopBarAction.PHRASE -> WanwenTheme.jellyViolet
            TopBarAction.SYMBOL -> WanwenTheme.jellyBlue
            TopBarAction.ONE_HAND -> WanwenTheme.jellySlate
            TopBarAction.FLOATING -> WanwenTheme.jellyBlue
            TopBarAction.TRADITIONAL -> WanwenTheme.jellyAmber
            TopBarAction.AI_ASSIST -> WanwenTheme.jellyViolet
            TopBarAction.APPEARANCE -> WanwenTheme.jellyCoral
            TopBarAction.SETTINGS -> WanwenTheme.jellySlate
            TopBarAction.HIDE -> WanwenTheme.jellySlate
        }

    private fun save(next: List<TopBarAction>) {
        settings.topBarActions = TopBarPolicy.sanitize(next)
        rebuild()
    }

    private fun rebuild() {
        ImeTheme.apply(ctx, settings)
        val shown = TopBarPolicy.sanitize(settings.topBarActions)
        val available = TopBarPolicy.availableToAdd(shown)
        val canAddMore = TopBarPolicy.canAdd(shown)

        column.removeAllViews()

        // 1. 顶部预览
        val previewCard = SquircleCard(ctx, paddingDp = 12)
        previewCard.addView(
            ctx.text("预览", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                setPadding(dp(2), 0, 0, dp(6))
            },
            fullWidth(0),
        )
        previewBar.actions = shown
        previewBar.traditionalActive = false
        previewBar.refreshTheme()
        (previewBar.parent as? ViewGroup)?.removeView(previewBar)
        val barWrap =
            android.widget.FrameLayout(ctx).apply {
                background = shape(ctx, ImeTheme.keyboardCanvas, 14f, 1f, WanwenTheme.lineStrong)
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                addView(
                    previewBar,
                    android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(52),
                    ),
                )
            }
        previewCard.addView(barWrap, fullWidth(0))
        column.addView(previewCard, fullWidth(0))

        // 2. 已显示（排序与移除）
        column.addView(
            ctx.sectionHeader("已显示 · ${shown.size}/${TopBarPolicy.MAX_VISIBLE}"),
            fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)),
        )
        val shownCard = HyperCardGroup(ctx)
        val customLast = shown.lastIndex - 1
        shown.forEachIndexed { idx, action ->
            val controls =
                if (action.locked) {
                    ctx.text("固定最右", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                        background = shape(ctx, WanwenTheme.sunken, 999f)
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                    }
                } else {
                    row().apply {
                        val upBtn =
                            iconActionButton(
                                ctx,
                                WanwenIcon.ARROW_UP,
                                "上移 ${action.label}",
                                tint = if (idx > 0) WanwenTheme.inkSecondary else WanwenTheme.inkTertiary,
                            ) {
                                if (idx > 0) save(TopBarPolicy.move(shown, idx, idx - 1))
                            }.apply {
                                isEnabled = idx > 0
                                alpha = if (idx > 0) 1f else 0.35f
                            }
                        val downBtn =
                            iconActionButton(
                                ctx,
                                WanwenIcon.ARROW_DOWN,
                                "下移 ${action.label}",
                                tint = if (idx < customLast) WanwenTheme.inkSecondary else WanwenTheme.inkTertiary,
                            ) {
                                if (idx < customLast) save(TopBarPolicy.move(shown, idx, idx + 1))
                            }.apply {
                                isEnabled = idx < customLast
                                alpha = if (idx < customLast) 1f else 0.35f
                            }
                        val removeBtn =
                            iconActionButton(
                                ctx,
                                WanwenIcon.MINUS,
                                "移除 ${action.label}",
                                tint = WanwenTheme.danger,
                            ) {
                                save(TopBarPolicy.remove(shown, action))
                            }
                        addView(upBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { gravity = Gravity.CENTER_VERTICAL })
                        addView(downBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { gravity = Gravity.CENTER_VERTICAL; marginStart = dp(2) })
                        addView(removeBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { gravity = Gravity.CENTER_VERTICAL; marginStart = dp(4) })
                    }
                }
            shownCard.addAlignedRow(
                title = action.label,
                badgeIcon = actionIcon(action),
                badgeColor = actionColor(action),
                trailing = controls,
            )
        }
        column.addView(shownCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 3. 可添加（剩余动作）
        column.addView(
            ctx.sectionHeader(if (canAddMore) "可添加" else "可添加 · 已满 ${TopBarPolicy.MAX_VISIBLE} 项"),
            fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)),
        )
        val availCard = HyperCardGroup(ctx)
        if (available.isEmpty()) {
            availCard.addEmptyRow(WanwenIcon.CHECK_CIRCLE, "全部动作均已显示")
        } else {
            available.forEach { action ->
                val addPill =
                    ActionPillView(ctx, "添加", primary = false).apply {
                        isEnabled = canAddMore
                        isClickable = canAddMore
                        isFocusable = canAddMore
                        alpha = if (canAddMore) 1f else 0.4f
                        if (canAddMore) setOnClickListener { save(TopBarPolicy.add(shown, action)) }
                    }
                availCard.addAlignedRow(
                    title = action.label,
                    badgeIcon = actionIcon(action),
                    badgeColor = actionColor(action),
                    trailing = addPill,
                )
            }
        }
        column.addView(availCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 4. 恢复默认
        val isDefault = shown == TopBarPolicy.DEFAULT_ACTIONS
        column.addView(
            wanwenButton(ctx, "恢复默认", WanwenButtonStyle.SECONDARY) {
                if (!isDefault) {
                    save(TopBarPolicy.DEFAULT_ACTIONS)
                    host.toast("已恢复默认顶栏")
                }
            }.apply {
                isEnabled = !isDefault
                alpha = if (isDefault) 0.45f else 1f
            },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )
    }
}
