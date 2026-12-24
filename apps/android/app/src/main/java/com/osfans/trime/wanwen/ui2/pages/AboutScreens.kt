/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import com.osfans.trime.BuildConfig
import com.osfans.trime.R
import com.osfans.trime.wanwen.ui2.AppHost
import com.osfans.trime.wanwen.ui2.EmptyState
import com.osfans.trime.wanwen.ui2.SettingsGroup
import com.osfans.trime.wanwen.ui2.SquircleCard
import com.osfans.trime.wanwen.ui2.WanwenIcon
import com.osfans.trime.wanwen.ui2.WanwenScreen
import com.osfans.trime.wanwen.ui2.WanwenTheme
import com.osfans.trime.wanwen.ui2.fullWidth
import com.osfans.trime.wanwen.ui2.text
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 关于：版本 / 引擎 / 开源许可 / 字体 / 隐私 / 诊断日志，全部只读 */
class AboutScreen(
    host: AppHost,
) : WanwenScreen(host, "me/about", isRoot = false, title = "关于") {
    override fun build() {
        val brand = SquircleCard(ctx)
        brand.addView(
            ctx.row().apply {
                addView(ctx.jellyBadge(WanwenIcon.KEYBOARD, WanwenTheme.jellyGreen, sizeDp = 44, iconDp = 24))
                addView(
                    ctx.column().apply {
                        addView(ctx.text("万文输入法", WanwenTheme.section, WanwenTheme.ink))
                        addView(
                            ctx.text("版本 ${versionName()}，基于 RIME 引擎", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                                tabular()
                                setPadding(0, dp(2), 0, 0)
                            },
                        )
                    },
                    android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(WanwenTheme.S3)
                    },
                )
            },
            fullWidth(0),
        )
        column.addView(brand, fullWidth(0))

        val card = SettingsGroup(ctx)
        card.navRow("开源许可", "GPL-3.0") { host.navigate("me/about/license") }
        card.navRow("字体", "MiSans") { host.navigate("me/about/font") }
        card.navRow("隐私", "全部在本机") { host.navigate("me/about/privacy") }
        card.navRow("诊断日志") { host.navigate("me/about/logs") }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    /**
     * 版本：优先取构建时打进来的版本戳（发布件带 `-PbuildVersionName=…`，如 `0.7.0-alpha35`），
     * 没打戳就用 Android 的 `versionName`（= `BuildConfig.VERSION_NAME`）。页面里不写死版本号。
     */
    private fun versionName(): String {
        val stamped = BuildConfig.BUILD_VERSION_NAME.trim()
        if (stamped.isNotEmpty() && stamped != "N/A") return stamped
        return runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
            ?: BuildConfig.VERSION_NAME
    }
}

/** 开源许可：只列本项目真正包含的顶层组件与许可，不做一张自动生成的清单 */
class LicenseScreen(
    host: AppHost,
) : WanwenScreen(host, "me/about/license", isRoot = false, title = "开源许可") {
    private val items =
        listOf(
            "万文输入法（客户端）" to "GPL-3.0-or-later",
            "Trime（上游）" to "GPL-3.0-or-later",
            "RIME / librime" to "BSD-3-Clause",
            "librime-octagram" to "BSD-3-Clause",
            "OpenCC" to "Apache-2.0",
            "万象词库（rime-wanxiang）" to "CC BY 4.0",
            "薄荷方案（oh-my-rime）" to "GPL-3.0",
            "雾凇英文词库（rime-ice）" to "GPL-3.0",
            "Material Symbols（图标）" to "Apache-2.0",
            "Lucide（图标）" to "ISC",
            "Phosphor Icons（图标）" to "MIT",
            "MiSans（字体）" to "小米字体许可",
            "Kotlin / AndroidX" to "Apache-2.0",
        )

    override fun build() {
        val card = SettingsGroup(ctx)
        items.forEach { (name, license) -> card.keyValueRow(name, license) }
        column.addView(card, fullWidth(0))
    }
}

