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
    private val statusCard = HyperCardGroup(ctx)
    private val statusBlock = statusCard.addStatusBlock("")
    private val stats = LocalStats(ctx)
    private val fallbackBigram by lazy {
        LocalBigramStore(java.io.File(ctx.filesDir, LocalBigramStore.FILE_NAME))
    }

    @Volatile
    private var busy = false

    override fun build() {
        setTopBarAction(WanwenIcon.PLUS, "添加词库") {
            if (!busy) openAddMenuSheet()
        }
        rebuild()
    }

    private fun openAddMenuSheet() {
        var sheet: Dialog? = null
        sheet =
            WanwenSheet.show(ctx, "添加词库") {
                val optionsCard = HyperCardGroup(ctx)
                optionsCard.addAlignedRow(
                    title = "本地导入词库",
                    subtitle = "选择本机 .dict.yaml 或 .txt 词库文件",
                    badgeIcon = WanwenIcon.FILE_TEXT,
                    badgeColor = WanwenTheme.jellyGreen,
                    onClick = {
                        sheet?.dismiss()
                        host.pickFile("*/*") { uri -> beginPrepareImport(uri) }
                    },
                )
                optionsCard.addAlignedRow(
                    title = "在线订阅词库",
                    subtitle = "输入公开词库链接，支持手动或定期拉取更新",
                    badgeIcon = WanwenIcon.GLOBE,
                    badgeColor = WanwenTheme.jellyBlue,
                    onClick = {
                        sheet?.dismiss()
                        openAddSubscriptionDialog()
                    },
                )
                optionsCard.addAlignedRow(
                    title = "扩展词库市场",
                    subtitle = "浏览并一键安装官方维护的专题词库",
                    badgeIcon = WanwenIcon.DOWNLOAD,
                    badgeColor = WanwenTheme.jellyViolet,
                    onClick = {
                        sheet?.dismiss()
                        host.navigate("me/dicts/store")
                    },
                )
                addView(optionsCard, fullWidth(0))
            }
    }

    override fun onShown() = rebuild()

    private fun showStatus(text: String) {
        statusBlock.setStatus(text)
        statusCard.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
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
                (statusCard.parent as? ViewGroup)?.removeView(statusCard)
                column.addView(statusCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
                return
            }

        // 1. 顶部入口卡：更新与市场
        val updateCard = HyperCardGroup(ctx)
        val lastCheck = settings.dictLastCheckAt
        val checkSub =
            when {
                !settings.onlineFeaturesEnabled -> "未开启联网功能"
                lastCheck > 0L -> "上次检查：${WanwenFormat.relativeTime(lastCheck)}"
                else -> "检查内置与已装词库"
            }
        updateCard.addNavRow(
            title = "词库更新",
            subtitle = checkSub,
            badgeIcon = if (settings.onlineFeaturesEnabled) WanwenIcon.CLOUD else WanwenIcon.CLOUD_OFF,
            badgeColor = if (settings.onlineFeaturesEnabled) WanwenTheme.jellyGreen else WanwenTheme.jellySlate,
            status = if (settings.onlineFeaturesEnabled) "去检查" else "未开启",
            statusAccent = settings.onlineFeaturesEnabled,
            statusPill = false,
            onClick = { host.navigate("me/updates") },
        )
        updateCard.addNavRow(
            title = "词库市场",
            subtitle = "按需安装专题词库",
            badgeIcon = WanwenIcon.DOWNLOAD,
            badgeColor = WanwenTheme.jellyBlue,
            status = "去浏览",
            statusAccent = false,
            statusPill = false,
            onClick = { host.navigate("me/dicts/store") },
        )
        column.addView(updateCard, fullWidth(0))

        // 2. 系统词库（版本日期上提至分组标题右侧，卡片底行 0px 严格左对齐纯文字）
        val baseVer = DictUpdateManager.effectiveBaseVersion(ctx)
        val wordNextVer = DictUpdateManager.effectiveWordNextVersion(ctx)
        val wordNextSize = wordNextSizeBytes(ctx)
        column.addView(
            sectionHeaderWithMeta(ctx, "系统词库", baseVer.version.ifBlank { null }),
            fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)),
        )
        val sysRow =
            ctx.bentoPairRow(
                left =
                    dictMetricTile(
                        ctx = ctx,
                        title = "基础词库",
                        value = "16.9 MB",
                        subtitle = if (baseVer.isOta) "核心词表 · 已更新" else "核心词表",
                        icon = WanwenIcon.LAYERS,
                        color = WanwenTheme.jellyBlue,
                        onClick = { host.navigate("me/dicts/base") },
                    ),
                right =
                    dictMetricTile(
                        ctx = ctx,
                        title = "通用联想",
                        value = if (wordNextSize > 0L) formatBytes(wordNextSize) else "—",
                        subtitle = if (wordNextVer.isOta) "词组联想 · 已更新" else "词组联想",
                        icon = WanwenIcon.SPARKLES,
                        color = WanwenTheme.jellyViolet,
                        onClick = { host.navigate("me/dicts/common-assoc") },
                    ),
            )
        column.addView(sysRow, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 3. 个人数据（统一口径：条数）
        column.addView(ctx.sectionHeader("个人数据"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val learned = runCatching { stats.userDict().size }.getOrDefault(0)
        val assoc = runCatching { bigramStore().pairCount }.getOrDefault(0)
        val personalRow =
            ctx.bentoPairRow(
                left =
                    dictMetricTile(
                        ctx = ctx,
                        title = "个人词库",
                        value = "${WanwenFormat.count(learned.toLong())} 条",
                        subtitle = "已学新词",
                        icon = WanwenIcon.EDIT,
                        color = WanwenTheme.jellySlate,
                        onClick = { host.navigate("me/dicts/user") },
                    ),
                right =
                    dictMetricTile(
                        ctx = ctx,
                        title = "联想记录",
                        value = "${WanwenFormat.count(assoc.toLong())} 条",
                        subtitle = "已学搭配",
                        icon = WanwenIcon.TREND,
                        color = WanwenTheme.jellyAmber,
                        onClick = { host.navigate("me/dicts/assoc") },
                    ),
            )
        column.addView(personalRow, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 4. 自带专题（版本日期上提至分组标题右侧，底行去掉灰胶囊保持严格左对齐）
        val builtins = DictFileBuilder.visibleBuiltinExtensions()
        val topicHeaderVer =
            builtins.firstOrNull()?.let { DictUpdateManager.effectiveDictVersion(ctx, it.id).version }
                ?.takeIf { it.isNotBlank() }
                ?: DictUpdateManager.bundledVersions(ctx).dictsVersion.ifBlank { null }
        column.addView(
            sectionHeaderWithMeta(ctx, "自带专题", topicHeaderVer),
            fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)),
        )
        builtins.chunked(2).forEach { pair ->
            val tiles =
                pair.map { part ->
                    val on = cfg.isBuiltinDictOn(part.id)
                    val ver = DictUpdateManager.effectiveDictVersion(ctx, part.id)
                    SquircleCard(ctx, paddingDp = 14).apply {
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { host.navigate("me/dicts/topic/${part.id}") }
                        val sw =
                            WanwenSwitch(ctx).apply {
                                isChecked = on
                                isEnabledControl = !busy
                                onCheckedChange = { next ->
                                    if (busy) rebuild() else if (next != on) toggleBuiltin(part.id, next) else rebuild()
                                }
                            }
                        addView(
                            row().apply {
                                addView(
                                    ctx.jellyBadge(builtinIcon(part.id), builtinColor(part.id), sizeDp = 28, iconDp = 16),
                                    LinearLayout.LayoutParams(dp(28), dp(28)).apply { gravity = Gravity.CENTER_VERTICAL },
                                )
                                addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                                addView(sw)
                            },
                            fullWidth(0),
                        )
                        addView(
                            ctx.text(part.title, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                            fullWidth(dp(10)),
                        )
                        addView(
                            ctx.text(
                                if (ver.isOta) "${part.sizeLabel} · 已更新" else part.sizeLabel,
                                WanwenTheme.caption,
                                if (ver.isOta) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                            ).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                tabular()
                            },
                            fullWidth(dp(2)),
                        )
                    }
                }
            val rightView: View = tiles.getOrNull(1) ?: View(ctx)
            column.addView(
                ctx.bentoPairRow(tiles[0], rightView),
                fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)),
            )
        }

        // 5. 扩展词库（合并市场安装 / 远程订阅 / 本地导入，统一标签样式）
        column.addView(ctx.sectionHeader("扩展词库"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val customs = runCatching { DictManager.customRows(ctx, cfg) }.getOrDefault(emptyList())
        val subsByName = runCatching { DictUpdateManager.listSubscriptions(ctx) }.getOrDefault(emptyList()).associateBy { it.dictName }
        val storeByName = runCatching { com.osfans.trime.wanwen.config.DictStoreManager.installedItems(ctx) }.getOrDefault(emptyMap())
        if (customs.isEmpty()) {
            val emptyCard = HyperCardGroup(ctx)
            emptyCard.addEmptyRow(
                icon = WanwenIcon.FILE_TEXT,
                title = "暂无扩展词库",
                subtitle = "可从词库市场安装或点击右上角 + 添加",
            )
            column.addView(emptyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        } else {
            customs.forEach { row ->
                val sub = subsByName[row.dictName]
                val storeRec = storeByName[row.dictName]
                val hasErr = sub != null && !sub.lastError.isNullOrBlank()
                val sw =
                    WanwenSwitch(ctx).apply {
                        isChecked = row.enabled
                        isEnabledControl = !busy
                        onCheckedChange = { next ->
                            if (busy) rebuild() else if (next != row.enabled) toggleCustom(row.dictName, next) else rebuild()
                        }
                    }
                val assetCard = SquircleCard(ctx, paddingDp = 16)
                assetCard.addView(
                    row().apply {
                        addView(
                            ctx.column().apply {
                                addView(
                                    ctx.text(row.dictName, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                                        maxLines = 1
                                        ellipsize = android.text.TextUtils.TruncateAt.END
                                    },
                                )
                                addView(
                                    row().apply {
                                        val sourceLabel =
                                            when {
                                                storeRec != null -> "市场"
                                                sub != null -> "订阅"
                                                else -> "本地"
                                            }
                                        addView(
                                            dictMetaChip(ctx, sourceLabel, accent = storeRec != null),
                                            LinearLayout.LayoutParams(
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                            ).apply { marginEnd = dp(6) },
                                        )
                                        addView(
                                            dictMetaChip(ctx, formatBytes(row.sizeBytes)),
                                            LinearLayout.LayoutParams(
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                            ).apply { marginEnd = dp(6) },
                                        )
                                        if (storeRec != null && storeRec.version.isNotBlank()) {
                                            addView(dictMetaChip(ctx, storeRec.version))
                                        }
                                    },
                                    fullWidth(dp(6)),
                                )
                                if (hasErr) {
                                    addView(
                                        ctx.text(
                                            "同步异常：${sub.lastError.orEmpty()}",
                                            WanwenTheme.caption,
                                            WanwenTheme.dangerText,
                                        ).apply {
                                            maxLines = 1
                                            ellipsize = android.text.TextUtils.TruncateAt.END
                                        },
                                        fullWidth(dp(4)),
                                    )
                                }
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(12)
                            },
                        )
                        addView(sw)
                    },
                    fullWidth(0),
                )
                val footerRow =
                    row().apply {
                        gravity = Gravity.END
                        if (sub != null) {
                            addView(
                                ctx.assetFooterChip(
                                    label = "同步",
                                    icon = WanwenIcon.REFRESH,
                                    fgColor = WanwenTheme.accentText,
                                    bgColor = WanwenTheme.accentSoft,
                                    enabled = !busy,
                                ) { refreshSubscription(row.dictName) },
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ).apply { marginEnd = dp(8) },
                            )
                        }
                        addView(
                            ctx.assetFooterChip(
                                label = "删除",
                                icon = WanwenIcon.TRASH,
                                fgColor = WanwenTheme.dangerText,
                                bgColor = WanwenTheme.dangerSoft,
                                enabled = !busy,
                            ) { confirmDeleteCustom(row.dictName) },
                        )
                    }
                assetCard.addView(footerRow, fullWidth(dp(12)))
                column.addView(assetCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
            }
        }

        // 6. 词库维护（收底）
        column.addView(ctx.sectionHeader("词库维护"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val maintCard = HyperCardGroup(ctx)
        maintCard.addActionRow(
            title = "重建索引",
            subtitle = "保留个人词库与常用语",
            actionLabel = "重建",
            enabled = !busy,
            onClick = { if (!busy) confirmRebuildDictIndex() },
        )
        column.addView(maintCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        (statusCard.parent as? ViewGroup)?.removeView(statusCard)
        statusCard.visibility = if (statusBlock.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        column.addView(statusCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun confirmRebuildDictIndex() {
        WanwenDialog.show(
            ctx,
            "重建词库索引",
            "将清理编译缓存并重新生成词库索引，个人词库与常用语会被保留。",
            confirm = "立即重建",
        ) {
            if (busy) return@show
            busy = true
            rebuild()
            showStatus("正在重建词库索引…")
            val appCtx = ctx.applicationContext
            Thread {
                val userDir = runCatching { com.osfans.trime.core.data.UserDataManager.userDataDir }.getOrNull()
                val buildDir = userDir?.let { java.io.File(it, "build") }
                runCatching {
                    buildDir?.listFiles { f -> f.isFile && f.name.endsWith(".bin") }?.forEach { it.delete() }
                }
                val deployed = com.osfans.trime.wanwen.config.DeployRunner.deploy(appCtx)
                runUi {
                    busy = false
                    rebuild()
                    showStatus(if (deployed.isSuccess) "已重建词库索引" else "重建失败，请查看诊断日志")
                }
            }.start()
        }
    }

    private fun builtinIcon(id: String): WanwenIcon =
        when (id) {
            "places" -> WanwenIcon.GLOBE
            "tech" -> WanwenIcon.SLIDERS
            "famous" -> WanwenIcon.USER
            "artists" -> WanwenIcon.STAR
            else -> WanwenIcon.STICKER
        }

    private fun builtinColor(id: String): Int =
        when (id) {
            "places" -> WanwenTheme.jellyBlue
            "tech" -> WanwenTheme.jellyGreen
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
        showStatus("正在应用词库…")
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
        showStatus("正在保存…")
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
        showStatus("正在保存…")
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
            showStatus("正在删除…")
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
                        onSuccess = { changed -> if (changed) "已更新：$dictName" else "「$dictName」已是最新" },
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
                addView(ctx.text("订阅链接（支持 .dict.yaml / .txt）", WanwenTheme.caption, WanwenTheme.inkSecondary))
                val urlField =
                    WanwenTextField(ctx).apply {
                        hint = "粘贴词库链接"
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

/** 只读子页：基础词库由内置组成词表合并而成 */
class BaseDictScreen(
    host: AppHost,
) : WanwenScreen(host, "me/dicts/base", isRoot = false, title = "基础词库") {
    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        val tables = DictFileBuilder.visibleCoreTables()
        val baseVer = DictUpdateManager.effectiveBaseVersion(ctx)
        val summaryRow =
            ctx.bentoPairRow(
                left =
                    SquircleCard(ctx, paddingDp = 16).apply {
                        addView(ctx.text("体积", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(0))
                        addView(
                            ctx.text("16.9 MB", WanwenTheme.section, WanwenTheme.ink).apply { tabular() },
                            fullWidth(dp(6)),
                        )
                    },
                right =
                    SquircleCard(ctx, paddingDp = 16).apply {
                        addView(ctx.text("版本", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(0))
                        addView(
                            ctx.text(baseVer.version.ifBlank { "—" }, WanwenTheme.section, WanwenTheme.ink).apply { tabular() },
                            fullWidth(dp(6)),
                        )
                    },
            )
        column.addView(summaryRow, fullWidth(0))

        column.addView(ctx.sectionHeader("组成词表"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val card = HyperCardGroup(ctx)
        tables.forEach { table ->
            card.addBlock(
                row().apply {
                    addView(
                        ctx.column().apply {
                            addView(ctx.text(table.title, WanwenTheme.rowTitle, WanwenTheme.ink))
                            addView(
                                ctx.text(table.description, WanwenTheme.caption, WanwenTheme.inkSecondary),
                                fullWidth(dp(2)),
                            )
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(10)
                        },
                    )
                    addView(
                        ctx.text(table.sizeLabel, WanwenTheme.label, WanwenTheme.inkSecondary).apply {
                            tabular()
                        },
                    )
                },
                topMargin = WanwenTheme.S2,
            )
        }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }
}

/** 只读子页：通用联想词库（随包内置 / 在线更新 word-next.tsv，RecyclerView 虚拟滚动） */
class CommonAssocDictScreen(
    host: AppHost,
) : WanwenScreen(host, "me/dicts/common-assoc", isRoot = false, title = "通用联想") {
    private data class LoadResult(
        val entries: List<Pair<String, String>>,
        val sizeBytes: Long,
        val isOta: Boolean,
    )

    private var allEntries: List<Pair<String, String>> = emptyList()
    private var displayedEntries: List<Pair<String, String>> = emptyList()
    private var sizeBytes: Long = 0L
    private var isOta: Boolean = false
    private var loaded: Boolean = false
    private var query: String = ""

    private val countValue = ctx.text("—", WanwenTheme.caption, WanwenTheme.inkSecondary).apply { tabular() }
    private val sizeValue = ctx.text("—", WanwenTheme.section, WanwenTheme.ink).apply { tabular() }
    private val versionValue = ctx.text("—", WanwenTheme.section, WanwenTheme.ink).apply { tabular() }
    private val searchBar =
        SearchBarView(ctx, "搜索前词或联想词") { q ->
            if (q != query) {
                query = q
                applyFilter()
            }
        }
    private val headerContainer =
        ctx.column().apply {
            setPadding(0, 0, 0, dp(WanwenTheme.GAP_TITLE))
        }
    private val footer =
        ctx.column().apply {
            setPadding(0, dp(WanwenTheme.GAP_TITLE), 0, dp(WanwenTheme.S4))
        }
    private val adapter = CommonAssocAdapter()

    override fun build() {
        val headerTitle =
            ctx.pageTitle("通用联想").apply {
                setPadding(dp(4), dp(4), 0, dp(8))
            }
        setVirtualHeaderTitleView(headerTitle)
        headerContainer.addView(headerTitle, fullWidth(0))

        val summaryRow =
            ctx.bentoPairRow(
                left =
                    SquircleCard(ctx, paddingDp = 16).apply {
                        addView(ctx.text("体积", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(0))
                        addView(sizeValue, fullWidth(dp(6)))
                    },
                right =
                    SquircleCard(ctx, paddingDp = 16).apply {
                        addView(ctx.text("版本", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(0))
                        addView(versionValue, fullWidth(dp(6)))
                    },
            )
        headerContainer.addView(summaryRow, fullWidth(0))
        headerContainer.addView(countValue, fullWidth(dp(WanwenTheme.S2)))
        headerContainer.addView(searchBar, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        val recycler =
            androidx.recyclerview.widget.RecyclerView(ctx).apply {
                layoutManager = androidx.recyclerview.widget.LinearLayoutManager(ctx)
                itemAnimator = null
                adapter = this@CommonAssocDictScreen.adapter
                setHasFixedSize(false)
            }
        attachVirtualList(recycler)
        loadAsync()
    }

    override fun onShown() {
        searchBar.clearInputFocus()
        loadAsync()
    }

    private fun loadAsync() {
        val appCtx = ctx.applicationContext
        Thread {
            val result = runCatching { readWordNext(appCtx) }.getOrElse { LoadResult(emptyList(), 0L, false) }
            host.activity.runOnUiThread {
                if (host.activity.isDestroyed || host.activity.isFinishing) return@runOnUiThread
                loaded = true
                allEntries = result.entries
                sizeBytes = result.sizeBytes
                isOta = result.isOta
                val ver = DictUpdateManager.effectiveWordNextVersion(appCtx)
                countValue.text = "共 ${WanwenFormat.count(allEntries.size.toLong())} 条联想词组"
                sizeValue.text = if (sizeBytes > 0L) formatBytes(sizeBytes) else "—"
                versionValue.text = ver.version.ifBlank { "—" }
                applyFilter()
            }
        }.start()
    }

    private fun applyFilter() {
        val needle = query.trim()
        displayedEntries =
            if (needle.isEmpty()) {
                allEntries
            } else {
                allEntries.filter { (key, targets) ->
                    key.contains(needle, ignoreCase = true) || targets.contains(needle, ignoreCase = true)
                }
            }
        footer.removeAllViews()
        if (displayedEntries.isNotEmpty()) {
            footer.addView(
                ctx.text(
                    "共 ${WanwenFormat.count(displayedEntries.size.toLong())} 条",
                    WanwenTheme.caption,
                    WanwenTheme.inkSecondary,
                ).apply { gravity = Gravity.CENTER },
                fullWidth(0),
            )
        }
        adapter.notifyDataSetChanged()
    }

    private fun readWordNext(appCtx: Context): LoadResult {
        val otaFile = java.io.File(appCtx.filesDir, com.osfans.trime.wanwen.predict.BuiltinWordNextSource.OTA_REL_PATH)
        val useOta = otaFile.isFile && otaFile.length() > 0L
        val rawBytes =
            if (useOta) {
                otaFile.readBytes()
            } else {
                appCtx.assets.open(com.osfans.trime.wanwen.predict.BuiltinWordNextSource.ASSET_PATH).use { it.readBytes() }
            }
        val entries = ArrayList<Pair<String, String>>(1024)
        rawBytes.inputStream().bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { raw ->
                val line = raw.trim('\r', '\n')
                if (line.isBlank() || line.startsWith("#")) return@forEach
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) return@forEach
                val key = line.substring(0, tab).trim()
                if (key.isEmpty()) return@forEach
                val targets =
                    line
                        .substring(tab + 1)
                        .split(' ', '\t')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && it != key }
                        .distinct()
                if (targets.isNotEmpty()) {
                    entries += key to targets.joinToString(" · ")
                }
            }
        }
        return LoadResult(entries, rawBytes.size.toLong(), useOta)
    }

    private class ReadOnlyRowHolder(
        val container: LinearLayout,
        val keyView: android.widget.TextView,
        val targetView: android.widget.TextView,
    ) : androidx.recyclerview.widget.RecyclerView.ViewHolder(container)

    private inner class CommonAssocAdapter : androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = 1 + (if (displayedEntries.isEmpty()) 1 else displayedEntries.size) + 1

        override fun getItemViewType(position: Int): Int =
            when {
                position == 0 -> TYPE_HEADER
                position == itemCount - 1 -> TYPE_FOOTER
                displayedEntries.isEmpty() -> TYPE_EMPTY
                else -> TYPE_ITEM
            }

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): androidx.recyclerview.widget.RecyclerView.ViewHolder =
            when (viewType) {
                TYPE_HEADER -> {
                    (headerContainer.parent as? ViewGroup)?.removeView(headerContainer)
                    headerContainer.layoutParams =
                        androidx.recyclerview.widget.RecyclerView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    object : androidx.recyclerview.widget.RecyclerView.ViewHolder(headerContainer) {}
                }
                TYPE_EMPTY -> {
                    val card =
                        HyperCardGroup(ctx).apply {
                            layoutParams =
                                androidx.recyclerview.widget.RecyclerView.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                )
                        }
                    object : androidx.recyclerview.widget.RecyclerView.ViewHolder(card) {}
                }
                TYPE_FOOTER -> {
                    (footer.parent as? ViewGroup)?.removeView(footer)
                    footer.layoutParams =
                        androidx.recyclerview.widget.RecyclerView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    object : androidx.recyclerview.widget.RecyclerView.ViewHolder(footer) {}
                }
                else -> {
                    val keyView =
                        ctx.text("", WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }
                    val targetView =
                        ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }
                    val box =
                        LinearLayout(ctx).apply {
                            orientation = LinearLayout.VERTICAL
                            minimumHeight = dp(56)
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(18), dp(10), dp(18), dp(10))
                            layoutParams =
                                androidx.recyclerview.widget.RecyclerView.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                )
                            addView(keyView, fullWidth(0))
                            addView(targetView, fullWidth(dp(3)))
                        }
                    ReadOnlyRowHolder(box, keyView, targetView)
                }
            }

        override fun onBindViewHolder(
            holder: androidx.recyclerview.widget.RecyclerView.ViewHolder,
            position: Int,
        ) {
            when (getItemViewType(position)) {
                TYPE_EMPTY -> {
                    val card = holder.itemView as HyperCardGroup
                    card.removeAllViews()
                    val label =
                        when {
                            !loaded -> "正在加载通用联想词表…"
                            query.trim().isNotEmpty() -> "没有匹配的联想词"
                            else -> "暂无通用联想词组"
                        }
                    card.addEmptyRow(WanwenIcon.SPARKLES, label)
                }
                TYPE_ITEM -> {
                    val rowIndex = position - 1
                    val (key, targets) = displayedEntries[rowIndex]
                    val h = holder as ReadOnlyRowHolder
                    h.container.background = ctx.groupedItemBackground(rowIndex == 0, rowIndex == displayedEntries.lastIndex)
                    h.keyView.text = key
                    h.targetView.text = targets
                }
            }
        }
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_ITEM = 1
        const val TYPE_EMPTY = 2
        const val TYPE_FOOTER = 3
    }
}

/**
 * 词库列表页基座（真 RecyclerView 虚拟滚动无感无限列表）：
 * 顶部大标题 + 摘要卡 + SearchBarView + 排序 chips + 复用 ViewHolder 的全量虚拟列表 + 底部动作。
 */
abstract class DictListScreenBase(
    host: AppHost,
    route: String,
    private val pageTitleText: String,
    private val searchHint: String,
) : WanwenScreen(host, route, isRoot = false, title = pageTitleText) {
    protected val statusCard = HyperCardGroup(ctx)
    protected val statusBlock = statusCard.addStatusBlock("")
    protected val summaryTitle = ctx.text("", WanwenTheme.section, WanwenTheme.ink)
    protected val summarySubtitle = ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary)
    protected val allRows: List<DictListRow> get() = rowsSnapshot
    private var rowsSnapshot: List<DictListRow> = emptyList()
    private var displayedRows: List<DictListRow> = emptyList()
    protected var query: String = ""
    protected var sortMode: DictSortMode = DictSortMode.FREQUENCY

    @Volatile
    protected var busy: Boolean = false

    private val searchBar =
        SearchBarView(ctx, searchHint) { q ->
            if (q != query) {
                query = q
                render()
            }
        }
    private val sortRow = row()
    private val footer = ctx.column()
    private val headerContainer =
        ctx.column().apply {
            setPadding(0, 0, 0, dp(WanwenTheme.GAP_TITLE))
        }
    private val adapter = VirtualDictAdapter()
    private lateinit var recycler: androidx.recyclerview.widget.RecyclerView

    protected abstract fun loadAllRows(): List<DictListRow>

    protected abstract fun bindDictRow(
        holder: DictRowHolder,
        row: DictListRow,
        isFirst: Boolean,
        isLast: Boolean,
    )

    protected abstract fun emptyIcon(): WanwenIcon

    protected abstract fun emptyTitle(): String

    protected open fun summaryTitleText(): String = "共 ${WanwenFormat.count(allRows.size.toLong())} 条"

    protected open fun summarySubtitleText(): String = ""

    protected open fun extraFooterViews(): List<View> = emptyList()

    override fun build() {
        val headerTitle =
            ctx.pageTitle(pageTitleText).apply {
                setPadding(dp(4), dp(4), 0, dp(8))
            }
        setVirtualHeaderTitleView(headerTitle)
        headerContainer.addView(headerTitle, fullWidth(0))

        val summary = SquircleCard(ctx)
        summary.addView(summaryTitle)
        summary.addView(summarySubtitle, fullWidth(ctx.dp(WanwenTheme.S2)))
        headerContainer.addView(summary, fullWidth(0))
        headerContainer.addView(searchBar, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        headerContainer.addView(sortRow, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        recycler =
            androidx.recyclerview.widget.RecyclerView(ctx).apply {
                layoutManager = androidx.recyclerview.widget.LinearLayoutManager(ctx)
                itemAnimator = null
                adapter = this@DictListScreenBase.adapter
                setHasFixedSize(false)
            }
        attachVirtualList(recycler)
        render()
    }

    override fun onShown() {
        searchBar.clearInputFocus()
        reloadData()
    }

    protected fun showStatus(text: String) {
        statusBlock.setStatus(text)
        statusCard.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        adapter.notifyItemChanged(adapter.itemCount - 1)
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

        displayedRows = DictListModel.filterSort(allRows, query, sortMode)
        footer.removeAllViews()
        if (displayedRows.isNotEmpty()) {
            footer.addView(
                ctx.text(
                    "共 ${WanwenFormat.count(displayedRows.size.toLong())} 条",
                    WanwenTheme.caption,
                    WanwenTheme.inkSecondary,
                ).apply { gravity = Gravity.CENTER },
                fullWidth(0),
            )
        }
        if (query.trim().isNotEmpty() && displayedRows.isEmpty()) {
            statusBlock.setStatus("")
            statusCard.visibility = View.GONE
        }
        extraFooterViews().forEachIndexed { index, view ->
            footer.addView(
                view,
                fullWidth(if (index == 0 && displayedRows.isNotEmpty()) ctx.dp(WanwenTheme.GAP_TITLE) else if (index > 0) ctx.dp(8) else 0),
            )
        }
        (statusCard.parent as? ViewGroup)?.removeView(statusCard)
        statusCard.visibility = if (statusBlock.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        footer.addView(statusCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        adapter.notifyDataSetChanged()
    }

    protected class DictRowHolder(
        val container: LinearLayout,
        val titleView: android.widget.TextView,
        val subtitleView: android.widget.TextView,
        val editButton: FrameLayout,
        val deleteButton: FrameLayout,
    ) : androidx.recyclerview.widget.RecyclerView.ViewHolder(container)

    private inner class VirtualDictAdapter : androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
        override fun getItemCount(): Int = 1 + (if (displayedRows.isEmpty()) 1 else displayedRows.size) + 1

        override fun getItemViewType(position: Int): Int =
            when {
                position == 0 -> TYPE_HEADER
                position == itemCount - 1 -> TYPE_FOOTER
                displayedRows.isEmpty() -> TYPE_EMPTY
                else -> TYPE_ITEM
            }

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): androidx.recyclerview.widget.RecyclerView.ViewHolder =
            when (viewType) {
                TYPE_HEADER -> {
                    (headerContainer.parent as? ViewGroup)?.removeView(headerContainer)
                    headerContainer.layoutParams =
                        androidx.recyclerview.widget.RecyclerView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    object : androidx.recyclerview.widget.RecyclerView.ViewHolder(headerContainer) {}
                }
                TYPE_EMPTY -> {
                    val card = HyperCardGroup(ctx).apply {
                        layoutParams =
                            androidx.recyclerview.widget.RecyclerView.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                    }
                    object : androidx.recyclerview.widget.RecyclerView.ViewHolder(card) {}
                }
                TYPE_FOOTER -> {
                    (footer.parent as? ViewGroup)?.removeView(footer)
                    footer.setPadding(0, ctx.dp(WanwenTheme.GAP_TITLE), 0, ctx.dp(WanwenTheme.S4))
                    footer.layoutParams =
                        androidx.recyclerview.widget.RecyclerView.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    object : androidx.recyclerview.widget.RecyclerView.ViewHolder(footer) {}
                }
                else -> {
                    val titleView =
                        ctx.text("", WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }
                    val subtitleView = ctx.text("", WanwenTheme.caption, WanwenTheme.inkSecondary)
                    val editBtn = iconActionButton(ctx, WanwenIcon.EDIT, "编辑") {}
                    val delBtn = iconActionButton(ctx, WanwenIcon.TRASH, "删除") {}
                    val box =
                        CenteredRow(ctx).apply {
                            minimumHeight = dp(60)
                            setPadding(dp(18), dp(10), dp(12), dp(10))
                            layoutParams =
                                androidx.recyclerview.widget.RecyclerView.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                )
                            addView(
                                column().apply {
                                    addView(titleView)
                                    addView(
                                        subtitleView,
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
                            addView(editBtn)
                            addView(
                                delBtn,
                                LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    marginStart = dp(4)
                                },
                            )
                        }
                    DictRowHolder(box, titleView, subtitleView, editBtn, delBtn)
                }
            }

        override fun onBindViewHolder(
            holder: androidx.recyclerview.widget.RecyclerView.ViewHolder,
            position: Int,
        ) {
            when (getItemViewType(position)) {
                TYPE_EMPTY -> {
                    val card = holder.itemView as HyperCardGroup
                    card.removeAllViews()
                    val label = if (query.trim().isNotEmpty()) "没有匹配的词条" else emptyTitle()
                    card.addEmptyRow(emptyIcon(), label)
                }
                TYPE_ITEM -> {
                    val rowIndex = position - 1
                    val row = displayedRows[rowIndex]
                    bindDictRow(
                        holder as DictRowHolder,
                        row,
                        isFirst = rowIndex == 0,
                        isLast = rowIndex == displayedRows.lastIndex,
                    )
                }
            }
        }
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_ITEM = 1
        const val TYPE_EMPTY = 2
        const val TYPE_FOOTER = 3
    }
}

/** 联想词库子页：个人学习联想（RecyclerView 虚拟滚动） */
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

    override fun summarySubtitleText(): String = ""

    override fun emptyIcon(): WanwenIcon = WanwenIcon.SPARKLES

    override fun emptyTitle(): String = "还没有学到的词组搭配"

    override fun bindDictRow(
        holder: DictRowHolder,
        row: DictListRow,
        isFirst: Boolean,
        isLast: Boolean,
    ) {
        val prev = row.prev.orEmpty()
        val next = row.next.orEmpty()
        holder.container.background = ctx.groupedItemBackground(isFirst, isLast)
        holder.titleView.text = row.title
        holder.subtitleView.text = "频次 ×${row.count}"
        holder.editButton.visibility = View.GONE
        holder.deleteButton.visibility = View.VISIBLE
        holder.deleteButton.contentDescription = "删除 ${row.title}"
        holder.deleteButton.setOnClickListener { confirmDelete(prev, next) }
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
            "记录主动输入的新词，编辑或删除后立即生效。"
        } else {
            "首次弹出键盘后将同步完整个人词库。"
        }

    override fun emptyIcon(): WanwenIcon = WanwenIcon.LAYERS

    override fun emptyTitle(): String = "还没有个人词条"

    override fun bindDictRow(
        holder: DictRowHolder,
        row: DictListRow,
        isFirst: Boolean,
        isLast: Boolean,
    ) {
        val subtitle =
            if (!row.code.isNullOrBlank()) {
                "${row.code}，频次 ×${row.count}"
            } else {
                "频次 ×${row.count}"
            }
        holder.container.background = ctx.groupedItemBackground(isFirst, isLast)
        holder.titleView.text = row.title
        holder.subtitleView.text = subtitle
        holder.editButton.visibility = View.VISIBLE
        holder.editButton.contentDescription = "编辑 ${row.title}"
        holder.editButton.setOnClickListener { showEditDialog(row) }
        holder.deleteButton.visibility = View.VISIBLE
        holder.deleteButton.contentDescription = "删除 ${row.title}"
        holder.deleteButton.setOnClickListener { confirmDelete(row) }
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
                        if (!row.code.isNullOrBlank()) "使用频次（调高后候选更靠前）" else "使用频次",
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
                                        host.toast("暂不支持调低频次，如需降低排序请删除该词条")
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
                showStatus(if (rimeOk) "已保存词条：$newWord" else "保存失败，请重试")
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
                "删除「$word」（${row.code}）后，将从个人词库中移除并立即生效。"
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

private fun formatBytes(bytes: Long): String =
    when {
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

private fun wordNextSizeBytes(context: Context): Long {
    val ota = java.io.File(context.applicationContext.filesDir, com.osfans.trime.wanwen.predict.BuiltinWordNextSource.OTA_REL_PATH)
    if (ota.isFile && ota.length() > 0L) return ota.length()
    return runCatching {
        context.applicationContext.assets.open(com.osfans.trime.wanwen.predict.BuiltinWordNextSource.ASSET_PATH).use { input ->
            var total = 0L
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
            }
            total
        }
    }.getOrDefault(0L)
}

private fun sectionHeaderWithMeta(
    ctx: Context,
    title: String,
    meta: String?,
): View =
    ctx.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dp(4), 0, ctx.dp(4), 0)
        addView(
            ctx.text(title, WanwenTheme.label, WanwenTheme.inkTitle),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (!meta.isNullOrBlank()) {
            addView(
                ctx.text(meta, WanwenTheme.caption, WanwenTheme.inkTertiary).apply {
                    tabular()
                    maxLines = 1
                },
            )
        }
    }

private fun dictMetaChip(
    ctx: Context,
    text: String,
    accent: Boolean = false,
): android.widget.TextView =
    ctx.text(
        text,
        WanwenTheme.caption,
        if (accent) WanwenTheme.accentText else WanwenTheme.inkSecondary,
    ).apply {
        textSize = 11f
        maxLines = 1
        tabular()
        background =
            android.graphics.drawable.GradientDrawable().apply {
                setColor(if (accent) WanwenTheme.accentSoft else WanwenTheme.canvas)
                cornerRadius = ctx.dp(6).toFloat()
            }
        setPadding(ctx.dp(8), ctx.dp(2), ctx.dp(8), ctx.dp(2))
    }

private fun dictMetricTile(
    ctx: Context,
    title: String,
    value: String,
    icon: WanwenIcon,
    color: Int,
    subtitle: String? = null,
    chips: List<Pair<String, Boolean>> = emptyList(),
    onClick: () -> Unit,
): View =
    SquircleCard(ctx, paddingDp = 16).apply {
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        addView(
            ctx.row().apply {
                addView(
                    ctx.jellyBadge(icon, color, sizeDp = 28, iconDp = 16),
                    LinearLayout.LayoutParams(ctx.dp(28), ctx.dp(28)).apply { gravity = Gravity.CENTER_VERTICAL },
                )
                addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                addView(WanwenIcon.CHEVRON_RIGHT.view(ctx, 16, WanwenTheme.inkTertiary))
            },
            fullWidth(0),
        )
        addView(
            ctx.text(title, WanwenTheme.caption, WanwenTheme.inkSecondary).apply { maxLines = 1 },
            fullWidth(ctx.dp(10)),
        )
        addView(
            ctx.text(value, WanwenTheme.section, WanwenTheme.ink).apply {
                maxLines = 1
                tabular()
            },
            fullWidth(ctx.dp(2)),
        )
        if (chips.isNotEmpty()) {
            addView(
                ctx.row().apply {
                    chips.forEachIndexed { idx, (label, isAccent) ->
                        addView(
                            dictMetaChip(ctx, label, accent = isAccent),
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { if (idx < chips.lastIndex) marginEnd = ctx.dp(4) },
                        )
                    }
                },
                fullWidth(ctx.dp(6)),
            )
        } else if (!subtitle.isNullOrBlank()) {
            addView(
                ctx.text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                fullWidth(ctx.dp(6)),
            )
        }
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

/** 自带专题词库详情页（路由 `me/dicts/topic/<id>`）：展示版本/来源/词条数/启停开关及前 50 条词条预览 */
class BuiltinTopicDictScreen(
    host: AppHost,
    private val topicId: String,
) : WanwenScreen(
        host,
        "me/dicts/topic/$topicId",
        isRoot = false,
        title = DictFileBuilder.BUILTIN_EXTENSIONS.firstOrNull { it.id == topicId }?.title ?: "专题词库",
    ) {
    private data class TopicPreview(
        val totalEntries: Int,
        val sizeBytes: Long,
        val samples: List<Triple<String, String, String>>,
    )

    private val part = DictFileBuilder.BUILTIN_EXTENSIONS.firstOrNull { it.id == topicId }
    private var preview: TopicPreview? = null
    private var busy = false

    override fun build() {
        rebuild()
        loadPreviewAsync()
    }

    override fun onShown() {
        rebuild()
        if (preview == null) loadPreviewAsync()
    }

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    private fun rebuild() {
        column.removeAllViews()
        val ext = part
        if (ext == null) {
            val emptyCard = HyperCardGroup(ctx)
            emptyCard.addEmptyRow(
                icon = WanwenIcon.ALERT,
                title = "未找到专题词库",
                subtitle = "请返回上一页重试",
            )
            column.addView(emptyCard, fullWidth(0))
            return
        }
        val cfg = runCatching { ConfigEngine.current(ctx) }.getOrNull()
        val isOn = cfg?.isBuiltinDictOn(ext.id) ?: false
        val ver = DictUpdateManager.effectiveDictVersion(ctx, ext.id)
        val pv = preview

        val summaryRow =
            ctx.bentoPairRow(
                left =
                    SquircleCard(ctx, paddingDp = 16).apply {
                        addView(ctx.text("体积", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(0))
                        addView(
                            ctx.text(
                                if (pv != null && pv.sizeBytes > 0L) formatBytes(pv.sizeBytes) else ext.sizeLabel,
                                WanwenTheme.section,
                                WanwenTheme.ink,
                            ).apply { tabular() },
                            fullWidth(dp(6)),
                        )
                    },
                right =
                    SquircleCard(ctx, paddingDp = 16).apply {
                        addView(ctx.text("版本", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(0))
                        addView(
                            ctx.text(
                                ver.version.ifBlank { "—" },
                                WanwenTheme.section,
                                WanwenTheme.ink,
                            ).apply { tabular() },
                            fullWidth(dp(6)),
                        )
                    },
            )
        column.addView(summaryRow, fullWidth(0))

        val infoCard = HyperCardGroup(ctx)
        infoCard.addSwitchRow(
            title = "启用此专题",
            subtitle = ext.description,
            checked = isOn,
            enabled = !busy,
        ) { next ->
            if (busy || next == isOn) return@addSwitchRow
            busy = true
            rebuild()
            val appCtx = ctx.applicationContext
            Thread {
                val res = DictManager.setBuiltinEnabled(appCtx, ext.id, next)
                runUi {
                    busy = false
                    host.toast(if (res.isSuccess) "已生效" else "切换失败：${res.exceptionOrNull()?.message ?: "未知错误"}")
                    rebuild()
                }
            }.start()
        }
        infoCard.addBlock(
            row().apply {
                addView(
                    ctx.text(
                        if (pv != null) "${WanwenFormat.count(pv.totalEntries.toLong())} 条" else "统计中…",
                        WanwenTheme.caption,
                        WanwenTheme.inkSecondary,
                    ).apply { tabular() },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(
                    dictMetaChip(ctx, if (ver.isOta) "已更新" else "内置", accent = ver.isOta),
                )
            },
            topMargin = WanwenTheme.S2,
        )
        column.addView(infoCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("词条预览"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val previewCard = HyperCardGroup(ctx)
        when {
            pv == null -> {
                previewCard.addStatusBlock("正在加载词条预览…")
            }
            pv.samples.isEmpty() -> {
                previewCard.addEmptyRow(
                    icon = WanwenIcon.FILE_TEXT,
                    title = "暂无可预览词条",
                    subtitle = "未读取到标准词条行",
                )
            }
            else -> {
                pv.samples.forEach { (word, code, weight) ->
                    previewCard.addAlignedRow(
                        title = word,
                        subtitle = code,
                        trailing =
                            if (weight.isNotBlank()) {
                                ctx.text(weight, WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                                    tabular()
                                }
                            } else {
                                null
                            },
                    )
                }
            }
        }
        column.addView(previewCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun loadPreviewAsync() {
        val ext = part ?: return
        val appCtx = ctx.applicationContext
        Thread {
            val loaded =
                runCatching {
                    val otaFile =
                        java.io.File(
                            ConfigEngine.baseDir(appCtx),
                            "${DictFileBuilder.DIR_RIME}/${DictFileBuilder.DIR_DICTS}/${ext.dictName}${DictFileBuilder.DICT_SUFFIX}",
                        )
                    val rawBytes =
                        if (otaFile.isFile && otaFile.length() > 0L) {
                            otaFile.readBytes()
                        } else {
                            appCtx.assets.open("shared/dicts/${ext.dictName}${DictFileBuilder.DICT_SUFFIX}").use { it.readBytes() }
                        }
                    var inBody = false
                    var sawHeaderMarker = false
                    var total = 0
                    val samples = ArrayList<Triple<String, String, String>>(50)
                    rawBytes.inputStream().bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.forEach { raw ->
                            val line = raw.trim('\r', '\n')
                            if (!inBody) {
                                val trimmed = line.trim()
                                if (trimmed == "---") {
                                    sawHeaderMarker = true
                                    return@forEach
                                }
                                if (trimmed == "...") {
                                    inBody = true
                                    return@forEach
                                }
                                if (sawHeaderMarker) return@forEach
                                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                                inBody = true
                            }
                            if (line.isBlank() || line.startsWith("#")) return@forEach
                            val parts = line.split('\t')
                            val word = parts.getOrNull(0)?.trim().orEmpty()
                            if (word.isEmpty()) return@forEach
                            total++
                            if (samples.size < 50) {
                                val code = parts.getOrNull(1)?.trim().orEmpty()
                                val weight = parts.getOrNull(2)?.trim().orEmpty()
                                samples += Triple(word, code, weight)
                            }
                        }
                    }
                    TopicPreview(totalEntries = total, sizeBytes = rawBytes.size.toLong(), samples = samples)
                }.getOrElse { TopicPreview(0, 0L, emptyList()) }
            runUi {
                preview = loaded
                rebuild()
            }
        }.start()
    }
}

/** 扩展专题词库市场（路由 `me/dicts/store`）：复用 `MCQSJ/wanwen-dicts` 分发与 SHA-256 校验 */
class DictStoreScreen(
    host: AppHost,
) : WanwenScreen(host, "me/dicts/store", isRoot = false, title = "词库市场") {
    private val settings = host.settings

    private var catalog: List<com.osfans.trime.wanwen.config.DictStoreItem> = emptyList()
    private var loading = false
    private var loadError: String? = null
    private var busyId: String? = null
    private var busyLabel: String = ""
    private var downloadPct: Int = -1
    private var noticeText: String = ""
    private var noticeIsError: Boolean = false
    private var progressBar: SimpleCapsuleProgress? = null
    private var progressPctText: android.widget.TextView? = null

    override fun build() {
        setTopBarAction(WanwenIcon.REFRESH, "刷新词库市场") {
            if (!loading && busyId == null) loadCatalog()
        }
        rebuild()
        if (settings.onlineFeaturesEnabled) {
            loadCatalog()
        }
    }

    override fun onShown() {
        rebuild()
        if (settings.onlineFeaturesEnabled && catalog.isEmpty() && !loading && loadError == null) {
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
            val res = com.osfans.trime.wanwen.config.DictStoreManager.fetchCatalog(appCtx)
            runUi {
                loading = false
                res.fold(
                    onSuccess = { list ->
                        catalog = list
                        loadError = null
                    },
                    onFailure = { err ->
                        loadError = err.message ?: "请检查网络或切换下载线路"
                    },
                )
                rebuild()
            }
        }, "wanwen-dict-store-fetch").apply { isDaemon = true }.start()
    }

    private fun rebuild() {
        column.removeAllViews()
        progressBar = null
        progressPctText = null

        if (!settings.onlineFeaturesEnabled) {
            val offlineCard = HyperCardGroup(ctx)
            offlineCard.addNavRow(
                title = "当前处于离线模式",
                subtitle = "开启联网功能后即可浏览并下载专题词库",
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
                                addView(ctx.text("正在加载词库", WanwenTheme.rowTitle, WanwenTheme.ink))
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
            }
            loadError != null && catalog.isEmpty() -> {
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
            }
        }

        if (catalog.isEmpty()) {
            if (!loading) {
                val emptyCard = HyperCardGroup(ctx)
                emptyCard.addEmptyRow(
                    icon = WanwenIcon.DOWNLOAD,
                    title = "暂无可安装词库",
                    subtitle = "当前仓库暂无可下载词库",
                )
                emptyCard.addActionRow(
                    title = "重新加载",
                    subtitle = "重新获取词库清单",
                    actionLabel = "刷新",
                    enabled = !loading && busyId == null,
                ) { loadCatalog() }
                column.addView(emptyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
            }
            return
        }

        val installed = com.osfans.trime.wanwen.config.DictStoreManager.installedItems(ctx)
        val grouped = catalog.groupBy { it.category.ifBlank { "扩展专题" } }
        grouped.forEach { (category, items) ->
            column.addView(
                ctx.sectionHeader(category),
                fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)),
            )
            items.forEach { item ->
                val rec = installed[item.dictName]
                val hasUpdate = com.osfans.trime.wanwen.config.DictStoreLogic.isUpdateAvailable(item, rec)
                val isBusy = busyId == item.id
                val chips =
                    listOfNotNull(
                        item.version.takeIf { it.isNotBlank() }?.removePrefix("v")?.removePrefix("V")?.let { it to false },
                        item.sizeBytes.takeIf { it > 0L }?.let { formatBytes(it) to false },
                        item.entryCount.takeIf { it > 0 }?.let { "${WanwenFormat.count(it.toLong())} 条" to false },
                    )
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
                                if (chips.isNotEmpty()) {
                                    addView(
                                        row().apply {
                                            chips.forEachIndexed { ci, (label, isAcc) ->
                                                addView(
                                                    dictMetaChip(ctx, label, accent = isAcc),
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
                        val actionLabel =
                            when {
                                isBusy -> "处理中"
                                rec == null -> "安装"
                                hasUpdate -> "更新"
                                else -> "已安装"
                            }
                        val canAct = busyId == null && (rec == null || hasUpdate)
                        addView(
                            ActionPillView(ctx, actionLabel, primary = rec == null || hasUpdate).apply {
                                alpha = if (canAct) 1f else 0.45f
                                isClickable = canAct
                                isFocusable = canAct
                                if (canAct) setOnClickListener { installItem(item) }
                            },
                        )
                    },
                    fullWidth(0),
                )
                if (item.description.isNotBlank()) {
                    card.addView(
                        ctx.text(item.description, WanwenTheme.caption, WanwenTheme.inkSecondary),
                        fullWidth(dp(8)),
                    )
                }
                if (rec != null) {
                    val verInfo =
                        if (rec.version.isNotBlank()) "已安装 ${rec.version}" else "已安装"
                    card.addView(
                        row().apply {
                            addView(
                                dictMetaChip(ctx, verInfo, accent = true),
                                LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ),
                            )
                            addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                            addView(
                                ctx.assetFooterChip(
                                    label = "卸载",
                                    icon = WanwenIcon.TRASH,
                                    fgColor = WanwenTheme.dangerText,
                                    bgColor = WanwenTheme.dangerSoft,
                                    enabled = busyId == null,
                                ) { confirmUninstall(item) },
                            )
                        },
                        fullWidth(dp(10)),
                    )
                }
                column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
            }
        }
    }

    private fun installItem(item: com.osfans.trime.wanwen.config.DictStoreItem) {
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
                com.osfans.trime.wanwen.config.DictStoreManager.installOrUpdate(appCtx, item) { done, total ->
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
                        noticeText = "已安装「${name}」，可在「词库 → 扩展词库」中管理"
                        noticeIsError = false
                        host.toast("已安装：${name}")
                    },
                    onFailure = { err ->
                        noticeText = "安装失败：${err.message ?: "请检查网络或重试"}"
                        noticeIsError = true
                        host.toast(noticeText)
                    },
                )
                rebuild()
            }
        }, "wanwen-dict-store-install").apply { isDaemon = true }.start()
    }

    private fun confirmUninstall(item: com.osfans.trime.wanwen.config.DictStoreItem) {
        if (busyId != null) return
        WanwenDialog.show(
            ctx,
            "卸载 ${item.name}",
            "卸载后将移除该扩展词库文件并重建索引，不影响基础词库与个人词库。",
            confirm = "卸载",
            destructive = true,
        ) {
            if (busyId != null) return@show
            busyId = item.id
            busyLabel = "正在卸载 ${item.name}"
            downloadPct = -1
            noticeText = ""
            rebuild()
            val appCtx = ctx.applicationContext
            Thread({
                val res = com.osfans.trime.wanwen.config.DictStoreManager.uninstall(appCtx, item.dictName)
                runUi {
                    busyId = null
                    busyLabel = ""
                    noticeText = if (res.isSuccess) "已卸载：${item.name}" else "卸载失败：${res.exceptionOrNull()?.message ?: "未知错误"}"
                    noticeIsError = res.isFailure
                    rebuild()
                }
            }, "wanwen-dict-store-uninstall").apply { isDaemon = true }.start()
        }
    }
}
