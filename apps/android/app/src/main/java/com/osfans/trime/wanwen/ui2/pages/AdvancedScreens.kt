/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.wanwen.config.DeployRunner
import com.osfans.trime.wanwen.pack.DictBridge
import com.osfans.trime.wanwen.pack.PackBridge
import com.osfans.trime.wanwen.pack.PackKind
import com.osfans.trime.wanwen.pack.PackRegistry
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import com.osfans.trime.wanwen.plugins.GrammarSelfCheck
import com.osfans.trime.wanwen.plugins.PluginEntry
import com.osfans.trime.wanwen.plugins.PluginStore
import com.osfans.trime.wanwen.ui2.AppHost
import com.osfans.trime.wanwen.ui2.EmptyState
import com.osfans.trime.wanwen.ui2.SettingsGroup
import com.osfans.trime.wanwen.ui2.WanwenButtonStyle
import com.osfans.trime.wanwen.ui2.WanwenDialog
import com.osfans.trime.wanwen.ui2.WanwenFormat
import com.osfans.trime.wanwen.ui2.WanwenIcon
import com.osfans.trime.wanwen.ui2.WanwenScreen
import com.osfans.trime.wanwen.ui2.WanwenSwitch
import com.osfans.trime.wanwen.ui2.WanwenTheme
import com.osfans.trime.wanwen.ui2.column
import com.osfans.trime.wanwen.ui2.fullWidth
import com.osfans.trime.wanwen.ui2.row
import com.osfans.trime.wanwen.ui2.text
import com.osfans.trime.wanwen.ui2.wanwenButton

/**
 * 扩展：内置表情包与外部 `.wwp`。开关只对「接到配置段」的包可用；
 * 数据类包显示「未接入」而不是摆一个点了没反应的开关。
 */
