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
    private val card = HyperCardGroup(ctx)
    private val removeBox = ctx.column()
    private val statusCard = HyperCardGroup(ctx)
    private val statusBlock = statusCard.addStatusBlock("")
    private val registry: PackRegistry = PackBridge.registry(ctx)

    @Volatile
    private var busy = false

    private fun showStatus(text: String) {
        statusBlock.setStatus(text)
        statusCard.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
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
        statusCard.visibility = View.GONE
        column.addView(statusCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        removeBox.removeAllViews()
        removeBox.visibility = View.GONE
        val packs = runCatching { registry.installed(PackKind.PLUGIN) }.getOrDefault(emptyList())
        if (packs.isEmpty()) {
            card.addEmptyRow(WanwenIcon.PUZZLE, "没有已安装的扩展")
            return
        }
        packs.forEach { pack ->
            val state = runCatching { registry.state(pack) }.getOrNull()
            card.addSwitchRow(
                title = pack.displayName,
                subtitle = state?.unswitchable ?: PackBridge.formatSize(pack.manifest.totalBytes),
                checked = state?.enabled == true,
                enabled = state?.unswitchable == null && !busy,
            ) { on ->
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
                                    deployRes?.isFailure == true -> "应用失败：${deployRes.exceptionOrNull()?.message ?: "请重试"}"
                                    else -> "已生效"
                                },
                            )
                            rebuild()
                        }
                    }.start()
                }
            }
        }
        val external = packs.filter { !it.builtin }
        if (external.isNotEmpty()) {
            val removeCard = HyperCardGroup(ctx)
            external.forEach { pack ->
                removeCard.addActionRow(
                    title = pack.displayName,
                    subtitle = "移除后不再参与输入",
                    badgeIcon = WanwenIcon.TRASH,
                    badgeColor = WanwenTheme.jellyCoral,
                    actionLabel = "移除",
                ) {
                    if (busy) return@addActionRow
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
) : WanwenScreen(host, "me/models", isRoot = false, title = "候选模型") {
    private val manager = GrammarPluginManager(ctx)
    private val currentCard = SquircleCard(ctx, paddingDp = 18)
    private val modelsGroup = HyperCardGroup(ctx)
    private val onlineCard = HyperCardGroup(ctx)
    private var showProbeDetails = false
    private var busyMessage: String? = null

    @Volatile
    private var busy = false

    @Volatile
    private var checking = false

    private var lastReport: GrammarSelfCheck.Report? = null

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    override fun build() {
        setTopBarAction(WanwenIcon.PLUS, "导入候选模型") {
            if (!busy) host.pickFile("*/*") { uri -> importModel(uri) }
        }
        column.addView(ctx.sectionHeader("当前模型"), fullWidth(0))
        column.addView(currentCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("模型列表"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(modelsGroup, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("更多"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(onlineCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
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
        currentCard.background = shape(ctx, WanwenTheme.card, WanwenTheme.R_CARD)
        val active = runCatching { manager.enabledEntry() }.getOrNull()
        val activeInfo = active?.let { runCatching { manager.describe(it) }.getOrNull() }

        val report = lastReport
        val meterRatio =
            if (report != null && report.total > 0) {
                report.top1Hits.toFloat() / report.total.toFloat()
            } else {
                0f
            }
        val meterColor =
            when {
                report == null -> WanwenTheme.jellyBlue
                report.verdict == GrammarSelfCheck.Verdict.EFFECTIVE -> WanwenTheme.accent
                report.verdict == GrammarSelfCheck.Verdict.PARTIAL -> WanwenTheme.jellyAmber
                else -> WanwenTheme.jellyCoral
            }
        val checkSubtitle =
            when {
                checking -> "正在检测模型生效状态…"
                report == null -> "验证长句排序效果"
                report.verdict == GrammarSelfCheck.Verdict.EFFECTIVE ->
                    "首位命中 ${report.top1Hits}/${report.total} · 平均 ${report.avgLatencyMs} ms"
                report.verdict == GrammarSelfCheck.Verdict.PARTIAL ->
                    "部分命中 ${report.top1Hits}/${report.total} · 平均 ${report.avgLatencyMs} ms"
                report.verdict == GrammarSelfCheck.Verdict.NO_MODEL ->
                    "基础词库命中 ${report.top1Hits}/${report.total}"
                else -> report.summary
            }
        val actionLabel =
            when {
                checking -> "检测中"
                report != null -> "重测"
                else -> "检测"
            }

        // 顶部概览：当前模型名 + 体积（无绿框、无胶囊、无多余黑描边）
        currentCard.addView(
            row().apply {
                addView(
                    ctx.text(
                        activeInfo?.displayName ?: "未启用候选模型",
                        WanwenTheme.section,
                        WanwenTheme.ink,
                    ).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(10)
                    },
                )
                if (activeInfo != null) {
                    addView(
                        ctx.text(activeInfo.sizeLabel, WanwenTheme.label, WanwenTheme.inkSecondary).apply {
                            tabular()
                        },
                    )
                }
            },
            fullWidth(0),
        )
        currentCard.addView(
            ctx.text(
                busyMessage ?: if (activeInfo != null) "生效中 · 提升长句与同音词准确度" else "开启下方模型可提升长句识别准确度",
                WanwenTheme.caption,
                if (busyMessage != null) WanwenTheme.accentText else WanwenTheme.inkSecondary,
            ),
            fullWidth(dp(4)),
        )
        currentCard.addView(
            View(ctx).apply { setBackgroundColor(WanwenTheme.line) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(14)
                bottomMargin = dp(12)
            },
        )
        currentCard.addView(
            row().apply {
                addView(
                    ctx.column().apply {
                        addView(ctx.text("生效检测", WanwenTheme.rowTitle, WanwenTheme.ink))
                        addView(
                            ctx.text(checkSubtitle, WanwenTheme.caption, WanwenTheme.inkSecondary),
                            fullWidth(dp(2)),
                        )
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(10)
                    },
                )
                addView(
                    ActionPillView(ctx, actionLabel, primary = false).apply {
                        alpha = if (!checking && !busy) 1f else 0.45f
                        isClickable = !checking && !busy
                        isFocusable = !checking && !busy
                        if (!checking && !busy) setOnClickListener { runSelfCheck() }
                    },
                )
            },
            fullWidth(0),
        )
        if (!checking && report != null && report.total > 0) {
            currentCard.addView(
                SimpleCapsuleProgress(
                    ctx,
                    ratio = meterRatio,
                    fillColor = meterColor,
                ),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply {
                    topMargin = dp(10)
                },
            )
            if (report.cases.isNotEmpty()) {
                currentCard.addView(
                    row().apply {
                        isClickable = true
                        isFocusable = true
                        setPadding(0, dp(8), 0, dp(2))
                        setOnClickListener {
                            showProbeDetails = !showProbeDetails
                            rebuildCurrent()
                        }
                        addView(
                            ctx.text(
                                if (showProbeDetails) "收起明细" else "查看 ${report.cases.size} 条测试明细",
                                WanwenTheme.caption,
                                WanwenTheme.accentText,
                            ),
                        )
                    },
                    fullWidth(0),
                )
                if (showProbeDetails) {
                    report.cases.forEachIndexed { idx, item ->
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
                        val line =
                            row().apply {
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
                        currentCard.addView(line, fullWidth(if (idx == 0) dp(4) else dp(5)))
                    }
                }
            }
        }
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        modelsGroup.removeAllViews()
        onlineCard.removeAllViews()
        runCatching { manager.refreshBroken() }
        rebuildCurrent()
        val entries = runCatching { manager.grammarEntries() }.getOrDefault(emptyList())
        val builtin = runCatching { manager.builtinEntry() }.getOrNull()
        if (builtin != null && !builtin.enabled) {
            onlineCard.addActionRow(
                title = "恢复内置模型",
                subtitle = "切回随包自带的候选模型",
                actionLabel = "恢复",
                enabled = !busy,
            ) { switchToBuiltin() }
        }
        onlineCard.addNavRow(
            title = "在线获取模型",
            subtitle = "敬请期待",
            onClick = { host.toast("敬请期待") },
        )
        if (entries.isEmpty()) {
            modelsGroup.addEmptyRow(
                icon = WanwenIcon.LAYERS,
                title = "暂无可用候选模型",
                subtitle = "点击右上角 + 导入本地模型文件",
            )
            refreshHeader()
            return
        }
        entries.forEach { entry ->
            val info = manager.describe(entry)
            val isBuiltin = entry.source == PluginStore.SOURCE_BUILTIN
            val sw =
                WanwenSwitch(ctx).apply {
                    isChecked = entry.enabled
                    isEnabledControl = !busy
                    onCheckedChange = { on -> toggle(entry, on) }
                }
            val trailing =
                row().apply {
                    if (!isBuiltin) {
                        val delBtn =
                            iconActionButton(ctx, WanwenIcon.TRASH, "删除 ${info.displayName}", tint = WanwenTheme.inkTertiary) {
                                if (!busy) confirmDelete(entry, info.displayName)
                            }
                        addView(
                            delBtn,
                            LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(4)
                            },
                        )
                    }
                    addView(
                        sw,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { gravity = Gravity.CENTER_VERTICAL },
                    )
                }
            val subText = if (entry.broken) "文件已缺失，请重新导入" else info.sizeLabel
            modelsGroup.addAlignedRow(
                title = info.displayName,
                subtitle = subText,
                subtitleSink = { tv ->
                    if (entry.broken) {
                        tv.setTextColor(WanwenTheme.dangerText)
                    } else {
                        tv.tabular()
                    }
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
            busyMessage = "正在删除…"
            rebuild()
            Thread {
                val result = manager.delete(entry)
                busy = false
                runUi {
                    busyMessage = null
                    lastReport = null
                    host.toast(if (result.ok) "已删除" else "删除失败：${result.error ?: "未知错误"}")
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
        busyMessage = if (on) "正在启用并重建索引（约需 1–2 分钟）…" else "正在停用…"
        rebuild()
        Thread {
            val result = if (on) manager.enable(entry) else manager.disable(entry)
            busy = false
            runUi {
                busyMessage = null
                host.toast(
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
        busyMessage = "正在切换到内置轻量模型…"
        rebuild()
        Thread {
            val result = manager.enable(builtin)
            busy = false
            runUi {
                busyMessage = null
                host.toast(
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
        busyMessage = "正在导入…"
        rebuild()
        val name = uriDisplayName(ctx, uri)
        Thread {
            val result = manager.importFrom(uri, name)
            busy = false
            runUi {
                busyMessage = null
                if (!result.ok) {
                    host.toast("导入失败：${result.error ?: "未知错误"}")
                    rebuild()
                } else {
                    host.toast("已导入")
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
