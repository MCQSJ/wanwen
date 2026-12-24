/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import com.osfans.trime.wanwen.ui2.*

/** 扩展 Tab：效率工具 / Lua 输入工具 / 面板内容 / 语言模型，全部 32dp 徽章收口 */
class ExtensionsRootScreen(
    host: AppHost,
) : WanwenScreen(host, "extensions", isRoot = true) {
    private val settings = host.settings

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        column.addView(ctx.pageTitle("扩展"))

        column.addView(ctx.sectionHeader("效率工具"), fullWidth(0))
        val tools = HyperCardGroup(ctx)
        val aiReady =
            (settings.asrOnline && settings.asrModel.isNotBlank()) ||
                (settings.llmEnabled && settings.llmModel.isNotBlank())
        tools.addAlignedRow(
            title = "AI 服务",
            subtitle = "在线语音、重写与翻译",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyGreen,
            trailing = statusChevron(if (aiReady) "已就绪" else "未配置", accent = aiReady),
        ) { host.navigate("keyboard/ai") }
        tools.addAlignedRow(
            title = "剪贴板管理",
            subtitle = "自动记录与置顶常用内容",
            badgeIcon = WanwenIcon.COPY,
            badgeColor = WanwenTheme.jellyAmber,
            trailing = statusChevron(if (settings.clipboardHistoryEnabled) "${settings.clipboardHistory.size} 条" else "仅当前"),
        ) { host.navigate("keyboard/clipboard") }
        tools.addAlignedRow(
            title = "常用短语",
            subtitle = "快捷输入固定文本与模板",
            badgeIcon = WanwenIcon.TEXT_CURSOR,
            badgeColor = WanwenTheme.jellyViolet,
            trailing = statusChevron("${settings.phrases.size} 条"),
        ) { host.navigate("keyboard/phrases") }
        column.addView(tools, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("输入扩展"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val lua = HyperCardGroup(ctx)
        val enabled = LuaToolsUiCatalog.enabledCount(ctx)
        lua.addAlignedRow(
            title = "Lua 输入工具",
            subtitle = "日期、农历与错音提示",
            badgeIcon = WanwenIcon.PUZZLE,
            badgeColor = WanwenTheme.jellyGreen,
            trailing = statusChevron("$enabled 项"),
        ) { host.navigate("extensions/lua") }
        column.addView(lua, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("面板内容"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val panel = HyperCardGroup(ctx)
        panel.addAlignedRow(
            title = "表情面板",
            badgeIcon = WanwenIcon.STICKER,
            badgeColor = WanwenTheme.jellyAmber,
            trailing = statusChevron(if (settings.emojiPanelEnabled) "已开启" else "已关闭"),
        ) { host.navigate("keyboard/emoji") }
        panel.addAlignedRow(
            title = "符号面板",
            subtitle = "最近使用与分组",
            badgeIcon = WanwenIcon.PANEL_LEFT,
            badgeColor = WanwenTheme.jellyBlue,
        ) { host.navigate("keyboard/symbols") }
        column.addView(panel, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("语言模型"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val model = runCatching { GrammarPluginManager(ctx).enabledEntry() }.getOrNull()
        val info = model?.let { runCatching { GrammarPluginManager(ctx).describe(it) }.getOrNull() }
        val modelGroup = HyperCardGroup(ctx)
        modelGroup.addAlignedRow(
            title = "语言模型",
            subtitle = "提升长句拼音识别与智能联想",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyViolet,
            trailing = statusChevron(if (info != null) "已启用" else "未启用", accent = info != null),
        ) { host.navigate("me/models") }
        column.addView(modelGroup, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun statusChevron(
        label: String,
        accent: Boolean = false,
    ): LinearLayout =
        ctx.row().apply {
            addView(
                ctx.text(
                    label,
                    WanwenTheme.label,
                    if (accent) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                ).apply { tabular() },
            )
            addView(
                iconView(ctx, WanwenIcon.CHEVRON_RIGHT, WanwenTheme.D_ICON_S, WanwenTheme.inkTertiary),
                LinearLayout.LayoutParams(dp(WanwenTheme.D_ICON_S), dp(WanwenTheme.D_ICON_S)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginStart = dp(4)
                },
            )
        }
}
