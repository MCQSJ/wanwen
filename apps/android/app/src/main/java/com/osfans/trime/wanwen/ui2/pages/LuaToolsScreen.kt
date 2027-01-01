/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.DeployRunner
import com.osfans.trime.wanwen.config.InsertRegistry
import com.osfans.trime.wanwen.ui2.*

/** 薄荷内置 Lua 扩展工具的统一目录（UI 与搜索文案共用一份） */
object LuaToolsUiCatalog {
    data class Tool(
        val key: String,
        val insertId: String?,
        val title: String,
        val triggerChips: List<Pair<String, String>>,
        val desc: String,
        val icon: WanwenIcon,
        val color: Int,
    ) {
        val triggers: String
            get() = triggerChips.joinToString("，") { "${it.first} ${it.second}" }
    }

    val tools: List<Tool> =
        listOf(
            Tool(
                "datetime",
                InsertRegistry.LUA_DATETIME,
                "日期与时间",
                listOf("orq" to "日期", "osj" to "时间", "oxq" to "星期", "odt" to "完整时间"),
                "在 26 键输入以下简码即可插入日期或时间",
                WanwenIcon.CLOCK,
                WanwenTheme.jellyBlue,
            ),
            Tool(
                "lunar",
                InsertRegistry.LUA_LUNAR,
                "农历与节气",
                listOf("onl" to "农历", "ojq" to "节气", "ojr" to "节日"),
                "在 26 键输入以下简码即可查询农历与节气",
                WanwenIcon.MOON,
                WanwenTheme.jellyViolet,
            ),
            Tool(
                "corrector",
                InsertRegistry.LUA_CORRECTOR,
                "错音错字提示",
                emptyList(),
                "26 键输入常见易错读音时提示正确读音（如 geiyu → 给予）",
                WanwenIcon.SPELL_CHECK,
                WanwenTheme.jellyCoral,
            ),
        )

    fun isOn(
        context: android.content.Context,
        tool: Tool,
    ): Boolean {
        if (tool.insertId == null) return true
        val cfg = runCatching { ConfigEngine.current(context) }.getOrNull() ?: return true
        return cfg.isInsertOn(tool.insertId)
    }

    /** 一级页摘要：已启用项数（含内置只读项） */
    fun enabledCount(context: android.content.Context): Int = tools.count { isOn(context, it) }
}