class ExtensionsScreen(
    host: AppHost,
) : WanwenScreen(host, "me/extensions", isRoot = false, title = "扩展") {
    private val card = SettingsGroup(ctx)
    private val removeBox = ctx.column()
    private val status =
        ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
            visibility = View.GONE
        }
    private val registry: PackRegistry = PackBridge.registry(ctx)

    @Volatile
    private var busy = false

    private fun showStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    override fun build() {
        setTopBarAction(WanwenIcon.PLUS, "导入扩展") {
            if (!busy) host.pickFile("*/*") { uri -> importPack(uri) }
        }
        column.addView(card, fullWidth(0))
        column.addView(removeBox, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        column.addView(status, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        removeBox.removeAllViews()
        removeBox.visibility = View.GONE
        val packs = runCatching { registry.installed(PackKind.PLUGIN) }.getOrDefault(emptyList())
        if (packs.isEmpty()) {
            card.addRow(EmptyState(ctx, WanwenIcon.PUZZLE, "没有已安装的扩展"))
            return
        }
        packs.forEach { pack ->
            val state = runCatching { registry.state(pack) }.getOrNull()
            val sw = WanwenSwitch(ctx).apply { isChecked = state?.enabled == true }
            sw.isEnabledControl = state?.unswitchable == null && !busy
            sw.onCheckedChange = { on ->
                if (busy) {
                    rebuild()
                } else {
                    busy = true
                    rebuild()
                    showStatus("正在切换…")
                    val appCtx = ctx.applicationContext
                    Thread {
                        val setRes = PackBridge.setEnabled(appCtx, pack, on)
                        val deployRes = if (setRes.isSuccess) DeployRunner.deploy(appCtx) else null
                        if (deployRes?.isFailure == true) {
                            runCatching { PackBridge.setEnabled(appCtx, pack, !on) }
                        }
                        busy = false
                        runUi {
                            showStatus(
                                when {
                                    setRes.isFailure -> "切换失败：${setRes.exceptionOrNull()?.message ?: "未知错误"}"
                                    deployRes?.isFailure == true -> "部署失败：${deployRes.exceptionOrNull()?.message ?: "未知错误"}"
                                    else -> "已生效"
                                },
                            )
                            rebuild()
                        }
                    }.start()
                }
            }
            card.addRow(
                row().apply {
                    addView(
                        column().apply {
                            addView(ctx.text(pack.displayName, WanwenTheme.body, WanwenTheme.ink))
                            addView(
                                ctx.text(
                                    state?.unswitchable ?: PackBridge.formatSize(pack.manifest.totalBytes),
                                    WanwenTheme.caption,
                                    WanwenTheme.inkSecondary,
                                ),
                            )
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    addView(sw)
                },
            )
        }
        val external = packs.filter { !it.builtin }
        if (external.isNotEmpty()) {
            val removeCard = SettingsGroup(ctx)
            external.forEach { pack ->
                removeCard.dangerRow("移除 ${pack.displayName}") {
                    if (busy) return@dangerRow
                    WanwenDialog.show(ctx, "移除扩展", "移除后它与它的词条都不再生效。", confirm = "移除", destructive = true) {
                        if (busy) return@show
                        busy = true
                        rebuild()
                        showStatus("正在移除…")
                        Thread {
                            val result = registry.uninstall(pack)
                            busy = false
                            runUi {
                                showStatus(if (result.isSuccess) "已移除" else "移除失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                                rebuild()
                            }
                        }.start()
                    }
                }
            }
            removeBox.visibility = View.VISIBLE
            removeBox.addView(removeCard, fullWidth(0))
        }
        refreshHeader()
    }

    private fun importPack(uri: android.net.Uri) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在校验并安装…")
        val appCtx = ctx.applicationContext
        val name = uriDisplayName(ctx, uri)
        Thread {
            val result = PackBridge.importFrom(appCtx, uri, name)
            busy = false
            runUi {
                showStatus(if (result.isSuccess) "已导入" else "导入失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                rebuild()
            }
        }.start()
    }
}

/**
 * 语言模型：导入 `.gram` / `.zip`，启停与删除。
 *
 * 同一时刻只挂一个模型（引擎只认一个 grammar）；启用新模型时旧的会被停用。
 */
class ModelsScreen(
    host: AppHost,
) : WanwenScreen(host, "me/models", isRoot = false, title = "语言模型") {
    private val manager = GrammarPluginManager(ctx)
    private val currentCard = HyperCardGroup(ctx)
    private val card = HyperCardGroup(ctx)
    private var restoreButton: View? = null
    private val status =
        ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
            setPadding(ctx.dp(4), 0, ctx.dp(4), 0)
            visibility = View.GONE
        }

    @Volatile
    private var busy = false

    @Volatile
    private var checking = false

    private var lastReport: GrammarSelfCheck.Report? = null

    private fun showStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    override fun build() {
        setTopBarAction(WanwenIcon.PLUS, "导入语言模型") {
            if (!busy) host.pickFile("*/*") { uri -> importModel(uri) }
        }
        column.addView(ctx.sectionHeader("当前模型"), fullWidth(0))
        column.addView(currentCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("可用模型"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(status, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        val restore =
            wanwenButton(ctx, "恢复内置轻量模型", WanwenButtonStyle.SECONDARY) {
                switchToBuiltin()
            }.also { it.visibility = View.GONE }
        restoreButton = restore
        column.addView(restore, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(
            ctx.text(
                "点击右上角 + 可导入 RIME 离线语法模型（.gram 或 .zip）。",
                WanwenTheme.caption,
                WanwenTheme.inkSecondary,
            ).apply { setPadding(ctx.dp(4), 0, ctx.dp(4), 0) },
            fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)),
        )
        rebuild()
    }

    private fun runSelfCheck() {
        if (busy || checking) return
        checking = true
        rebuildCurrent()
        val appCtx = ctx.applicationContext
        Thread {
            val report = GrammarSelfCheck.run(appCtx)
            checking = false
            runUi {
                lastReport = report
                rebuildCurrent()
            }
        }.start()
    }

    private fun rebuildCurrent() {
        currentCard.removeAllViews()
        val active = runCatching { manager.enabledEntry() }.getOrNull()
        if (active == null) {
            val hasBuiltin = runCatching { manager.builtinEntry() }.getOrNull() != null
            currentCard.addAlignedRow(
                title = "未启用语言模型",
                subtitle = if (hasBuiltin) "可在下方开启内置模型，或点击右上角 + 导入" else "点击右上角 + 导入离线语法模型",
                badgeIcon = WanwenIcon.LAYERS,
                badgeColor = WanwenTheme.jellySlate,
            )
        } else {
            val info = manager.describe(active)
            currentCard.addAlignedRow(
                title = info.displayName,
                subtitle = "${info.sourceLabel}（${info.sizeLabel}）",
                badgeIcon = WanwenIcon.SPARKLES,
                badgeColor = WanwenTheme.jellyGreen,
            )
        }

        val report = lastReport
        val checkSubtitle =
            when {
                checking -> "正在检测语言模型生效状态…"
                report == null -> "验证模型是否已加载并参与长句排序"
                report.verdict == GrammarSelfCheck.Verdict.EFFECTIVE ->
                    "已生效（首位命中 ${report.top1Hits}/${report.total}，平均 ${report.avgLatencyMs} ms）"
                report.verdict == GrammarSelfCheck.Verdict.PARTIAL ->
                    "部分命中（${report.top1Hits}/${report.total}，平均 ${report.avgLatencyMs} ms）"
                report.verdict == GrammarSelfCheck.Verdict.NO_MODEL ->
                    "未启用模型（基线命中 ${report.top1Hits}/${report.total}）"
                else -> report.summary
            }
        val checkIcon =
            when {
                checking -> WanwenIcon.REFRESH
                report == null -> WanwenIcon.CHECK_CIRCLE
                report.verdict == GrammarSelfCheck.Verdict.EFFECTIVE -> WanwenIcon.CHECK_CIRCLE
                else -> WanwenIcon.ALERT
            }
        val checkColor =
            when {
                checking -> WanwenTheme.jellyBlue
                report == null -> WanwenTheme.jellyBlue
                report.verdict == GrammarSelfCheck.Verdict.EFFECTIVE -> WanwenTheme.jellyGreen
                report.verdict == GrammarSelfCheck.Verdict.PARTIAL -> WanwenTheme.jellyAmber
                report.verdict == GrammarSelfCheck.Verdict.NO_MODEL -> WanwenTheme.jellySlate
                else -> WanwenTheme.jellyCoral
            }
        val actionLabel =
            ctx.text(
                when {
                    checking -> "检测中…"
                    report != null -> "重新检测"
                    else -> "开始检测"
                },
                WanwenTheme.label,
                if (checking || busy) WanwenTheme.inkTertiary else WanwenTheme.accentText,
            )
        currentCard.addAlignedRow(
            title = "生效检测",
            subtitle = checkSubtitle,
            badgeIcon = checkIcon,
            badgeColor = checkColor,
            trailing = actionLabel,
            onClick = { runSelfCheck() },
        )

        if (!checking && report != null && report.cases.isNotEmpty()) {
            val panel =
                ctx.column().apply {
                    background = shape(ctx, WanwenTheme.sunken, WanwenTheme.R_CONTROL)
                    setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8))
                    report.cases.forEachIndexed { idx, item ->
                        val line =
                            ctx.row().apply {
                                gravity = Gravity.CENTER_VERTICAL
                                val markColor =
                                    when {
                                        item.hitTop1 -> WanwenTheme.accentText
                                        item.hitTop3 -> WanwenTheme.jellyAmber
                                        else -> WanwenTheme.dangerText
                                    }
                                val mark = if (item.hitTop1) "✓" else if (item.hitTop3) "•" else "×"
                                val displayText =
                                    if (item.hitTop1) {
                                        item.top1
                                    } else {
                                        "${item.top1.ifEmpty { "无候选" }}（期望：${item.probe.expected}）"
                                    }
                                addView(
                                    ctx.text("$mark  $displayText", WanwenTheme.caption, WanwenTheme.ink).apply {
                                        maxLines = 1
                                        ellipsize = android.text.TextUtils.TruncateAt.END
                                    },
                                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                        marginEnd = ctx.dp(8)
                                    },
                                )
                                val statusText =
                                    when {
                                        item.hitTop1 -> "首位 ${item.latencyMs} ms"
                                        item.hitTop3 -> "前三 ${item.latencyMs} ms"
                                        else -> "未命中"
                                    }
                                addView(
                                    ctx.text(statusText, WanwenTheme.caption, markColor).apply { tabular() },
                                )
                            }
                        addView(line, fullWidth(if (idx == 0) 0 else ctx.dp(6)))
                    }
                }
            val wrapper =
                android.widget.FrameLayout(ctx).apply {
                    setPadding(ctx.dp(18), 0, ctx.dp(18), ctx.dp(14))
                    addView(panel, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            currentCard.addBlock(wrapper)
        }
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        runCatching { manager.refreshBroken() }
        rebuildCurrent()
        val entries = runCatching { manager.grammarEntries() }.getOrDefault(emptyList())
        val builtin = runCatching { manager.builtinEntry() }.getOrNull()
        restoreButton?.visibility = if (builtin != null && !builtin.enabled) View.VISIBLE else View.GONE
        if (entries.isEmpty()) {
            card.addAlignedRow(
                title = "暂无可用语言模型",
                subtitle = "点击右上角 + 导入 .gram 或 .zip 模型包",
                badgeIcon = WanwenIcon.LAYERS,
                badgeColor = WanwenTheme.jellySlate,
                onClick = { if (!busy) host.pickFile("*/*") { uri -> importModel(uri) } },
            )
            refreshHeader()
            return
        }
        entries.forEach { entry ->
            val info = manager.describe(entry)
            val sw = WanwenSwitch(ctx).apply { isChecked = entry.enabled }
            sw.isEnabledControl = !busy
            sw.onCheckedChange = { on -> toggle(entry, on) }
            val trailing: View =
                if (entry.source == PluginStore.SOURCE_BUILTIN) {
                    sw
                } else {
                    val del =
                        android.widget.FrameLayout(ctx).apply {
                            isClickable = true
                            isFocusable = true
                            contentDescription = "删除 ${info.displayName}"
                            background = pressable(ctx, WanwenTheme.transparent, WanwenTheme.sunken, WanwenTheme.R_PILL)
                            addView(
                                iconView(ctx, WanwenIcon.TRASH, 18, WanwenTheme.inkSecondary),
                                android.widget.FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER),
                            )
                            setOnClickListener { confirmDelete(entry, info.displayName) }
                        }
                    row().apply {
                        addView(sw)
                        addView(
                            del,
                            LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginStart = dp(6)
                            },
                        )
                    }
                }
            val sub =
                if (entry.broken) {
                    "文件缺失（${info.sourceLabel}）"
                } else {
                    "${info.sourceLabel}，${info.sizeLabel}${if (entry.enabled) "，使用中" else ""}"
                }
            card.addAlignedRow(
                title = info.displayName,
                subtitle = sub,
                badgeIcon =
                    when {
                        entry.broken -> WanwenIcon.ALERT
                        entry.source == PluginStore.SOURCE_BUILTIN -> WanwenIcon.STAR
                        else -> WanwenIcon.FILE_TEXT
                    },
                badgeColor =
                    when {
                        entry.broken -> WanwenTheme.jellyCoral
                        entry.enabled -> WanwenTheme.jellyGreen
                        entry.source == PluginStore.SOURCE_BUILTIN -> WanwenTheme.jellyBlue
                        else -> WanwenTheme.jellySlate
                    },
                trailing = trailing,
            )
        }
        refreshHeader()
    }

    private fun confirmDelete(
        entry: PluginEntry,
        displayName: String,
    ) {
        if (busy) return
        WanwenDialog.show(ctx, "删除 $displayName", "删除后不再参与输入。", confirm = "删除", destructive = true) {
            if (busy) return@show
            busy = true
            rebuild()
            showStatus("正在删除…")
            Thread {
                val result = manager.delete(entry)
                busy = false
                runUi {
                    lastReport = null
                    showStatus(if (result.ok) "已删除" else "删除失败：${result.error ?: "未知错误"}")
                    rebuild()
                }
            }.start()
        }
    }

    private fun toggle(
        entry: PluginEntry,
        on: Boolean,
    ) {
        if (busy) {
            rebuild()
            return
        }
        busy = true
        rebuild()
        showStatus(if (on) "正在启用（可能要部署 1–2 分钟）…" else "正在停用…")
        Thread {
            val result = if (on) manager.enable(entry) else manager.disable(entry)
            busy = false
            runUi {
                showStatus(
                    when {
                        !result.ok -> "失败：${result.error ?: "未知错误"}"
                        result.note != null -> result.note
                        else -> "已生效"
                    },
                )
                rebuild()
            }
        }.start()
    }

    /** 一键恢复内置轻量模型：不需要删除重装大模型，停用即切换 */
    private fun switchToBuiltin() {
        if (busy) return
        val builtin = runCatching { manager.builtinEntry() }.getOrNull() ?: return
        busy = true
        rebuild()
        showStatus("正在切换到内置轻量模型…")
        Thread {
            val result = manager.enable(builtin)
            busy = false
            runUi {
                showStatus(
                    when {
                        !result.ok -> "失败：${result.error ?: "未知错误"}"
                        result.note != null -> result.note
                        else -> "已启用内置轻量模型"
                    },
                )
                rebuild()
            }
        }.start()
    }

    private fun importModel(uri: android.net.Uri) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在导入…")
        val name = uriDisplayName(ctx, uri)
        Thread {
            val result = manager.importFrom(uri, name)
            busy = false
            runUi {
                if (!result.ok) {
                    showStatus("导入失败：${result.error ?: "未知错误"}")
                    rebuild()
                } else {
                    showStatus("已导入")
                    rebuild()
                    result.entry?.let { entry -> toggle(entry, true) }
                }
            }
        }.start()
    }
}

private fun uriDisplayName(
    context: android.content.Context,
    uri: android.net.Uri,
): String? {
    val cursor =
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)
        }.getOrNull() ?: return uri.lastPathSegment
    cursor.use {
        val index = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && it.moveToFirst()) return it.getString(index)
    }
    return uri.lastPathSegment
}
