/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.osfans.trime.wanwen.SymbolHistory
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.ui2.AppHost
import com.osfans.trime.wanwen.ui2.EmptyState
import com.osfans.trime.wanwen.ui2.SettingsGroup
import com.osfans.trime.wanwen.ui2.Stepper
import com.osfans.trime.wanwen.ui2.WanwenButtonStyle
import com.osfans.trime.wanwen.ui2.WanwenFormat
import com.osfans.trime.wanwen.ui2.WanwenIcon
import com.osfans.trime.wanwen.ui2.WanwenScreen
import com.osfans.trime.wanwen.ui2.WanwenTheme
import com.osfans.trime.wanwen.ui2.dp
import com.osfans.trime.wanwen.ui2.fullWidth
import com.osfans.trime.wanwen.ui2.iconView
import com.osfans.trime.wanwen.ui2.text
import com.osfans.trime.wanwen.ui2.wanwenButton

/** 内容：剪贴板 / 常用语 / 表情与符号，三行入口带真实读数 */
class ContentScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/content", isRoot = false, title = "内容") {
    private val settings = host.settings
    private val card = SettingsGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        card.listRow(
            icon = WanwenIcon.COPY,
            title = "剪贴板",
            subtitle = if (settings.clipboardHistoryEnabled) "已存 ${settings.clipboardHistory.size} 条" else "仅当前一条",
            badgeTint = WanwenTheme.ink,
            badgeBg = WanwenTheme.sunken,
        ) {
            host.navigate("keyboard/clipboard")
        }
        card.listRow(
            icon = WanwenIcon.TEXT_CURSOR,
            title = "常用语",
            subtitle = "${settings.phrases.size} 条",
            badgeTint = WanwenTheme.ink,
            badgeBg = WanwenTheme.sunken,
        ) { host.navigate("keyboard/phrases") }
        val recent = SymbolHistory.recent(ctx).size
        card.listRow(
            icon = WanwenIcon.STICKER,
            title = "表情与符号",
            subtitle = if (recent == 0) "暂无记录" else "最近 $recent 个",
            badgeTint = WanwenTheme.accentText,
            badgeBg = WanwenTheme.accentSoft,
        ) {
            host.navigate("keyboard/symbols")
        }
        refreshHeader()
    }
}

/**
 * 剪贴板：开关与事实。
 *
 * 「记录剪贴板历史」打开时，历史写本机 `SharedPreferences`（最多 20 条，关掉开关立刻清空）；
 * 关着时只在本次运行的内存里，只显示当前这一条。
 */
class ClipboardScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/clipboard", isRoot = false, title = "剪贴板") {
    private val settings = host.settings
    private val facts = SettingsGroup(ctx)
    private var historySwitch: WanwenSwitch? = null

    override fun build() {
        val card = SettingsGroup(ctx)
        historySwitch =
            card.switchRow(
                "记录剪贴板历史",
                settings.clipboardHistoryEnabled,
                help = "仅在本机保存最近 20 条记录，关闭后立即清空。",
            ) {
                settings.clipboardHistoryEnabled = it
                refreshFacts()
            }
        column.addView(card, fullWidth(0))
        column.addView(facts, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        refreshFacts()
    }

    override fun onShown() {
        historySwitch?.isChecked = settings.clipboardHistoryEnabled
        refreshFacts()
    }

    private fun refreshFacts() {
        facts.removeAllViews()
        facts.keyValueRow("当前剪贴板", currentClipboard() ?: "空")
        facts.keyValueRow(
            "保留范围",
            if (settings.clipboardHistoryEnabled) "最多 20 条 · 本机" else "本次运行",
        )
        if (settings.clipboardHistoryEnabled) {
            val saved = settings.clipboardHistory.size
            facts.keyValueRow("已存历史", "$saved 条")
            if (saved > 0) {
                facts.dangerRow("清空剪贴板历史") {
                    WanwenDialog.show(
                        ctx,
                        "清空剪贴板历史",
                        "本机保存的 $saved 条剪贴板记录将被移除。",
                        confirm = "清空",
                        destructive = true,
                    ) {
                        settings.clipboardHistory = emptyList()
                        refreshFacts()
                        host.toast("已清空剪贴板历史")
                    }
                }
            }
        }
    }

    private fun currentClipboard(): String? {
        val manager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val desc = runCatching { manager.primaryClipDescription }.getOrNull()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N &&
            desc?.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        ) {
            return "敏感内容（已隐藏）"
        }
        val clip = runCatching { manager.primaryClip }.getOrNull() ?: return null
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N &&
            clip.description?.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        ) {
            return "敏感内容（已隐藏）"
        }
        val text = if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty() else ""
        if (text.isBlank()) return null
        return if (text.length > 24) text.take(24) + "…" else text
    }
}

