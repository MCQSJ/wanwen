/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class KeyEmitCoalescerTest :
    FunSpec({
        test("P4.2：连发多键默认压制中间帧，最后一个键一定刷新") {
            val c = KeyEmitCoalescer()
            // 10 个键排队：前 9 个（pending>1）都压制
            for (pending in 10 downTo 2) {
                c.shouldSuppress(pendingCount = pending, nowMs = 1000L + (10 - pending)) shouldBe true
            }
            // 最后一键 pending=1 -> 必须 emit
            c.shouldSuppress(pendingCount = 1, nowMs = 1010L) shouldBe false
            c.markEmitted(1010L)
            c.shouldSuppress(pendingCount = 1, nowMs = 1012L) shouldBe false
        }

        test("P4.2：长串保活间隔放宽到 150ms") {
            val c = KeyEmitCoalescer()
            c.markEmitted(0L)
            c.shouldSuppress(pendingCount = 4, nowMs = 149L) shouldBe true
            // 距上次实际 emit 达到 150ms：允许保活刷新
            c.shouldSuppress(pendingCount = 4, nowMs = 150L) shouldBe false
            c.markEmitted(150L)
            c.shouldSuppress(pendingCount = 3, nowMs = 299L) shouldBe true
        }

        test("P4.2：退格连删中间帧完全压制，仅最后一键刷新") {
            val c = KeyEmitCoalescer()
            c.markEmitted(0L)
            for (pending in 10 downTo 2) {
                c.shouldSuppress(pendingCount = pending, nowMs = 1000L + pending, isBackspace = true) shouldBe true
            }
            c.shouldSuppress(pendingCount = 1, nowMs = 5000L, isBackspace = true) shouldBe false
        }

        test("P4.1：队列把 10 个连续字母合成 1 批（同顺序），最后一个键总在批尾") {
            val q = KeyBatchQueue()
            "wojintianx".forEachIndexed { i, ch -> q.enqueue(ch.code, 100L + i) }
            q.size() shouldBe 10
            val batch = q.pollBatch()!!
            batch.kind shouldBe KeyBatchKind.LETTER
            batch.size shouldBe 10
            String(batch.values.map { it.toChar() }.toCharArray()) shouldBe "wojintianx"
            batch.keyInAt shouldBe 100L
            q.pollBatch() shouldBe null
        }

        test("P4.1：10 个连续退格合成 1 批，最后键在批尾") {
            val q = KeyBatchQueue()
            repeat(10) { i -> q.enqueue(0xff08, 200L + i) }
            val batch = q.pollBatch()!!
            batch.kind shouldBe KeyBatchKind.BACKSPACE
            batch.size shouldBe 10
            batch.keyInAt shouldBe 200L
            q.pollBatch() shouldBe null
        }

        test("P4.1：不同键型 / 功能键不跨类合并，顺序不变") {
            val q = KeyBatchQueue()
            q.enqueue('a'.code, 1L)
            q.enqueue('b'.code, 2L)
            q.enqueue('2'.code, 3L)
            q.enqueue('3'.code, 4L)
            q.enqueue(' '.code, 5L)
            q.enqueue('c'.code, 6L)
            val first = q.pollBatch()!!
            first.kind shouldBe KeyBatchKind.LETTER
            String(first.values.map { it.toChar() }.toCharArray()) shouldBe "ab"
            val digits = q.pollBatch()!!
            digits.kind shouldBe KeyBatchKind.T9_DIGIT
            String(digits.values.map { it.toChar() }.toCharArray()) shouldBe "23"
            val single = q.pollBatch()!!
            single.kind shouldBe KeyBatchKind.SINGLE
            single.size shouldBe 1
            q.pollBatch()!!.values.map { it.toChar() } shouldBe listOf('c')
        }
    })
