/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.app.Dialog
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.osfans.trime.wanwen.WanwenImeService
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.DictFileBuilder
import com.osfans.trime.wanwen.config.DictManager
import com.osfans.trime.wanwen.config.DictUpdateManager
import com.osfans.trime.wanwen.config.DictUpdateScheduler
import com.osfans.trime.wanwen.predict.LocalBigramStore
import com.osfans.trime.wanwen.stats.LocalStats
import com.osfans.trime.wanwen.stats.UserDictEdit
import com.osfans.trime.wanwen.ui2.*
import com.osfans.trime.wanwen.ui2.model.DictListModel
import com.osfans.trime.wanwen.ui2.model.DictListPage
import com.osfans.trime.wanwen.ui2.model.DictListRow
import com.osfans.trime.wanwen.ui2.model.DictSortMode

/**
 * 词库管理：在线更新 / 内置词库 / 自带扩展 / 自定义扩展（含远程订阅） / 个人学习词库。
 *
 * 内置基础词库、自带扩展与通用联想词库严格只读，支持在线静默更新；
 * 个人学习词库完全独立，不参与在线更新覆盖。
 */
class DictsScreen(
    host: AppHost,
) : WanwenScreen(host, "me/dicts", isRoot = false, title = "词库") {
    private val settings = WanwenSettings(ctx)
    private val status =
        ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
            visibility = View.GONE
        }
    private val stats = LocalStats(ctx)
    private val fallbackBigram by lazy {
        LocalBigramStore(java.io.File(ctx.filesDir, LocalBigramStore.FILE_NAME))
    }

    @Volatile
    private var busy = false

    override fun build() {
        setTopBarAction(WanwenIcon.PLUS, "导入本地词库") {
            if (!busy) host.pickFile("*/*") { uri -> beginPrepareImport(uri) }
        }
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun showStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    private fun bigramStore(): LocalBigramStore =
        WanwenImeService.activeBigramStore() ?: fallbackBigram

    private fun rebuild() {
        column.removeAllViews()
        val cfg =
            runCatching { ConfigEngine.current(ctx) }.getOrElse { error ->
                showStatus("读取配置失败：${error.message ?: "未知错误"}")
                column.addView(status, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
                return
            }

        // 1. 在线更新（覆盖内置基础词库、自带扩展、通用联想词库与自定义订阅词库，不含个人词库）
        column.addView(ctx.sectionHeader("在线更新"), fullWidth(0))
        val updateCard = HyperCardGroup(ctx)
        val autoCheckSw =
            WanwenSwitch(ctx).apply {
                isChecked = settings.dictAutoCheckUpdate
                isEnabledControl = !busy
            }
        autoCheckSw.onCheckedChange = { next ->
            settings.dictAutoCheckUpdate = next
            DictUpdateScheduler.syncSchedule(ctx)
        }
        updateCard.addAlignedRow(
            title = "自动检查更新",
            subtitle = "连接 Wi-Fi 时自动检查内置词库、通用联想与订阅词库",
            badgeIcon = WanwenIcon.CLOUD,
            badgeColor = WanwenTheme.jellyGreen,
            trailing = autoCheckSw,
        )
        val lastCheck = settings.dictLastCheckAt
        val checkSub =
            if (lastCheck > 0L) {
                "上次检查：${WanwenFormat.relativeTime(lastCheck)}，不影响个人词库"
            } else {
                "检查基础词库、自带扩展、通用联想与订阅词库，不影响个人词库"
            }
        updateCard.addAlignedRow(
            title = "立即检查更新",
            subtitle = checkSub,
            badgeIcon = WanwenIcon.REFRESH,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = { if (!busy) checkUpdatesNow() },
        )
        column.addView(updateCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 2. 内置词库（只读）
        column.addView(ctx.sectionHeader("内置词库"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val baseCard = HyperCardGroup(ctx)
        baseCard.addAlignedRow(
            title = "基础词库",
            subtitle = "内置核心词条与单字表（约 51.8 MB）",
            badgeIcon = WanwenIcon.LAYERS,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = { host.navigate("me/dicts/base") },
        )
        val hasOtaPredict = DictUpdateManager.hasOtaWordNext(ctx)
        baseCard.addAlignedRow(
            title = "通用联想词库",
            subtitle = if (hasOtaPredict) "日常词组衔接表（已在线更新，只读）" else "日常词组衔接表（随包内置，支持在线更新）",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyViolet,
            trailing =
                ctx.text(if (hasOtaPredict) "已更新" else "只读", WanwenTheme.label, WanwenTheme.inkSecondary),
        )
        column.addView(baseCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 3. 自带扩展词库（只读词条 + 配置开关）
        column.addView(ctx.sectionHeader("自带扩展词库"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val builtinCard = HyperCardGroup(ctx)
        DictFileBuilder.visibleBuiltinExtensions().forEach { part ->
            val on = cfg.isBuiltinDictOn(part.id)
            val sw = WanwenSwitch(ctx).apply {
                isChecked = on
                isEnabledControl = !busy
            }
            sw.onCheckedChange = { next ->
                if (busy) rebuild() else if (next != on) toggleBuiltin(part.id, next) else rebuild()
            }
            builtinCard.addAlignedRow(
                title = part.title,
                subtitle = "${part.description}（${part.sizeLabel}）",
                badgeIcon = builtinIcon(part.id),
                badgeColor = builtinColor(part.id),
                trailing = sw,
            )
        }
        column.addView(builtinCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 4. 自定义扩展词库（本地导入 + 远程 URL 订阅）
        column.addView(ctx.sectionHeader("自定义扩展词库"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val customs = runCatching { DictManager.customRows(ctx, cfg) }.getOrDefault(emptyList())
        val subsByName = runCatching { DictUpdateManager.listSubscriptions(ctx) }.getOrDefault(emptyList()).associateBy { it.dictName }
        val customCard = HyperCardGroup(ctx)
        customs.forEach { row ->
            val sub = subsByName[row.dictName]
            val sw = WanwenSwitch(ctx).apply {
                isChecked = row.enabled
                isEnabledControl = !busy
            }
            sw.onCheckedChange = { next ->
                if (busy) rebuild() else if (next != row.enabled) toggleCustom(row.dictName, next) else rebuild()
            }
            val delete =
                actionIconButton(ctx, WanwenIcon.TRASH, "删除 ${row.dictName}") {
                    confirmDeleteCustom(row.dictName)
                }
            val trailing =
                row().apply {
                    if (sub != null) {
                        val refresh =
                            actionIconButton(ctx, WanwenIcon.REFRESH, "更新订阅 ${row.dictName}") {
                                refreshSubscription(row.dictName)
                            }
                        addView(
                            refresh,
                            LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(4)
                            },
                        )
                    }
                    addView(sw)
                    addView(
                        delete,
                        LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginStart = dp(6)
                        },
                    )
                }
            val subText =
                when {
                    sub != null && !sub.lastError.isNullOrBlank() ->
                        "远程订阅异常（${sub.lastError}），大小 ${formatBytes(row.sizeBytes)}"
                    sub != null ->
                        "远程订阅，大小 ${formatBytes(row.sizeBytes)}"
                    else ->
                        "本地导入，大小 ${formatBytes(row.sizeBytes)}"
                }
            customCard.addAlignedRow(
                title = row.dictName,
                subtitle = subText,
                badgeIcon = if (sub != null) WanwenIcon.GLOBE else WanwenIcon.FILE_TEXT,
                badgeColor = if (sub != null) WanwenTheme.jellyBlue else WanwenTheme.jellyGreen,
                trailing = trailing,
            )
        }
        customCard.addAlignedRow(
            title = "订阅远程词库",
            subtitle = "输入公开词库链接，支持定期或手动拉取更新",
            badgeIcon = WanwenIcon.GLOBE,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = { if (!busy) openAddSubscriptionDialog() },
        )
        column.addView(customCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 5. 个人学习词库
        column.addView(ctx.sectionHeader("个人学习词库"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val learned = runCatching { stats.userDict().size }.getOrDefault(0)
        val assoc = runCatching { bigramStore().pairCount }.getOrDefault(0)
        val personalCard = HyperCardGroup(ctx)
        personalCard.addAlignedRow(
            title = "个人词库",
            subtitle = "记录主动输入的新词，仅保存在本机",
            badgeIcon = WanwenIcon.LAYERS,
            badgeColor = WanwenTheme.jellySlate,
            trailing =
                row().apply {
                    addView(
                        ctx.text("${WanwenFormat.count(learned.toLong())} 条", WanwenTheme.label, WanwenTheme.inkSecondary).apply {
                            tabular()
                        },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(4)
                        },
                    )
                    addView(
                        iconView(ctx, WanwenIcon.CHEVRON_RIGHT, WanwenTheme.D_ICON_S, WanwenTheme.inkTertiary),
                        LinearLayout.LayoutParams(dp(WanwenTheme.D_ICON_S), dp(WanwenTheme.D_ICON_S)).apply {
                            gravity = Gravity.CENTER_VERTICAL
                        },
                    )
                },
            onClick = { host.navigate("me/dicts/user") },
        )
        personalCard.addAlignedRow(
            title = "联想词库",
            subtitle = "已学习 ${WanwenFormat.count(assoc.toLong())} 条词组搭配",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyViolet,
            onClick = { host.navigate("me/dicts/assoc") },
        )
        column.addView(personalCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(status, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun builtinIcon(id: String): WanwenIcon =
        when (id) {
            "places" -> WanwenIcon.GLOBE
            "famous" -> WanwenIcon.USER
            "artists" -> WanwenIcon.STAR
            else -> WanwenIcon.STICKER
        }

    private fun builtinColor(id: String): Int =
        when (id) {
            "places" -> WanwenTheme.jellyBlue
            "famous" -> WanwenTheme.jellyViolet
            "artists" -> WanwenTheme.jellyAmber
            else -> WanwenTheme.jellyCoral
        }

    private fun beginPrepareImport(uri: android.net.Uri) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在读取并校验词库…")
        val appCtx = ctx.applicationContext
        val name = dictUriDisplayName(ctx, uri)
        Thread {
            val result = DictManager.prepareImport(appCtx, uri, name)
            runUi {
                busy = false
                val prepared = result.getOrNull()
                if (prepared == null) {
                    rebuild()
                    showStatus("导入失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                    return@runUi
                }
                rebuild()
                val warning = prepared.duplicateWarning
                if (warning != null) {
                    showStatus("")
                    WanwenDialog.show(
                        ctx,
                        "词库可能重复",
                        warning,
                        confirm = "仍要导入",
                    ) { commitPrepared(prepared) }
                } else {
                    commitPrepared(prepared)
                }
            }
        }.start()
    }

    private fun commitPrepared(prepared: DictFileBuilder.PreparedDict) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在写入词库并部署…")
        val appCtx = ctx.applicationContext
        Thread {
            val result = DictManager.commitImport(appCtx, prepared)
            runUi {
                busy = false
                rebuild()
                showStatus(if (result.isSuccess) "已导入：${prepared.dictName}" else "导入失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
            }
        }.start()
    }

    private fun toggleBuiltin(
        id: String,
        on: Boolean,
    ) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在保存并部署…")
        val appCtx = ctx.applicationContext
        Thread {
            val result = DictManager.setBuiltinEnabled(appCtx, id, on)
            runUi {
                busy = false
                rebuild()
                showStatus(if (result.isSuccess) "已生效" else "切换失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
            }
        }.start()
    }

    private fun toggleCustom(
        name: String,
        on: Boolean,
    ) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在保存并部署…")
        val appCtx = ctx.applicationContext
        Thread {
            val result = DictManager.setCustomEnabled(appCtx, name, on)
            runUi {
                busy = false
                rebuild()
                showStatus(if (result.isSuccess) "已生效" else "切换失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
            }
        }.start()
    }

    private fun confirmDeleteCustom(name: String) {
        if (busy) return
        val isSub = DictUpdateManager.findSubscription(ctx, name) != null
        val msg =
            if (isSub) {
                "将删除远程订阅词库「$name」并取消其订阅更新，其词条不再参与输入。"
            } else {
                "将删除扩展词库「$name」，其词条不再参与输入。"
            }
        WanwenDialog.show(
            ctx,
            "删除词库",
            msg,
            confirm = "删除",
            destructive = true,
        ) {
            if (busy) return@show
            busy = true
            rebuild()
            showStatus("正在删除并部署…")
            val appCtx = ctx.applicationContext
            Thread {
                val result = DictManager.deleteCustom(appCtx, name)
                if (result.isSuccess) {
                    DictUpdateManager.removeSubscription(appCtx, name)
                }
                runUi {
                    busy = false
                    rebuild()
                    showStatus(if (result.isSuccess) "已删除" else "删除失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                }
            }.start()
        }
    }

    private fun checkUpdatesNow() {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在检查词库更新…")
        val appCtx = ctx.applicationContext
        Thread {
            val summary = DictUpdateManager.checkAndApplyUpdates(appCtx, includeSubscriptions = true)
            runUi {
                busy = false
                rebuild()
                val text =
                    when {
                        summary.totalUpdated > 0 ->
                            "已更新 ${(summary.builtinUpdated + summary.subscriptionUpdated).joinToString("、")}"
                        summary.subscriptionFailed.isNotEmpty() ->
                            "部分订阅拉取失败：${summary.subscriptionFailed.entries.first().let { "${it.key}（${it.value}）" }}"
                        !summary.manifestError.isNullOrBlank() ->
                            "检查更新失败：${summary.manifestError}"
                        else -> "所有词库已是最新"
                    }
                showStatus(text)
            }
        }.start()
    }

    private fun refreshSubscription(dictName: String) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在拉取订阅词库「$dictName」…")
        val appCtx = ctx.applicationContext
        Thread {
            val result = DictUpdateManager.syncSubscription(appCtx, dictName)
            runUi {
                busy = false
                rebuild()
                val msg =
                    result.fold(
                        onSuccess = { changed -> if (changed) "已更新并部署：$dictName" else "「$dictName」已是最新" },
                        onFailure = { err -> "拉取失败：${err.message ?: "未知错误"}" },
                    )
                showStatus(msg)
            }
        }.start()
    }

    private fun openAddSubscriptionDialog() {
        if (busy) return
        var dialog: Dialog? = null
        dialog =
            WanwenSheet.show(ctx, "订阅远程词库") {
                addView(ctx.text("词库订阅地址（仅支持 .dict.yaml 或 .txt 纯词库）", WanwenTheme.caption, WanwenTheme.inkSecondary))
                val urlField =
                    WanwenTextField(ctx).apply {
                        hint = "输入 http 或 https 词库链接"
                        contentDescription = "词库订阅地址"
                    }
                addView(urlField, fullWidth(ctx.dp(WanwenTheme.S2)))

                addView(
                    ctx.text("显示名称（可选，留空自动按文件名命名）", WanwenTheme.caption, WanwenTheme.inkSecondary),
                    fullWidth(ctx.dp(WanwenTheme.S4)),
                )
                val nameField =
                    WanwenTextField(ctx).apply {
                        hint = "例如：我的专业词库"
                        contentDescription = "词库显示名称"
                    }
                addView(nameField, fullWidth(ctx.dp(WanwenTheme.S2)))

                addView(
                    row().apply {
                        gravity = Gravity.END
                        addView(
                            textButton(ctx, "取消") { dialog?.dismiss() },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ctx.dp(WanwenTheme.H_CONTROL),
                            ),
                        )
                        addView(
                            wanwenButton(ctx, "订阅并拉取", WanwenButtonStyle.PRIMARY) {
                                val rawUrl = urlField.text.toString().trim()
                                val customName = nameField.text.toString().trim().ifBlank { null }
                                val check = DictUpdateManager.validateSubscriptionUrl(rawUrl)
                                if (check.isFailure) {
                                    host.toast(check.exceptionOrNull()?.message ?: "订阅地址无效")
                                    return@wanwenButton
                                }
                                dialog?.dismiss()
                                subscribeRemoteDict(rawUrl, customName)
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ctx.dp(WanwenTheme.H_CONTROL),
                            ).apply { marginStart = dp(8) },
                        )
                    },
                    fullWidth(ctx.dp(WanwenTheme.S5)),
                )
            }
    }

    private fun subscribeRemoteDict(
        rawUrl: String,
        customName: String?,
    ) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在下载并校验订阅词库…")
        val appCtx = ctx.applicationContext
        Thread {
            val result = DictUpdateManager.subscribeAndImport(appCtx, rawUrl, customName)
            runUi {
                busy = false
                rebuild()
                val msg =
                    result.fold(
                        onSuccess = { sub -> "已订阅并导入：${sub.dictName}" },
                        onFailure = { err -> "订阅失败：${err.message ?: "未知错误"}" },
                    )
                showStatus(msg)
            }
        }.start()
    }
}

/** 只读子页：基础词库由 6 个真实内置组成文件合并而成 */
class BaseDictScreen(
    host: AppHost,
) : WanwenScreen(host, "me/dicts/base", isRoot = false, title = "基础词库") {
    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        val summary = SquircleCard(ctx)
        summary.addView(ctx.text("基础词库", WanwenTheme.section, WanwenTheme.ink))
        summary.addView(
            ctx.text(
                "由 6 个内置核心词表合并而成，作为默认输入基础，不支持停用或删除。", 
                WanwenTheme.caption,
                WanwenTheme.inkSecondary,
            ),
            fullWidth(ctx.dp(WanwenTheme.S2)),
        )
        column.addView(summary, fullWidth(0))

        column.addView(ctx.sectionHeader("组成文件"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val card = HyperCardGroup(ctx)
        val colors =
            listOf(
                WanwenTheme.jellyBlue,
                WanwenTheme.jellyGreen,
                WanwenTheme.jellyViolet,
                WanwenTheme.jellyAmber,
                WanwenTheme.jellyCoral,
                WanwenTheme.jellySlate,
            )
        DictFileBuilder.coreTables().forEachIndexed { index, table ->
            card.addAlignedRow(
                title = table.title,
                subtitle = "${table.description}（${table.sizeLabel}）",
                badgeIcon = WanwenIcon.FILE_TEXT,
                badgeColor = colors.getOrElse(index) { WanwenTheme.jellySlate },
            )
        }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        val note = SquircleCard(ctx)
        note.addView(
            ctx.text(
                "英文、拆字、五笔方案词库",
                WanwenTheme.labelStrong,
                WanwenTheme.ink,
            ),
        )
        note.addView(
            ctx.text(
                "这些方案词库由随包方案提供，只读展示，不在本页增减。",
                WanwenTheme.caption,
                WanwenTheme.inkSecondary,
            ),
            fullWidth(ctx.dp(WanwenTheme.S2)),
        )
        column.addView(note, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }
}

/**
 * 词库列表页基座：搜索框 + 排序切换 + 每页 40 条渐进加载的轻量无徽章列表。
 *
 * 列表只往一个白卡里追加轻量行，绝不一次性塞入带徽章的重型行，避免数千条时滑动卡顿。
 */
abstract class DictListScreenBase(
    host: AppHost,
    route: String,
    title: String,
    private val searchHint: String,
) : WanwenScreen(host, route, isRoot = false, title = title) {
    protected val status =
        ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
            visibility = View.GONE
        }
    protected val summaryTitle = ctx.text("", WanwenTheme.section, WanwenTheme.ink)
    protected val summarySubtitle = ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary)
    protected val allRows: List<DictListRow> get() = rowsSnapshot
    private var rowsSnapshot: List<DictListRow> = emptyList()
    protected var query: String = ""
    protected var sortMode: DictSortMode = DictSortMode.FREQUENCY
    protected var pagesLoaded: Int = 1

    @Volatile
    protected var busy: Boolean = false

    private val searchField =
        WanwenTextField(ctx).apply {
            hint = searchHint
            contentDescription = searchHint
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
                searchField.setText("")
                searchField.requestFocus()
            }
        }
    private val sortRow = row()
    private val listCard = HyperCardGroup(ctx)
    private val emptyHost = FrameLayout(ctx)
    private val footer = ctx.column()

    protected abstract fun loadAllRows(): List<DictListRow>

    protected abstract fun buildRow(row: DictListRow): View

    protected abstract fun emptyIcon(): WanwenIcon

    protected abstract fun emptyTitle(): String

    protected open fun summaryTitleText(): String = "共 ${WanwenFormat.count(allRows.size.toLong())} 条"

    protected open fun summarySubtitleText(): String = ""

    protected open fun extraFooterViews(): List<View> = emptyList()

    override fun build() {
        val summary = SquircleCard(ctx)
        summary.addView(summaryTitle)
        summary.addView(summarySubtitle, fullWidth(ctx.dp(WanwenTheme.S2)))
        column.addView(summary, fullWidth(0))

        val bar =
            FrameLayout(ctx).apply {
                addView(searchField)
                addView(
                    clearButton,
                    FrameLayout.LayoutParams(dp(44), dp(44), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                        marginEnd = dp(2)
                    },
                )
            }
        column.addView(bar, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(sortRow, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(listCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(emptyHost, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(footer, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(status, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        searchField.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty()
                    clearButton.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                    if (q != query) {
                        query = q
                        pagesLoaded = 1
                        render()
                    }
                }
            },
        )
        render()
    }

    override fun onShown() {
        reloadData()
    }

    protected fun showStatus(text: String) {
        status.text = text
        status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    protected fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    protected fun reloadData() {
        val appCtx = ctx.applicationContext
        Thread {
            val rows = runCatching { loadAllRowsWithContext(appCtx) }.getOrDefault(emptyList())
            runUi {
                rowsSnapshot = rows
                pagesLoaded = 1
                render()
            }
        }.start()
    }

    private fun loadAllRowsWithContext(@Suppress("UNUSED_PARAMETER") appCtx: Context): List<DictListRow> = loadAllRows()

    protected fun render() {
        summaryTitle.text = summaryTitleText()
        val sub = summarySubtitleText()
        summarySubtitle.text = sub
        summarySubtitle.visibility = if (sub.isBlank()) View.GONE else View.VISIBLE

        sortRow.removeAllViews()
        DictSortMode.entries.forEachIndexed { index, mode ->
            val selected = mode == sortMode
            sortRow.addView(
                chip(ctx, mode.label, selected) {
                    if (mode != sortMode) {
                        sortMode = mode
                        pagesLoaded = 1
                        render()
                    }
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    if (index > 0) marginStart = dp(8)
                },
            )
        }

        val page: DictListPage = DictListModel.page(allRows, query, sortMode, pagesLoaded)
        listCard.removeAllViews()
        emptyHost.removeAllViews()
        if (page.rows.isEmpty()) {
            listCard.visibility = View.GONE
            emptyHost.visibility = View.VISIBLE
            val label = if (query.trim().isNotEmpty()) "没有匹配的词条" else emptyTitle()
            emptyHost.addView(EmptyState(ctx, emptyIcon(), label), fullWidth(0))
        } else {
            emptyHost.visibility = View.GONE
            listCard.visibility = View.VISIBLE
            page.rows.forEach { row ->
                listCard.addView(buildRow(row), fullWidth())
            }
        }

        footer.removeAllViews()
        if (page.rows.isNotEmpty()) {
            if (page.hasMore) {
                footer.addView(
                    wanwenButton(
                        ctx,
                        "加载更多（剩余 ${page.filteredTotal - page.loadedCount} 条）",
                        WanwenButtonStyle.SECONDARY,
                    ) {
                        pagesLoaded++
                        render()
                    },
                    fullWidth(0),
                )
            } else {
                footer.addView(
                    ctx.text(
                        "已显示全部 ${page.filteredTotal} 条",
                        WanwenTheme.caption,
                        WanwenTheme.inkSecondary,
                    ).apply { gravity = Gravity.CENTER },
                    fullWidth(0),
                )
            }
        }
        if (query.trim().isNotEmpty() && page.filteredTotal == 0) {
            showStatus("")
        }
        extraFooterViews().forEachIndexed { index, view ->
            footer.addView(
                view,
                fullWidth(if (index == 0 && page.rows.isNotEmpty()) ctx.dp(WanwenTheme.GAP_TITLE) else if (index > 0) ctx.dp(8) else 0),
            )
        }
    }

    protected fun lightweightDictRow(
        title: String,
        subtitle: String,
        onEdit: (() -> Unit)? = null,
        onDelete: (() -> Unit)? = null,
    ): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(18), dp(10), dp(12), dp(10))
            addView(
                column().apply {
                    addView(
                        ctx.text(title, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                    )
                    addView(
                        ctx.text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary),
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = dp(3) },
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginEnd = dp(8)
                },
            )
            if (onEdit != null) {
                addView(
                    actionIconButton(ctx, WanwenIcon.EDIT, "编辑 $title", onEdit),
                    LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginStart = dp(2)
                    },
                )
            }
            if (onDelete != null) {
                addView(
                    actionIconButton(ctx, WanwenIcon.TRASH, "删除 $title", onDelete),
                    LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginStart = dp(2)
                    },
                )
            }
        }
}

/** 联想词库子页：个人学习联想，搜索 + 排序 + 每页 40 条渐进加载 + 单条删除/清空 */
class AssocDictScreen(
    host: AppHost,
) : DictListScreenBase(host, "me/dicts/assoc", "联想词库", "搜索前词或联想词") {
    private val fallbackBigram by lazy {
        LocalBigramStore(java.io.File(ctx.filesDir, LocalBigramStore.FILE_NAME))
    }

    private fun store(): LocalBigramStore =
        WanwenImeService.activeBigramStore() ?: fallbackBigram

    override fun loadAllRows(): List<DictListRow> =
        DictListModel.assocRows(store().allPairs())

    override fun summaryTitleText(): String = "已学习 ${WanwenFormat.count(allRows.size.toLong())} 条联想词组"

    override fun summarySubtitleText(): String = "本页仅管理个人学习联想；按频次或词条排序，每页 40 条渐进加载。"

    override fun emptyIcon(): WanwenIcon = WanwenIcon.SPARKLES

    override fun emptyTitle(): String = "还没有学到的词组搭配"

    override fun buildRow(row: DictListRow): View {
        val prev = row.prev.orEmpty()
        val next = row.next.orEmpty()
        return lightweightDictRow(
            title = row.title,
            subtitle = "频次 ×${row.count}",
            onDelete = { confirmDelete(prev, next) },
        )
    }

    override fun extraFooterViews(): List<View> =
        if (allRows.isEmpty()) {
            emptyList()
        } else {
            listOf(wanwenButton(ctx, "清空联想词库", WanwenButtonStyle.DESTRUCTIVE) { confirmClear() })
        }

    private fun confirmDelete(
        prev: String,
        next: String,
    ) {
        if (busy) return
        WanwenDialog.show(
            ctx,
            "删除联想词",
            "删除「$prev → $next」后，不再推荐这条搭配。",
            confirm = "删除",
            destructive = true,
        ) {
            if (busy) return@show
            busy = true
            showStatus("正在删除…")
            val appCtx = ctx.applicationContext
            Thread {
                val removed = runCatching {
                    val s = WanwenImeService.activeBigramStore()
                        ?: LocalBigramStore(java.io.File(appCtx.filesDir, LocalBigramStore.FILE_NAME))
                    val ok = s.remove(prev, next)
                    if (ok) s.flush()
                    ok
                }.getOrDefault(false)
                runUi {
                    busy = false
                    reloadData()
                    showStatus(if (removed) "已删除该条联想词" else "未找到该条联想词")
                }
            }.start()
        }
    }

    private fun confirmClear() {
        if (busy) return
        WanwenDialog.show(
            ctx,
            "清空联想词库",
            "将清空本机学到的全部联想词搭配，此操作不可恢复。",
            confirm = "清空",
            destructive = true,
        ) {
            if (busy) return@show
            busy = true
            showStatus("正在清空…")
            val appCtx = ctx.applicationContext
            Thread {
                val ok = runCatching {
                    val s = WanwenImeService.activeBigramStore()
                        ?: LocalBigramStore(java.io.File(appCtx.filesDir, LocalBigramStore.FILE_NAME))
                    s.clear()
                    true
                }.getOrDefault(false)
                runUi {
                    busy = false
                    reloadData()
                    showStatus(if (ok) "已清空联想词库" else "清空失败")
                }
            }.start()
        }
    }
}

/** 个人词库子页：直连真实 Rime `.userdb`（引擎未就绪时回退本地词频），支持搜索拼音/词条、编辑提权与真实删除 */
class UserDictScreen(
    host: AppHost,
) : DictListScreenBase(host, "me/dicts/user", "个人词库", "搜索词条或拼音") {
    private val stats = LocalStats(ctx)

    @Volatile
    private var backedByRimeUserDb = false

    override fun loadAllRows(): List<DictListRow> {
        val raw =
            runCatching {
                com.osfans.trime.core.Rime.nativeListUserDbEntries(RIME_USER_DICT_NAME, 5000)
            }.getOrNull()
        val rimeRows = raw?.let { DictListModel.parseUserDbTsv(it) }.orEmpty()
        if (rimeRows.isNotEmpty()) {
            backedByRimeUserDb = true
            return rimeRows
        }
        backedByRimeUserDb = false
        return DictListModel.userRows(runCatching { stats.userDict() }.getOrDefault(emptyMap()))
    }

    override fun summaryTitleText(): String = "已学习 ${WanwenFormat.count(allRows.size.toLong())} 条个人词条"

    override fun summarySubtitleText(): String =
        if (backedByRimeUserDb) {
            "直接读取真实 Rime 用户词库（.userdb），删除或提权立即生效，每页 40 条渐进加载。"
        } else {
            "引擎尚未就绪，暂展示本机统计词频；唤起一次键盘后将直连真实 Rime 用户词库。"
        }

    override fun emptyIcon(): WanwenIcon = WanwenIcon.LAYERS

    override fun emptyTitle(): String = "还没有个人词条"

    override fun buildRow(row: DictListRow): View {
        val subtitle =
            if (!row.code.isNullOrBlank()) {
                "${row.code}，频次 ×${row.count}"
            } else {
                "频次 ×${row.count}"
            }
        return lightweightDictRow(
            title = row.title,
            subtitle = subtitle,
            onEdit = { showEditDialog(row) },
            onDelete = { confirmDelete(row) },
        )
    }

    private fun showEditDialog(row: DictListRow) {
        if (busy) return
        var dialog: Dialog? = null
        dialog =
            WanwenSheet.show(ctx, "编辑词条") {
                addView(ctx.text("词条", WanwenTheme.caption, WanwenTheme.inkSecondary))
                val wordField =
                    WanwenTextField(ctx).apply {
                        hint = "词条"
                        contentDescription = "编辑词条"
                        setText(row.title)
                    }
                addView(wordField, fullWidth(ctx.dp(WanwenTheme.S2)))

                if (!row.code.isNullOrBlank()) {
                    addView(
                        ctx.text("拼音编码：${row.code}", WanwenTheme.caption, WanwenTheme.inkSecondary),
                        fullWidth(ctx.dp(WanwenTheme.S3)),
                    )
                }

                addView(
                    ctx.text(
                        if (!row.code.isNullOrBlank()) "频次（仅支持提权，调高将立即写入 Rime 用户词库）" else "频次",
                        WanwenTheme.caption,
                        WanwenTheme.inkSecondary,
                    ),
                    fullWidth(ctx.dp(WanwenTheme.S4)),
                )
                val countField =
                    WanwenTextField(ctx).apply {
                        hint = "频次"
                        contentDescription = "编辑频次"
                        number()
                        setText(row.count.toString())
                    }
                addView(countField, fullWidth(ctx.dp(WanwenTheme.S2)))

                addView(
                    row().apply {
                        gravity = Gravity.END
                        addView(
                            textButton(ctx, "取消") { dialog?.dismiss() },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ctx.dp(WanwenTheme.H_CONTROL),
                            ),
                        )
                        addView(
                            wanwenButton(ctx, "保存", WanwenButtonStyle.PRIMARY) {
                                val newWord = wordField.text.toString().trim()
                                val newCount = countField.text.toString().trim().toIntOrNull()
                                when {
                                    newWord.isEmpty() -> host.toast("词条不能为空")
                                    newWord.length > UserDictEdit.MAX_WORD_CHARS ->
                                        host.toast("词条最多 ${UserDictEdit.MAX_WORD_CHARS} 个字")
                                    newCount == null || newCount <= 0 -> host.toast("频次必须大于 0")
                                    !row.code.isNullOrBlank() && newWord == row.title && newCount < row.count ->
                                        host.toast("Rime 用户词库暂不支持直接调低频次，如需降权请删除后重学")
                                    else -> {
                                        dialog?.dismiss()
                                        saveEdit(row, newWord, newCount)
                                    }
                                }
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ctx.dp(WanwenTheme.H_CONTROL),
                            ).apply { marginStart = ctx.dp(WanwenTheme.S2) },
                        )
                    },
                    fullWidth(ctx.dp(WanwenTheme.S4)),
                )
            }
    }

    private fun saveEdit(
        row: DictListRow,
        newWord: String,
        count: Int,
    ) {
        if (busy) return
        busy = true
        showStatus("正在保存…")
        Thread {
            var rimeOk = true
            val code = row.code
            if (!code.isNullOrBlank()) {
                rimeOk =
                    runCatching {
                        if (newWord != row.title) {
                            com.osfans.trime.core.Rime.nativeDeleteUserDbEntry(RIME_USER_DICT_NAME, code, row.title)
                            com.osfans.trime.core.Rime.nativeBoostUserDbEntry(RIME_USER_DICT_NAME, code, newWord, count)
                        } else {
                            val delta = count - row.count
                            if (delta > 0) {
                                com.osfans.trime.core.Rime.nativeBoostUserDbEntry(RIME_USER_DICT_NAME, code, newWord, delta)
                            } else {
                                true
                            }
                        }
                    }.getOrDefault(false)
            }
            runCatching { stats.replaceUserWord(row.title, newWord, count) }
            runUi {
                busy = false
                reloadData()
                showStatus(if (rimeOk) "已保存词条：$newWord" else "写入 Rime 用户词库失败")
            }
        }.start()
    }

    private fun confirmDelete(row: DictListRow) {
        if (busy) return
        val word = row.title
        WanwenDialog.show(
            ctx,
            "删除词条",
            if (!row.code.isNullOrBlank()) {
                "删除「$word」（${row.code}）后，将直接从 Rime 用户词库中移除并立即生效。"
            } else {
                "删除「$word」后，将从本机个人词库中移除该词条。"
            },
            confirm = "删除",
            destructive = true,
        ) {
            if (busy) return@show
            busy = true
            showStatus("正在删除…")
            Thread {
                val rimeRemoved =
                    if (!row.code.isNullOrBlank()) {
                        runCatching {
                            com.osfans.trime.core.Rime.nativeDeleteUserDbEntry(RIME_USER_DICT_NAME, row.code, word)
                        }.getOrDefault(false)
                    } else {
                        false
                    }
                val statsRemoved = runCatching { stats.removeUserWord(word) }.getOrDefault(false)
                val removed = rimeRemoved || statsRemoved
                runUi {
                    busy = false
                    reloadData()
                    showStatus(if (removed) "已删除词条：$word" else "未找到该词条")
                }
            }.start()
        }
    }

    companion object {
        private const val RIME_USER_DICT_NAME = "rime_mint"
    }
}

private fun actionIconButton(
    context: Context,
    icon: WanwenIcon,
    description: String,
    onClick: () -> Unit,
): FrameLayout =
    FrameLayout(context).apply {
        background = pressable(context, WanwenTheme.transparent, WanwenTheme.sunken, 20f)
        isClickable = true
        isFocusable = true
        contentDescription = description
        setOnClickListener { onClick() }
        addView(
            iconView(context, icon, 17, WanwenTheme.inkTertiary),
            FrameLayout.LayoutParams(context.dp(17), context.dp(17), Gravity.CENTER),
        )
    }

private fun formatBytes(bytes: Long): String =
    when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

private fun dictUriDisplayName(
    context: Context,
    uri: android.net.Uri,
): String? {
    val cursor =
        runCatching { context.contentResolver.query(uri, null, null, null, null) }.getOrNull()
            ?: return uri.lastPathSegment
    cursor.use {
        val index = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && it.moveToFirst()) return it.getString(index)
    }
    return uri.lastPathSegment
}