/** 常用语：条数上限 + 管理（添加 / 删除），全部落在 `WanwenSettings.phrases` */
class PhrasesScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/phrases", isRoot = false, title = "常用语") {
    private val settings = host.settings
    private val listBox = ctx.column()

    override fun build() {
        val limit = SettingsGroup(ctx)
        val stepper = Stepper(ctx, WanwenSpec.PHRASE_LIMIT_MIN, WanwenSpec.PHRASE_LIMIT_MAX, WanwenSpec.PHRASE_LIMIT_STEP)
        stepper.value = settings.phraseLimit
        stepper.onChange { value ->
            settings.phraseLimit = value
            // 上限调小后立刻按新上限截断（与键盘侧读到的列表同一份数据）
            settings.phrases = settings.phrases
            rebuild()
        }
        limit.addRow(
            ctx.row().apply {
                addView(
                    ctx.text("条数上限", WanwenTheme.body, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(stepper)
            },
        )
        column.addView(limit, fullWidth(0))
        column.addView(listBox, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        listBox.removeAllViews()
        val phrases = settings.phrases
        if (phrases.isEmpty()) {
            listBox.addView(EmptyState(ctx, WanwenIcon.INBOX, "暂无常用语", "添加") { addPhrase() }, fullWidth(0))
            return
        }
        val card = SettingsGroup(ctx)
        phrases.forEach { phrase ->
            card.addRow(
                ctx.row().apply {
                    addView(
                        ctx.text(phrase, WanwenTheme.body, WanwenTheme.ink).apply {
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(WanwenTheme.S2)
                        },
                    )
                    addView(deleteButton { settings.removePhrase(phrase); rebuild() })
                },
            )
        }
        listBox.addView(card, fullWidth(0))
        listBox.addView(
            wanwenButton(ctx, "添加", WanwenButtonStyle.SECONDARY) { addPhrase() },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )
        refreshHeader()
    }

    private fun addPhrase() {
        textInputSheet(ctx, "添加常用语", "", allowEmpty = false) { value ->
            if (settings.addPhrase(value)) rebuild() else host.toast("内容为空")
        }
    }

    private fun deleteButton(onClick: () -> Unit): FrameLayout =
        FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "删除"
            background = pressable(ctx, WanwenTheme.transparent, WanwenTheme.sunken, WanwenTheme.R_PILL)
            setOnClickListener { onClick() }
            addView(
                iconView(ctx, WanwenIcon.TRASH, WanwenTheme.D_ICON_M, WanwenTheme.inkSecondary),
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER),
            )
            layoutParams = LinearLayout.LayoutParams(dp(WanwenTheme.H_HIT), dp(WanwenTheme.H_HIT))
        }
}

/** 表情与符号：只读最近记录，点一下复制；支持清空 */
class SymbolsScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/symbols", isRoot = false, title = "表情与符号") {
    private val listBox = ctx.column()

    override fun build() {
        column.addView(listBox, fullWidth(0))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        listBox.removeAllViews()
        val recent = SymbolHistory.recent(ctx)
        if (recent.isEmpty()) {
            listBox.addView(EmptyState(ctx, WanwenIcon.STICKER, "暂无最近符号"), fullWidth(0))
            return
        }
        val cols = 6
        val card = SettingsGroup(ctx)
        recent.chunked(cols).forEach { rowItems ->
            card.addRow(
                ctx.row().apply {
                    for (i in 0 until cols) {
                        val symbol = rowItems.getOrNull(i)
                        if (symbol != null) {
                            addView(
                                ctx.text(symbol, WanwenTheme.section, WanwenTheme.ink).apply {
                                    gravity = Gravity.CENTER
                                    isClickable = true
                                    isFocusable = true
                                    background =
                                        pressable(
                                            ctx,
                                            WanwenTheme.transparent,
                                            WanwenTheme.sunken,
                                            WanwenTheme.R_CONTROL,
                                        )
                                    setOnClickListener {
                                        copyToClipboard(symbol)
                                        host.toast("已复制 $symbol")
                                    }
                                },
                                LinearLayout.LayoutParams(0, dp(WanwenTheme.H_HIT), 1f),
                            )
                        } else {
                            addView(
                                android.view.View(ctx),
                                LinearLayout.LayoutParams(0, dp(WanwenTheme.H_HIT), 1f),
                            )
                        }
                    }
                },
            )
        }
        card.dangerRow("清空最近记录") {
            WanwenDialog.show(
                ctx,
                "清空最近符号",
                "清空后符号面板「最近」页将恢复为空。",
                confirm = "清空",
                destructive = true,
            ) {
                SymbolHistory.clear(ctx)
                rebuild()
                host.toast("已清空最近符号")
            }
        }
        listBox.addView(card, fullWidth(0))
        listBox.addView(
            ctx.text("共 ${recent.size} 项 · 点按复制", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                setPadding(0, dp(WanwenTheme.S2), 0, 0)
            },
            fullWidth(0),
        )
        refreshHeader()
    }

    private fun copyToClipboard(text: String) {
        val manager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("wanwen", text))
    }
}
