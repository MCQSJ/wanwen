/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.osfans.trime.wanwen.ui2.*
import com.osfans.trime.wanwen.ui2.model.SettingsCatalog

/** 首页搜索设置项：实时按中文标题、别名关键词、拼音/首字母检索并直达对应设置页 */
class SearchScreen(
    host: AppHost,
) : WanwenScreen(host, "search", isRoot = false, title = "搜索") {
    private val searchBar =
        SearchBarView(ctx, "搜索设置项") { q ->
            render(q)
        }
    private val hint =
        ctx.text("输入关键词、拼音或首字母", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(WanwenTheme.S8), 0, 0)
        }
    private val results = ctx.column()

    override fun build() {
        column.addView(searchBar, fullWidth(0))
        column.addView(hint, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(results, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        render("")
        searchBar.post {
            searchBar.focusInput()
            showKeyboard()
        }
    }

    override fun onShown() {
        render(searchBar.query)
    }

    private fun render(query: String) {
        results.removeAllViews()
        val q = query.trim()
        hint.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
        if (q.isEmpty()) return
        val hits = SettingsCatalog.search(q)
        if (hits.isEmpty()) {
            val emptyCard = HyperCardGroup(ctx)
            emptyCard.addEmptyRow(WanwenIcon.SEARCH, "没有匹配的设置")
            results.addView(emptyCard, fullWidth(0))
            return
        }
        val card = HyperCardGroup(ctx)
        hits.forEach { (page, row) ->
            card.addNavRow(
                title = row.title,
                subtitle = if (row.title == page.title) null else page.title,
                badgeIcon = iconFor(page.route),
                badgeColor = colorFor(page.route),
                onClick = {
                    hideKeyboard()
                    host.openRoute(targetRoute(page.route, row.id))
                },
            )
        }
        results.addView(card, fullWidth(0))
    }

    private fun targetRoute(
        route: String,
        rowId: String,
    ): String =
        when (rowId) {
            "home.stats" -> "stats"
            "home.clipboard" -> "keyboard/clipboard"
            "home.phrases" -> "keyboard/phrases"
            "me.account", "me.syncConfig", "me.syncDict", "me.syncPhrase", "me.syncNow", "me.syncLast" -> "me/sync"
            "me.advanced" -> "me/advanced"
            "me.about" -> "me/about"
            "content.clipboard" -> "keyboard/clipboard"
            "content.phrases" -> "keyboard/phrases"
            "content.symbols" -> "keyboard/symbols"
            "layout.float", "form.float" -> "keyboard/floating"
            "layout.kb", "layout.numberRow", "layout.oneHand", "form.oneHand", "form.split" -> "keyboard/appearance"
            "gestures.autofill", "advanced.autofill" -> "me/autofill"
            "keys.touch" -> "keyboard/touch"
            "voice.plugin" -> "keyboard/voice/plugins"
            "about.license" -> "me/about/license"
            "about.font" -> "me/about/font"
            "about.privacy" -> "me/about/privacy"
            "about.logs" -> "me/about/logs"
            "advanced.models" -> "me/models"
            "advanced.dicts" -> "me/dicts"
            "advanced.extensions" -> "me/extensions"
            else -> route
        }

    private fun showKeyboard() {
        searchBar.postDelayed(
            {
                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(searchBar.field, InputMethodManager.SHOW_IMPLICIT)
            },
            120L,
        )
    }

    private fun hideKeyboard() {
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchBar.field.windowToken, 0)
    }

    private fun iconFor(route: String): WanwenIcon =
        when {
            route.startsWith("keyboard/touch") -> WanwenIcon.TOUCH
            route.startsWith("keyboard/smart") -> WanwenIcon.BRAIN
            route.startsWith("keyboard/appearance") -> WanwenIcon.PALETTE
            route.startsWith("keyboard/topbar") -> WanwenIcon.TOOLBAR
            route.startsWith("keyboard/floating") -> WanwenIcon.FLOATING
            route.startsWith("keyboard/form") -> WanwenIcon.FORM_DEVICES
            route.startsWith("keyboard/gestures") -> WanwenIcon.GESTURE
            route.startsWith("keyboard/ai") -> WanwenIcon.BOT
            route.startsWith("keyboard/voice") -> WanwenIcon.MIC
            route.startsWith("keyboard/emoji") -> WanwenIcon.SMILE
            route.startsWith("keyboard/clipboard") -> WanwenIcon.COPY
            route.startsWith("keyboard/phrases") -> WanwenIcon.MESSAGE_TEXT
            route == "me/sync" || route.startsWith("me/sync") -> WanwenIcon.CLOUD
            route.startsWith("me/updates") -> WanwenIcon.UPDATE
            route.startsWith("me/background") -> WanwenIcon.SHIELD
            route.startsWith("me/backup") -> WanwenIcon.BACKUP
            route.startsWith("me/dicts") -> WanwenIcon.BOOK
            route.startsWith("me/models") -> WanwenIcon.MODEL_NETWORK
            route.startsWith("me/about") -> WanwenIcon.INFO
            route.startsWith("extensions/lua") -> WanwenIcon.WRENCH
            route == "stats" -> WanwenIcon.CHART_COLUMN
            else -> WanwenIcon.SETTINGS
        }

    private fun colorFor(route: String): Int =
        when {
            route.startsWith("keyboard/touch") -> WanwenTheme.jellyBlue
            route.startsWith("keyboard/smart") -> WanwenTheme.jellyViolet
            route.startsWith("keyboard/appearance") -> WanwenTheme.jellyBlue
            route.startsWith("keyboard/form") -> WanwenTheme.jellyBlue
            route.startsWith("keyboard/gestures") -> WanwenTheme.jellyGreen
            route.startsWith("keyboard/ai") -> WanwenTheme.jellyViolet
            route.startsWith("keyboard/emoji") -> WanwenTheme.jellyAmber
            route == "me/sync" || route.startsWith("me/sync") -> WanwenTheme.jellyBlue
            route.startsWith("me/updates") -> WanwenTheme.jellyGreen
            route.startsWith("me/background") -> WanwenTheme.jellyAmber
            route.startsWith("me/backup") -> WanwenTheme.jellyAmber
            route.startsWith("me/dicts") -> WanwenTheme.jellySlate
            route.startsWith("extensions/lua") -> WanwenTheme.jellyGreen
            route == "stats" -> WanwenTheme.jellyBlue
            else -> WanwenTheme.jellySlate
        }
}