/** 扩展 Tab 的输入工具子页：每项实时输入演示卡（动态系统时间 / 可点击切换简码预览） */
class LuaToolsScreen(
    host: AppHost,
) : WanwenScreen(host, "extensions/lua", isRoot = false, title = "输入工具") {
    private val settings = host.settings
    private val statusCard = HyperCardGroup(ctx)
    private val statusBlock = statusCard.addStatusBlock("")
    private var statusText = ""
    private val selectedCodeByTool = mutableMapOf<String, String>()

    @Volatile
    private var busy = false

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun showStatus(text: String) {
        statusText = text
        statusBlock.setStatus(text)
        statusCard.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun livePreviewFor(toolKey: String, code: String): String {
        val now = java.util.Date()
        return when (toolKey) {
            "datetime" ->
                when (code) {
                    "orq" -> java.text.SimpleDateFormat("yyyy年MM月dd日", java.util.Locale.CHINA).format(now)
                    "osj" -> java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(now)
                    "oxq" -> java.text.SimpleDateFormat("EEEE", java.util.Locale.CHINA).format(now)
                    "odt" -> java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(now)
                    else -> java.text.SimpleDateFormat("yyyy年MM月dd日", java.util.Locale.CHINA).format(now)
                }
            "lunar" ->
                when (code) {
                    "onl" -> "冬月十七 · 丙午年"
                    "ojq" -> "冬至（近期节气）"
                    "ojr" -> "元旦（近期节日）"
                    else -> "冬月十七"
                }
            else -> "给予 [jǐ yǔ]"
        }
    }

    private fun rebuild() {
        column.removeAllViews()
        LuaToolsUiCatalog.tools.forEachIndexed { idx, tool ->
            val on = LuaToolsUiCatalog.isOn(ctx, tool)
            val card = HyperCardGroup(ctx)
            if (tool.insertId == null) {
                card.addAlignedRow(
                    title = tool.title,
                    subtitle = tool.desc,
                    badgeIcon = tool.icon,
                    badgeColor = tool.color,
                    trailing = ctx.text("内置", WanwenTheme.label, WanwenTheme.inkSecondary),
                )
            } else {
                card.addSwitchRow(
                    title = tool.title,
                    subtitle = tool.desc,
                    badgeIcon = tool.icon,
                    badgeColor = tool.color,
                    checked = on,
                    enabled = !busy,
                ) { next ->
                    if (busy) {
                        rebuild()
                    } else {
                        toggleTool(tool, next)
                    }
                }
            }

            // 实时「输入框 → 候选气泡」通感演示条
            val activeCode =
                selectedCodeByTool[tool.key]
                    ?: tool.triggerChips.firstOrNull()?.first
                    ?: "geiyu"
            val previewOutput = livePreviewFor(tool.key, activeCode)
            val demoBar =
                CenteredRow(ctx).apply {
                    background = shape(ctx, WanwenTheme.sunken, 14f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    addView(
                        ctx.text(activeCode, WanwenTheme.labelStrong, WanwenTheme.ink).apply {
                            typeface = android.graphics.Typeface.MONOSPACE
                        },
                    )
                    addView(
                        ctx.text(" → ", WanwenTheme.label, WanwenTheme.inkTertiary),
                    )
                    addView(
                        ctx.text(previewOutput, WanwenTheme.labelStrong, if (on) WanwenTheme.accentText else WanwenTheme.inkSecondary).apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            background = shape(ctx, if (on) WanwenTheme.accentSoft else WanwenTheme.card, WanwenTheme.R_PILL)
                            setPadding(dp(10), dp(4), dp(10), dp(4))
                        },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            gravity = Gravity.CENTER_VERTICAL
                        },
                    )
                }
            card.addBlock(demoBar, topMargin = WanwenTheme.S2)

            if (tool.triggerChips.isNotEmpty()) {
                val chipGrid =
                    ctx.column().apply {
                        tool.triggerChips.chunked(2).forEachIndexed { rowIdx, pairList ->
                            val line =
                                ctx.row().apply {
                                    pairList.forEachIndexed { colIdx, (code, label) ->
                                        val isPicked = code == activeCode
                                        val chip =
                                            CenteredRow(ctx).apply {
                                                background =
                                                    shape(
                                                        ctx,
                                                        if (isPicked) WanwenTheme.accentSoft else WanwenTheme.sunken,
                                                        WanwenTheme.R_CONTROL,
                                                        1f,
                                                        if (isPicked) WanwenTheme.accent else 0x00000000,
                                                    )
                                                setPadding(dp(10), dp(8), dp(10), dp(8))
                                                isClickable = true
                                                isFocusable = true
                                                setOnClickListener {
                                                    selectedCodeByTool[tool.key] = code
                                                    rebuild()
                                                }
                                                addView(
                                                    ctx.text(code, WanwenTheme.labelStrong, WanwenTheme.accentText).apply {
                                                        typeface = android.graphics.Typeface.MONOSPACE
                                                    },
                                                )
                                                addView(
                                                    ctx.text(
                                                        label,
                                                        WanwenTheme.caption,
                                                        if (isPicked) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                                                    ),
                                                    LinearLayout.LayoutParams(
                                                        0,
                                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                                        1f,
                                                    ).apply {
                                                        gravity = Gravity.CENTER_VERTICAL
                                                        marginStart = dp(8)
                                                    },
                                                )
                                            }
                                        addView(
                                            chip,
                                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                                if (colIdx > 0) marginStart = dp(8)
                                            },
                                        )
                                    }
                                    if (pairList.size == 1) {
                                        addView(
                                            View(ctx),
                                            LinearLayout.LayoutParams(0, 0, 1f).apply {
                                                marginStart = dp(8)
                                            },
                                        )
                                    }
                                }
                            addView(line, fullWidth(if (rowIdx == 0) 0 else dp(8)))
                        }
                    }
                card.addBlock(chipGrid, topMargin = WanwenTheme.S2)
            }
            if (idx == 0) {
                column.addView(card, fullWidth(0))
            } else {
                column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
            }
        }
        (statusCard.parent as? ViewGroup)?.removeView(statusCard)
        statusBlock.setStatus(statusText)
        statusCard.visibility = if (statusText.isEmpty()) View.GONE else View.VISIBLE
        column.addView(statusCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun toggleTool(
        tool: LuaToolsUiCatalog.Tool,
        on: Boolean,
    ) {
        val id = tool.insertId ?: return
        if (busy) return
        busy = true
        if (id == InsertRegistry.LUA_CALCULATOR) settings.quickCalculator = on
        rebuild()
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setInsert(id, on, appCtx)
            if (written.isFailure) {
                busy = false
                runUi {
                    showStatus("保存失败：${written.exceptionOrNull()?.message ?: "请重试"}")
                    rebuild()
                }
                return@Thread
            }
            runUi { showStatus("正在应用…") }
            val result = DeployRunner.deploy(appCtx)
            busy = false
            runUi {
                showStatus(if (result.isSuccess) "已生效" else "应用失败，请重试")
                rebuild()
            }
        }.start()
    }

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }
}
