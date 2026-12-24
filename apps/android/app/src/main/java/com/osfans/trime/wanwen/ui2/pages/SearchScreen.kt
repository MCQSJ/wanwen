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
    private val field =
        WanwenTextField(ctx).apply {
            hint = "搜索设置项"
            contentDescription = "搜索设置项"
            setPadding(dp(16), dp(12), dp(48), dp(12))
            layoutParams =
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(48),
                )
        }
    private val clearButton =
        FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "清除搜索"
            background = pressable(ctx, WanwenTheme.transparent, WanwenTheme.sunken, WanwenTheme.R_PILL)
            addView(
                iconView(ctx, WanwenIcon.CLOSE, 18, WanwenTheme.inkTitle),
                FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER),
            )
            visibility = View.GONE
            setOnClickListener {
                field.setText("")
                field.requestFocus()
                showKeyboard()
            }
        }
    private val hint =
        ctx.text("输入关键词、拼音或首字母", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(WanwenTheme.S8), 0, 0)
        }
    private val results = ctx.column()

    override fun build() {
        val bar =
            FrameLayout(ctx).apply {
                addView(field)
                addView(
                    clearButton,
                    FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                        marginEnd = dp(2)
                    },
                )
            }
        column.addView(bar, fullWidth(0))
        column.addView(hint, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(results, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        field.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty()
                    clearButton.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                    render(q)
                }
            },
        )
        render("")
        bar.post {
            field.requestFocus()
            showKeyboard()
        }
    }

    override fun onShown() {
        render(field.text?.toString().orEmpty())
    }

    private fun render(query: String) {
        results.removeAllViews()
        val q = query.trim()
        hint.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
        if (q.isEmpty()) return
        val hits = SettingsCatalog.search(q)
        if (hits.isEmpty()) {
            results.addView(EmptyState(ctx, WanwenIcon.SEARCH, "没有匹配的设置"), fullWidth(0))
            return
        }
        val card = HyperCardGroup(ctx)
        hits.forEach { (page, row) ->
            card.addAlignedRow(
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
            "me.account", "me.syncConfig", "me.syncDict", "me.syncPhrase", "me.syncNow", "me.syncLast" -> "me/sync"
            "me.advanced" -> "me/advanced"
            "me.about" -> "me/about"
            "content.clipboard" -> "keyboard/clipboard"
            "content.phrases" -> "keyboard/phrases"
            "advanced.models" -> "me/models"
            "advanced.dicts" -> "me/dicts"
            "advanced.extensions" -> "me/extensions"
            else -> route
        }

    private fun showKeyboard() {
        field.postDelayed(
            {
                val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
            },
            120L,
        )
    }

    private fun hideKeyboard() {
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun iconFor(route: String): WanwenIcon =
        when {
            route.startsWith("keyboard/touch") -> WanwenIcon.DEVICE
            route.startsWith("keyboard/smart") -> WanwenIcon.SPARKLES
            route.startsWith("keyboard/appearance") -> WanwenIcon.SLIDERS
            route.startsWith("keyboard/floating") -> WanwenIcon.PANEL_LEFT
            route.startsWith("keyboard/voice") -> WanwenIcon.MIC
            route.startsWith("keyboard/emoji") -> WanwenIcon.STICKER
            route.startsWith("keyboard/clipboard") -> WanwenIcon.COPY
            route.startsWith("keyboard/phrases") -> WanwenIcon.TEXT_CURSOR
            route == "me/sync" || route.startsWith("me/sync") -> WanwenIcon.CLOUD
            route.startsWith("me/backup") -> WanwenIcon.SHIELD
            route.startsWith("me/dicts") -> WanwenIcon.LAYERS
            route.startsWith("me/models") -> WanwenIcon.SPARKLES
            route.startsWith("me/about") -> WanwenIcon.INFO
            route.startsWith("extensions/lua") -> WanwenIcon.PUZZLE
            else -> WanwenIcon.SETTINGS
        }

    private fun colorFor(route: String): Int =
        when {
            route.startsWith("keyboard/touch") -> WanwenTheme.jellyBlue
            route.startsWith("keyboard/smart") -> WanwenTheme.jellyViolet
            route.startsWith("keyboard/appearance") -> WanwenTheme.jellyBlue
            route.startsWith("keyboard/emoji") -> WanwenTheme.jellyAmber
            route == "me/sync" || route.startsWith("me/sync") -> WanwenTheme.jellyBlue
            route.startsWith("me/backup") -> WanwenTheme.jellyAmber
            route.startsWith("me/dicts") -> WanwenTheme.jellySlate
            route.startsWith("extensions/lua") -> WanwenTheme.jellyGreen
            else -> WanwenTheme.jellySlate
        }
}
