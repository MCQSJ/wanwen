/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import android.content.Intent
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.sync.LocalBackupManager
import com.osfans.trime.wanwen.account.AccountStore
import com.osfans.trime.wanwen.pack.PackKind
import com.osfans.trime.wanwen.pack.PackRegistry
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import com.osfans.trime.wanwen.sync.SyncEngine
import com.osfans.trime.wanwen.ui2.AppHost
import com.osfans.trime.wanwen.ui2.SettingsGroup
import com.osfans.trime.wanwen.ui2.SquircleCard
import com.osfans.trime.wanwen.ui2.WanwenAppUi
import com.osfans.trime.wanwen.ui2.WanwenButtonStyle
import com.osfans.trime.wanwen.ui2.WanwenScreen
import com.osfans.trime.wanwen.ui2.WanwenTheme
import com.osfans.trime.wanwen.ui2.fullWidth
import com.osfans.trime.wanwen.ui2.pageTitle
import com.osfans.trime.wanwen.ui2.sectionHeader
import com.osfans.trime.wanwen.ui2.text
import com.osfans.trime.wanwen.ui2.wanwenButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 我的 Tab：账号与云同步 / 词库与数据 / 关于万文，所有行统一 32dp 彩色徽章 */
class MeScreen(
    host: AppHost,
    private val onLogin: () -> Unit,
    private val onLoggedOut: () -> Unit,
) : WanwenScreen(host, "me", isRoot = true) {
    private val account = AccountStore(ctx)
    private val settings = WanwenSettings(ctx)

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        column.addView(ctx.pageTitle("我的"))

        column.addView(ctx.sectionHeader("账号与云同步"), fullWidth(0))
        val topCard = SquircleCard(ctx, paddingDp = 14)
        val avatar =
            android.widget.FrameLayout(ctx).apply {
                background = shape(ctx, WanwenTheme.jellyGreen, 999f)
                addView(
                    iconView(ctx, WanwenIcon.USER, 22, 0xFFFFFFFF.toInt()),
                    android.widget.FrameLayout.LayoutParams(dp(22), dp(22), android.view.Gravity.CENTER),
                )
            }
        val avatarParams =
            LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                marginEnd = dp(14)
            }
        val textCol =
            ctx.column().apply {
                addView(ctx.text(syncSummaryTitle(), WanwenTheme.section, WanwenTheme.ink))
                addView(
                    ctx.text(syncSummarySubtitle(), WanwenTheme.caption, WanwenTheme.inkSecondary),
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(3) },
                )
            }
        val arrow = iconView(ctx, WanwenIcon.CHEVRON_RIGHT, WanwenTheme.D_ICON_S, WanwenTheme.inkTertiary)
        val topRow =
            row().apply {
                minimumHeight = dp(56)
                isClickable = true
                isFocusable = true
                background = pressable(ctx, WanwenTheme.card, 0x0C141518, 14f)
                setOnClickListener { host.navigate("me/sync") }
                addView(avatar, avatarParams)
                addView(
                    textCol,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        marginEnd = dp(8)
                    },
                )
                addView(
                    arrow,
                    LinearLayout.LayoutParams(dp(WanwenTheme.D_ICON_S), dp(WanwenTheme.D_ICON_S)).apply {
                        gravity = android.view.Gravity.CENTER_VERTICAL
                    },
                )
            }
        topCard.addView(topRow, fullWidth(0))
        column.addView(topCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("数据与维护"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val dataCard = HyperCardGroup(ctx)
        val curCode = com.osfans.trime.wanwen.config.AppUpdateManager.currentVersionCode(ctx)
        val hasNewApp =
            settings.onlineFeaturesEnabled &&
                settings.lastFoundAppVersionCode > curCode &&
                settings.ignoredAppVersionCode != settings.lastFoundAppVersionCode
        val hasNewModel =
            settings.onlineFeaturesEnabled && settings.lastFoundModelUpdateCount > 0
        dataCard.addNavRow(
            title = "在线与更新",
            subtitle = "管理联网权限与在线更新",
            badgeIcon = if (settings.onlineFeaturesEnabled) WanwenIcon.UPDATE else WanwenIcon.CLOUD_OFF,
            badgeColor = if (settings.onlineFeaturesEnabled) WanwenTheme.jellyBlue else WanwenTheme.jellySlate,
            status =
                when {
                    hasNewApp -> "有新版本"
                    hasNewModel -> "有更新"
                    settings.onlineFeaturesEnabled -> "已开启"
                    else -> "未开启"
                },
            statusAccent = settings.onlineFeaturesEnabled || hasNewApp || hasNewModel,
            statusPill = false,
        ) { host.navigate("me/updates") }
        dataCard.addNavRow(
            title = "本地加密备份与恢复",
            subtitle = "将词库与设置加密备份至本机",
            badgeIcon = WanwenIcon.BACKUP,
            badgeColor = WanwenTheme.jellyAmber,
        ) { host.navigate("me/backup") }
        val batteryFree = com.osfans.trime.wanwen.BatteryOptimizationHelper.isIgnoring(ctx)
        val notifOn = androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        val coreReady = batteryFree && notifOn
        dataCard.addNavRow(
            title = "权限与后台",
            subtitle = "管理后台运行与功能权限",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = if (coreReady) WanwenTheme.jellyViolet else WanwenTheme.jellyCoral,
            status = if (coreReady) "已开启" else "待设置",
            statusAccent = coreReady,
        ) { host.navigate("me/background") }
        dataCard.addNavRow(
            title = "导出诊断日志",
            badgeIcon = WanwenIcon.BUG,
            badgeColor = WanwenTheme.jellySlate,
        ) { host.navigate("me/about/logs") }
        column.addView(dataCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("关于万文"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val about = HyperCardGroup(ctx)
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
        about.addNavRow(
            title = "关于万文",
            subtitle = "查看版本信息与隐私说明",
            badgeIcon = WanwenIcon.INFO,
            badgeColor = WanwenTheme.jellySlate,
            status = version,
        ) { host.navigate("me/about") }
        column.addView(about, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun syncSummaryTitle(): String =
        when (settings.syncMode) {
            WanwenSettings.SYNC_MODE_WEBDAV -> if (settings.webdavUrl.isBlank()) "WebDAV 未配置" else "WebDAV 云同步"
            WanwenSettings.SYNC_MODE_WANWEN -> if (account.isLoggedIn) account.username else "万文服务未登录"
            else -> "云同步未开启"
        }

    private fun syncSummarySubtitle(): String =
        when (settings.syncMode) {
            WanwenSettings.SYNC_MODE_WEBDAV ->
                if (settings.webdavUrl.isBlank()) "点击配置同步服务" else "已连接，${lastSyncLabel()}"
            WanwenSettings.SYNC_MODE_WANWEN ->
                if (account.isLoggedIn) lastSyncLabel() else "点击登录并开启同步"
            else -> "同步设置、词库与常用短语"
        }

    private fun lastSyncLabel(): String {
        val last = account.lastSyncAt
        if (last <= 0L) return "尚未同步"
        return "上次同步 ${SimpleDateFormat("HH:mm", Locale.US).format(Date(last))}"
    }
}

/** 云同步中心：同步方式动态展开 + 前置依赖门控，未配置不报错 */
class SyncSettingsScreen(
    host: AppHost,
) : WanwenScreen(host, "me/sync", isRoot = false, title = "云同步中心") {
    private val settings = WanwenSettings(ctx)
    private val account = AccountStore(ctx)
    private var syncing = false

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        val rawMode = settings.syncMode
        // 「万文服务」尚未开放：若历史配置落在万文服务，回退展示为关闭状态
        val mode = if (rawMode == WanwenSettings.SYNC_MODE_WANWEN) WanwenSettings.SYNC_MODE_CLOSED else rawMode
        val modes = listOf("关闭", "万文服务", "WebDAV")
        val modeIdx = if (mode == WanwenSettings.SYNC_MODE_WEBDAV) 2 else 0
        val modeCard = HyperCardGroup(ctx)
        modeCard.addSegmentedBlock(
            title = "同步方式",
            items = modes,
            selected = modeIdx,
            disabledIndices = setOf(1),
        ) { idx ->
            val next =
                when (idx) {
                    2 -> WanwenSettings.SYNC_MODE_WEBDAV
                    else -> WanwenSettings.SYNC_MODE_CLOSED
                }
            if (settings.syncMode != next) {
                settings.syncMode = next
                rebuild()
            }
        }
        column.addView(modeCard, fullWidth(0))

        when (mode) {
            WanwenSettings.SYNC_MODE_WEBDAV -> buildWebdav()
            else -> buildClosed()
        }
        buildClipboardDependency()
    }

    private fun buildClosed() {
        val card = HyperCardGroup(ctx)
        card.addAlignedRow(
            "云同步已关闭",
            subtitle = "配置、词库与常用语仅保存在本机",
        )
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildWanwen() {
        val card = HyperCardGroup(ctx)
        card.addEditRow(
            title = "服务器地址",
            value = account.baseUrl.ifBlank { "未配置" },
        ) {
            textInputSheet(ctx, "服务器地址", account.baseUrl, allowEmpty = true) { value ->
                account.baseUrl = value.trim()
                settings.serverBaseUrl = value.trim()
                rebuild()
            }
        }
        if (account.isLoggedIn) {
            card.addAlignedRow(
                title = "账号登录",
                trailing =
                    ctx.text(
                        "${account.username} · 已登录",
                        WanwenTheme.label,
                        WanwenTheme.accentText,
                    ),
            ) { logoutConfirm() }
        } else {
            card.addAlignedRow(
                title = "账号登录",
                trailing = ctx.text("未登录", WanwenTheme.label, WanwenTheme.inkSecondary),
            ) {
                runCatching {
                    host.activity.startActivity(Intent(host.activity, com.osfans.trime.wanwen.LoginActivity::class.java))
                }
            }
        }
        val logged = account.isLoggedIn
        card.addActionRow(
            title = if (syncing) "正在同步" else "立即同步",
            subtitle = if (logged) syncStatusText() else "请先登录账号",
            actionLabel = if (syncing) "同步中" else "同步",
            primaryAction = true,
            enabled = logged && !syncing,
        ) { startSync() }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildWebdav() {
        val card = HyperCardGroup(ctx)
        card.addEditRow(
            title = "WebDAV 地址",
            value = settings.webdavUrl.ifBlank { "未配置" },
        ) {
            textInputSheet(ctx, "WebDAV 地址", settings.webdavUrl, allowEmpty = true) { value ->
                settings.webdavUrl = value.trim()
                rebuild()
            }
        }
        card.addEditRow(
            title = "账号",
            value = settings.webdavUser.ifBlank { "未配置" },
        ) {
            textInputSheet(ctx, "WebDAV 账号", settings.webdavUser, allowEmpty = true) { value ->
                settings.webdavUser = value
                rebuild()
            }
        }
        card.addEditRow(
            title = "密码",
            value = if (settings.webdavPassword.isBlank()) "未配置" else "已保存",
        ) {
            textInputSheet(ctx, "WebDAV 密码或应用口令", settings.webdavPassword, password = true, allowEmpty = true) { value ->
                settings.webdavPassword = value
                rebuild()
            }
        }
        card.addEditRow(
            title = "同步加密口令",
            value = if (settings.syncPassphrase.isBlank()) "未加密" else "已设置",
        ) { settingPassphrase { rebuild() } }
        card.addActionRow(
            title = "连通性测试",
            subtitle = if (settings.webdavUrl.isBlank()) "请先填写地址" else "测试服务器连接",
            actionLabel = "测试",
            enabled = settings.webdavUrl.isNotBlank(),
        ) { testWebdav() }
        val ready = settings.webdavUrl.isNotBlank()
        card.addActionRow(
            title = if (syncing) "正在同步" else "立即同步",
            subtitle = if (ready) syncStatusText() else "请先填写地址",
            actionLabel = if (syncing) "同步中" else "同步",
            primaryAction = true,
            enabled = ready && !syncing,
        ) { startSync() }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildClipboardDependency() {
        val card = HyperCardGroup(ctx)
        card.addSwitchRow(
            title = "跨设备剪贴板同步",
            subtitle = "敬请期待",
            checked = false,
            enabled = false,
        ) { }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun syncStatusText(): String {
        if (syncing) return "正在同步…"
        if (settings.syncMode == WanwenSettings.SYNC_MODE_WANWEN && !account.isLoggedIn) return "请先登录账号"
        if (settings.syncMode == WanwenSettings.SYNC_MODE_WEBDAV && settings.webdavUrl.isBlank()) return "请先填写地址"
        if (account.lastSyncError.isNotEmpty()) return "上次同步失败"
        val last = account.lastSyncAt
        if (last <= 0L) return "尚未同步"
        return "上次同步 ${SimpleDateFormat("M 月 d 日 HH:mm", Locale.US).format(Date(last))}"
    }

    private fun logoutConfirm() {
        WanwenDialog.show(
            ctx,
            "退出登录",
            "本机词库与常用语保留，不再自动同步。",
            confirm = "退出",
            destructive = true,
        ) {
            account.logout()
            rebuild()
        }
    }

    private fun startSync() {
        if (syncing) return
        syncing = true
        rebuild()
        Thread {
            val outcome = SyncEngine(ctx).syncAll()
            if (!outcome.ok && outcome.message.isNotBlank()) {
                // 只有真正尝试过同步才记录失败原因；未配置/未登录错误不写入
                if (outcome.message != "未登录" && outcome.message != "请先登录账号" && outcome.message != "云同步未开启" && outcome.message != "WebDAV 未配置") {
                    account.lastSyncError = outcome.message
                }
            }
            host.activity.runOnUiThread {
                if (host.activity.isDestroyed || host.activity.isFinishing) return@runOnUiThread
                syncing = false
                rebuild()
                host.toast(if (outcome.ok) "同步完成" else outcome.message.ifBlank { "同步失败" })
            }
        }.start()
    }

    private fun testWebdav() {
        if (!settings.onlineFeaturesEnabled) {
            host.toast("当前处于纯离线模式，请先前往「我的 → 在线与更新」开启")
            return
        }
        val url = settings.webdavUrl
        if (url.isBlank()) {
            host.toast("请先填写 WebDAV 地址")
            return
        }
        host.toast("正在测试连接")
        val user = settings.webdavUser
        val pass = settings.webdavPassword
        val screenRef = java.lang.ref.WeakReference(this)
        Thread({
            val ok = runCatching { com.osfans.trime.wanwen.sync.WebDavClient(url, user, pass).ping() }.getOrDefault(false)
            val screen = screenRef.get() ?: return@Thread
            screen.host.activity.runOnUiThread {
                if (!screen.host.activity.isDestroyed && !screen.host.activity.isFinishing) {
                    screen.host.toast(if (ok) "连接成功" else "连接失败")
                }
            }
        }, "wanwen-webdav-ping").apply { isDaemon = true }.start()
    }

    private fun settingPassphrase(after: () -> Unit) {
        textInputSheet(ctx, "同步口令", "", password = true, allowEmpty = false) { value ->
            settings.syncPassphrase = value
            after()
        }
    }
}

/** 本地加密备份：与云同步彻底解耦，先选文件再输口令，卡片内常驻状态与本机记录 */
class BackupScreen(
    host: AppHost,
) : WanwenScreen(host, "me/backup", isRoot = false, title = "本地备份") {
    private data class ActionNotice(
        val ok: Boolean,
        val title: String,
        val detail: String,
        val copyPath: String? = null,
    )

    private var lastNotice: ActionNotice? = null
    private var busy: Boolean = false

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun backupDir(): java.io.File = ctx.getExternalFilesDir(null) ?: ctx.filesDir

    private fun listLocalBackups(): List<java.io.File> =
        backupDir()
            .listFiles { f -> f.isFile && f.name.endsWith(".wanwen-backup") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    private fun formatSize(bytes: Long): String =
        when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        }

    private fun formatTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

    private fun copyPath(path: String) {
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("wanwen-backup", path))
        host.toast("已复制备份路径")
    }

    private fun runExport() {
        if (busy) return
        textInputSheet(ctx, "设置备份口令", "", password = true, allowEmpty = false) { pass ->
            busy = true
            rebuild()
            val appCtx = ctx.applicationContext
            val screenRef = java.lang.ref.WeakReference(this)
            Thread({
                val result = LocalBackupManager.export(appCtx, pass)
                val screen = screenRef.get() ?: return@Thread
                screen.host.activity.runOnUiThread {
                    if (screen.host.activity.isDestroyed || screen.host.activity.isFinishing) return@runOnUiThread
                    screen.busy = false
                    val file = result.getOrNull()
                    screen.lastNotice =
                        if (file != null) {
                            ActionNotice(
                                ok = true,
                                title = "已导出 ${file.name}",
                                detail = "${screen.formatSize(file.length())} · 已保存至本机备份目录（点此复制路径）",
                                copyPath = file.absolutePath,
                            )
                        } else {
                            ActionNotice(
                                ok = false,
                                title = "导出失败",
                                detail = result.exceptionOrNull()?.message ?: "无法写入本机存储",
                            )
                        }
                    screen.rebuild()
                }
            }, "wanwen-backup-export").apply { isDaemon = true }.start()
        }
    }

    private fun runImportFromUri(
        uri: android.net.Uri,
        displayName: String,
    ) {
        if (busy) return
        textInputSheet(ctx, "输入备份口令", "", password = true, allowEmpty = false) { pass ->
            busy = true
            rebuild()
            val appCtx = ctx.applicationContext
            val screenRef = java.lang.ref.WeakReference(this)
            Thread({
                val result = LocalBackupManager.importFromUri(appCtx, uri, pass)
                val screen = screenRef.get() ?: return@Thread
                screen.host.activity.runOnUiThread {
                    if (screen.host.activity.isDestroyed || screen.host.activity.isFinishing) return@runOnUiThread
                    screen.busy = false
                    val ok = result.getOrNull() == true
                    screen.lastNotice =
                        if (ok) {
                            ActionNotice(
                                ok = true,
                                title = "已从 $displayName 恢复",
                                detail = "个人词库、常用语与输入偏好已恢复",
                            )
                        } else {
                            ActionNotice(
                                ok = false,
                                title = "恢复失败",
                                detail = "口令错误或备份文件已损坏，请核对后重试",
                            )
                        }
                    screen.rebuild()
                }
            }, "wanwen-backup-import").apply { isDaemon = true }.start()
        }
    }

    private fun rebuild() {
        column.removeAllViews()
        val files = listLocalBackups()

        if (lastNotice != null) {
            val notice = lastNotice!!
            val noticeCard = HyperCardGroup(ctx)
            noticeCard.addAlignedRow(
                title = notice.title,
                subtitle = notice.detail,
                badgeIcon = if (notice.ok) WanwenIcon.CHECK_CIRCLE else WanwenIcon.ALERT,
                badgeColor = if (notice.ok) WanwenTheme.jellyGreen else WanwenTheme.jellyCoral,
                onClick = notice.copyPath?.let { p -> { copyPath(p) } },
            )
            column.addView(noticeCard, fullWidth(0))
            column.addView(ctx.sectionHeader("备份与恢复"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        } else {
            column.addView(ctx.sectionHeader("备份与恢复"), fullWidth(0))
        }
        val actionCard = HyperCardGroup(ctx)
        actionCard.addActionRow(
            title = "导出加密备份",
            subtitle = if (busy) "正在处理中…" else "设置口令并导出至本机存储",
            badgeIcon = WanwenIcon.EXPORT,
            badgeColor = WanwenTheme.jellyBlue,
            actionLabel = "导出",
            primaryAction = true,
            enabled = !busy,
            onClick = { runExport() },
        )
        actionCard.addActionRow(
            title = "从备份文件恢复",
            subtitle = if (busy) "正在处理中…" else "选择本机备份文件并输入口令还原",
            badgeIcon = WanwenIcon.IMPORT,
            badgeColor = WanwenTheme.jellyAmber,
            actionLabel = "恢复",
            enabled = !busy,
            onClick = {
                if (!busy) {
                    host.pickFile("*/*") { uri ->
                        runImportFromUri(uri, uri.lastPathSegment?.substringAfterLast('/') ?: "所选文件")
                    }
                }
            },
        )
        column.addView(actionCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("本机备份记录"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val historyCard = HyperCardGroup(ctx)
        if (files.isEmpty()) {
            historyCard.addEmptyRow(
                icon = WanwenIcon.BACKUP,
                title = "暂无本机备份",
                subtitle = "点击上方「导出加密备份」即可创建",
            )
        } else {
            files.take(10).forEach { file ->
                val trailingBox =
                    LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        addView(
                            ActionPillView(ctx, "恢复", primary = true).apply {
                                isClickable = true
                                isFocusable = true
                                setOnClickListener {
                                    runImportFromUri(android.net.Uri.fromFile(file), file.name)
                                }
                            },
                        )
                        val deleteBtn =
                            iconActionButton(ctx, WanwenIcon.TRASH, "删除备份", tint = WanwenTheme.jellyCoral) {
                                WanwenDialog.show(
                                    context = ctx,
                                    title = "删除备份文件",
                                    body = "将永久删除 ${file.name}，无法撤销。",
                                    confirm = "删除",
                                    destructive = true,
                                ) {
                                    if (file.delete()) {
                                        lastNotice =
                                            ActionNotice(
                                                ok = true,
                                                title = "已删除备份",
                                                detail = file.name,
                                            )
                                    }
                                    rebuild()
                                }
                            }
                        addView(
                            deleteBtn,
                            LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                                marginStart = dp(6)
                            },
                        )
                    }
                historyCard.addAlignedRow(
                    title = file.name,
                    subtitle = "${formatTime(file.lastModified())} · ${formatSize(file.length())}",
                    trailing = trailingBox,
                )
            }
        }
        column.addView(historyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }
}

/** 权限与后台：统一管理电池优化、通知、悬浮窗与麦克风权限，样式与 HyperOS ui2 完全一致 */
class BackgroundRunScreen(
    host: AppHost,
) : WanwenScreen(host, "me/background", isRoot = false, title = "权限与后台") {
    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        val ignoringBattery = com.osfans.trime.wanwen.BatteryOptimizationHelper.isIgnoring(ctx)
        val notifOn = androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        val overlayOn =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                android.provider.Settings.canDrawOverlays(ctx)
            } else {
                true
            }
        val micOn =
            androidx.core.content.ContextCompat.checkSelfPermission(
                ctx,
                android.Manifest.permission.RECORD_AUDIO,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        column.addView(ctx.sectionHeader("系统权限"), fullWidth(0))
        val permRow1 =
            ctx.bentoPairRow(
                left =
                    permissionTile(
                        title = "忽略电池优化",
                        desc = "保障后台同步与自动更新稳定完成",
                        granted = ignoringBattery,
                    ) {
                        com.osfans.trime.wanwen.BatteryOptimizationHelper.openBatteryOptimization(ctx)
                    },
                right =
                    permissionTile(
                        title = "通知权限",
                        desc = "可选 · 显示词库准备与更新进度",
                        granted = notifOn,
                    ) { requestOrOpenNotificationSettings(notifOn) },
            )
        column.addView(permRow1, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        val permRow2 =
            ctx.bentoPairRow(
                left =
                    permissionTile(
                        title = "悬浮窗权限",
                        desc = "悬浮键盘与横屏自动悬浮所需",
                        granted = overlayOn,
                    ) { openOverlaySettings() },
                right =
                    permissionTile(
                        title = "麦克风权限",
                        desc = "语音输入与在线语音识别所需",
                        granted = micOn,
                    ) {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M && !micOn) {
                            val prefs = ctx.getSharedPreferences("wanwen_perm_flags", android.content.Context.MODE_PRIVATE)
                            val askedBefore = prefs.getBoolean("mic_requested", false)
                            if (askedBefore && !host.activity.shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)) {
                                host.toast("请在应用权限设置中允许麦克风")
                                com.osfans.trime.wanwen.BatteryOptimizationHelper.openAppDetails(ctx)
                            } else {
                                prefs.edit().putBoolean("mic_requested", true).apply()
                                host.activity.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 4012)
                            }
                        } else {
                            com.osfans.trime.wanwen.BatteryOptimizationHelper.openAppDetails(ctx)
                        }
                    },
            )
        column.addView(permRow2, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun permissionTile(
        title: String,
        desc: String,
        granted: Boolean,
        onClick: () -> Unit,
    ): SquircleCard =
        SquircleCard(ctx, paddingDp = 15).apply {
            isClickable = true
            isFocusable = true
            background = pressable(ctx, WanwenTheme.card, WanwenTheme.sunken, WanwenTheme.R_CARD)
            setOnClickListener { onClick() }
            addView(
                row().apply {
                    addView(
                        ctx.text(
                            if (granted) "已开启" else "去设置",
                            WanwenTheme.caption,
                            if (granted) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                        ).apply { maxLines = 1 },
                    )
                    addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                    addView(iconView(ctx, WanwenIcon.CHEVRON_RIGHT, 14, WanwenTheme.inkTertiary))
                },
                fullWidth(0),
            )
            addView(
                ctx.text(title, WanwenTheme.rowTitle, WanwenTheme.ink).apply { maxLines = 1 },
                fullWidth(dp(12)),
            )
            addView(
                ctx.text(desc, WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                fullWidth(dp(4)),
            )
        }

    private fun requestOrOpenNotificationSettings(granted: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU && !granted) {
            val prefs = ctx.getSharedPreferences("wanwen_perm_flags", android.content.Context.MODE_PRIVATE)
            val askedBefore = prefs.getBoolean("notif_requested", false)
            val canAsk =
                !askedBefore ||
                    host.activity.shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)
            if (canAsk) {
                prefs.edit().putBoolean("notif_requested", true).apply()
                host.activity.requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    com.osfans.trime.wanwen.WanwenWarmupService.REQ_NOTIFICATIONS,
                )
                return
            }
        }
        openNotificationSettings()
    }

    private fun openNotificationSettings() {
        val intent =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                }
            } else {
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = android.net.Uri.parse("package:${ctx.packageName}")
                }
            }
        runCatching { host.activity.startActivity(intent) }
            .onFailure { com.osfans.trime.wanwen.BatteryOptimizationHelper.openAppDetails(ctx) }
    }

    private fun openOverlaySettings() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) return
        val intent =
            Intent(
                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:${ctx.packageName}"),
            )
        runCatching { host.activity.startActivity(intent) }
            .onFailure { com.osfans.trime.wanwen.BatteryOptimizationHelper.openAppDetails(ctx) }
    }
}

/** 高级：内容资产与系统能力；一行一个入口，值写「现在有多少 / 开没开」 */
class AdvancedScreen(
    host: AppHost,
) : WanwenScreen(host, "me/advanced", isRoot = false, title = "高级") {
    private val card = HyperCardGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        val dicts = runCatching { com.osfans.trime.wanwen.pack.DictBridge.rows(ctx).size }.getOrDefault(0)
        val packs = runCatching { packRegistryOf(ctx).installed(PackKind.PLUGIN).size }.getOrDefault(0)
        val grammar = runCatching { GrammarPluginManager(ctx) }.getOrNull()
        val model = runCatching { grammar?.enabledEntry() }.getOrNull()
        val modelInfo = model?.let { runCatching { grammar?.describe(it) }.getOrNull() }
        card.addNavRow(
            title = "词库",
            subtitle = "内置基础词库与外部词库包",
            badgeIcon = WanwenIcon.BOOK,
            badgeColor = WanwenTheme.jellyGreen,
            status = "$dicts 个",
        ) { host.navigate("me/dicts") }
        card.addNavRow(
            title = "扩展",
            subtitle = "表情包与外部扩展包",
            badgeIcon = WanwenIcon.PUZZLE,
            badgeColor = WanwenTheme.jellyBlue,
            status = "$packs 个",
        ) { host.navigate("me/extensions") }
        card.addNavRow(
            title = "语言模型",
            subtitle =
                if (modelInfo != null) {
                    "${modelInfo.displayName} · ${modelInfo.sizeLabel}"
                } else {
                    "未启用 · 可启用内置模型或导入本地模型"
                },
            badgeIcon = WanwenIcon.MODEL_NETWORK,
            badgeColor = WanwenTheme.jellyViolet,
            status = modelInfo?.sourceLabel ?: "未启用",
        ) { host.navigate("me/models") }
        card.addNavRow(
            title = "密码自动填充",
            subtitle = "系统自动填充服务",
            badgeIcon = WanwenIcon.KEY_ROUND,
            badgeColor = WanwenTheme.jellySlate,
            status = if (autofillService(ctx) == null) "未配置" else "已配置",
        ) {
            host.navigate("me/autofill")
        }
        refreshHeader()
    }
}

