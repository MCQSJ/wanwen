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
        val triggers: String,
        val desc: String,
        val icon: WanwenIcon,
        val color: Int,
    )

    val tools: List<Tool> =
        listOf(
            Tool(
                "datetime",
                InsertRegistry.LUA_DATETIME,
                "日期与时间",
                "orq 日期，osj 时间，oxq 星期，odt 完整时间",
                "手机 26 键直接打小写字母即可触发（亦支持 /rq /sj）",
                WanwenIcon.CLOCK,
                WanwenTheme.jellyBlue,
            ),
            Tool(
                "lunar",
                InsertRegistry.LUA_LUNAR,
                "农历与节气",
                "onl 农历，ojq 节气，ojr 节日",
                "手机 26 键直接打小写字母即可查询农历、节气与节日",
                WanwenIcon.MOON,
                WanwenTheme.jellyViolet,
            ),
            Tool(
                "corrector",
                InsertRegistry.LUA_CORRECTOR,
                "错音错字提示",
                "候选注释自动提示",
                "输入常见易错读音与别字时自动在候选栏提示",
                WanwenIcon.SPARKLES,
                WanwenTheme.jellyCoral,
            ),
            Tool(
                "radical",
                null,
                "拆字与笔画反查",
                "偏旁拆字、笔画反查",
                "输入偏旁或笔画即可反查生僻字（内置只读）",
                WanwenIcon.SEARCH,
                WanwenTheme.jellySlate,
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

/** 扩展 Tab 的 Lua 输入工具子页：逐项图标 + 触发码速查 + 说明 + 开关（只读项诚实标注） */
class LuaToolsScreen(
    host: AppHost,
) : WanwenScreen(host, "extensions/lua", isRoot = false, title = "Lua工具") {
    private val settings = host.settings
    private val status =
        ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
            visibility = View.GONE
        }

    @Volatile
    private var busy = false

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun showStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun rebuild() {
        column.removeAllViews()
        val card = HyperCardGroup(ctx)
        LuaToolsUiCatalog.tools.forEach { tool ->
            val on = LuaToolsUiCatalog.isOn(ctx, tool)
            val trailing: View =
                if (tool.insertId == null) {
                    ctx.text("内置已启用", WanwenTheme.micro, WanwenTheme.accentText).apply {
                        background = shape(ctx, WanwenTheme.accentSoft, WanwenTheme.R_PILL)
                        setPadding(dp(9), dp(4), dp(9), dp(4))
                        gravity = Gravity.CENTER
                    }
                } else {
                    WanwenSwitch(ctx).apply {
                        isChecked = on
                        isEnabledControl = !busy
                        onCheckedChange = { next ->
                            if (busy) {
                                isChecked = !next
                            } else {
                                toggleTool(tool, next)
                            }
                        }
                    }
                }
            val content =
                CenteredRow(ctx).apply {
                    addView(
                        ctx.jellyBadge(tool.icon, tool.color, 32, 18),
                        LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(14)
                        },
                    )
                    val textCol =
                        ctx.column().apply {
                            addView(ctx.text(tool.title, WanwenTheme.body, WanwenTheme.ink))
                            addView(
                                ctx.text(tool.triggers, WanwenTheme.label, WanwenTheme.accentText).apply { tabular() },
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    topMargin = dp(2)
                                },
                            )
                            addView(
                                ctx.text(tool.desc, WanwenTheme.caption, WanwenTheme.inkSecondary),
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                    topMargin = dp(2)
                                },
                            )
                        }
                    addView(
                        textCol,
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(10)
                        },
                    )
                    addView(
                        trailing,
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            gravity = Gravity.CENTER_VERTICAL
                        },
                    )
                }
            card.addPaddedRow(content)
        }
        column.addView(card, fullWidth(0))
        column.addView(status, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        if (busy) showStatus(status.text.toString())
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
        showStatus("正在写入配置…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setInsert(id, on, appCtx)
            if (written.isFailure) {
                busy = false
                runUi {
                    showStatus("写入失败：${written.exceptionOrNull()?.message ?: "配置无效"}")
                    rebuild()
                }
                return@Thread
            }
            runUi { showStatus("正在重建词库…") }
            val result = DeployRunner.deploy(appCtx)
            busy = false
            runUi {
                showStatus(if (result.isSuccess) "已生效" else "重建失败：${result.exceptionOrNull()?.message ?: "引擎未就绪"}")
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
