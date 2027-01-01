/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.wanwen.WanwenWarmupService
import java.lang.ref.WeakReference

/**
 * 设置页 / 词库页手动触发部署的统一防抖与前台保活入口：
 * - 连点多个开关在 [debounceMs] 内合并为**单次**部署；
 * - 优先拉起 [WanwenWarmupService.startForUpdate]（`dataSync` 静默前台服务），防止切后台被国产 ROM 强杀中断；
 * - 先落持久化 `pending_dict_deploy.flag`（仅在 `Rime.deploy()` 真正成功后清除），即便强杀也能下次自愈。
 */
object UiDeployHelper {
    const val DEFAULT_DEBOUNCE_MS = 650L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var pendingRunnable: Runnable? = null

    /** 纯函数判据，供 JVM 单测验证 */
    internal fun shouldUseForegroundService(
        isFinishing: Boolean,
        isDestroyed: Boolean,
    ): Boolean = !isFinishing && !isDestroyed

    fun scheduleUpdateDeploy(
        activity: Activity,
        debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    ) {
        val appCtx = activity.applicationContext
        val ref = WeakReference(activity)
        // 先落磁盘标记，保证在 debounce 窗口或部署途中进程被杀时下次启动仍会补编
        DataManager.markPendingDictDeploy()
        mainHandler.post {
            pendingRunnable?.let { mainHandler.removeCallbacks(it) }
            val task =
                Runnable {
                    pendingRunnable = null
                    val act = ref.get()
                    if (act != null && shouldUseForegroundService(act.isFinishing, act.isDestroyed)) {
                        WanwenWarmupService.startForUpdate(act)
                    } else {
                        Thread({
                            runCatching { DeployRunner.deploy(appCtx) }
                        }, "wanwen-ui-deploy").apply { isDaemon = true }.start()
                    }
                }
            pendingRunnable = task
            mainHandler.postDelayed(task, debounceMs.coerceAtLeast(0L))
        }
    }
}
