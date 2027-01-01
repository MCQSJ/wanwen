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
        val appIconView =
            android.widget.ImageView(ctx).apply {
                setImageResource(R.mipmap.ic_app_icon)
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                roundOutline(12f)
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        brand.addView(
            ctx.row().apply {
                addView(
                    appIconView,
                    android.widget.LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                        gravity = android.view.Gravity.CENTER_VERTICAL
                    },
                )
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
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        marginStart = dp(WanwenTheme.S3)
                    },
                )
            },
            fullWidth(0),
        )
        column.addView(brand, fullWidth(0))

        val card = HyperCardGroup(ctx)
        card.addNavRow(
            title = "项目主页",
            badgeIcon = WanwenIcon.GLOBE,
            badgeColor = WanwenTheme.jellyBlue,
            status = "GitHub",
        ) {
            runCatching {
                host.activity.startActivity(
                    android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/MCQSJ/wanwen"),
                    ),
                )
            }
        }
        card.addNavRow(
            title = "开源许可",
            badgeIcon = WanwenIcon.LICENSE,
            badgeColor = WanwenTheme.jellyGreen,
            status = "GPL-3.0",
        ) { host.navigate("me/about/license") }
        card.addNavRow(
            title = "字体",
            badgeIcon = WanwenIcon.FONT,
            badgeColor = WanwenTheme.jellyViolet,
            status = "MiSans",
        ) { host.navigate("me/about/font") }
        card.addNavRow(
            title = "隐私",
            badgeIcon = WanwenIcon.LOCK,
            badgeColor = WanwenTheme.jellyAmber,
            status = "仅存本机",
        ) { host.navigate("me/about/privacy") }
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
            "白霜词库（rime-frost）" to "GPL-3.0",
            "薄荷方案（oh-my-rime）" to "GPL-3.0",
            "雾凇英文词库（rime-ice）" to "GPL-3.0",
            "Material Symbols（图标）" to "Apache-2.0",
            "Lucide（图标）" to "ISC",
            "Phosphor Icons（图标）" to "MIT",
            "MiSans（字体）" to "小米字体许可",
            "Kotlin / AndroidX" to "Apache-2.0",
        )

    override fun build() {
        val card = HyperCardGroup(ctx)
        items.forEach { (name, license) ->
            card.addAlignedRow(
                title = name,
                trailing = ctx.text(license, WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() },
            )
        }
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
    private val card = HyperCardGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        refreshFacts()
    }

    override fun onShown() = refreshFacts()

    private fun refreshFacts() {
        card.removeAllViews()
        card.addAlignedRow(
            title = "输入记录",
            trailing = ctx.text("仅存本机", WanwenTheme.label, WanwenTheme.inkSecondary),
        )
        card.addAlignedRow(
            title = "同步数据",
            trailing = ctx.text("仅发往自设服务器", WanwenTheme.label, WanwenTheme.inkSecondary),
        )
        card.addAlignedRow(
            title = "语音转写",
            trailing = ctx.text("仅发往自设接口", WanwenTheme.label, WanwenTheme.inkSecondary),
        )
        card.addAlignedRow(
            title = "剪贴板",
            trailing =
                ctx.text(
                    if (host.settings.clipboardHistoryEnabled) "本机最多 ${com.osfans.trime.wanwen.WanwenSpec.CLIP_HISTORY_MAX} 条" else "仅保留当前复制的一条",
                    WanwenTheme.label,
                    WanwenTheme.inkSecondary,
                ),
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
        val ringCount = com.osfans.trime.wanwen.DiagnosticLogBuffer.size()
        contentBox.addView(ctx.sectionHeader("脱敏诊断报告"), fullWidth(0))
        val actionCard = HyperCardGroup(ctx)
        actionCard.addActionRow(
            title = "导出并分享诊断报告",
            subtitle = "含设备、主题、资源指纹与近期状态日志（当前内存 $ringCount 条，不含输入正文）",
            actionLabel = "导出",
            primaryAction = true,
            onClick = { shareReport() },
        )
        actionCard.addActionRow(
            title = "复制诊断报告",
            subtitle = "复制到剪贴板，方便直接粘贴反馈",
            actionLabel = "复制",
            onClick = { copyReport() },
        )
        contentBox.addView(actionCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        contentBox.addView(ctx.sectionHeader("本机调试日志文件"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "logs")
        val files = runCatching { dir.listFiles { file -> file.isFile && file.name.endsWith(".log") } }.getOrNull()
        val sorted = files?.sortedByDescending { it.lastModified() }?.take(10).orEmpty()
        if (sorted.isEmpty()) {
            val emptyCard = HyperCardGroup(ctx)
            emptyCard.addEmptyRow(
                icon = WanwenIcon.FILE_TEXT,
                title = "暂无调试日志文件",
                subtitle = "正式版默认不落盘，可直接导出上方脱敏诊断报告",
            )
            contentBox.addView(emptyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
            return
        }
        val card = HyperCardGroup(ctx)
        val formatter = SimpleDateFormat("M 月 d 日 HH:mm", Locale.US)
        sorted.forEach { file ->
            card.addAlignedRow(
                title = formatter.format(Date(file.lastModified())),
                trailing = ctx.text(sizeOf(file), WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() },
            )
        }
        card.addActionRow(
            title = "清空调试日志",
            subtitle = "删除本机已保存的 ${sorted.size} 个调试日志文件",
            actionLabel = "清空",
            destructiveAction = true,
        ) {
            WanwenDialog.show(
                ctx,
                "清空调试日志",
                "将删除本机保存的全部调试日志文件，不影响设置与词库。",
                confirm = "清空",
                destructive = true,
            ) {
                runCatching { files?.forEach { it.delete() } }
                rebuild()
                host.toast("已清空调试日志")
            }
        }
        contentBox.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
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
        sb.appendLine("设备: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) / ABI=${android.os.Build.SUPPORTED_ABIS.joinToString(",")}")
        sb.appendLine("权限: 忽略电池优化=$batteryFree, 通知=$notifOn, 悬浮窗=$overlayOn, 麦克风=$micOn")
        val sysNight =
            (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        val baseVer = runCatching { com.osfans.trime.wanwen.config.DictUpdateManager.effectiveBaseVersion(ctx) }.getOrNull()
        val predictVer = runCatching { com.osfans.trime.wanwen.config.DictUpdateManager.effectivePredictBundleVersion(ctx) }.getOrNull()
        val bundled = runCatching { com.osfans.trime.wanwen.config.DictUpdateManager.bundledVersions(ctx) }.getOrNull()
        val modelHash =
            model?.sha256?.take(4)?.lowercase()?.takeIf { it.isNotBlank() }
                ?: model?.file?.let { f ->
                    runCatching {
                        com.osfans.trime.wanwen.config.DictUpdateManager.assetSha256(ctx, "models/${File(f).name}")?.take(4)?.lowercase()
                    }.getOrNull()
                }
        val modelVerLabel =
            listOfNotNull(
                bundled?.modelVersion?.takeIf { it.isNotBlank() },
                modelHash?.let { "指纹 $it" },
            ).joinToString(" · ").ifBlank { "未知" }
        sb.appendLine("输入设置: 9键=${settings.nineKey}, 震动=${settings.hapticMode.name}, 退格关联想=${settings.backspaceDismissPrediction}, 落点纠错=${settings.jointCorrection}, 词库自动检查=${settings.dictAutoCheckUpdate}")
        sb.appendLine("外观主题: mode=${settings.themeMode.key}, darkStyle=${settings.darkStyle.key}, surface=${settings.surfaceStyle.key}, accent=${settings.accentPreset.key}, sysNight=$sysNight, appDark=${WanwenTheme.isDark}, topBar=${settings.topBarActions.joinToString(",") { it.key }}")
        sb.appendLine("联网与AI: online=${settings.onlineFeaturesEnabled}, llm=${settings.llmEnabled}, asrOnline=${settings.asrOnline}")
        sb.appendLine("引擎配置: 方案=${cfg?.pinyinScheme?.label ?: "unknown"}, 纠错=${cfg?.correction}, 语法模型=${model?.file?.substringAfterLast('/') ?: "未启用"} ($modelVerLabel), 神经重排=${settings.neuralRerank}(${com.osfans.trime.wanwen.predict.WanwenCharLm.info()})")
        sb.appendLine(
            "资源指纹: base=${baseVer?.version.orEmpty()}/${baseVer?.shortHash.orEmpty()}, " +
                "predict=${predictVer?.version.orEmpty()}/${predictVer?.shortHash.orEmpty()}, " +
                "自定义=${customDicts.size} 个, 远程订阅=${subs.size} 个, 通用联想OTA=${com.osfans.trime.wanwen.config.DictUpdateManager.hasOtaWordNext(ctx)}",
        )

        // 1. 引擎与触感实时状态
        sb.appendLine("--- 引擎状态 ---")
        sb.appendLine(runCatching { com.osfans.trime.daemon.RimeDaemon.diagnosticSnapshot() }.getOrElse { "读取失败: ${it.message}" })
        sb.appendLine("--- 触感诊断 ---")
        sb.appendLine(runCatching { com.osfans.trime.wanwen.HapticEngine.diagnosticSummary(ctx) }.getOrElse { "读取失败: ${it.message}" })
        sb.appendLine("触控诊断: ${com.osfans.trime.wanwen.KeyboardView.touchDiagnosticSummary()}")
        val nativeLibs =
            runCatching {
                File(ctx.applicationInfo.nativeLibraryDir).list()?.filter { it.endsWith(".so") }?.sorted()?.joinToString(",")
            }.getOrNull().orEmpty()
        sb.appendLine("原生库: dir=${ctx.applicationInfo.nativeLibraryDir.substringAfterLast('/')}, so=[$nativeLibs]")

        // 2. 关键构建产物与词库文件体检（定位“输入无候选”核心依据）
        sb.appendLine("--- 关键文件体检 ---")
        val userDir = runCatching { com.osfans.trime.core.data.UserDataManager.userDataDir }.getOrNull()
        val buildDir = userDir?.let { File(it, "build") }
        sb.appendLine("  userDir: exists=${userDir?.exists()}, canWrite=${userDir?.canWrite()}, path=${userDir?.parentFile?.name}/${userDir?.name}")
        val mtimeFmt = SimpleDateFormat("MM-dd HH:mm", Locale.US)
        val keyFiles =
            listOf(
                "installation.yaml" to userDir?.let { File(it, "installation.yaml") },
                "build/rime_mint.table.bin" to buildDir?.let { File(it, "rime_mint.table.bin") },
                "build/rime_mint.prism.bin" to buildDir?.let { File(it, "rime_mint.prism.bin") },
                "build/rime_mint.schema.yaml" to buildDir?.let { File(it, "rime_mint.schema.yaml") },
                "build/wanwen_t9.prism.bin" to buildDir?.let { File(it, "wanwen_t9.prism.bin") },
                "build/wanwen_t9.schema.yaml" to buildDir?.let { File(it, "wanwen_t9.schema.yaml") },
                "rime_mint.custom.yaml" to userDir?.let { File(it, "rime_mint.custom.yaml") },
                "wanwen_t9.schema.yaml" to userDir?.let { File(it, "wanwen_t9.schema.yaml") },
                "default.custom.yaml" to userDir?.let { File(it, "default.custom.yaml") },
            )
        keyFiles.forEach { (label, file) ->
            val desc =
                when {
                    file == null -> "路径不可用"
                    !file.exists() -> "缺失"
                    else -> "${file.length()} B (${mtimeFmt.format(Date(file.lastModified()))})"
                }
            sb.appendLine("  $label: $desc")
        }
        val userDirCount = runCatching { userDir?.listFiles()?.size ?: -1 }.getOrDefault(-1)
        val extRimeCount = runCatching { ctx.getExternalFilesDir(null)?.let { File(it, "rime").listFiles()?.size } ?: -1 }.getOrDefault(-1)
        sb.appendLine("  rime目录条目数: userDir=$userDirCount, external=$extRimeCount")
        if (model != null) {
            val store = com.osfans.trime.wanwen.plugins.PluginStore(ctx)
            val modelFile = store.absolutePath(model)
            val diskInfo = if (modelFile.isFile) "${modelFile.length()} B" else "磁盘缺失"
            sb.appendLine("  已启用模型文件: ${modelFile.name} ($diskInfo, broken=${model.broken}, source=${model.source})")
        }

        // 3. 进程内环形运行日志（正式版零落盘也能看到引擎/部署/预热/报错流）
        val ringLines = com.osfans.trime.wanwen.DiagnosticLogBuffer.snapshot(120)
        if (ringLines.isNotEmpty()) {
            sb.appendLine("--- 内存运行日志 (${ringLines.size} 条) ---")
            ringLines.forEach { sb.appendLine(it) }
        }

        // 4. 崩溃日志尾部（有界读取 + 统一脱敏）
        val crashFile = File(ctx.filesDir, "crash.log")
        if (crashFile.isFile && crashFile.length() > 0) {
            sb.appendLine("--- 最近崩溃日志 (crash.log) ---")
            readTailLines(crashFile, 40).forEach {
                sb.appendLine(com.osfans.trime.wanwen.DiagnosticLogBuffer.sanitize(it))
            }
        }

        // 5. librime 原生错误日志尾部（有界读取 + 统一脱敏）
        val rimeErrLog =
            runCatching {
                listOfNotNull(ctx.cacheDir, ctx.externalCacheDir)
                    .flatMap { dir ->
                        dir.listFiles { f ->
                            f.isFile && f.name.startsWith("rime.") &&
                                (f.name.contains("ERROR") || f.name.contains("WARNING"))
                        }?.toList().orEmpty()
                    }.maxByOrNull { it.lastModified() }
            }.getOrNull()
        if (rimeErrLog != null && rimeErrLog.length() > 0) {
            sb.appendLine("--- librime 原生日志 (${rimeErrLog.name}) ---")
            readTailLines(rimeErrLog, 40).forEach {
                sb.appendLine(com.osfans.trime.wanwen.DiagnosticLogBuffer.sanitize(it))
            }
        }

        // 6. Debug 落盘日志尾部（有界读取 + 统一脱敏，避免 2MB 文件主线程全量 readLines）
        val logDir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "logs")
        val latestLog =
            runCatching {
                logDir.listFiles { f -> f.isFile && f.name.endsWith(".log") }?.maxByOrNull { it.lastModified() }
            }.getOrNull()
        if (latestLog != null) {
            sb.appendLine("--- 最近调试日志文件尾部 (${latestLog.name}) ---")
            readTailLines(latestLog, 80).forEach {
                sb.appendLine(com.osfans.trime.wanwen.DiagnosticLogBuffer.sanitize(it))
            }
        }
        return sb.toString()
    }

    /** 仅从文件末尾读取最多 [maxTailBytes] 字节并取最后 [maxLines] 行，防止大文件 OOM / 卡顿 */
    private fun readTailLines(
        file: File,
        maxLines: Int,
        maxTailBytes: Long = 64L * 1024L,
    ): List<String> =
        runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val len = raf.length()
                val start = (len - maxTailBytes).coerceAtLeast(0L)
                val size = (len - start).toInt()
                val buf = ByteArray(size)
                raf.seek(start)
                raf.readFully(buf)
                val text = String(buf, Charsets.UTF_8)
                val lines = text.lines()
                val trimmed = if (start > 0L && lines.size > 1) lines.drop(1) else lines
                trimmed.takeLast(maxLines)
            }
        }.getOrDefault(emptyList())

    private fun shareReport() {
        val appCtx = ctx.applicationContext
        val activityRef = java.lang.ref.WeakReference(host.activity)
        Thread({
            val report = buildDiagnosticReport()
            val act = activityRef.get() ?: return@Thread
            act.runOnUiThread {
                if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                val intent =
                    android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "万文输入法诊断报告")
                        putExtra(android.content.Intent.EXTRA_TEXT, report)
                    }
                runCatching {
                    act.startActivity(android.content.Intent.createChooser(intent, "分享诊断报告"))
                }.onFailure {
                    host.toast("没有可用的分享应用，已改为复制到剪贴板")
                    copyReportToClipboard(appCtx, report)
                }
            }
        }, "wanwen-diag-share").apply { isDaemon = true }.start()
    }

    private fun copyReport(precomputed: String? = null) {
        val appCtx = ctx.applicationContext
        if (precomputed != null) {
            copyReportToClipboard(appCtx, precomputed)
            return
        }
        val activityRef = java.lang.ref.WeakReference(host.activity)
        Thread({
            val report = buildDiagnosticReport()
            val act = activityRef.get() ?: return@Thread
            act.runOnUiThread {
                if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                copyReportToClipboard(appCtx, report)
            }
        }, "wanwen-diag-copy").apply { isDaemon = true }.start()
    }

    private fun copyReportToClipboard(
        appCtx: android.content.Context,
        report: String,
    ) {
        val cm = appCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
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
