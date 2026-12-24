/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 词库 / 应用 / 模型定期自动检查更新调度器（仅在 Wi-Fi、电量充足且存储充足时运行）。
 *
 * - 覆盖内置基础词库、自带扩展词库、通用联想词库及用户主动添加的远程订阅词库（绝不触碰 `.userdb`）；
 * - 应用与语法模型仅拉取轻量清单记录待更新提示，**绝不静默下载大包**；
 * - 针对国产 ROM 杀死 WorkManager 的场景，提供 [triggerForegroundCheckIfDue] 前台 24h Wi-Fi 兜底。
 */
object DictUpdateScheduler {
    private const val PERIODIC_NAME = "wanwen-dict-auto-update"
    private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000L

    private val checkInFlight = AtomicBoolean(false)
    private val foregroundCheckedThisProcess = AtomicBoolean(false)

    fun syncSchedule(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        val settings = WanwenSettings(app)
        if (!settings.onlineFeaturesEnabled || !settings.autoCheckUpdate) {
            wm.cancelUniqueWork(PERIODIC_NAME)
            return
        }
        val constraints =
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresBatteryNotLow(true)
                .setRequiresStorageNotLow(true)
                .build()
        val request =
            PeriodicWorkRequestBuilder<DictUpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** 进程内前台兜底：若已开启自动更新、任一更新域距上次检查 ≥24h 且处于非计费网络，静默跑一次检查 */
    fun triggerForegroundCheckIfDue(context: Context) {
        val app = context.applicationContext
        val settings = WanwenSettings(app)
        if (!settings.onlineFeaturesEnabled || !settings.autoCheckUpdate) return
        val now = System.currentTimeMillis()
        val anyOverdue =
            (now - settings.appLastCheckAt >= CHECK_INTERVAL_MS) ||
                (now - settings.dictLastCheckAt >= CHECK_INTERVAL_MS) ||
                (now - settings.modelLastCheckAt >= CHECK_INTERVAL_MS)
        if (!anyOverdue) return
        if (!isOnUnmeteredNetwork(app)) return
        if (!foregroundCheckedThisProcess.compareAndSet(false, true)) return
        Thread({
            runLightweightCheck(app)
        }, "wanwen-fg-update-check").apply { isDaemon = true }.start()
    }

    /** 执行一次串行防重入的三域独立检查；返回 true 表示至少一项远端检查成功，false 表示全部因网络异常失败 */
    internal fun runLightweightCheck(app: Context): Boolean {
        val settings = WanwenSettings(app)
        if (!settings.onlineFeaturesEnabled || !settings.autoCheckUpdate) return true
        if (!checkInFlight.compareAndSet(false, true)) return true
        try {
            var anyOk = false
            val curCode = AppUpdateManager.currentVersionCode(app)
            AppUpdateManager.checkLatest(app)
                .onSuccess { manifest ->
                    anyOk = true
                    settings.appLastCheckAt = System.currentTimeMillis()
                    if (AppUpdateLogic.isNewerVersion(manifest, curCode, Build.VERSION.SDK_INT)) {
                        settings.lastFoundAppVersionCode = manifest.versionCode
                        settings.lastFoundAppVersionName = manifest.versionName
                        settings.lastFoundAppChangelog = manifest.changelog
                    } else {
                        settings.lastFoundAppVersionCode = 0
                        settings.lastFoundAppVersionName = ""
                        settings.lastFoundAppChangelog = ""
                    }
                }
            ModelUpdateManager.checkLatest(app)
                .onSuccess { list ->
                    anyOk = true
                    settings.modelLastCheckAt = System.currentTimeMillis()
                    val installedShas = ModelUpdateManager.installedModelSha256s(app)
                    val installedVersions = ModelUpdateManager.installedModelVersions(app)
                    val count = list.count { ModelUpdateLogic.isUpdateAvailable(it, installedShas, installedVersions, curCode) }
                    settings.lastFoundModelUpdateCount = count
                }
            val dictSummary = runCatching { DictUpdateManager.checkAndApplyUpdates(app, includeSubscriptions = true) }.getOrNull()
            if (dictSummary != null && (dictSummary.manifestError == null || dictSummary.totalUpdated > 0 || dictSummary.builtinUpToDate > 0)) {
                anyOk = true
            }
            return anyOk
        } finally {
            checkInFlight.set(false)
        }
    }

    private fun isOnUnmeteredNetwork(context: Context): Boolean =
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            } else {
                !cm.isActiveNetworkMetered
            }
        }.getOrDefault(false)
}

class DictUpdateWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        val settings = WanwenSettings(app)
        if (!settings.onlineFeaturesEnabled || !settings.autoCheckUpdate) return Result.success()
        val ok = DictUpdateScheduler.runLightweightCheck(app)
        return if (!ok && runAttemptCount < 3) Result.retry() else Result.success()
    }
}
