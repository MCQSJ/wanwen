/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import com.osfans.trime.wanwen.ui2.*

/** 表情面板统一管理：开关、最近使用与 8 个分类（与扩展页一行入口合并去重） */
class EmojiPanelScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/emoji", isRoot = false, title = "表情面板") {
    private val settings = host.settings

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        val main = HyperCardGroup(ctx)
        val sw = WanwenSwitch(ctx).apply { isChecked = settings.emojiPanelEnabled }
        sw.onCheckedChange = { settings.emojiPanelEnabled = it; rebuild() }
        main.addAlignedRow(
            "表情面板",
            subtitle = if (settings.emojiPanelEnabled) "已开启，输入法内可用" else "已关闭，面板入口已收起",
            badgeIcon = WanwenIcon.STICKER,
            badgeColor = WanwenTheme.jellyAmber,
            trailing = sw,
        )
        main.addAlignedRow(
            "表情分类",
            subtitle = "笑脸、人物、动物、食物、活动、旅行、物品、符号",
            badgeIcon = WanwenIcon.LAYERS,
            badgeColor = WanwenTheme.jellyBlue,
        )
        column.addView(main, fullWidth(0))

        val recent = loadRecentEmoji(ctx)
        column.addView(ctx.sectionHeader("最近使用"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        if (recent.isEmpty()) {
            column.addView(EmptyState(ctx, WanwenIcon.STICKER, "暂无最近表情"), fullWidth(0))
            return
        }
        val gridCard = SquircleCard(ctx, paddingDp = 12)
        val cols = 6
        recent.chunked(cols).forEach { rowItems ->
            val row =
                ctx.row().apply {
                    for (i in 0 until cols) {
                        val emoji = rowItems.getOrNull(i)
                        if (emoji != null) {
                            addView(
                                ctx.text(emoji, WanwenTheme.section, WanwenTheme.ink).apply {
                                    gravity = Gravity.CENTER
                                    setPadding(0, dp(4), 0, dp(4))
                                },
                                LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                },
                            )
                        } else {
                            addView(
                                android.view.View(ctx),
                                LinearLayout.LayoutParams(0, dp(44), 1f),
                            )
                        }
                    }
                }
            gridCard.addView(row, fullWidth(0))
        }
        column.addView(gridCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        val action = HyperCardGroup(ctx)
        action.addAlignedRow(
            "清空最近使用",
            subtitle = "仅清除本机表情最近记录",
            badgeIcon = WanwenIcon.TRASH,
            badgeColor = WanwenTheme.jellyCoral,
        ) {
            WanwenDialog.show(
                ctx,
                "清空最近表情",
                "清空后表情面板「最近」页将恢复为空。",
                confirm = "清空",
                destructive = true,
            ) {
                clearRecentEmoji(ctx)
                rebuild()
                host.toast("已清空最近表情")
            }
        }
        column.addView(action, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun loadRecentEmoji(context: Context): List<String> {
        val prefs = context.applicationContext.getSharedPreferences("wanwen_emoji_recent", Context.MODE_PRIVATE)
        val raw = prefs.getString("recent", null) ?: return emptyList()
        return raw.split('\u001F').filter { it.isNotBlank() }
    }

    private fun clearRecentEmoji(context: Context) {
        context.applicationContext
            .getSharedPreferences("wanwen_emoji_recent", Context.MODE_PRIVATE)
            .edit()
            .remove("recent")
            .apply()
    }
}
