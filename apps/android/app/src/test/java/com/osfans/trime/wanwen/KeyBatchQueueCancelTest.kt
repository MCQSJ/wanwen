/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** alpha74：新按键入队置位取消标志，消费新批次前复位 */
class KeyBatchQueueCancelTest :
    FunSpec({
        test("enqueue 置位取消，pollBatch 取出批次前复位") {
            var cancels = 0
            var resets = 0
            val q =
                KeyBatchQueue(
                    onComposeCancel = { cancels++ },
                    onComposeReset = { resets++ },
                )
            q.pollBatch() shouldBe null
            resets shouldBe 0

            q.enqueue('n'.code, 1L)
            q.enqueue('i'.code, 2L)
            cancels shouldBe 2
            resets shouldBe 0

            val batch = q.pollBatch()!!
            batch.size shouldBe 2
            resets shouldBe 1
            q.pollBatch() shouldBe null
            resets shouldBe 1
        }

        test("不同类键分批时每批消费前复位一次") {
            var resets = 0
            val q = KeyBatchQueue(onComposeReset = { resets++ })
            q.enqueue('2'.code, 1L)
            q.enqueue('3'.code, 2L)
            q.enqueue(RimeKeyBackspace, 3L)
            val first = q.pollBatch()!!
            first.size shouldBe 2
            resets shouldBe 1
            val second = q.pollBatch()!!
            second.size shouldBe 1
            resets shouldBe 2
        }
    })

private const val RimeKeyBackspace = 0xff08
