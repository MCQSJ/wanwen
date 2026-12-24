/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import com.osfans.trime.wanwen.ui2.*

/** 扩展 Tab：效率工具 / Lua 输入工具 / 面板内容 / 候选模型，全部统一 NavTrailingView 收口 */
class ExtensionsRootScreen(
    host: AppHost,
) : WanwenScreen(host, "extensions", isRoot = true) {
    private val settings = host.settings

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        column.addView(ctx.pageTitle("扩展"))

        // 1. 词库与模型（统一收纳高频词库与候选模型）
        column.addView(ctx.sectionHeader("词库与模型"), fullWidth(0))
        val dictGroup = HyperCardGroup(ctx)
        dictGroup.addNavRow(
            title = "词库管理",
            subtitle = "管理词库与个人词条",
            badgeIcon = WanwenIcon.LAYERS,
            badgeColor = WanwenTheme.jellyBlue,
        ) { host.navigate("me/dicts") }
        val model = runCatching { GrammarPluginManager(ctx).enabledEntry() }.getOrNull()
        val info = model?.let { runCatching { GrammarPluginManager(ctx).describe(it) }.getOrNull() }
        dictGroup.addNavRow(
            title = "候选模型",
            subtitle = "提升长句拼音识别与智能联想",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyGreen,
            status = if (info != null) "已开启" else "未开启",
            statusAccent = info != null,
        ) { host.navigate("me/models") }
        column.addView(dictGroup, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 2. 效率与 AI
        column.addView(ctx.sectionHeader("效率与 AI"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val tools = HyperCardGroup(ctx)
        val aiReady =
            (settings.asrOnline && settings.asrModel.isNotBlank()) ||
                (settings.llmEnabled && settings.llmModel.isNotBlank())
        tools.addNavRow(
            title = "AI 服务",
            subtitle = "使用语音识别与文本辅助",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyViolet,
            status = if (aiReady) "已开启" else "未配置",
            statusAccent = aiReady,
        ) { host.navigate("keyboard/ai") }
        tools.addNavRow(
            title = "剪贴板",
            subtitle = "管理剪贴板历史与置顶内容",
            badgeIcon = WanwenIcon.COPY,
            badgeColor = WanwenTheme.jellyAmber,
            status = if (settings.clipboardHistoryEnabled) "${settings.clipboardHistory.size} 条" else "未开启",
        ) { host.navigate("keyboard/clipboard") }
        tools.addNavRow(
            title = "常用语",
            subtitle = "快捷输入固定文本与模板",
            badgeIcon = WanwenIcon.TEXT_CURSOR,
            badgeColor = WanwenTheme.jellyBlue,
            status = "${settings.phrases.size} 条",
        ) { host.navigate("keyboard/phrases") }
        column.addView(tools, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 3. 输入扩展与面板
        column.addView(ctx.sectionHeader("输入扩展与面板"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val panel = HyperCardGroup(ctx)
        val enabled = LuaToolsUiCatalog.enabledCount(ctx)
        panel.addNavRow(
            title = "输入工具",
            subtitle = "管理内置输入辅助工具",
            badgeIcon = WanwenIcon.PUZZLE,
            badgeColor = WanwenTheme.jellyGreen,
            status = "$enabled 项",
        ) { host.navigate("extensions/lua") }
        panel.addNavRow(
            title = "表情面板",
            badgeIcon = WanwenIcon.STICKER,
            badgeColor = WanwenTheme.jellyCoral,
            status = if (settings.emojiPanelEnabled) "已开启" else "未开启",
            statusAccent = settings.emojiPanelEnabled,
        ) { host.navigate("keyboard/emoji") }
        panel.addNavRow(
            title = "符号面板",
            subtitle = "管理常用符号与分类",
            badgeIcon = WanwenIcon.PANEL_LEFT,
            badgeColor = WanwenTheme.jellyBlue,
        ) { host.navigate("keyboard/symbols") }
        panel.addNavRow(
            title = "扩展包管理",
            subtitle = "导入与管理扩展插件",
            badgeIcon = WanwenIcon.DOWNLOAD,
            badgeColor = WanwenTheme.jellySlate,
        ) { host.navigate("me/extensions") }
        column.addView(panel, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }
}