/** 字体：MiSans 署名 + 官方许可摘要（原样随包，不 subset、不转码） */
class FontScreen(
    host: AppHost,
) : WanwenScreen(host, "me/about/font", isRoot = false, title = "字体") {
    override fun build() {
        val card = SquircleCard(ctx)
        card.addView(ctx.text("MiSans", WanwenTheme.section, WanwenTheme.ink))
        card.addView(
            ctx.text("小米科技有限责任公司", WanwenTheme.caption, WanwenTheme.inkSecondary),
            fullWidth(ctx.dp(WanwenTheme.S1)),
        )
        card.addView(
            ctx.text(licenseText(), WanwenTheme.body, WanwenTheme.inkSecondary).apply {
                setPadding(0, WanwenTheme.dp(ctx, WanwenTheme.S3), 0, 0)
            },
            fullWidth(0),
        )
        column.addView(card, fullWidth(0))
    }

    private fun licenseText(): String =
        runCatching {
            ctx.resources.openRawResource(R.raw.misans_license).bufferedReader().use { it.readText() }
        }.getOrElse { "字体：MiSans（小米科技有限责任公司）" }
}

/** 隐私：四句事实，不写长文 */
class PrivacyScreen(
    host: AppHost,
) : WanwenScreen(host, "me/about/privacy", isRoot = false, title = "隐私") {
    private val card = SettingsGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        refreshFacts()
    }

    override fun onShown() = refreshFacts()

    private fun refreshFacts() {
        card.removeAllViews()
        card.keyValueRow("输入记录", "仅存本机")
        card.keyValueRow("同步数据", "仅发往自设服务器")
        card.keyValueRow("语音转写", "仅发往自设接口")
        card.keyValueRow(
            "剪贴板",
            if (host.settings.clipboardHistoryEnabled) "本机最多 20 条" else "仅本次会话",
        )
    }
}

/**
 * 诊断日志：一键生成并分享/复制脱敏诊断报告（含版本、设备、权限、模型与词库状态及调试日志尾部，
 * 绝不包含用户输入正文与个人词库），同时列出本机调试日志文件。
 */
