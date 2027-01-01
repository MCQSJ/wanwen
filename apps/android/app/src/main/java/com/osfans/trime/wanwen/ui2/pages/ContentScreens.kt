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
    private val card = HyperCardGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        card.addNavRow(
            title = "剪贴板",
            subtitle = if (settings.clipboardHistoryEnabled) "已存 ${settings.clipboardHistory.size} 条" else "仅当前一条",
            badgeIcon = WanwenIcon.COPY,
            badgeColor = WanwenTheme.jellyAmber,
        ) {
            host.navigate("keyboard/clipboard")
        }
        card.addNavRow(
            title = "常用语",
            subtitle = "${settings.phrases.size} 条",
            badgeIcon = WanwenIcon.MESSAGE_TEXT,
            badgeColor = WanwenTheme.jellyViolet,
        ) { host.navigate("keyboard/phrases") }
        val recent = SymbolHistory.recent(ctx).size
        card.addNavRow(
            title = "表情与符号",
            subtitle = if (recent == 0) "暂无记录" else "最近 $recent 个",
            badgeIcon = WanwenIcon.SMILE,
            badgeColor = WanwenTheme.jellyGreen,
        ) {
            host.navigate("keyboard/symbols")
        }
        refreshHeader()
    }
}

/**
 * 剪贴板：真 RecyclerView 虚拟滚动历史列表（最多 50 条丝滑复用，无嵌套 ScrollView）。
 */
class ClipboardScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/clipboard", isRoot = false, title = "剪贴板") {
    private data class ClipSnapshot(
        val raw: String,
        val display: String,
        val sensitive: Boolean,
    )

    private val settings = host.settings
    private val headerContainer =
        ctx.column().apply {
            setPadding(0, 0, 0, 0)
        }
    private val currentCard = HyperCardGroup(ctx)
    private val historyHeaderCard = HyperCardGroup(ctx)
    private var historySwitch: WanwenSwitch? = null
    private var displayedHistory: List<String> = emptyList()
    private val adapter = ClipboardAdapter()

    override fun build() {
        val headerTitle =
            ctx.pageTitle("剪贴板").apply {
                setPadding(dp(4), dp(4), 0, dp(8))
            }
        setVirtualHeaderTitleView(headerTitle)
        headerContainer.addView(headerTitle, fullWidth(0))

        val settingCard = HyperCardGroup(ctx)
        historySwitch =
            settingCard.addSwitchRow(
                title = "记录剪贴板历史",
                subtitle = "仅保存在本机，最多 ${WanwenSpec.CLIP_HISTORY_MAX} 条",
                checked = settings.clipboardHistoryEnabled,
            ) { on ->
                settings.clipboardHistoryEnabled = on
                refreshLists()
            }
        headerContainer.addView(settingCard, fullWidth(0))
        headerContainer.addView(ctx.sectionHeader("当前剪贴板"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        headerContainer.addView(currentCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        headerContainer.addView(ctx.sectionHeader("历史记录"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        headerContainer.addView(historyHeaderCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        val recycler =
            androidx.recyclerview.widget.RecyclerView(ctx).apply {
                layoutManager = androidx.recyclerview.widget.LinearLayoutManager(ctx)
                itemAnimator = null
                adapter = this@ClipboardScreen.adapter
            }
        attachVirtualList(recycler)
        refreshLists()
    }

    override fun onShown() {
        historySwitch?.isChecked = settings.clipboardHistoryEnabled
        refreshLists()
    }

    private fun refreshLists() {
        val prevCount = displayedHistory.size
        currentCard.removeAllViews()
        val snap = currentClipboard()
        if (settings.clipboardHistoryEnabled && snap != null && !snap.sensitive) {
            settings.recordClipboardHistory(snap.raw)
        }
        when {
            snap == null -> {
                currentCard.addEmptyRow(WanwenIcon.INBOX, "暂无内容")
            }
            snap.sensitive -> {
                currentCard.addEmptyRow(
                    icon = WanwenIcon.LOCK,
                    title = "敏感内容已隐藏",
                    subtitle = "系统已标记为敏感信息，万文不予读取展示",
                )
            }
            else -> {
                currentCard.addActionRow(
                    title = snap.display,
                    actionLabel = "复制",
                    onClick = { copyText(snap.raw) },
                )
            }
        }

        historyHeaderCard.removeAllViews()
        if (!settings.clipboardHistoryEnabled) {
            displayedHistory = emptyList()
            historyHeaderCard.visibility = android.view.View.VISIBLE
            historyHeaderCard.addEmptyRow(
                icon = WanwenIcon.HISTORY_OFF,
                title = "历史记录已关闭",
                subtitle = "仅保留当前复制的一条",
            )
            if (prevCount > 0) adapter.notifyItemRangeRemoved(1, prevCount)
            return
        }
        val items = settings.clipboardHistory
        displayedHistory = items
        if (items.isEmpty()) {
            historyHeaderCard.visibility = android.view.View.VISIBLE
            historyHeaderCard.addEmptyRow(
                icon = WanwenIcon.INBOX,
                title = "暂无历史记录",
                subtitle = "复制文字后会自动记录到这里",
            )
        } else {
            historyHeaderCard.visibility = android.view.View.VISIBLE
            historyHeaderCard.addActionRow(
                title = "已保存 ${items.size} / ${WanwenSpec.CLIP_HISTORY_MAX} 条",
                actionLabel = "清空",
                destructiveAction = true,
            ) {
                WanwenDialog.show(
                    ctx,
                    "清空剪贴板历史",
                    "本机保存的 ${items.size} 条剪贴板记录将被移除。",
                    confirm = "清空",
                    destructive = true,
                ) {
                    settings.clipboardHistory = emptyList()
                    refreshLists()
                    host.toast("已清空剪贴板历史")
                }
            }
        }
        // 只刷新 position 1 起的列表条目，绝不重绑 position 0（避免打断 WanwenSwitch 滑动动画）
        val newCount = displayedHistory.size
        val common = minOf(prevCount, newCount)
        if (common > 0) adapter.notifyItemRangeChanged(1, common)
        if (newCount > prevCount) adapter.notifyItemRangeInserted(1 + prevCount, newCount - prevCount)
        if (prevCount > newCount) adapter.notifyItemRangeRemoved(1 + newCount, prevCount - newCount)
    }

    private class ClipItemHolder(
        val box: LinearLayout,
        val textView: android.widget.TextView,
        val deleteBtn: FrameLayout,
    ) : androidx.recyclerview.widget.RecyclerView.ViewHolder(box)

    private inner class ClipboardAdapter : androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = 1 + displayedHistory.size

        override fun getItemViewType(position: Int): Int = if (position == 0) 0 else 1

        override fun onCreateViewHolder(
            parent: android.view.ViewGroup,
            viewType: Int,
        ): androidx.recyclerview.widget.RecyclerView.ViewHolder {
            if (viewType == 0) {
                (headerContainer.parent as? android.view.ViewGroup)?.removeView(headerContainer)
                headerContainer.layoutParams =
                    androidx.recyclerview.widget.RecyclerView.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                return object : androidx.recyclerview.widget.RecyclerView.ViewHolder(headerContainer) {}
            }
            val tv =
                ctx.text("", WanwenTheme.body, WanwenTheme.ink).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            val delBtn = iconActionButton(ctx, WanwenIcon.TRASH, "删除") {}
            val box =
                CenteredRow(ctx).apply {
                    minimumHeight = dp(WanwenTheme.H_ROW)
                    setPadding(dp(18), dp(10), dp(12), dp(10))
                    isClickable = true
                    isFocusable = true
                    layoutParams =
                        androidx.recyclerview.widget.RecyclerView.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = 0
                        }
                    addView(
                        tv,
                        LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(8)
                        },
                    )
                    addView(delBtn)
                }
            return ClipItemHolder(box, tv, delBtn)
        }

        override fun onBindViewHolder(
            holder: androidx.recyclerview.widget.RecyclerView.ViewHolder,
            position: Int,
        ) {
            if (position == 0) return
            val idx = position - 1
            val entry = displayedHistory[idx]
            val h = holder as ClipItemHolder
            (h.box.layoutParams as? androidx.recyclerview.widget.RecyclerView.LayoutParams)?.let { lp ->
                lp.topMargin = if (idx == 0) ctx.dp(WanwenTheme.GAP_TITLE) else 0
                h.box.layoutParams = lp
            }
            h.box.background = ctx.groupedItemBackground(idx == 0, idx == displayedHistory.lastIndex, clickable = true)
            h.textView.text = entry.replace('\n', ' ')
            h.box.setOnClickListener { copyText(entry) }
            h.deleteBtn.setOnClickListener {
                val next = settings.clipboardHistory.toMutableList()
                if (idx in next.indices) {
                    next.removeAt(idx)
                    settings.clipboardHistory = next
                    refreshLists()
                }
            }
        }
    }

    private fun copyText(text: String) {
        val manager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        runCatching {
            manager.setPrimaryClip(ClipData.newPlainText("wanwen", text))
            host.toast("已复制")
        }
    }

    private fun currentClipboard(): ClipSnapshot? {
        val manager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val desc = runCatching { manager.primaryClipDescription }.getOrNull()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N &&
            desc?.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        ) {
            return ClipSnapshot("", "", sensitive = true)
        }
        val clip = runCatching { manager.primaryClip }.getOrNull() ?: return null
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N &&
            clip.description?.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        ) {
            return ClipSnapshot("", "", sensitive = true)
        }
        val text = if (clip.itemCount > 0) clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty() else ""
        if (text.isBlank()) return null
        val flat = text.replace('\n', ' ')
        val display = if (flat.length > 36) flat.take(36) + "…" else flat
        return ClipSnapshot(text, display, sensitive = false)
    }
}

