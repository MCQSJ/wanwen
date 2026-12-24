/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.osfans.trime.wanwen.WanwenSettings
import java.util.concurrent.TimeUnit

/**
 * 词库定期自动检查更新调度器（仅在 Wi-Fi 且电量充足时运行）。
 *
 * 覆盖内置基础词库、自带扩展词库、通用联想词库及用户主动添加的远程订阅词库；
 * 绝不触碰个人词库（`.userdb`）。受 [WanwenSettings.dictAutoCheckUpdate] 开关控制。
 */
object DictUpdateScheduler {
    private const val PERIODIC_NAME = "wanwen-dict-auto-update"

    fun syncSchedule(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        if (!WanwenSettings(app).dictAutoCheckUpdate) {
            wm.cancelUniqueWork(PERIODIC_NAME)
            return
        }
        val constraints =
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresBatteryNotLow(true)
                .build()
        val request =
            PeriodicWorkRequestBuilder<DictUpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

class DictUpdateWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        if (!WanwenSettings(app).dictAutoCheckUpdate) return Result.success()
        runCatching {
            DictUpdateManager.checkAndApplyUpdates(app, includeSubscriptions = true)
        }
        return Result.success()
    }
}
