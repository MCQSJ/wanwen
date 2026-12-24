/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.wanwen.WanwenSpec
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import timber.log.Timber

/**
 * 一次部署：**空闲门 → 部署 → 等它结束**（阻塞，调用方必须在后台线程）。
 *
 * 复用 `docs/设计-地基规范.md` §17.4 的三条要求：涉及 deploy 的操作走 [DeployGate]
 * （打字中不部署）；部署失败保留上一份可用配置（librime 自己保证：编译失败不覆盖
 * `build/`）；失败原因向上抛给界面，不吞。
 *
 * 设置页里那份 `writeConfigAndDeploy` 是同一套动作（先写配置再部署）；这里抽出来给
 * 「装包 / 启停词库」这类**不在设置页里发生**的路径用，避免两条路径各写一遍阈值。
 */
object DeployRunner {
    private val seq = java.util.concurrent.atomic.AtomicLong(0)
    private val deployLock = Any()

    /**
     * 每次部署在 [deployLock] 串行化下创建独立命名的自有会话并在 finally 销毁：
     * - 空闲门等待结束后才写入 `.deploying` 标记；
     * - 正常结束或 Kotlin 异常/超时均在 `finally` 清理 `.deploying`，仅原生崩溃/进程强杀会留下标记触发自愈。
     */
    fun deploy(context: Context): Result<Unit> =
        synchronized(deployLock) {
            runCatching {
                val buildDir = File(File(ConfigEngine.baseDir(context), "rime"), "build")
                val waited = runBlocking { DeployGate.awaitIdle() }
                Timber.i("DEPLOY 开始（空闲门等待 %d ms）", waited)
                DeployRecovery.begin(buildDir)
                val sessionName = "wanwen-deploy-${seq.incrementAndGet()}"
                val session = RimeDaemon.createSession(sessionName)
                try {
                    runBlocking {
                        withTimeout(WanwenSpec.COMPAT_DEPLOY_TIMEOUT_MS) {
                            session.runOnReady { deploy() }
                        }
                    }
                } finally {
                    DeployRecovery.finish(buildDir)
                    RimeDaemon.destroySession(sessionName)
                }
            }.onFailure { Timber.e(it, "DEPLOY 失败") }
        }
}
