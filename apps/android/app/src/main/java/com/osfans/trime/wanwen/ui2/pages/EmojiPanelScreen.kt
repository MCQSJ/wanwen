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
        main.addSwitchRow(
            title = "表情面板",
            subtitle = if (settings.emojiPanelEnabled) "已开启，输入法内可用" else "已关闭，面板入口已收起",
            checked = settings.emojiPanelEnabled,
        ) {
            settings.emojiPanelEnabled = it
            rebuild()
        }
        column.addView(main, fullWidth(0))

        // 8 个分类升级为 4×2 精致胶囊网格
        column.addView(ctx.sectionHeader("内置分类"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val categories =
            listOf(
                "😀 笑脸",
                "👋 人物",
                "🐱 动物",
                "🍔 食物",
                "⚽ 活动",
                "✈️ 旅行",
                "💡 物品",
                "✨ 符号",
            )
        val catCard = SquircleCard(ctx, paddingDp = 12)
        categories.chunked(4).forEachIndexed { rowIdx, items ->
            val line =
                ctx.row().apply {
                    items.forEachIndexed { colIdx, label ->
                        addView(
                            ctx.text(label, WanwenTheme.caption, WanwenTheme.ink).apply {
                                gravity = Gravity.CENTER
                                maxLines = 1
                                background = shape(ctx, WanwenTheme.sunken, WanwenTheme.R_PILL)
                                setPadding(dp(4), dp(8), dp(4), dp(8))
                            },
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (colIdx > 0) marginStart = dp(6)
                            },
                        )
                    }
                }
            catCard.addView(line, fullWidth(if (rowIdx == 0) 0 else dp(8)))
        }
        column.addView(catCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        val recent = loadRecentEmoji(ctx)
        column.addView(ctx.sectionHeader("最近使用"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        if (recent.isEmpty()) {
            val emptyCard = HyperCardGroup(ctx)
            emptyCard.addEmptyRow(WanwenIcon.STICKER, "暂无最近表情")
            column.addView(emptyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
            return
        }
        val gridCard = SquircleCard(ctx, paddingDp = 14)
        val cols = 5
        recent.chunked(cols).forEachIndexed { rowIdx, rowItems ->
            val line =
                ctx.row().apply {
                    for (i in 0 until cols) {
                        val emoji = rowItems.getOrNull(i)
                        val cell: android.view.View =
                            if (emoji != null) {
                                ctx.keycapGridTile(emoji) {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("wanwen", emoji))
                                    host.toast("已复制 $emoji")
                                }
                            } else {
                                android.view.View(ctx)
                            }
                        addView(
                            cell,
                            LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                                if (i > 0) marginStart = dp(8)
                            },
                        )
                    }
                }
            gridCard.addView(line, fullWidth(if (rowIdx == 0) 0 else dp(8)))
        }
        column.addView(gridCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        val action = HyperCardGroup(ctx)
        action.addActionRow(
            title = "清空最近使用",
            subtitle = "仅清除本机表情最近记录 · 点按上方键帽复制",
            actionLabel = "清空",
            destructiveAction = true,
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
