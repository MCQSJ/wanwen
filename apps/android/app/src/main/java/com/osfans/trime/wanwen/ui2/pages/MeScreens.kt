/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import android.content.Intent
import android.provider.Settings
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

        column.addView(ctx.sectionHeader("词库与数据"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val dataCard = HyperCardGroup(ctx)
        dataCard.addAlignedRow(
            title = "个人词库管理",
            subtitle = "词频、个人词与联想词",
            badgeIcon = WanwenIcon.LAYERS,
            badgeColor = WanwenTheme.jellySlate,
        ) { host.navigate("me/dicts") }
        dataCard.addAlignedRow(
            title = "本地加密备份与恢复",
            subtitle = "本机加密导出与还原输入法数据",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellyAmber,
        ) { host.navigate("me/backup") }
        val batteryFree = com.osfans.trime.wanwen.BatteryOptimizationHelper.isIgnoring(ctx)
        val notifOn = androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        val coreReady = batteryFree && notifOn
        dataCard.addAlignedRow(
            title = "权限与后台",
            subtitle = "电池优化、通知、悬浮窗与麦克风权限管理",
            badgeIcon = if (coreReady) WanwenIcon.CHECK_CIRCLE else WanwenIcon.SHIELD,
            badgeColor = if (coreReady) WanwenTheme.jellyGreen else WanwenTheme.jellyBlue,
            trailing =
                ctx.text(
                    if (coreReady) "已就绪" else "待完善",
                    WanwenTheme.label,
                    if (coreReady) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                ),
        ) { host.navigate("me/background") }
        dataCard.addAlignedRow(
            title = "导出诊断日志",
            badgeIcon = WanwenIcon.FILE_TEXT,
            badgeColor = WanwenTheme.jellySlate,
        ) { host.navigate("me/about/logs") }
        column.addView(dataCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("关于万文"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val about = HyperCardGroup(ctx)
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
        about.addAlignedRow(
            title = "版本号",
            badgeIcon = WanwenIcon.INFO,
            badgeColor = WanwenTheme.jellySlate,
            trailing = ctx.text(version, WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() },
        ) { host.navigate("me/about") }
        about.addAlignedRow(
            title = "开源协议",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellyGreen,
            trailing = ctx.text("GPL-3.0", WanwenTheme.label, WanwenTheme.inkSecondary),
        ) { host.navigate("me/about/license") }
        about.addAlignedRow(
            title = "项目主页",
            badgeIcon = WanwenIcon.GLOBE,
            badgeColor = WanwenTheme.jellyBlue,
        ) {
            runCatching {
                host.activity.startActivity(
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/MCQSJ/wanwen")),
                )
            }
        }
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
                if (settings.webdavUrl.isBlank()) "点击填写地址与账号" else "已连接 · ${lastSyncLabel()}"
            WanwenSettings.SYNC_MODE_WANWEN ->
                if (account.isLoggedIn) "万文服务 · ${lastSyncLabel()}" else "未登录 · 前往登录"
            else -> "支持万文服务、自建服务与 WebDAV"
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
        val mode = settings.syncMode
        val modes = listOf("关闭", "万文服务", "WebDAV")
        val modeIdx =
            when (mode) {
                WanwenSettings.SYNC_MODE_WANWEN -> 1
                WanwenSettings.SYNC_MODE_WEBDAV -> 2
                else -> 0
            }
        val modeCard = HyperCardGroup(ctx)
        modeCard.addView(
            ctx.hyperDropdownRow(
                "同步方式",
                modes[modeIdx],
                modes,
                modeIdx,
                badgeIcon = WanwenIcon.CLOUD,
                badgeColor = WanwenTheme.jellyBlue,
            ) { idx ->
                settings.syncMode =
                    when (idx) {
                        1 -> WanwenSettings.SYNC_MODE_WANWEN
                        2 -> WanwenSettings.SYNC_MODE_WEBDAV
                        else -> WanwenSettings.SYNC_MODE_CLOSED
                    }
                rebuild()
            },
            fullWidth(0),
        )
        column.addView(modeCard, fullWidth(0))

        when (mode) {
            WanwenSettings.SYNC_MODE_WANWEN -> buildWanwen()
            WanwenSettings.SYNC_MODE_WEBDAV -> buildWebdav()
            else -> buildClosed()
        }
        buildClipboardDependency(mode)
    }

    private fun buildClosed() {
        val card = HyperCardGroup(ctx)
        card.addAlignedRow(
            "云同步已关闭",
            subtitle = "配置、词库与常用语仅保存在本机",
            badgeIcon = WanwenIcon.CLOUD_OFF,
            badgeColor = WanwenTheme.jellySlate,
        )
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildWanwen() {
        val card = HyperCardGroup(ctx)
        card.addAlignedRow(
            "服务器地址",
            subtitle = account.baseUrl.ifBlank { "未配置" },
            badgeIcon = WanwenIcon.GLOBE,
            badgeColor = WanwenTheme.jellyBlue,
        ) {
            textInputSheet(ctx, "服务器地址", account.baseUrl, allowEmpty = true) { value ->
                account.baseUrl = value.trim()
                settings.serverBaseUrl = value.trim()
                rebuild()
            }
        }
        if (account.isLoggedIn) {
            card.addAlignedRow(
                "账号登录",
                subtitle = "${account.username} · 已登录",
                badgeIcon = WanwenIcon.USER,
                badgeColor = WanwenTheme.jellyGreen,
            ) { logoutConfirm() }
        } else {
            card.addAlignedRow(
                "账号登录",
                subtitle = "未登录",
                badgeIcon = WanwenIcon.USER,
                badgeColor = WanwenTheme.jellyGreen,
            ) {
                runCatching {
                    host.activity.startActivity(Intent(host.activity, com.osfans.trime.wanwen.LoginActivity::class.java))
                }
            }
        }
        val logged = account.isLoggedIn
        val syncRow =
            card.addAlignedRow(
                title = if (syncing) "正在同步" else "立即同步",
                subtitle = if (logged) syncStatusText() else "请先登录账号",
                badgeIcon = WanwenIcon.REFRESH,
                badgeColor = WanwenTheme.jellyBlue,
            ) { if (logged && !syncing) startSync() }
        if (!logged) {
            syncRow.alpha = 0.45f
            syncRow.isClickable = false
            syncRow.setOnClickListener(null)
        }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildWebdav() {
        val card = HyperCardGroup(ctx)
        card.addAlignedRow(
            "WebDAV 地址",
            subtitle = settings.webdavUrl.ifBlank { "未配置" },
            badgeIcon = WanwenIcon.CLOUD,
            badgeColor = WanwenTheme.jellyBlue,
        ) {
            textInputSheet(ctx, "WebDAV 地址", settings.webdavUrl, allowEmpty = true) { value ->
                settings.webdavUrl = value.trim()
                rebuild()
            }
        }
        card.addAlignedRow(
            "账号",
            subtitle = settings.webdavUser.ifBlank { "未配置" },
            badgeIcon = WanwenIcon.USER,
            badgeColor = WanwenTheme.jellyBlue,
        ) {
            textInputSheet(ctx, "WebDAV 账号", settings.webdavUser, allowEmpty = true) { value ->
                settings.webdavUser = value
                rebuild()
            }
        }
        card.addAlignedRow(
            "密码",
            subtitle = if (settings.webdavPassword.isBlank()) "未配置" else "已保存",
            badgeIcon = WanwenIcon.LOCK,
            badgeColor = WanwenTheme.jellySlate,
        ) {
            textInputSheet(ctx, "WebDAV 密码或应用口令", settings.webdavPassword, password = true, allowEmpty = true) { value ->
                settings.webdavPassword = value
                rebuild()
            }
        }
        card.addAlignedRow(
            "同步加密口令",
            subtitle = if (settings.syncPassphrase.isBlank()) "未加密" else "已设置 · 加密同步",
            badgeIcon = WanwenIcon.KEY,
            badgeColor = WanwenTheme.jellyViolet,
        ) { settingPassphrase { rebuild() } }
        card.addAlignedRow(
            "连通性测试",
            subtitle = if (settings.webdavUrl.isBlank()) "请先填写地址" else "测试 PROPFIND 连接",
            badgeIcon = WanwenIcon.GLOBE,
            badgeColor = WanwenTheme.jellyAmber,
        ) { testWebdav() }
        val ready = settings.webdavUrl.isNotBlank()
        val syncRow =
            card.addAlignedRow(
                title = if (syncing) "正在同步" else "立即同步",
                subtitle = if (ready) syncStatusText() else "请先填写地址",
                badgeIcon = WanwenIcon.REFRESH,
                badgeColor = WanwenTheme.jellyBlue,
            ) { if (ready && !syncing) startSync() }
        if (!ready) {
            syncRow.alpha = 0.45f
            syncRow.isClickable = false
            syncRow.setOnClickListener(null)
        }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildClipboardDependency(mode: String) {
        val ready =
            (mode == WanwenSettings.SYNC_MODE_WANWEN && account.isLoggedIn) ||
                (mode == WanwenSettings.SYNC_MODE_WEBDAV && settings.webdavUrl.isNotBlank())
        val subtitle =
            when {
                !ready -> "需先开启并配置云同步"
                settings.syncPassphrase.isBlank() -> "需设置同步口令"
                settings.syncClipboard -> "已开启 · E2EE"
                else -> "未开启"
            }
        val clip = WanwenSwitch(ctx).apply {
            isChecked = settings.syncClipboard
            isEnabledControl = ready
        }
        clip.onCheckedChange = { on ->
            if (!ready) {
                clip.isChecked = false
            } else if (on && settings.syncPassphrase.isBlank()) {
                clip.isChecked = false
                settingPassphrase {
                    settings.syncClipboard = true
                    rebuild()
                }
            } else {
                settings.syncClipboard = on
                rebuild()
            }
        }
        val card = HyperCardGroup(ctx)
        card.addAlignedRow(
            "跨设备剪贴板同步",
            subtitle = subtitle,
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellyViolet,
            trailing = clip,
        )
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
        val url = settings.webdavUrl
        if (url.isBlank()) {
            host.toast("请先填写 WebDAV 地址")
            return
        }
        host.toast("正在测试连接")
        val user = settings.webdavUser
        val pass = settings.webdavPassword
        val appCtx = ctx.applicationContext
        Thread {
            val ok = runCatching { com.osfans.trime.wanwen.sync.WebDavClient(url, user, pass).ping() }.getOrDefault(false)
            host.activity.runOnUiThread {
                if (!host.activity.isDestroyed && !host.activity.isFinishing) {
                    host.toast(if (ok) "连接成功" else "连接失败")
                }
            }
        }.start()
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
            Thread {
                val result = LocalBackupManager.export(ctx, pass)
                host.activity.runOnUiThread {
                    if (host.activity.isDestroyed || host.activity.isFinishing) return@runOnUiThread
                    busy = false
                    val file = result.getOrNull()
                    lastNotice =
                        if (file != null) {
                            ActionNotice(
                                ok = true,
                                title = "已导出 ${file.name}",
                                detail = "${formatSize(file.length())}，${file.absolutePath}（点此复制路径）",
                                copyPath = file.absolutePath,
                            )
                        } else {
                            ActionNotice(
                                ok = false,
                                title = "导出失败",
                                detail = result.exceptionOrNull()?.message ?: "无法写入本机存储",
                            )
                        }
                    rebuild()
                }
            }.start()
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
            Thread {
                val result = LocalBackupManager.importFromUri(ctx, uri, pass)
                host.activity.runOnUiThread {
                    if (host.activity.isDestroyed || host.activity.isFinishing) return@runOnUiThread
                    busy = false
                    val ok = result.getOrNull() == true
                    lastNotice =
                        if (ok) {
                            ActionNotice(
                                ok = true,
                                title = "已从 $displayName 恢复",
                                detail = "键盘参数、常用语、个人联想词对与触控校准已生效",
                            )
                        } else {
                            ActionNotice(
                                ok = false,
                                title = "恢复失败",
                                detail = "口令错误或备份文件已损坏，请核对后重试",
                            )
                        }
                    rebuild()
                }
            }.start()
        }
    }

    private fun rebuild() {
        column.removeAllViews()
        val files = listLocalBackups()

        column.addView(ctx.sectionHeader("概览"), fullWidth(0))
        val overviewCard = HyperCardGroup(ctx)
        overviewCard.addAlignedRow(
            title = "本机加密备份",
            subtitle = "加密保存个人词库、短语与输入偏好",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellyGreen,
            trailing =
                ctx.text(
                    if (files.isEmpty()) "暂无" else "${files.size} 份",
                    WanwenTheme.label,
                    if (files.isEmpty()) WanwenTheme.inkTertiary else WanwenTheme.accentText,
                ),
        )
        lastNotice?.let { notice ->
            overviewCard.addAlignedRow(
                title = notice.title,
                subtitle = notice.detail,
                badgeIcon = if (notice.ok) WanwenIcon.CHECK_CIRCLE else WanwenIcon.ALERT,
                badgeColor = if (notice.ok) WanwenTheme.jellyGreen else WanwenTheme.jellyCoral,
                onClick = notice.copyPath?.let { p -> { copyPath(p) } },
            )
        }
        column.addView(overviewCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("备份与恢复"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val actionCard = HyperCardGroup(ctx)
        actionCard.addAlignedRow(
            title = "导出加密备份",
            subtitle = if (busy) "正在处理中…" else "设置口令并导出至本机存储",
            badgeIcon = WanwenIcon.DOWNLOAD,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = { runExport() },
        )
        actionCard.addAlignedRow(
            title = "从备份文件恢复",
            subtitle = if (busy) "正在处理中…" else "选择本机备份文件并输入口令还原",
            badgeIcon = WanwenIcon.REFRESH,
            badgeColor = WanwenTheme.jellyAmber,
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
            historyCard.addAlignedRow(
                title = "暂无本机备份",
                subtitle = "点击上方「导出加密备份」即可创建",
                badgeIcon = WanwenIcon.CLOCK,
                badgeColor = WanwenTheme.jellySlate,
            )
        } else {
            files.take(10).forEach { file ->
                val trailingBox =
                    LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        addView(
                            ctx.text("恢复", WanwenTheme.label, WanwenTheme.accentText).apply {
                                isClickable = true
                                isFocusable = true
                                setPadding(ctx.dp(10), ctx.dp(6), ctx.dp(10), ctx.dp(6))
                                background = pressable(ctx, 0x00000000, WanwenTheme.accentSoft, WanwenTheme.R_CONTROL)
                                setOnClickListener {
                                    runImportFromUri(android.net.Uri.fromFile(file), file.name)
                                }
                            },
                        )
                        val deleteBtn =
                            android.widget.FrameLayout(ctx).apply {
                                isClickable = true
                                isFocusable = true
                                contentDescription = "删除备份"
                                background = pressable(ctx, 0x00000000, 0x14E05A52, 999f)
                                setOnClickListener {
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
                                    iconView(ctx, WanwenIcon.TRASH, 16, WanwenTheme.jellyCoral),
                                    android.widget.FrameLayout.LayoutParams(
                                        dp(16),
                                        dp(16),
                                        android.view.Gravity.CENTER,
                                    ),
                                )
                            }
                        addView(
                            deleteBtn,
                            LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                                marginStart = dp(6)
                            },
                        )
                    }
                historyCard.addAlignedRow(
                    title = file.name,
                    subtitle = "${formatTime(file.lastModified())}，${formatSize(file.length())}",
                    badgeIcon = WanwenIcon.FILE_TEXT,
                    badgeColor = WanwenTheme.jellySlate,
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
        val (oemName, oemPath) = com.osfans.trime.wanwen.BatteryOptimizationHelper.oemGuide()

        column.addView(ctx.sectionHeader("后台与通知"), fullWidth(0))
        val coreCard = HyperCardGroup(ctx)
        coreCard.addAlignedRow(
            title = "忽略电池优化",
            subtitle = "避免收起键盘后被系统冻结，保障闲时同步与词库自动更新",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = if (ignoringBattery) WanwenTheme.jellyGreen else WanwenTheme.jellyAmber,
            trailing = statusLabel(ignoringBattery, "已放行", "去设置"),
            onClick = {
                if (!com.osfans.trime.wanwen.BatteryOptimizationHelper.openAppDetails(ctx)) {
                    com.osfans.trime.wanwen.BatteryOptimizationHelper.openBatterySettings(ctx)
                }
            },
        )
        coreCard.addAlignedRow(
            title = "通知权限",
            subtitle = "用于显示后台词库部署进度与同步状态提醒",
            badgeIcon = WanwenIcon.INFO,
            badgeColor = if (notifOn) WanwenTheme.jellyGreen else WanwenTheme.jellyBlue,
            trailing = statusLabel(notifOn, "已开启", "去开启"),
            onClick = { openNotificationSettings() },
        )
        column.addView(coreCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("按需功能权限"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val optCard = HyperCardGroup(ctx)
        optCard.addAlignedRow(
            title = "悬浮窗权限",
            subtitle = "启用悬浮键盘或横屏自动悬浮时所需",
            badgeIcon = WanwenIcon.LAYERS,
            badgeColor = if (overlayOn) WanwenTheme.jellyGreen else WanwenTheme.jellyViolet,
            trailing = statusLabel(overlayOn, "已开启", "去开启"),
            onClick = { openOverlaySettings() },
        )
        optCard.addAlignedRow(
            title = "麦克风权限",
            subtitle = "使用语音输入或在线语音识别时所需",
            badgeIcon = WanwenIcon.MIC,
            badgeColor = if (micOn) WanwenTheme.jellyGreen else WanwenTheme.jellySlate,
            trailing = statusLabel(micOn, "已开启", "去开启"),
            onClick = {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M && !micOn) {
                    host.activity.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 4012)
                } else {
                    com.osfans.trime.wanwen.BatteryOptimizationHelper.openAppDetails(ctx)
                }
            },
        )
        column.addView(optCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("系统电量策略指引"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val guideCard = HyperCardGroup(ctx)
        guideCard.addAlignedRow(
            title = oemName,
            subtitle = oemPath,
            badgeIcon = WanwenIcon.DEVICE,
            badgeColor = WanwenTheme.jellySlate,
            onClick = {
                if (!com.osfans.trime.wanwen.BatteryOptimizationHelper.openBatterySettings(ctx)) {
                    com.osfans.trime.wanwen.BatteryOptimizationHelper.openAppDetails(ctx)
                }
            },
        )
        column.addView(guideCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun statusLabel(
        granted: Boolean,
        okText: String,
        pendingText: String,
    ) = ctx.text(
        if (granted) okText else pendingText,
        WanwenTheme.label,
        if (granted) WanwenTheme.accentText else WanwenTheme.inkSecondary,
    )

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
    private val card = SettingsGroup(ctx)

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
        card.listRow(
            icon = WanwenIcon.FILE_TEXT,
            title = "词库",
            subtitle = "内置基础词库与外部词库包",
            value = "$dicts 个",
            badgeTint = WanwenTheme.accentText,
            badgeBg = WanwenTheme.accentSoft,
        ) { host.navigate("me/dicts") }
        card.listRow(
            icon = WanwenIcon.PUZZLE,
            title = "扩展",
            subtitle = "表情包与外部扩展包",
            value = "$packs 个",
            badgeTint = WanwenTheme.ink,
            badgeBg = WanwenTheme.sunken,
        ) { host.navigate("me/extensions") }
        card.listRow(
            icon = WanwenIcon.LAYERS,
            title = "语言模型",
            subtitle =
                if (modelInfo != null) {
                    "${modelInfo.displayName} · ${modelInfo.sizeLabel}"
                } else {
                    "未启用 · 可导入大模型或启用内置轻量"
                },
            value = modelInfo?.sourceLabel ?: "未启用",
            badgeTint = WanwenTheme.ink,
            badgeBg = WanwenTheme.sunken,
        ) { host.navigate("me/models") }
        card.listRow(
            icon = WanwenIcon.SHIELD,
            title = "密码自动填充",
            subtitle = "系统自动填充服务",
            value = if (autofillService(ctx) == null) "未配置" else "已配置",
            badgeTint = WanwenTheme.ink,
            badgeBg = WanwenTheme.sunken,
        ) {
            host.navigate("me/autofill")
        }
        refreshHeader()
    }
}

/** 密码自动填充：只读事实 + 一个跳系统设置的按钮（凭据不经过万文） */
class AutofillScreen(
    host: AppHost,
) : WanwenScreen(host, "me/autofill", isRoot = false, title = "密码自动填充") {
    private val card = SettingsGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        column.addView(
            wanwenButton(ctx, "打开系统设置", WanwenButtonStyle.SECONDARY) {
                runCatching { host.activity.startActivity(WanwenAppUi.autofillIntent()) }
            },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )
        refreshState()
    }

    override fun onShown() = refreshState()

    private fun refreshState() {
        card.removeAllViews()
        card.keyValueRow("系统服务", autofillService(ctx)?.substringAfterLast('/') ?: "未配置")
    }
}

private fun autofillService(context: android.content.Context): String? =
    runCatching {
        Settings.Secure.getString(context.contentResolver, "autofill_service")
    }.getOrNull()?.takeIf { it.isNotBlank() }

private fun packRegistryOf(context: android.content.Context): PackRegistry =
    com.osfans.trime.wanwen.pack.PackBridge.registry(context)