/** 常用语：条数上限 + 管理（添加 / 删除），全部落在 `WanwenSettings.phrases` */
class PhrasesScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/phrases", isRoot = false, title = "常用语") {
    private val settings = host.settings
    private val listBox = ctx.column()

    override fun build() {
        setTopBarAction(WanwenIcon.PLUS, "添加常用语") { addPhrase() }
        val limit = HyperCardGroup(ctx)
        val stepper = Stepper(ctx, WanwenSpec.PHRASE_LIMIT_MIN, WanwenSpec.PHRASE_LIMIT_MAX, WanwenSpec.PHRASE_LIMIT_STEP)
        stepper.value = settings.phraseLimit
        stepper.onChange { value ->
            settings.phraseLimit = value
            // 上限调小后立刻按新上限截断（与键盘侧读到的列表同一份数据）
            settings.phrases = settings.phrases
            rebuild()
        }
        limit.addAlignedRow(
            title = "条数上限",
            trailing = stepper,
        )
        column.addView(limit, fullWidth(0))
        column.addView(listBox, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        listBox.removeAllViews()
        val phrases = settings.phrases
        val card = HyperCardGroup(ctx)
        if (phrases.isEmpty()) {
            card.addEmptyRow(
                icon = WanwenIcon.INBOX,
                title = "暂无常用语",
                subtitle = "点击右上角 + 添加常用回复",
            )
            listBox.addView(card, fullWidth(0))
            return
        }
        phrases.forEach { phrase ->
            card.addAlignedRow(
                title = phrase,
                trailing = iconActionButton(ctx, WanwenIcon.TRASH, "删除") {
                    settings.removePhrase(phrase)
                    rebuild()
                },
            )
        }
        listBox.addView(card, fullWidth(0))
        refreshHeader()
    }

    private fun addPhrase() {
        textInputSheet(ctx, "添加常用语", "", allowEmpty = false) { value ->
            if (settings.addPhrase(value)) rebuild() else host.toast("请输入内容")
        }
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
            val emptyCard = HyperCardGroup(ctx)
            emptyCard.addEmptyRow(WanwenIcon.SYMBOLS, "暂无最近符号")
            listBox.addView(emptyCard, fullWidth(0))
            return
        }
        val cols = 5
        val gridCard = SquircleCard(ctx, paddingDp = 14)
        recent.chunked(cols).forEachIndexed { rowIdx, rowItems ->
            val line =
                ctx.row().apply {
                    for (i in 0 until cols) {
                        val symbol = rowItems.getOrNull(i)
                        val cell: android.view.View =
                            if (symbol != null) {
                                ctx.keycapGridTile(symbol) {
                                    copyToClipboard(symbol)
                                    host.toast("已复制 $symbol")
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
        listBox.addView(gridCard, fullWidth(0))
        val actionCard = HyperCardGroup(ctx)
        actionCard.addActionRow(
            title = "清空最近记录",
            subtitle = "共 ${recent.size} 项 · 点按上方符号键帽复制",
            actionLabel = "清空",
            destructiveAction = true,
        ) {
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
        listBox.addView(actionCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        refreshHeader()
    }

    private fun copyToClipboard(text: String) {
        val manager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        manager.setPrimaryClip(ClipData.newPlainText("wanwen", text))
    }
}