class LogsScreen(
    host: AppHost,
) : WanwenScreen(host, "me/about/logs", isRoot = false, title = "诊断日志") {
    private val contentBox = ctx.column()

    override fun build() {
        column.addView(contentBox, fullWidth(0))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        contentBox.removeAllViews()
        contentBox.addView(ctx.sectionHeader("脱敏诊断报告"), fullWidth(0))
        val actionCard = HyperCardGroup(ctx)
        actionCard.addAlignedRow(
            title = "导出并分享诊断报告",
            subtitle = "采集版本、系统权限、模型与词库状态（不含输入正文与个人词库）",
            badgeIcon = WanwenIcon.FILE_TEXT,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = { shareReport() },
        )
        actionCard.addAlignedRow(
            title = "复制诊断报告",
            subtitle = "复制到剪贴板，方便直接粘贴反馈",
            badgeIcon = WanwenIcon.CHECK_CIRCLE,
            badgeColor = WanwenTheme.jellyGreen,
            onClick = { copyReport() },
        )
        contentBox.addView(actionCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        contentBox.addView(ctx.sectionHeader("本机调试日志文件"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "logs")
        val files = runCatching { dir.listFiles { file -> file.isFile && file.name.endsWith(".log") } }.getOrNull()
        val sorted = files?.sortedByDescending { it.lastModified() }?.take(10).orEmpty()
        if (sorted.isEmpty()) {
            val emptyCard = HyperCardGroup(ctx)
            emptyCard.addAlignedRow(
                title = "暂无调试日志文件",
                subtitle = "正式版默认不持续写盘，可使用上方「导出并分享诊断报告」采集当前状态",
                badgeIcon = WanwenIcon.INFO,
                badgeColor = WanwenTheme.jellySlate,
            )
            contentBox.addView(emptyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
            return
        }
        val card = SettingsGroup(ctx)
        val formatter = SimpleDateFormat("M 月 d 日 HH:mm", Locale.US)
        sorted.forEach { file ->
            card.keyValueRow(formatter.format(Date(file.lastModified())), sizeOf(file))
        }
        contentBox.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        contentBox.addView(
            ctx.text(dir.absolutePath, WanwenTheme.micro, WanwenTheme.inkSecondary).apply {
                setPadding(0, WanwenTheme.dp(ctx, WanwenTheme.S3), 0, 0)
            },
            fullWidth(0),
        )
    }

    private fun buildDiagnosticReport(): String {
        val pkg = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
        val versionName = pkg?.versionName ?: "unknown"
        val versionCode =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                pkg?.longVersionCode ?: 0L
            } else {
                @Suppress("DEPRECATION")
                pkg?.versionCode?.toLong() ?: 0L
            }
        val settings = com.osfans.trime.wanwen.WanwenSettings(ctx)
        val cfg = runCatching { com.osfans.trime.wanwen.config.ConfigEngine.current(ctx) }.getOrNull()
        val model = runCatching { com.osfans.trime.wanwen.plugins.GrammarPluginManager(ctx).enabledEntry() }.getOrNull()
        val customDicts = runCatching { com.osfans.trime.wanwen.config.DictManager.customRows(ctx) }.getOrDefault(emptyList())
        val subs = runCatching { com.osfans.trime.wanwen.config.DictUpdateManager.listSubscriptions(ctx) }.getOrDefault(emptyList())
        val batteryFree = com.osfans.trime.wanwen.BatteryOptimizationHelper.isIgnoring(ctx)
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
        val sb = StringBuilder()
        sb.appendLine("=== 万文输入法脱敏诊断报告 ===")
        sb.appendLine("时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        sb.appendLine("版本: $versionName ($versionCode)")
        sb.appendLine("设备: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
        sb.appendLine("权限: 忽略电池优化=$batteryFree, 通知=$notifOn, 悬浮窗=$overlayOn, 麦克风=$micOn")
        sb.appendLine("输入设置: 9键=${settings.nineKey}, 震动=${settings.hapticMode.name}, 退格关联想=${settings.backspaceDismissPrediction}, 落点纠错=${settings.jointCorrection}, 词库自动检查=${settings.dictAutoCheckUpdate}")
        sb.appendLine("引擎配置: 方案=${cfg?.pinyinScheme?.label ?: "unknown"}, 纠错=${cfg?.correction}, 语法模型=${model?.file?.substringAfterLast('/') ?: "未启用"}")
        sb.appendLine("扩展词库: 自定义=${customDicts.size} 个, 远程订阅=${subs.size} 个, 通用联想OTA=${com.osfans.trime.wanwen.config.DictUpdateManager.hasOtaWordNext(ctx)}")
        val logDir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "logs")
        val latestLog =
            runCatching {
                logDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }?.maxByOrNull { it.lastModified() }
            }.getOrNull()
        if (latestLog != null) {
            sb.appendLine("--- 最近日志尾部 (${latestLog.name}) ---")
            runCatching {
                val lines = latestLog.readLines(Charsets.UTF_8)
                lines.takeLast(80).forEach { sb.appendLine(it) }
            }
        }
        return sb.toString()
    }

    private fun shareReport() {
        val report = buildDiagnosticReport()
        val intent =
            android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_SUBJECT, "万文输入法诊断报告")
                putExtra(android.content.Intent.EXTRA_TEXT, report)
            }
        runCatching {
            host.activity.startActivity(android.content.Intent.createChooser(intent, "分享诊断报告"))
        }.onFailure {
            host.toast("没有可用的分享应用，已改为复制到剪贴板")
            copyReport(report)
        }
    }

    private fun copyReport(precomputed: String? = null) {
        val report = precomputed ?: buildDiagnosticReport()
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("万文诊断报告", report))
            host.toast("诊断报告已复制")
        } else {
            host.toast("无法访问剪贴板")
        }
    }

    private fun sizeOf(file: File): String =
        when {
            file.length() >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", file.length() / (1024.0 * 1024.0))
            else -> "${file.length() / 1024} KB"
        }
}
