/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.wanwen.config.AppReleaseManifest
import com.osfans.trime.wanwen.config.AppUpdateLogic
import com.osfans.trime.wanwen.config.AppUpdateManager
import com.osfans.trime.wanwen.config.DictUpdateManager
import com.osfans.trime.wanwen.config.DictUpdateScheduler
import com.osfans.trime.wanwen.config.ModelUpdateItem
import com.osfans.trime.wanwen.config.ModelUpdateLogic
import com.osfans.trime.wanwen.config.ModelUpdateManager
import com.osfans.trime.wanwen.net.GitHubMirror
import com.osfans.trime.wanwen.net.GitHubMirrorMode
import com.osfans.trime.wanwen.net.UpdateChannel
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import com.osfans.trime.wanwen.ui2.*
import java.io.File
import java.lang.ref.WeakReference

/**
 * 在线与更新设置中心（路由 `me/updates`）：
 * - Card 1「在线权限」：全局「允许联网功能」总开关 + Wi-Fi 自动检查更新；
 * - Card 2「GitHub 下载线路」：官方直连 / 加速镜像 / 自定义 HTTPS 镜像 + 一键测速；
 * - Card 3「应用更新」：独立的更新通道（正式版 / Beta / 测试版）+ 双重校验安装；
 * - Card 4「词库更新」：独立基础/扩展/联想/订阅词库流式 OTA；
 * - Card 5「语法模型更新」：独立 `.gram` 语法模型在线清单与校验启用。
 *
 * 三域完全解耦：各自独立的 busy 锁、检查时间戳、状态视图与就地进度更新（下载过程绝不整页 rebuild）。
 */
