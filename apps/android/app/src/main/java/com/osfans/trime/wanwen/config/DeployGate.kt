/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.os.SystemClock
import kotlinx.coroutines.delay
import timber.log.Timber

/**
 * 部署空闲门：**打字过程中不许触发 `deploy`**（设计 §4.6）。
 *
 * 原因不是洁癖：`Rime.deploy()` 与按键共用同一把锁，而一次完整部署要重建 47 MB
 * 词库（首次 1–2 分钟）。用户在打字时部署，等于把每个键都排在部署后面——实测
 * 长串输入「越打越卡到 2–3 秒/字」就是这条链路。所以部署前先等「最后一键后 1.5 s」，
 * 并且最多等 10 s（用户一直在打字也不能永远不部署，否则改完设置永远不生效）。
 *
 * 用法：按键路径调 [noteKey]；任何要部署的调用方先 `awaitIdle()` 再 `runOnReady { deploy() }`。
 */
object DeployGate {
    /** 最后一键之后安静多久才允许部署 */
    const val IDLE_MS = 1_500L

    /** 连续打字时的最长等待：到点就部署，避免「一直打就一直不生效」 */
    const val MAX_WAIT_MS = 10_000L

    @Volatile
    private var lastKeyAt = 0L

    /** 按键路径每处理一个键调一次（**只记时间，不做事**，不许在这里写盘/部署） */
    fun noteKey() {
        lastKeyAt = SystemClock.elapsedRealtime()
    }

    fun idleForMs(): Long = SystemClock.elapsedRealtime() - lastKeyAt

    /**
     * 等到「可以部署」：最后一键后安静 [IDLE_MS]，或本轮等待累计到 [MAX_WAIT_MS]。
     *
     * @return 实际等待的毫秒数（写进 PerfTrace 便于事后核对空闲门有没有生效）
     */
    suspend fun awaitIdle(): Long {
        val start = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val sinceKey = now - lastKeyAt
            val waited = now - start
            if (sinceKey >= IDLE_MS) return waited
            if (waited >= MAX_WAIT_MS) {
                Timber.w("DeployGate: 打字持续 %d ms，已到最长等待，放行部署", waited)
                return waited
            }
            val next = minOf(IDLE_MS - sinceKey, MAX_WAIT_MS - waited)
            delay(next.coerceAtLeast(16L))
        }
    }
}
