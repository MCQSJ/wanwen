/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.predict.NeuralHardwarePolicy
import com.osfans.trime.wanwen.predict.NeuralRerankPolicy
import com.osfans.trime.wanwen.predict.NeuralSelfCheck
import com.osfans.trime.wanwen.predict.WanwenCharLm
import com.osfans.trime.wanwen.ui2.*

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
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
) : WanwenScreen(host, "me/models", isRoot = false, title = "语言模型") {
    private val manager = GrammarPluginManager(ctx)
    private val settings = WanwenSettings(ctx)
    private val currentCard = SquircleCard(ctx, paddingDp = 18)
    private val neuralCard = SquircleCard(ctx, paddingDp = 18)
    private val modelsGroup = HyperCardGroup(ctx)
    private val onlineCard = HyperCardGroup(ctx)
    private var showProbeDetails = false
    private var showNeuralDetails = false
    private var busyMessage: String? = null

    @Volatile
    private var busy = false

    @Volatile
    private var checking = false

    @Volatile
    private var neuralChecking = false

    private var lastReport: GrammarSelfCheck.Report? = null
    private var lastNeuralReport: NeuralSelfCheck.Report? = null

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    override fun build() {
        setTopBarAction(WanwenIcon.PLUS, "导入语言模型") {
            if (!busy) host.pickFile("*/*") { uri -> importModel(uri) }
        }
        column.addView(ctx.sectionHeader("统计语言模型"), fullWidth(0))
        column.addView(currentCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("神经语义模型"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(neuralCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("已安装统计模型"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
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

    private fun buildModelIconBadge(
        icon: WanwenIcon,
        tintColor: Int,
        bgColor: Int,
        strokeColor: Int,
    ): View =
        FrameLayout(ctx).apply {
            background =
                GradientDrawable().apply {
                    setColor(bgColor)
                    cornerRadius = dp(11).toFloat()
                    setStroke(dp(1), strokeColor)
                }
            addView(
                ImageView(ctx).apply {
                    val drawable = hyperGlyphDrawable(ctx, icon, tintColor, filled = true) ?: iconView(ctx, icon, 20, tintColor).drawable
                    setImageDrawable(drawable)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER),
            )
        }

    private fun buildInsetControlPanel(enabled: Boolean = true): LinearLayout =
        ctx.column().apply {
            alpha = if (enabled) 1f else 0.48f
            background =
                GradientDrawable().apply {
                    setColor(WanwenTheme.canvas)
                    cornerRadius = dp(14).toFloat()
                    setStroke(dp(1), WanwenTheme.line)
                }
            setPadding(dp(14), dp(2), dp(14), dp(2))
        }

    private fun insetDivider(): View =
        View(ctx).apply {
            setBackgroundColor(WanwenTheme.line)
        }

    private fun insetDividerParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))

    private fun addInsetSwitchRow(
        panel: LinearLayout,
        title: String,
        subtitle: String,
        checked: Boolean,
        enabled: Boolean,
        onToggle: (Boolean) -> Unit,
    ) {
        val sw =
            WanwenSwitch(ctx).apply {
                isChecked = checked
                isEnabledControl = enabled
                onCheckedChange = onToggle
            }
        panel.addView(
            row().apply {
                setPadding(0, dp(11), 0, dp(11))
                addView(
                    ctx.column().apply {
                        addView(
                            ctx.text(title, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                        )
                        addView(
                            ctx.text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                            fullWidth(dp(2)),
                        )
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(12)
                    },
                )
                addView(
                    sw,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { gravity = Gravity.CENTER_VERTICAL },
                )
            },
            fullWidth(0),
        )
    }

    private fun toggleGramContext(on: Boolean) {
        if (busy) {
            rebuildCurrent()
            return
        }
        val previous = settings.gramContextEnabled
        settings.gramContextEnabled = on
        busy = true
        busyMessage = "正在应用上下文设置…"
        rebuildCurrent()
        Thread {
            val result = manager.applyContextSuggestionsSetting()
            busy = false
            runUi {
                busyMessage = null
                if (!result.ok) {
                    settings.gramContextEnabled = previous
                    host.toast(result.error ?: "切换失败")
                } else {
                    host.toast(if (on) "已开启统计上下文优化" else "已关闭统计上下文优化")
                }
                rebuild()
            }
        }.start()
    }

    private fun tintedMetaChip(
        text: String,
        fgColor: Int,
        bgColor: Int,
    ): TextView =
        ctx.text(text, WanwenTheme.caption, fgColor).apply {
            textSize = 11f
            maxLines = 1
            tabular()
            background =
                GradientDrawable().apply {
                    setColor(bgColor)
                    cornerRadius = dp(6).toFloat()
                }
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }

    private fun rebuildCurrent() {
        currentCard.removeAllViews()
        currentCard.background = shape(ctx, WanwenTheme.card, WanwenTheme.R_CARD)
        val entries = runCatching { manager.grammarEntries() }.getOrDefault(emptyList())
        val active = runCatching { manager.enabledEntry() }.getOrNull()
        val activeInfo = active?.let { runCatching { manager.describe(it) }.getOrNull() }
        val activeVer = modelVersionChipText(active)
        val activeCleanName =
            activeInfo?.displayName?.removeSuffix("（内置）")?.trim() ?: "未启用模型"
        val activeIsBuiltin = active?.source == PluginStore.SOURCE_BUILTIN
        val hasActive = active != null
        val blueBg = ColorUtils.setAlphaComponent(WanwenTheme.jellyBlue, 28)
        val blueStroke = ColorUtils.setAlphaComponent(WanwenTheme.jellyBlue, 58)

        val masterSw =
            WanwenSwitch(ctx).apply {
                isChecked = hasActive
                isEnabledControl = !busy
                onCheckedChange = { on ->
                    if (on) {
                        val fallback =
                            runCatching { manager.builtinEntry() }.getOrNull()
                                ?: entries.firstOrNull { !it.broken }
                        if (fallback != null) {
                            toggle(fallback, true)
                        } else {
                            host.toast("请先导入或下载语言模型")
                            rebuildCurrent()
                        }
                    } else if (active != null) {
                        toggle(active, false)
                    }
                }
            }

        // 顶部精装头部：蓝柱主题图标 + 标题/简介 + 主开关
        currentCard.addView(
            row().apply {
                addView(
                    buildModelIconBadge(WanwenIcon.MODEL_NETWORK, WanwenTheme.jellyBlue, blueBg, blueStroke),
                    LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(12)
                    },
                )
                addView(
                    ctx.column().apply {
                        addView(
                            ctx.text(activeCleanName, WanwenTheme.section, WanwenTheme.ink).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                        )
                        addView(
                            ctx.text(
                                busyMessage ?: if (activeInfo != null) "词级搭配与长句排序" else "开启后提升长句与同音词准确度",
                                WanwenTheme.caption,
                                if (busyMessage != null) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                            ).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                            fullWidth(dp(2)),
                        )
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(10)
                    },
                )
                addView(
                    masterSw,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { gravity = Gravity.CENTER_VERTICAL },
                )
            },
            fullWidth(0),
        )
        if (activeInfo != null) {
            currentCard.addView(
                row().apply {
                    if (activeVer.isNotBlank()) {
                        addView(
                            modelMetaChip(activeVer),
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { marginEnd = dp(6) },
                        )
                    }
                    addView(
                        modelMetaChip(activeInfo.sizeLabel),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { marginEnd = dp(6) },
                    )
                    addView(
                        tintedMetaChip(
                            if (activeIsBuiltin) "内置" else "本地",
                            WanwenTheme.jellyBlue,
                            blueBg,
                        ),
                    )
                },
                fullWidth(dp(12)),
            )
        }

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
        val avgPoetMs =
            if (report != null && report.avgPoetUs > 0L) {
                String.format(java.util.Locale.US, "%.1f", report.avgPoetUs / 1000.0)
            } else {
                null
            }
        val checkSubtitle =
            when {
                checking -> "正在检测…"
                report == null -> "验证长句排序与语法耗时"
                report.verdict == GrammarSelfCheck.Verdict.EFFECTIVE ->
                    if (avgPoetMs != null) {
                        "首位 ${report.top1Hits}/${report.total} · 语法 ${avgPoetMs} ms"
                    } else {
                        "首位 ${report.top1Hits}/${report.total}"
                    }
                report.verdict == GrammarSelfCheck.Verdict.PARTIAL ->
                    if (avgPoetMs != null) {
                        "首位 ${report.top1Hits}/${report.total} · 语法 ${avgPoetMs} ms"
                    } else {
                        "首位 ${report.top1Hits}/${report.total}"
                    }
                report.verdict == GrammarSelfCheck.Verdict.NO_MODEL ->
                    "未启用 · 仅词库命中 ${report.top1Hits}/${report.total}"
                else -> report.summary
            }
        val actionLabel =
            when {
                checking -> "检测中"
                report != null -> "重测"
                else -> "检测"
            }

        val panel = buildInsetControlPanel(enabled = hasActive)
        addInsetSwitchRow(
            panel = panel,
            title = "上下文优化",
            subtitle = "前文搭配参与排序",
            checked = settings.gramContextEnabled,
            enabled = hasActive && !busy,
        ) { on ->
            toggleGramContext(on)
        }
        panel.addView(insetDivider(), insetDividerParams())
        addInsetSwitchRow(
            panel = panel,
            title = "显示角标",
            subtitle = "候选旁显示蓝柱标记",
            checked = settings.gramModelBadges,
            enabled = hasActive && !busy,
        ) { on ->
            settings.gramModelBadges = on
        }
        panel.addView(insetDivider(), insetDividerParams())
        panel.addView(
            row().apply {
                setPadding(0, dp(11), 0, dp(11))
                addView(
                    ctx.column().apply {
                        addView(ctx.text("生效检测", WanwenTheme.rowTitle, WanwenTheme.ink))
                        addView(
                            ctx.text(checkSubtitle, WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                tabular()
                            },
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
        currentCard.addView(panel, fullWidth(dp(12)))

        if (!checking && report != null && report.total > 0) {
            currentCard.addView(
                SimpleCapsuleProgress(
                    ctx,
                    ratio = meterRatio,
                    fillColor = meterColor,
                ),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply {
                    topMargin = dp(12)
                },
            )
            if (report.cases.isNotEmpty()) {
                currentCard.addView(
                    row().apply {
                        isClickable = true
                        isFocusable = true
                        setPadding(0, dp(10), 0, dp(2))
                        setOnClickListener {
                            showProbeDetails = !showProbeDetails
                            rebuildCurrent()
                        }
                        addView(
                            ctx.text(
                                if (showProbeDetails) "收起明细" else "查看明细",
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
                        val block =
                            ctx.column().apply {
                                background =
                                    GradientDrawable().apply {
                                        setColor(WanwenTheme.canvas)
                                        cornerRadius = dp(10).toFloat()
                                    }
                                setPadding(dp(12), dp(10), dp(12), dp(10))
                                addView(
                                    row().apply {
                                        addView(
                                            ctx.text(mark, WanwenTheme.caption, markColor).apply {
                                                setPadding(0, 0, dp(6), 0)
                                            },
                                        )
                                        addView(
                                            ctx.text(item.probe.expected, WanwenTheme.caption, WanwenTheme.ink).apply {
                                                maxLines = 1
                                                ellipsize = android.text.TextUtils.TruncateAt.END
                                            },
                                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                                gravity = Gravity.CENTER_VERTICAL
                                                marginEnd = dp(8)
                                            },
                                        )
                                        addView(
                                            modelMetaChip("${item.latencyMs} ms", accent = item.hitTop1),
                                        )
                                    },
                                    fullWidth(0),
                                )
                                if (!item.hitTop1) {
                                    addView(
                                        ctx.text(
                                            "实际：${item.top1.ifEmpty { "无候选" }} · 期望：${item.probe.expected}",
                                            WanwenTheme.caption,
                                            WanwenTheme.dangerText,
                                        ).apply {
                                            maxLines = 1
                                            ellipsize = android.text.TextUtils.TruncateAt.END
                                        },
                                        fullWidth(dp(4)),
                                    )
                                } else if (item.top3.size > 1) {
                                    addView(
                                        ctx.text(
                                            "前三：${item.top3.joinToString(" / ")}",
                                            WanwenTheme.caption,
                                            WanwenTheme.inkTertiary,
                                        ).apply {
                                            maxLines = 1
                                            ellipsize = android.text.TextUtils.TruncateAt.END
                                        },
                                        fullWidth(dp(4)),
                                    )
                                }
                                if (item.perf.composeCalls > 0L) {
                                    fun metricCol(label: String, us: Long): View =
                                        ctx.text(
                                            "$label ${String.format(java.util.Locale.US, "%.1f", us / 1000.0)} ms",
                                            WanwenTheme.caption,
                                            WanwenTheme.inkSecondary,
                                        ).apply {
                                            textSize = 11f
                                            maxLines = 1
                                            tabular()
                                        }
                                    addView(
                                        row().apply {
                                            addView(
                                                metricCol("构图", item.perf.buildGraphUs),
                                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                                            )
                                            addView(
                                                metricCol("查表", item.perf.prepareUs),
                                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                                            )
                                            addView(
                                                metricCol("语法", item.perf.poetUs),
                                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                                            )
                                        },
                                        fullWidth(dp(6)),
                                    )
                                }
                            }
                        currentCard.addView(block, fullWidth(if (idx == 0) dp(6) else dp(8)))
                    }
                }
            }
        }
    }

    private fun runNeuralCheck() {
        if (busy || neuralChecking) return
        neuralChecking = true
        rebuildNeuralCard()
        val appCtx = ctx.applicationContext
        Thread {
            val report = NeuralSelfCheck.run(appCtx)
            neuralChecking = false
            runUi {
                lastNeuralReport = report
                rebuildNeuralCard()
            }
        }.start()
    }

    private fun rebuildNeuralCard() {
        neuralCard.removeAllViews()
        neuralCard.background = shape(ctx, WanwenTheme.card, WanwenTheme.R_CARD)
        val enabled = settings.neuralRerank
        val loaded = WanwenCharLm.isAvailable()
        val arm64 = NeuralSelfCheck.isArm64Device()
        val lmInfo = if (loaded) WanwenCharLm.info() else ""
        val hasSdot = lmInfo.contains("dotprod=1")
        val hasI8mm = lmInfo.contains("i8mm=1")
        val report = lastNeuralReport
        val accelChip =
            report?.hardware?.accelLabel
                ?: NeuralHardwarePolicy.accelLabel(arm64, hasSdot, loaded, hasI8mm)
        val mintStroke = ColorUtils.setAlphaComponent(WanwenTheme.accent, 64)

        val sw =
            WanwenSwitch(ctx).apply {
                isChecked = enabled
                isEnabledControl = !busy
                onCheckedChange = { on ->
                    settings.neuralRerank = on
                    if (on) {
                        WanwenCharLm.ensureLoadedAsync(ctx.applicationContext)
                        neuralCard.postDelayed({ runUi { rebuildNeuralCard() } }, 500L)
                    } else {
                        WanwenCharLm.release()
                    }
                    rebuildNeuralCard()
                }
            }

        val hasGramActive = runCatching { manager.enabledEntry() }.getOrNull() != null
        val neuralVer = "v${WanwenCharLm.MODEL_VERSION}"
        val formatAccelLabel =
            if (arm64) {
                "INT8 · $accelChip"
            } else {
                accelChip
            }

        // 顶部精装头部：薄荷星芒图标 + 标题/状态 + 主开关
        neuralCard.addView(
            row().apply {
                addView(
                    buildModelIconBadge(WanwenIcon.SPARKLES, WanwenTheme.accentText, WanwenTheme.accentSoft, mintStroke),
                    LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(12)
                    },
                )
                addView(
                    ctx.column().apply {
                        addView(
                            ctx.text(WanwenCharLm.MODEL_DISPLAY_NAME, WanwenTheme.section, WanwenTheme.ink).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                        )
                        addView(
                            ctx.text(
                                when {
                                    !enabled -> "已关闭，下方子功能暂不生效"
                                    !hasGramActive -> "统计模型已停用，保留短词消歧与续写"
                                    report != null -> "${report.hardware.recommendation.badge} · ${report.hardware.recommendation.detail}"
                                    else -> "停顿时进行语义纠偏与联想重排"
                                },
                                WanwenTheme.caption,
                                WanwenTheme.inkSecondary,
                            ).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                            fullWidth(dp(2)),
                        )
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(10)
                    },
                )
                addView(
                    sw,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { gravity = Gravity.CENTER_VERTICAL },
                )
            },
            fullWidth(0),
        )
        neuralCard.addView(
            row().apply {
                addView(
                    modelMetaChip(neuralVer),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) },
                )
                addView(
                    modelMetaChip("37.6 MB"),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) },
                )
                addView(
                    tintedMetaChip("内置", WanwenTheme.accentText, WanwenTheme.accentSoft),
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) },
                )
                addView(
                    modelMetaChip(
                        formatAccelLabel,
                        accent = enabled && (hasI8mm || hasSdot || report?.hardware?.hasI8mm == true || report?.hardware?.hasSdot == true),
                    ),
                )
            },
            fullWidth(dp(12)),
        )

        val checkSub =
            when {
                neuralChecking -> "正在检测…"
                report == null -> "验证纠偏效果与硬件耗时"
                report.error != null -> report.error
                else -> "通过 ${report.passedCount}/${report.total} · ${report.avgLatencyMs} ms · ${report.hardware.accelLabel}"
            }
        val actionLabel =
            when {
                neuralChecking -> "检测中"
                report != null -> "重测"
                else -> "检测"
            }

        val options = NeuralRerankPolicy.IDLE_DELAY_OPTIONS
        val currentDelay = NeuralRerankPolicy.clampIdleDelayMs(settings.neuralIdleDelayMs)
        val delayIdx = options.indexOf(currentDelay).coerceAtLeast(0)
        val delayChip = modelMetaChip("${currentDelay} ms", accent = enabled)

        val panel = buildInsetControlPanel(enabled = enabled)
        addInsetSwitchRow(
            panel = panel,
            title = "长句语义优化",
            subtitle = "4 字以上整句同音纠偏",
            checked = settings.neuralLongEnabled,
            enabled = enabled && !busy,
        ) { on -> settings.neuralLongEnabled = on }
        panel.addView(insetDivider(), insetDividerParams())
        addInsetSwitchRow(
            panel = panel,
            title = "上下文词消歧",
            subtitle = "全键与九键结合前文消歧",
            checked = settings.neuralContextEnabled,
            enabled = enabled && !busy,
        ) { on -> settings.neuralContextEnabled = on }
        panel.addView(insetDivider(), insetDividerParams())
        addInsetSwitchRow(
            panel = panel,
            title = "智能联想重排",
            subtitle = "空闲时续写下一词与标点",
            checked = settings.neuralPredictionEnabled,
            enabled = enabled && !busy,
        ) { on -> settings.neuralPredictionEnabled = on }
        panel.addView(insetDivider(), insetDividerParams())
        addInsetSwitchRow(
            panel = panel,
            title = "显示角标",
            subtitle = "候选旁显示绿星标记",
            checked = settings.neuralModelBadges,
            enabled = enabled && !busy,
        ) { on -> settings.neuralModelBadges = on }
        panel.addView(insetDivider(), insetDividerParams())
        panel.addView(
            ctx.column().apply {
                setPadding(0, dp(11), 0, dp(12))
                addView(
                    row().apply {
                        addView(
                            ctx.column().apply {
                                addView(ctx.text("触发停顿", WanwenTheme.rowTitle, WanwenTheme.ink))
                                addView(
                                    ctx.text("停止输入后等待计算时间", WanwenTheme.caption, WanwenTheme.inkSecondary),
                                    fullWidth(dp(2)),
                                )
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(10)
                            },
                        )
                        addView(
                            delayChip,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { gravity = Gravity.CENTER_VERTICAL },
                        )
                    },
                    fullWidth(0),
                )
                addView(
                    Segmented(ctx).apply {
                        setItems(
                            items = options.map { "${it}ms" },
                            selected = delayIdx,
                        ) { idx ->
                            val picked = options.getOrElse(idx) { NeuralRerankPolicy.DEFAULT_IDLE_DELAY_MS }
                            settings.neuralIdleDelayMs = picked
                            delayChip.text = "${picked} ms"
                        }
                        isEnabled = enabled && !busy
                    },
                    fullWidth(dp(10)),
                )
            },
            fullWidth(0),
        )
        panel.addView(insetDivider(), insetDividerParams())
        panel.addView(
            row().apply {
                setPadding(0, dp(11), 0, dp(11))
                addView(
                    ctx.column().apply {
                        addView(ctx.text("生效检测", WanwenTheme.rowTitle, WanwenTheme.ink))
                        addView(
                            ctx.text(checkSub, WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                tabular()
                            },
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
                        alpha = if (!neuralChecking && !busy) 1f else 0.45f
                        isClickable = !neuralChecking && !busy
                        isFocusable = !neuralChecking && !busy
                        if (!neuralChecking && !busy) setOnClickListener { runNeuralCheck() }
                    },
                )
            },
            fullWidth(0),
        )
        neuralCard.addView(panel, fullWidth(dp(12)))

        if (!neuralChecking && report != null && report.total > 0) {
            val meterColor =
                when {
                    report.hardware.recommendation == NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF -> WanwenTheme.jellyCoral
                    report.passedCount == report.total -> WanwenTheme.accent
                    else -> WanwenTheme.jellyAmber
                }
            neuralCard.addView(
                SimpleCapsuleProgress(
                    ctx,
                    ratio = report.passedCount.toFloat() / report.total.toFloat(),
                    fillColor = meterColor,
                ),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply {
                    topMargin = dp(12)
                },
            )
            neuralCard.addView(
                row().apply {
                    isClickable = true
                    isFocusable = true
                    setPadding(0, dp(10), 0, dp(2))
                    setOnClickListener {
                        showNeuralDetails = !showNeuralDetails
                        rebuildNeuralCard()
                    }
                    addView(
                        ctx.text(
                            if (showNeuralDetails) "收起明细" else "查看明细",
                            WanwenTheme.caption,
                            WanwenTheme.accentText,
                        ),
                    )
                },
                fullWidth(0),
            )
            if (showNeuralDetails) {
                report.cases.forEachIndexed { idx, item ->
                    val mark = if (item.passed) "✓" else "×"
                    val markColor = if (item.passed) WanwenTheme.accentText else WanwenTheme.dangerText
                    val marginStr =
                        if (item.margin.isNaN()) "超时" else String.format(java.util.Locale.US, "%+.2f", item.margin)
                    val block =
                        ctx.column().apply {
                            background =
                                GradientDrawable().apply {
                                    setColor(WanwenTheme.canvas)
                                    cornerRadius = dp(10).toFloat()
                                }
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            addView(
                                row().apply {
                                    addView(
                                        ctx.text(mark, WanwenTheme.caption, markColor).apply {
                                            setPadding(0, 0, dp(6), 0)
                                        },
                                    )
                                    addView(
                                        ctx.text(item.probe.prefix + item.probe.preferred, WanwenTheme.caption, WanwenTheme.ink).apply {
                                            maxLines = 1
                                            ellipsize = android.text.TextUtils.TruncateAt.END
                                        },
                                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                            gravity = Gravity.CENTER_VERTICAL
                                            marginEnd = dp(8)
                                        },
                                    )
                                    addView(modelMetaChip("${item.latencyMs} ms", accent = item.passed))
                                },
                                fullWidth(0),
                            )
                            addView(
                                ctx.text(
                                    "分差 $marginStr · 对比：${item.probe.rival}",
                                    WanwenTheme.caption,
                                    WanwenTheme.inkTertiary,
                                ).apply {
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                    tabular()
                                },
                                fullWidth(dp(4)),
                            )
                        }
                    neuralCard.addView(block, fullWidth(if (idx == 0) dp(6) else dp(8)))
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
        rebuildNeuralCard()
        val entries = runCatching { manager.grammarEntries() }.getOrDefault(emptyList())
        val builtin = runCatching { manager.builtinEntry() }.getOrNull()
        if (builtin != null && !builtin.enabled) {
            onlineCard.addActionRow(
                title = "恢复内置模型",
                subtitle = "切回内置统计语言模型",
                actionLabel = "恢复",
                enabled = !busy,
            ) { switchToBuiltin() }
        }
        onlineCard.addNavRow(
            title = "在线获取模型",
            subtitle = "浏览与下载统计语言模型（.gram）",
            onClick = { host.navigate("me/models/store") },
        )
        if (entries.isEmpty()) {
            modelsGroup.addEmptyRow(
                icon = WanwenIcon.MODEL_NETWORK,
                title = "暂无可用语言模型",
                subtitle = "点击右上角 + 导入本地模型文件",
            )
            refreshHeader()
            return
        }
        if (entries.size == 1 && entries[0].source == PluginStore.SOURCE_BUILTIN && entries[0].enabled && !entries[0].broken) {
            modelsGroup.addEmptyRow(
                icon = WanwenIcon.MODEL_NETWORK,
                title = "当前仅内置统计模型",
                subtitle = "点击右上角 + 可导入本地 .gram 切换",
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
            val cleanName = info.displayName.removeSuffix("（内置）").trim()
            val verLabel = modelVersionChipText(entry)
            val itemContent =
                row().apply {
                    addView(
                        ctx.column().apply {
                            addView(
                                ctx.text(cleanName, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                },
                            )
                            if (entry.broken) {
                                addView(
                                    ctx.text("文件缺失", WanwenTheme.caption, WanwenTheme.dangerText),
                                    fullWidth(dp(4)),
                                )
                            } else {
                                addView(
                                    row().apply {
                                        if (verLabel.isNotBlank()) {
                                            addView(
                                                modelMetaChip(verLabel),
                                                LinearLayout.LayoutParams(
                                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                                ).apply { marginEnd = dp(6) },
                                            )
                                        }
                                        addView(
                                            modelMetaChip(info.sizeLabel),
                                            LinearLayout.LayoutParams(
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                            ).apply { marginEnd = dp(6) },
                                        )
                                        addView(
                                            modelMetaChip(if (isBuiltin) "内置" else "本地", accent = entry.enabled),
                                        )
                                    },
                                    fullWidth(dp(6)),
                                )
                            }
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(10)
                        },
                    )
                    addView(
                        trailing,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { gravity = Gravity.CENTER_VERTICAL },
                    )
                }
            modelsGroup.addBlock(itemContent, topMargin = WanwenTheme.S2)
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
        busyMessage = if (on) "正在切换语言模型并重载引擎…" else "正在停用…"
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

    private fun modelMetaChip(
        text: String,
        accent: Boolean = false,
    ): TextView =
        ctx.text(
            text,
            WanwenTheme.caption,
            if (accent) WanwenTheme.accentText else WanwenTheme.inkSecondary,
        ).apply {
            textSize = 11f
            maxLines = 1
            tabular()
            background =
                GradientDrawable().apply {
                    setColor(if (accent) WanwenTheme.accentSoft else WanwenTheme.canvas)
                    cornerRadius = dp(6).toFloat()
                }
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }

    private fun modelVersionLabel(entry: PluginEntry?): String {
        if (entry == null) return ""
        val clean = entry.version.trim()
        if (clean.isNotEmpty()) return if (clean.startsWith("v", true)) clean else "v$clean"
        if (entry.source == PluginStore.SOURCE_BUILTIN) {
            val bundledVer =
                runCatching {
                    com.osfans.trime.wanwen.config.DictUpdateManager.bundledVersions(ctx).modelVersion
                }.getOrDefault("")
            if (bundledVer.isNotBlank()) return "v$bundledVer"
        }
        return ""
    }

    /** 统一模型版本标签：`YYYY.MM.DD.N · xxxx`（机器排序版本与 4 位 SHA-256 指纹分离展示） */
    private fun modelVersionChipText(entry: PluginEntry?): String {
        if (entry == null) return ""
        val rawVer = modelVersionLabel(entry)
        val formatted = com.osfans.trime.wanwen.config.AssetVersionLogic.formatVersionWithHash(rawVer, entry.sha256)
        return when {
            rawVer.isBlank() && formatted.isNotBlank() -> "指纹 $formatted"
            else -> formatted
        }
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

/** 语法模型市场（路由 `me/models/store`）：拉取 `models-manifest.json`，支持进度下载、SHA-256 校验与一键启用 */
class ModelStoreScreen(
    host: AppHost,
) : WanwenScreen(host, "me/models/store", isRoot = false, title = "模型市场") {
    private val settings = host.settings
    private val manager = GrammarPluginManager(ctx)

    private var items: List<com.osfans.trime.wanwen.config.ModelUpdateItem> = emptyList()
    private var loading = false
    private var loadError: String? = null
    private var busyId: String? = null
    private var busyLabel: String = ""
    private var downloadPct: Int = -1
    private var noticeText: String = ""
    private var noticeIsError: Boolean = false
    private var progressBar: SimpleCapsuleProgress? = null
    private var progressPctText: TextView? = null

    override fun build() {
        setTopBarAction(WanwenIcon.REFRESH, "刷新模型市场") {
            if (!loading && busyId == null) loadCatalog()
        }
        rebuild()
        if (settings.onlineFeaturesEnabled) {
            loadCatalog()
        }
    }

    override fun onShown() {
        rebuild()
        if (settings.onlineFeaturesEnabled && items.isEmpty() && !loading && loadError == null) {
            loadCatalog()
        }
    }

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    private fun updateDownloadProgress(pct: Int) {
        downloadPct = pct
        progressBar?.let {
            it.ratio = (pct / 100f).coerceIn(0f, 1f)
            it.invalidate()
        }
        progressPctText?.text = "${pct}%"
    }

    private fun loadCatalog() {
        if (!settings.onlineFeaturesEnabled) {
            rebuild()
            return
        }
        loading = true
        loadError = null
        noticeText = ""
        noticeIsError = false
        rebuild()
        val appCtx = ctx.applicationContext
        Thread({
            val res = com.osfans.trime.wanwen.config.ModelUpdateManager.checkLatest(appCtx)
            runUi {
                loading = false
                res.fold(
                    onSuccess = { list ->
                        items = list
                        loadError = null
                        settings.modelLastCheckAt = System.currentTimeMillis()
                        val installedShas = com.osfans.trime.wanwen.config.ModelUpdateManager.installedModelSha256s(appCtx)
                        val installedVers = com.osfans.trime.wanwen.config.ModelUpdateManager.installedModelVersions(appCtx)
                        val curCode = com.osfans.trime.wanwen.config.AppUpdateManager.currentVersionCode(appCtx)
                        settings.lastFoundModelUpdateCount =
                            list.count {
                                com.osfans.trime.wanwen.config.ModelUpdateLogic.isUpdateAvailable(
                                    it,
                                    installedShas,
                                    installedVers,
                                    curCode,
                                )
                            }
                    },
                    onFailure = { err ->
                        loadError = err.message ?: "请检查网络或切换下载线路"
                    },
                )
                rebuild()
            }
        }, "wanwen-model-store-fetch").apply { isDaemon = true }.start()
    }

    private fun rebuild() {
        column.removeAllViews()
        progressBar = null
        progressPctText = null

        if (!settings.onlineFeaturesEnabled) {
            val offlineCard = HyperCardGroup(ctx)
            offlineCard.addNavRow(
                title = "当前处于离线模式",
                subtitle = "开启联网功能后即可浏览并下载语法模型",
                badgeIcon = WanwenIcon.CLOUD_OFF,
                badgeColor = WanwenTheme.jellySlate,
                status = "去开启",
                statusAccent = true,
                statusPill = false,
                onClick = { host.navigate("me/updates") },
            )
            column.addView(offlineCard, fullWidth(0))
            return
        }

        // 加载中 / 下载进度 / 失败 / 操作提示
        var hasTopCard = false
        when {
            busyId != null && downloadPct >= 0 -> {
                val bar = SimpleCapsuleProgress(ctx, ratio = (downloadPct / 100f).coerceIn(0f, 1f))
                val pctTv = ctx.text("${downloadPct}%", WanwenTheme.caption, WanwenTheme.accentText).apply { tabular() }
                progressBar = bar
                progressPctText = pctTv
                val dlCard = SquircleCard(ctx, paddingDp = 16)
                dlCard.addView(
                    row().apply {
                        addView(
                            ctx.text(busyLabel, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = dp(8)
                            },
                        )
                        addView(pctTv)
                    },
                    fullWidth(0),
                )
                dlCard.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply { topMargin = dp(10) })
                column.addView(dlCard, fullWidth(0))
                hasTopCard = true
            }
            loading -> {
                val loadingCard = SquircleCard(ctx, paddingDp = 16)
                loadingCard.addView(
                    row().apply {
                        addView(
                            ctx.jellyBadge(WanwenIcon.CLOUD, WanwenTheme.jellyBlue, sizeDp = 36, iconDp = 18),
                            LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(12)
                            },
                        )
                        addView(
                            ctx.column().apply {
                                addView(ctx.text("正在加载模型", WanwenTheme.rowTitle, WanwenTheme.ink))
                                addView(ctx.text("正在连接资源库", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(dp(2)))
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                            },
                        )
                    },
                    fullWidth(0),
                )
                column.addView(loadingCard, fullWidth(0))
                hasTopCard = true
            }
            loadError != null && items.isEmpty() -> {
                val errCard = SquircleCard(ctx, paddingDp = 16)
                errCard.addView(
                    row().apply {
                        addView(
                            ctx.jellyBadge(WanwenIcon.ALERT, WanwenTheme.jellyCoral, sizeDp = 36, iconDp = 18),
                            LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(12)
                            },
                        )
                        addView(
                            ctx.column().apply {
                                addView(ctx.text("无法连接市场", WanwenTheme.rowTitle, WanwenTheme.ink))
                                addView(
                                    ctx.text("请检查网络或切换下载线路", WanwenTheme.caption, WanwenTheme.inkSecondary),
                                    fullWidth(dp(2)),
                                )
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                            },
                        )
                    },
                    fullWidth(0),
                )
                errCard.addView(
                    row().apply {
                        gravity = Gravity.END
                        addView(
                            ActionPillView(ctx, "下载线路", primary = false).apply {
                                setOnClickListener { host.navigate("me/updates") }
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { marginEnd = dp(8) },
                        )
                        addView(
                            ActionPillView(ctx, "重试", primary = true).apply {
                                setOnClickListener { loadCatalog() }
                            },
                        )
                    },
                    fullWidth(dp(12)),
                )
                column.addView(errCard, fullWidth(0))
                return
            }
            noticeText.isNotEmpty() -> {
                val tipCard = SquircleCard(ctx, paddingDp = 14)
                tipCard.addView(
                    ctx.text(
                        noticeText,
                        WanwenTheme.caption,
                        if (noticeIsError) WanwenTheme.dangerText else WanwenTheme.accentText,
                    ),
                    fullWidth(0),
                )
                column.addView(tipCard, fullWidth(0))
                hasTopCard = true
            }
        }

        if (items.isEmpty()) {
            if (!loading) {
                val emptyCard = HyperCardGroup(ctx)
                emptyCard.addEmptyRow(
                    icon = WanwenIcon.MODEL_NETWORK,
                    title = "暂无在线语法模型",
                    subtitle = "当前仓库暂无可下载模型",
                )
                emptyCard.addActionRow(
                    title = "重新加载",
                    subtitle = "重新获取模型清单",
                    actionLabel = "刷新",
                    enabled = !loading && busyId == null,
                ) { loadCatalog() }
                column.addView(emptyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
            }
            return
        }

        val entries = runCatching { manager.grammarEntries() }.getOrDefault(emptyList())
        val activeEntry = entries.firstOrNull { it.enabled && !it.broken }
        val installedShas = com.osfans.trime.wanwen.config.ModelUpdateManager.installedModelSha256s(ctx)
        val installedVers = com.osfans.trime.wanwen.config.ModelUpdateManager.installedModelVersions(ctx)
        val curCode = com.osfans.trime.wanwen.config.AppUpdateManager.currentVersionCode(ctx)

        items.forEachIndexed { idx, item ->
            val matchEntry =
                entries.firstOrNull {
                    it.sha256.equals(item.sha256, ignoreCase = true) ||
                        it.file.substringAfterLast('/').removeSuffix(".gram").equals(item.language, ignoreCase = true)
                }
            val isExactInstalled = item.sha256.lowercase() in installedShas.map { it.lowercase() }.toSet()
            val isActive = activeEntry != null && (activeEntry.sha256.equals(item.sha256, ignoreCase = true) || (isExactInstalled && matchEntry?.id == activeEntry.id))
            val canUpdate =
                com.osfans.trime.wanwen.config.ModelUpdateLogic.isUpdateAvailable(
                    item,
                    installedShas,
                    installedVers,
                    curCode,
                )
            val appTooOld = curCode < item.minAppVersionCode
            val isBusy = busyId == item.id

            val card = SquircleCard(ctx, paddingDp = 16)
            card.addView(
                row().apply {
                    addView(
                        ctx.column().apply {
                            addView(
                                ctx.text(item.name, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                },
                            )
                            val chips =
                                listOfNotNull(
                                    item.category.takeIf { it.isNotBlank() }?.let { it to true },
                                    com.osfans.trime.wanwen.config.AssetVersionLogic
                                        .formatVersionWithHash(item.version, item.sha256)
                                        .takeIf { it.isNotBlank() }
                                        ?.let { it to false },
                                    item.sizeBytes.takeIf { it > 0L }?.let { formatModelBytes(it) to false },
                                )
                            if (chips.isNotEmpty()) {
                                addView(
                                    row().apply {
                                        chips.forEachIndexed { ci, (label, isAcc) ->
                                            addView(
                                                storeMetaChip(label, accent = isAcc),
                                                LinearLayout.LayoutParams(
                                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                                ).apply { if (ci < chips.lastIndex) marginEnd = dp(6) },
                                            )
                                        }
                                    },
                                    fullWidth(dp(6)),
                                )
                            }
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(10)
                        },
                    )
                    val label =
                        when {
                            isBusy -> "处理中"
                            appTooOld -> "需升级"
                            isActive -> "生效中"
                            isExactInstalled && matchEntry != null -> "启用"
                            matchEntry != null && canUpdate -> "更新"
                            matchEntry != null -> "已安装"
                            else -> "下载"
                        }
                    val actionable =
                        busyId == null && !appTooOld && !isActive &&
                            (isExactInstalled && matchEntry != null || !isExactInstalled && (matchEntry == null || canUpdate))
                    val primary = !isActive && !appTooOld && (matchEntry == null || canUpdate || isExactInstalled)
                    addView(
                        ActionPillView(ctx, label, primary = primary).apply {
                            alpha = if (actionable) 1f else 0.45f
                            isClickable = actionable
                            isFocusable = actionable
                            if (actionable) {
                                setOnClickListener {
                                    if (isExactInstalled && matchEntry != null) {
                                        activateExisting(item, matchEntry)
                                    } else {
                                        downloadModel(item)
                                    }
                                }
                            }
                        },
                    )
                },
                fullWidth(0),
            )
            val desc = item.description.ifBlank { item.changelog }
            if (desc.isNotBlank()) {
                card.addView(
                    ctx.text(desc, WanwenTheme.caption, WanwenTheme.inkSecondary),
                    fullWidth(dp(8)),
                )
            }
            if (matchEntry != null && matchEntry.source != PluginStore.SOURCE_BUILTIN && !isActive) {
                card.addView(
                    row().apply {
                        addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                        addView(
                            ctx.assetFooterChip(
                                label = "删除",
                                icon = WanwenIcon.TRASH,
                                fgColor = WanwenTheme.dangerText,
                                bgColor = WanwenTheme.dangerSoft,
                                enabled = busyId == null,
                            ) { deleteCustomModel(matchEntry) },
                        )
                    },
                    fullWidth(dp(10)),
                )
            }
            column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        }
    }

    private fun storeMetaChip(
        text: String,
        accent: Boolean = false,
    ): TextView =
        ctx.text(
            text,
            WanwenTheme.caption,
            if (accent) WanwenTheme.accentText else WanwenTheme.inkSecondary,
        ).apply {
            textSize = 11f
            maxLines = 1
            tabular()
            background =
                GradientDrawable().apply {
                    setColor(if (accent) WanwenTheme.accentSoft else WanwenTheme.canvas)
                    cornerRadius = dp(6).toFloat()
                }
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }

    private fun activateExisting(
        item: com.osfans.trime.wanwen.config.ModelUpdateItem,
        entry: PluginEntry,
    ) {
        if (busyId != null) return
        busyId = item.id
        busyLabel = "正在启用 ${item.name}"
        downloadPct = -1
        noticeText = ""
        noticeIsError = false
        rebuild()
        Thread({
            val res = manager.enable(entry)
            runUi {
                busyId = null
                busyLabel = ""
                noticeText = if (res.ok) "已启用：${item.name}" else "启用失败：${res.error ?: "未知错误"}"
                noticeIsError = !res.ok
                host.toast(noticeText)
                rebuild()
            }
        }, "wanwen-model-store-enable").apply { isDaemon = true }.start()
    }

    private fun downloadModel(item: com.osfans.trime.wanwen.config.ModelUpdateItem) {
        if (busyId != null) return
        busyId = item.id
        busyLabel = "正在下载 ${item.name}"
        downloadPct = 0
        noticeText = ""
        noticeIsError = false
        rebuild()
        val appCtx = ctx.applicationContext
        Thread({
            val res =
                com.osfans.trime.wanwen.config.ModelUpdateManager.downloadAndInstall(appCtx, item) { done, total ->
                    if (total > 0L) {
                        val pct = ((done * 100L) / total).coerceIn(0L, 100L).toInt()
                        runUi { updateDownloadProgress(pct) }
                    }
                }
            runUi {
                busyId = null
                busyLabel = ""
                downloadPct = -1
                res.fold(
                    onSuccess = { name ->
                        noticeText = "已下载并启用：${name}"
                        noticeIsError = false
                        host.toast("模型已启用")
                    },
                    onFailure = { err ->
                        noticeText = "下载失败：${err.message ?: "请检查网络或重试"}"
                        noticeIsError = true
                        host.toast(noticeText)
                    },
                )
                rebuild()
            }
        }, "wanwen-model-store-download").apply { isDaemon = true }.start()
    }

    private fun deleteCustomModel(entry: PluginEntry) {
        if (busyId != null) return
        val name = manager.describe(entry).displayName
        WanwenDialog.show(ctx, "删除 $name", "删除后不再参与输入。", confirm = "删除", destructive = true) {
            if (busyId != null) return@show
            busyId = entry.id
            busyLabel = "正在删除 ${name}"
            downloadPct = -1
            noticeText = ""
            rebuild()
            Thread({
                val res = manager.delete(entry)
                runUi {
                    busyId = null
                    busyLabel = ""
                    noticeText = if (res.ok) "已删除：${name}" else "删除失败：${res.error ?: "未知错误"}"
                    noticeIsError = !res.ok
                    rebuild()
                }
            }, "wanwen-model-store-delete").apply { isDaemon = true }.start()
        }
    }

    private fun formatModelBytes(bytes: Long): String =
        when {
            bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
}
