/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class T9InputKeyTest :
    FunSpec({
        test("alpha70：九键 2..9 映射为 ASCII 字符码 50..57，不是控制字符 2..9") {
            for (digit in 2..9) {
                T9InputKey.rimeKeyCodeOf(digit) shouldBe ('0'.code + digit)
                T9InputKey.rimeKeyCodeOf(digit) shouldBe (48 + digit)
                (T9InputKey.rimeKeyCodeOf(digit) in 50..57) shouldBe true
            }
            T9InputKey.rimeKeyCodeOf(2) shouldBe 50
            T9InputKey.rimeKeyCodeOf(9) shouldBe 57
        }

        test("alpha70：ASCII '2'..'9' 进入 T9_DIGIT 批次，可连续合并") {
            val q = KeyBatchQueue()
            for (digit in 2..9) {
                val code = T9InputKey.rimeKeyCodeOf(digit)
                KeyBatchQueue.kindOf(code) shouldBe KeyBatchKind.T9_DIGIT
                q.enqueue(code, 1000L + digit)
            }
            val batch = q.pollBatch()!!
            batch.kind shouldBe KeyBatchKind.T9_DIGIT
            batch.size shouldBe 8
            String(batch.values.map { it.toChar() }.toCharArray()) shouldBe "23456789"
            // 旧 bug 的 2..9 不应进入 T9 数字批次
            for (bad in 2..9) KeyBatchQueue.kindOf(bad) shouldBe KeyBatchKind.SINGLE
        }
    })