class OnlineUpdateScreen(
    host: AppHost,
) : WanwenScreen(host, "me/updates", isRoot = false, title = "在线与更新") {
    private val settings = host.settings

    private var appBusy = false
    private var dictBusy = false
    private var modelBusy = false

    private var appStatusText: String = ""
    private var dictStatusText: String = ""
    private var modelStatusText: String = ""
    private var probeText: String = ""

    private var appManifest: AppReleaseManifest? = null
    private var modelItems: List<ModelUpdateItem> = emptyList()
    private var pendingInstallApk: File? = null
    private var appDownloadProgress: String = ""

    private var customMirrorField: WanwenTextField? = null
    private var appStatusView: StatusBlockView? = null
    private var dictStatusView: StatusBlockView? = null
    private var modelStatusView: StatusBlockView? = null

    override fun build() = rebuild()

    override fun onShown() {
        val pending = pendingInstallApk
        if (pending != null && pending.isFile && AppUpdateManager.canInstallPackages(ctx)) {
            pendingInstallApk = null
            AppUpdateManager.launchInstaller(ctx, pending)
                .onFailure { host.toast(it.message ?: "无法打开系统安装程序") }
        }
        rebuild()
    }

    private fun setStatusInPlace(
        view: StatusBlockView?,
        text: String,
    ) {
        view?.setStatus(text)
    }

    private fun rebuild() {
        column.removeAllViews()
        customMirrorField = null
        appStatusView = null
        dictStatusView = null
        modelStatusView = null

        val online = settings.onlineFeaturesEnabled

        // Card 1: 在线权限（纯白克制卡片，零绿框零状态胶囊）
        column.addView(ctx.sectionHeader("在线权限"), fullWidth(0))
        val permCard = HyperCardGroup(ctx)
        permCard.addSwitchRow(
            title = "允许联网功能",
            subtitle = "关闭后停止所有联网请求",
            checked = online,
        ) { on ->
            settings.onlineFeaturesEnabled = on
            if (!on) {
                settings.autoCheckUpdate = false
                settings.lastFoundAppVersionCode = 0
                settings.lastFoundAppVersionName = ""
                settings.lastFoundAppChangelog = ""
                settings.lastFoundModelUpdateCount = 0
                appManifest = null
                modelItems = emptyList()
                probeText = ""
                appStatusText = ""
                dictStatusText = ""
                modelStatusText = ""
                appDownloadProgress = ""
            }
            DictUpdateScheduler.syncSchedule(ctx)
            rebuild()
        }
        permCard.addSwitchRow(
            title = "自动检查更新",
            subtitle = "每日自动检查应用和自动更新词库",
            checked = online && settings.autoCheckUpdate,
            enabled = online,
        ) { on ->
            settings.autoCheckUpdate = on
            DictUpdateScheduler.syncSchedule(ctx)
        }
        column.addView(permCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // Card 2: 下载线路与测速
        column.addView(ctx.sectionHeader("下载线路"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val mirrorCard = HyperCardGroup(ctx).apply { alpha = if (online) 1f else 0.5f }
        val modes = GitHubMirrorMode.entries
        val mirrorSeg =
            Segmented(ctx).apply {
                setItems(
                    listOf("直连", "镜像 1", "镜像 2", "自定义"),
                    modes.indexOf(settings.githubMirrorMode).coerceAtLeast(0),
                ) { idx ->
                    val next = modes[idx]
                    if (settings.githubMirrorMode != next) {
                        settings.githubMirrorMode = next
                        probeText = ""
                        rebuild()
                    }
                }
                isEnabled = online
            }
        val mirrorDesc =
            when (settings.githubMirrorMode) {
                GitHubMirrorMode.DIRECT -> "直连官方源"
                GitHubMirrorMode.GH_PROXY -> "加速节点 1"
                GitHubMirrorMode.GH_FAST -> "加速节点 2"
                GitHubMirrorMode.CUSTOM -> "自定义加速地址"
            }
        mirrorCard.addBlock(
            ctx.column().apply {
                addView(ctx.text("加速镜像", WanwenTheme.rowTitle, WanwenTheme.ink))
                addView(ctx.text(mirrorDesc, WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(dp(2)))
                addView(mirrorSeg, fullWidth(ctx.dp(WanwenTheme.S2)))
            },
            topMargin = WanwenTheme.S2,
        )
        if (settings.githubMirrorMode == GitHubMirrorMode.CUSTOM) {
            val input =
                WanwenTextField(ctx).apply {
                    hint = "以 https:// 开头的加速地址"
                    isEnabled = online
                    setText(settings.githubMirrorCustomUrl)
                    onCommit { raw ->
                        val trimmed = raw.trim()
                        if (trimmed.isEmpty() || GitHubMirror.isValidCustomPrefix(trimmed)) {
                            settings.githubMirrorCustomUrl = trimmed
                        } else {
                            host.toast("加速地址必须以 https:// 开头")
                        }
                    }
                }
            customMirrorField = input
            mirrorCard.addBlock(
                ctx.column().apply {
                    addView(ctx.text("自定义加速地址", WanwenTheme.caption, WanwenTheme.inkSecondary))
                    addView(input, fullWidth(dp(6)))
                },
                topMargin = WanwenTheme.S1,
            )
        }
        val probeOk = probeText.startsWith("连接正常")
        val probeFail = probeText.startsWith("连接失败")
        val probeMs = if (probeOk) probeText.substringAfter("耗时 ").trim() else null
        val probeTrailing =
            row().apply {
                if (probeMs != null) {
                    addView(
                        ctx.text(probeMs, WanwenTheme.label, WanwenTheme.accentText).apply { tabular() },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(8)
                        },
                    )
                }
                addView(ActionPillView(ctx, if (probeOk || probeFail) "重测" else "测速"))
            }
        mirrorCard.addAlignedRow(
            title = "线路测速",
            subtitle =
                when {
                    probeOk -> "当前线路可用"
                    probeFail -> probeText
                    probeText.isNotBlank() -> probeText
                    else -> "检测响应速度"
                },
            trailing = probeTrailing,
            onClick = if (online) {
                { probeMirror() }
            } else {
                { requireOnline() }
            },
        )
        column.addView(mirrorCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // Card 3: 应用更新
        val curVer = AppUpdateManager.currentVersionName(ctx)
        val curCode = AppUpdateManager.currentVersionCode(ctx)
        column.addView(ctx.sectionHeader("应用更新"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val appCard = HyperCardGroup(ctx).apply { alpha = if (online) 1f else 0.5f }
        val channels = UpdateChannel.entries
        val channelSeg =
            Segmented(ctx).apply {
                setItems(
                    listOf("正式版", "Beta", "测试版"),
                    channels.indexOf(settings.updateChannel).coerceAtLeast(0),
                ) { idx ->
                    val next = channels[idx]
                    if (settings.updateChannel != next) {
                        settings.updateChannel = next
                        settings.lastFoundAppVersionCode = 0
                        settings.lastFoundAppVersionName = ""
                        settings.lastFoundAppChangelog = ""
                        appManifest = null
                        appStatusText = ""
                        appDownloadProgress = ""
                        rebuild()
                    }
                }
                isEnabled = online
            }
        val channelDesc =
            when (settings.updateChannel) {
                UpdateChannel.STABLE -> "稳定正式版本"
                UpdateChannel.BETA -> "公测版本"
                UpdateChannel.ALPHA -> "高频测试版本"
            }
        appCard.addBlock(
            ctx.column().apply {
                addView(
                    row().apply {
                        addView(
                            ctx.text("更新通道", WanwenTheme.rowTitle, WanwenTheme.ink),
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        addView(
                            ctx.text("v$curVer", WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() },
                        )
                    },
                    fullWidth(0),
                )
                addView(ctx.text(channelDesc, WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(dp(2)))
                addView(channelSeg, fullWidth(ctx.dp(WanwenTheme.S2)))
            },
            topMargin = WanwenTheme.S2,
        )
        val appSub =
            when {
                appDownloadProgress.isNotEmpty() -> appDownloadProgress
                appManifest != null && AppUpdateLogic.isNewerVersion(appManifest!!, curCode, Build.VERSION.SDK_INT) ->
                    "发现新版本 ${appManifest!!.versionName}"
                appManifest != null -> "已是最新版本"
                settings.lastFoundAppVersionCode > curCode -> "发现新版本"
                settings.appLastCheckAt > 0L -> "上次检查：${WanwenFormat.relativeTime(settings.appLastCheckAt)}"
                else -> "检查最新安装包"
            }
        val hasNewApp = appManifest != null && AppUpdateLogic.isNewerVersion(appManifest!!, curCode, Build.VERSION.SDK_INT)
        appCard.addActionRow(
            title = "检查应用更新",
            subtitle = appSub,
            actionLabel = if (hasNewApp) "下载" else "检查",
            primaryAction = hasNewApp,
            onClick = {
                if (!requireOnline() || appBusy) return@addActionRow
                val manifest = appManifest
                if (manifest != null && AppUpdateLogic.isNewerVersion(manifest, curCode, Build.VERSION.SDK_INT)) {
                    confirmAndInstallApp(manifest)
                } else {
                    checkAppUpdate()
                }
            },
        )
        appStatusView = appCard.addStatusBlock(appStatusText)
        column.addView(appCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // Card 4: 词库更新
        column.addView(ctx.sectionHeader("词库更新"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val dictCard = HyperCardGroup(ctx).apply { alpha = if (online) 1f else 0.5f }
        val dictSub =
            if (settings.dictLastCheckAt > 0L) {
                "上次检查：${WanwenFormat.relativeTime(settings.dictLastCheckAt)}"
            } else {
                "同步最新词库，不影响个人词库"
            }
        dictCard.addActionRow(
            title = "检查词库更新",
            subtitle = dictSub,
            actionLabel = "检查",
            onClick = {
                if (!requireOnline() || dictBusy) return@addActionRow
                checkDictUpdates()
            },
        )
        dictStatusView = dictCard.addStatusBlock(dictStatusText)
        column.addView(dictCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // Card 5: 语言模型更新
        column.addView(ctx.sectionHeader("语言模型更新"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val modelSectionCard = HyperCardGroup(ctx).apply { alpha = if (online) 1f else 0.5f }
        val modelSub =
            when {
                settings.lastFoundModelUpdateCount > 0 && modelItems.isEmpty() ->
                    "发现 ${settings.lastFoundModelUpdateCount} 项可更新模型"
                settings.modelLastCheckAt > 0L ->
                    "上次检查：${WanwenFormat.relativeTime(settings.modelLastCheckAt)}"
                else -> "获取或更新语言模型"
            }
        modelSectionCard.addActionRow(
            title = "检查模型更新",
            subtitle = modelSub,
            actionLabel = "检查",
            onClick = {
                if (!requireOnline() || modelBusy) return@addActionRow
                checkModelUpdates()
            },
        )
        modelStatusView = modelSectionCard.addStatusBlock(modelStatusText)
        column.addView(modelSectionCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        if (online && modelItems.isNotEmpty()) {
            column.addView(ctx.sectionHeader("可用语言模型"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
            val installedShas = ModelUpdateManager.installedModelSha256s(ctx)
            val installedVersions = ModelUpdateManager.installedModelVersions(ctx)
            modelItems.forEachIndexed { index, item ->
                val needUpdate = ModelUpdateLogic.isUpdateAvailable(item, installedShas, installedVersions, curCode)
                val mb = if (item.sizeBytes > 0L) "${"%.1f".format(item.sizeBytes / (1024f * 1024f))} MB" else ""
                val verText = com.osfans.trime.wanwen.config.AssetVersionLogic.formatVersionWithHash(item.version, item.sha256)
                val langText = item.language.takeIf { it.isNotBlank() && it != verText }.orEmpty()
                val assetCard = SquircleCard(ctx, paddingDp = 18)
                val body = ctx.column()
                body.addView(
                    row().apply {
                        addView(
                            ctx.text(item.name, WanwenTheme.rowTitle, WanwenTheme.ink).apply {
                                maxLines = 2
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(12)
                            },
                        )
                        addView(
                            ActionPillView(
                                ctx,
                                if (needUpdate) "下载" else "已最新",
                                primary = needUpdate,
                            ).apply {
                                alpha = if (needUpdate && !modelBusy) 1f else 0.45f
                                isClickable = needUpdate && !modelBusy
                                isFocusable = needUpdate && !modelBusy
                                if (needUpdate && !modelBusy) setOnClickListener { downloadModel(item) }
                            },
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply {
                                gravity = Gravity.CENTER_VERTICAL
                            },
                        )
                    },
                    fullWidth(0),
                )
                val specs =
                    buildList {
                        if (verText.isNotEmpty()) add(verText to if (needUpdate) WanwenTheme.accentText else WanwenTheme.inkSecondary)
                        if (mb.isNotEmpty()) add(mb to WanwenTheme.inkSecondary)
                        if (langText.isNotEmpty()) add(langText to WanwenTheme.inkSecondary)
                    }
                if (specs.isNotEmpty()) {
                    body.addView(
                        row().apply {
                            specs.forEachIndexed { sIdx, (label, color) ->
                                addView(
                                    ctx.text(label, WanwenTheme.caption, color).apply { tabular() },
                                    LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ).apply {
                                        if (sIdx < specs.lastIndex) marginEnd = dp(14)
                                    },
                                )
                            }
                        },
                        fullWidth(dp(8)),
                    )
                }
                if (item.changelog.isNotBlank()) {
                    body.addView(
                        ctx.text(item.changelog.trim(), WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                            background = shape(ctx, WanwenTheme.sunken, 12f)
                            setPadding(dp(12), dp(8), dp(12), dp(8))
                            setLineSpacing(dp(2f).toFloat(), 1f)
                        },
                        fullWidth(dp(10)),
                    )
                }
                assetCard.addView(body, fullWidth(0))
                if (index == 0) {
                    column.addView(assetCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
                } else {
                    column.addView(assetCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
                }
            }
        }
    }

    private fun requireOnline(): Boolean {
        if (!settings.onlineFeaturesEnabled) {
            host.toast("请先开启「允许联网功能」")
            return false
        }
        return true
    }

    private fun probeMirror() {
        if (!requireOnline()) return
        val mode = settings.githubMirrorMode
        if (mode == GitHubMirrorMode.CUSTOM) {
            val liveText = customMirrorField?.text?.toString()?.trim()
            if (liveText != null) {
                if (liveText.isEmpty() || GitHubMirror.isValidCustomPrefix(liveText)) {
                    settings.githubMirrorCustomUrl = liveText
                } else {
                    host.toast("请先填写有效的 HTTPS 加速地址")
                    return
                }
            }
        }
        val custom = settings.githubMirrorCustomUrl
        if (mode == GitHubMirrorMode.CUSTOM && !GitHubMirror.isValidCustomPrefix(custom)) {
            host.toast("请先填写有效的 HTTPS 加速地址")
            return
        }
        val target = GitHubMirror.probeTarget(mode, custom)
        probeText = "正在测速…"
        rebuild()
        val ref = WeakReference(this)
        Thread({
            val res = AppUpdateManager.probeLatencyMs(target)
            val s = ref.get() ?: return@Thread
            s.host.activity.runOnUiThread {
                if (s.host.activity.isDestroyed || s.host.activity.isFinishing) return@runOnUiThread
                s.probeText =
                    res.fold(
                        onSuccess = { ms -> "连接正常 · 耗时 ${ms}ms" },
                        onFailure = { err -> "连接失败：${err.message ?: "请尝试切换镜像"}" },
                    )
                s.rebuild()
            }
        }, "wanwen-mirror-probe").apply { isDaemon = true }.start()
    }

    private fun checkAppUpdate() {
        if (!requireOnline()) return
        appBusy = true
        appStatusText = "正在检查应用更新…"
        setStatusInPlace(appStatusView, appStatusText)
        val appCtx = ctx.applicationContext
        val ref = WeakReference(this)
        Thread({
            val res = AppUpdateManager.checkLatest(appCtx)
            val s = ref.get() ?: return@Thread
            s.host.activity.runOnUiThread {
                if (s.host.activity.isDestroyed || s.host.activity.isFinishing) return@runOnUiThread
                s.appBusy = false
                s.appStatusText =
                    res.fold(
                        onSuccess = { manifest ->
                            s.appManifest = manifest
                            s.settings.appLastCheckAt = System.currentTimeMillis()
                            val curCode = AppUpdateManager.currentVersionCode(appCtx)
                            if (AppUpdateLogic.isNewerVersion(manifest, curCode, Build.VERSION.SDK_INT)) {
                                s.settings.lastFoundAppVersionCode = manifest.versionCode
                                s.settings.lastFoundAppVersionName = manifest.versionName
                                s.settings.lastFoundAppChangelog = manifest.changelog
                                "发现新版本 ${manifest.versionName}"
                            } else {
                                s.settings.lastFoundAppVersionCode = 0
                                s.settings.lastFoundAppVersionName = ""
                                s.settings.lastFoundAppChangelog = ""
                                "已是最新版本"
                            }
                        },
                        onFailure = {
                            "检查失败，请切换线路重试"
                        },
                    )
                s.rebuild()
            }
        }, "wanwen-check-app").apply { isDaemon = true }.start()
    }

    private fun confirmAndInstallApp(manifest: AppReleaseManifest) {
        val asset = AppUpdateLogic.selectApkForAbis(manifest, Build.SUPPORTED_ABIS.toList())
        if (asset == null) {
            host.toast("暂无适配当前设备的安装包")
            return
        }
        val mb = if (asset.sizeBytes > 0L) "（约 ${"%.1f".format(asset.sizeBytes / (1024f * 1024f))} MB）" else ""
        WanwenDialog.show(
            ctx,
            "更新至 ${manifest.versionName}",
            "${manifest.changelog.ifBlank { "包含功能优化与问题修复。" }}\n\n将下载安装包${mb}，下载后自动校验安全性。",
            confirm = "下载安装",
        ) {
            appBusy = true
            appDownloadProgress = "准备下载…"
            appStatusText = appDownloadProgress
            setStatusInPlace(appStatusView, appStatusText)
            val appCtx = ctx.applicationContext
            val ref = WeakReference(this)
            Thread({
                val res =
                    AppUpdateManager.downloadAndVerify(appCtx, asset, manifest.versionCode) { done, total ->
                        val text =
                            if (total > 0L) {
                                val pct = ((done * 100L) / total).coerceIn(0L, 100L)
                                "正在下载并校验… ${pct}%"
                            } else {
                                "正在下载并校验… ${done / 1024L} KB"
                            }
                        ref.get()?.host?.activity?.runOnUiThread {
                            val s = ref.get() ?: return@runOnUiThread
                            if (!s.host.activity.isDestroyed && !s.host.activity.isFinishing) {
                                s.appDownloadProgress = text
                                s.appStatusText = text
                                s.setStatusInPlace(s.appStatusView, text)
                            }
                        }
                    }
                val s = ref.get() ?: return@Thread
                s.host.activity.runOnUiThread {
                    if (s.host.activity.isDestroyed || s.host.activity.isFinishing) return@runOnUiThread
                    s.appBusy = false
                    s.appDownloadProgress = ""
                    res.fold(
                        onSuccess = { apk ->
                            s.appStatusText = "安装包校验通过，正在打开系统安装程序"
                            if (!AppUpdateManager.canInstallPackages(s.ctx)) {
                                s.pendingInstallApk = apk
                                s.host.toast("请先允许「安装未知应用」权限")
                                runCatching { s.host.activity.startActivity(AppUpdateManager.installPermissionIntent(s.ctx)) }
                            } else {
                                AppUpdateManager.launchInstaller(s.ctx, apk)
                                    .onFailure { s.host.toast(it.message ?: "无法打开系统安装程序") }
                            }
                        },
                        onFailure = { err ->
                            s.appStatusText = err.message ?: "下载或校验失败"
                            s.host.toast(s.appStatusText)
                        },
                    )
                    s.rebuild()
                }
            }, "wanwen-download-app").apply { isDaemon = true }.start()
        }
    }

    private fun checkDictUpdates() {
        if (!requireOnline()) return
        dictBusy = true
        dictStatusText = "正在检查基础与联想词库…"
        setStatusInPlace(dictStatusView, dictStatusText)
        val appCtx = ctx.applicationContext
        val ref = WeakReference(this)
        Thread({
            val summary = DictUpdateManager.checkAndApplyUpdates(appCtx, includeSubscriptions = true)
            val s = ref.get() ?: return@Thread
            s.host.activity.runOnUiThread {
                if (s.host.activity.isDestroyed || s.host.activity.isFinishing) return@runOnUiThread
                s.dictBusy = false
                s.dictStatusText =
                    when {
                        summary.totalUpdated > 0 -> "已更新 ${summary.totalUpdated} 份词库"
                        summary.manifestError != null -> "词库检查失败：${summary.manifestError}"
                        else -> "词库已是最新"
                    }
                s.rebuild()
            }
        }, "wanwen-check-dict").apply { isDaemon = true }.start()
    }

    private fun checkModelUpdates() {
        if (!requireOnline()) return
        modelBusy = true
        modelStatusText = "正在检查语言模型…"
        setStatusInPlace(modelStatusView, modelStatusText)
        val appCtx = ctx.applicationContext
        val ref = WeakReference(this)
        Thread({
            val res = ModelUpdateManager.checkLatest(appCtx)
            val s = ref.get() ?: return@Thread
            s.host.activity.runOnUiThread {
                if (s.host.activity.isDestroyed || s.host.activity.isFinishing) return@runOnUiThread
                s.modelBusy = false
                res.fold(
                    onSuccess = { list ->
                        s.modelItems = list
                        s.settings.modelLastCheckAt = System.currentTimeMillis()
                        val installedShas = ModelUpdateManager.installedModelSha256s(appCtx)
                        val installedVersions = ModelUpdateManager.installedModelVersions(appCtx)
                        val curCode = AppUpdateManager.currentVersionCode(appCtx)
                        val availCount = list.count { ModelUpdateLogic.isUpdateAvailable(it, installedShas, installedVersions, curCode) }
                        s.settings.lastFoundModelUpdateCount = availCount
                        s.modelStatusText =
                            when {
                                list.isEmpty() -> "暂无可用在线模型"
                                availCount > 0 -> "发现 ${availCount} 项可更新模型（共 ${list.size} 项）"
                                else -> "在线模型均已最新（共 ${list.size} 项）"
                            }
                    },
                    onFailure = { err ->
                        s.modelStatusText = "检查模型失败：${err.message ?: "请切换线路重试"}"
                    },
                )
                s.rebuild()
            }
        }, "wanwen-check-model").apply { isDaemon = true }.start()
    }

    private fun downloadModel(item: ModelUpdateItem) {
        if (!requireOnline()) return
        modelBusy = true
        modelStatusText = "正在下载并校验模型「${item.name}」…"
        setStatusInPlace(modelStatusView, modelStatusText)
        val appCtx = ctx.applicationContext
        val ref = WeakReference(this)
        Thread({
            val res =
                ModelUpdateManager.downloadAndInstall(appCtx, item) { done, total ->
                    if (total > 0L) {
                        val pct = ((done * 100L) / total).coerceIn(0L, 100L)
                        val text = "正在下载「${item.name}」… ${pct}%"
                        ref.get()?.host?.activity?.runOnUiThread {
                            val s = ref.get() ?: return@runOnUiThread
                            if (!s.host.activity.isDestroyed && !s.host.activity.isFinishing) {
                                s.modelStatusText = text
                                s.setStatusInPlace(s.modelStatusView, text)
                            }
                        }
                    }
                }
            val s = ref.get() ?: return@Thread
            s.host.activity.runOnUiThread {
                if (s.host.activity.isDestroyed || s.host.activity.isFinishing) return@runOnUiThread
                s.modelBusy = false
                res.fold(
                    onSuccess = { name ->
                        val installedShas = ModelUpdateManager.installedModelSha256s(appCtx)
                        val installedVersions = ModelUpdateManager.installedModelVersions(appCtx)
                        val curCode = AppUpdateManager.currentVersionCode(appCtx)
                        s.settings.lastFoundModelUpdateCount =
                            s.modelItems.count { ModelUpdateLogic.isUpdateAvailable(it, installedShas, installedVersions, curCode) }
                        s.modelStatusText = "模型「${name}」已下载并启用"
                        s.host.toast("模型已启用")
                    },
                    onFailure = { err ->
                        s.modelStatusText = "模型更新失败：${err.message ?: "请重试"}"
                        s.host.toast(s.modelStatusText)
                    },
                )
                s.rebuild()
            }
        }, "wanwen-download-model").apply { isDaemon = true }.start()
    }
}
