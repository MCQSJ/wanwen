/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.account.AccountStore
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 常规数据同步调度（alpha76）：零后台常驻。
 *
 * - 收键盘（onFinishInputView）时若有脏数据且距上次同步超过 20 分钟，才安排一次轻量异步同步；
 * - 另挂 WorkManager 12 小时 + 有网兜底，与 Android Freezer 合规共处；
 * - 常规同步绝不触发 RIME 全量 Deploy。
 */
object SyncScheduler {
    const val THROTTLE_MS = 20L * 60 * 1000
    private const val PERIODIC_NAME = "wanwen-periodic-sync"
    private const val ONESHOT_NAME = "wanwen-oneshot-sync"

    fun eligible(
        lastSyncAtMs: Long,
        nowMs: Long,
        hasDirtyData: Boolean,
        throttleMs: Long = THROTTLE_MS,
    ): Boolean = hasDirtyData && (lastSyncAtMs <= 0L || nowMs - lastSyncAtMs >= throttleMs)

    fun schedulePeriodic(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<WanwenSyncWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
        WorkManager
            .getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** 收键盘时机：满足节流才入队一次性 Worker，不阻塞主线程 */
    fun maybeEnqueueOnKeyboardHide(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val app = context.applicationContext
        val account = AccountStore(app)
        val settings = WanwenSettings(app)
        if (!settings.onlineFeaturesEnabled) return false
        val hasRemote =
            when (settings.syncMode) {
                WanwenSettings.SYNC_MODE_WANWEN -> account.isLoggedIn
                WanwenSettings.SYNC_MODE_WEBDAV -> settings.webdavUrl.isNotBlank()
                else -> false
            }
        if (!hasRemote) return false
        if (!eligible(account.lastSyncAt, nowMs, hasDirtyData = true)) return false
        val request =
            OneTimeWorkRequestBuilder<WanwenSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
        WorkManager.getInstance(app).enqueueUniqueWork(ONESHOT_NAME, ExistingWorkPolicy.KEEP, request)
        return true
    }
}

class WanwenSyncWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        val account = AccountStore(app)
        val settings = WanwenSettings(app)
        if (!settings.onlineFeaturesEnabled) return Result.success()
        val remoteReady =
            when (settings.syncMode) {
                WanwenSettings.SYNC_MODE_WANWEN -> account.isLoggedIn
                WanwenSettings.SYNC_MODE_WEBDAV -> settings.webdavUrl.isNotBlank()
                else -> false
            }
        if (!remoteReady) return Result.success()
        runCatching { SyncEngine(app).syncAll() }
        // userdb 增量文本同步：只写文本文件，绝不触发 RIME 全量 Deploy
        runCatching {
            val now = System.currentTimeMillis()
            val entries =
                com.osfans.trime.wanwen.stats.LocalStats(app).userDict()
                    .map { (word, count) -> UserWordEntry(word, count, now) }
            val rimeDir = File(com.osfans.trime.wanwen.config.ConfigEngine.baseDir(app), "rime")
            UserdbTextSync.writeTextFile(File(rimeDir, "wanwen_userdb.txt"), entries)
        }
        return Result.success()
    }
}
