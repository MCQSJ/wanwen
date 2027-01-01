/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class EchoStaleGuardTest :
    FunSpec({
        test("P4.2：队列还有按键时引擎滞后响应不得覆盖本地回显与候选") {
            EchoStaleGuard.shouldApplyEnginePreedit(0) shouldBe true
            EchoStaleGuard.shouldApplyEngineCandidates(0) shouldBe true
            EchoStaleGuard.shouldApplyEnginePreedit(1) shouldBe false
            EchoStaleGuard.shouldApplyEnginePreedit(10) shouldBe false
            EchoStaleGuard.shouldApplyEngineCandidates(1) shouldBe false
            EchoStaleGuard.shouldApplyEngineCandidates(10) shouldBe false
        }
        test("alpha70：pending 仅在队列排空时为 0，末批次允许刷新最终候选") {
            val q = KeyBatchQueue()
            for (c in "nihao") q.enqueue(c.code, 1L)
            var pending = 0
            repeat(5) { pending++ }
            while (q.size() > 0) {
                val batch = q.pollBatch()!!
                pending -= batch.size
                if (pending == 0) {
                    EchoStaleGuard.shouldApplyEngineCandidates(pending) shouldBe true
                    EchoStaleGuard.shouldApplyEnginePreedit(pending) shouldBe true
                } else {
                    EchoStaleGuard.shouldApplyEngineCandidates(pending) shouldBe false
                    EchoStaleGuard.shouldApplyEnginePreedit(pending) shouldBe false
                }
            }
            pending shouldBe 0
        }
    })