/** 密码自动填充：展示当前状态与内联填充支持情况，并安全跳转系统设置（凭据不经过万文） */
class AutofillScreen(
    host: AppHost,
) : WanwenScreen(host, "me/autofill", isRoot = false, title = "密码自动填充") {
    private val card = HyperCardGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        refreshState()
    }

    override fun onShown() = refreshState()

    private fun refreshState() {
        card.removeAllViews()
        val service = autofillService(ctx)
        card.addAlignedRow(
            title = "当前服务",
            trailing =
                ctx.text(
                    service?.substringAfterLast('/') ?: "未配置",
                    WanwenTheme.label,
                    WanwenTheme.inkSecondary,
                ).apply { tabular() },
        )
        val inlineSupported = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
        card.addAlignedRow(
            title = "键盘内联填充",
            trailing =
                ctx.text(
                    if (inlineSupported) "已支持" else "需 Android 11+",
                    WanwenTheme.label,
                    WanwenTheme.inkSecondary,
                ),
        )
        card.addAlignedRow(
            title = "隐私保护",
            subtitle = "凭据由系统密码管理器渲染，万文不读取密码",
        )
        card.addActionRow(
            title = "系统自动填充设置",
            subtitle = "选择或切换密码管理器",
            actionLabel = "打开",
            primaryAction = true,
        ) {
            val direct = WanwenAppUi.openAutofillSettings(host.activity)
            if (!direct) host.toast("请在系统设置中搜索「自动填充」")
        }
    }
}

private fun autofillService(context: android.content.Context): String? =
    runCatching {
        Settings.Secure.getString(context.contentResolver, "autofill_service")
    }.getOrNull()?.takeIf { it.isNotBlank() }

private fun packRegistryOf(context: android.content.Context): PackRegistry =
    com.osfans.trime.wanwen.pack.PackBridge.registry(context)
