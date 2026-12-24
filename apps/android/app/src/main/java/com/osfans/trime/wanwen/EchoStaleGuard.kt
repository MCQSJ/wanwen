/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * P4.2 本地回显防倒灌守门（纯函数）。
 *
 * 队列里仍有待处理按键（`pendingKeyCount > 0`）时，引擎回来的上一帧响应已滞后：
 * 不能拿它覆盖本地 `echoBuffer` / 候选栏 preedit，也不能用旧候选覆盖候选栏。
 * 等队列排空（最后一帧）再统一对齐。
 */
object EchoStaleGuard {
    fun shouldApplyEnginePreedit(pendingKeyCount: Int): Boolean = pendingKeyCount <= 0

    fun shouldApplyEngineCandidates(pendingKeyCount: Int): Boolean = pendingKeyCount <= 0
}
