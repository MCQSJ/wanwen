/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.model

import com.osfans.trime.wanwen.HapticMode
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 触感 7 档 → 界面 4 档的映射：写回时必须落在最近的一档，不能出现「显示中、存的是较强」。
 */
class HapticBucketsTest :
    FunSpec({
        test("四档标签固定") {
            HapticBuckets.labels shouldBe listOf("关", "轻", "中", "强")
        }

        test("旧 7 档归并到 4 档") {
            HapticBuckets.bucket(HapticMode.NONE) shouldBe 0
            HapticBuckets.bucket(HapticMode.SYSTEM) shouldBe 0
            HapticBuckets.bucket(HapticMode.WEAK) shouldBe 1
            HapticBuckets.bucket(HapticMode.SLIGHT) shouldBe 1
            HapticBuckets.bucket(HapticMode.MEDIUM) shouldBe 2
            HapticBuckets.bucket(HapticMode.STRONGER) shouldBe 3
            HapticBuckets.bucket(HapticMode.STRONG) shouldBe 3
        }

        test("选 4 档写回具体的内部档位，再读回是同一档") {
            (0..3).forEach { index ->
                val mode = HapticBuckets.mode(index)
                HapticBuckets.bucket(mode) shouldBe index
            }
        }

        test("越界夹住，不产生非法值") {
            HapticBuckets.mode(-5) shouldBe HapticMode.NONE
            HapticBuckets.mode(9) shouldBe HapticMode.STRONG
        }
    })
