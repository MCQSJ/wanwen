/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * T-219 · 编辑面板方向键「按住重复」的节拍（[HoldRepeat]）。
 *
 * 纯算术 + 纯策略，不需要模拟器：计时的载体是 `ImeTile` 里的 Handler，
 * 这里钉住的是它要遵守的节拍与「哪些动作允许重复」。
 */
class HoldRepeatTest :
    FunSpec({
        context("哪些动作按住会重复") {
            test("四个方向键都重复") {
                for (action in listOf(EditAction.LEFT, EditAction.RIGHT, EditAction.UP, EditAction.DOWN)) {
                    HoldRepeat.repeats(action) shouldBe true
                }
            }

            test("选择 / 删除 / 复制 / 剪切 / 粘贴 一律不重复（连发就是事故）") {
                for (action in
                    listOf(
                        EditAction.TOGGLE_SELECT,
                        EditAction.DELETE,
                        EditAction.COPY,
                        EditAction.CUT,
                        EditAction.PASTE,
                    )) {
                    HoldRepeat.repeats(action) shouldBe false
                }
            }

            test("全量枚举：16 个动作里只有 4 个可重复，且正好是方向键") {
                EditAction.values().size shouldBe 16
                EditAction.values().filter { HoldRepeat.repeats(it) } shouldBe
                    listOf(EditAction.LEFT, EditAction.RIGHT, EditAction.UP, EditAction.DOWN)
            }
        }

        context("节拍：350ms 首次，之后每 80ms") {
            test("第 n 次重复 = 350 + (n-1) × 80") {
                HoldRepeat.FIRST_DELAY_MS shouldBe 350L
                HoldRepeat.INTERVAL_MS shouldBe 80L
                HoldRepeat.delayFor(1) shouldBe 350L
                HoldRepeat.delayFor(2) shouldBe 430L
                HoldRepeat.delayFor(3) shouldBe 510L
                HoldRepeat.delayFor(10) shouldBe 1_070L
            }

            test("350ms 之前一次都不走（短按不会被重复抢跑）") {
                HoldRepeat.countAt(0) shouldBe 0
                HoldRepeat.countAt(1) shouldBe 0
                HoldRepeat.countAt(349) shouldBe 0
            }

            test("350 整点走第一格，之后每 80ms 一格") {
                HoldRepeat.countAt(350) shouldBe 1
                HoldRepeat.countAt(429) shouldBe 1
                HoldRepeat.countAt(430) shouldBe 2
                HoldRepeat.countAt(509) shouldBe 2
                HoldRepeat.countAt(510) shouldBe 3
            }

            test("按住 1 秒走 9 格、2 秒 21 格（比手点快一个量级，又不至于飞掉）") {
                HoldRepeat.countAt(1_000) shouldBe 9
                HoldRepeat.countAt(2_000) shouldBe 21
            }

            test("delayFor 与 countAt 互为反函数：每次触发点前一刻恰好少一格") {
                val fires = (1..21).map { HoldRepeat.delayFor(it) }
                fires.first() shouldBe 350L
                fires.last() shouldBe 1_950L
                fires.zipWithNext { a, b -> b - a }.toSet() shouldBe setOf(80L)
                for ((index, at) in fires.withIndex()) {
                    HoldRepeat.countAt(at) shouldBe index + 1
                    HoldRepeat.countAt(at - 1) shouldBe index
                }
            }
        }

        context("松手：短按只一次，长按松手不多走一格") {
            test("一次都没重复过 → 松手补这一次（短按整段只有一格）") {
                HoldRepeat.firesOnRelease(repeatsFired = false) shouldBe true
            }

            test("已经重复过 → 松手不再补（350ms 整点松手不会走两格）") {
                HoldRepeat.firesOnRelease(repeatsFired = true) shouldBe false
            }
        }
    })
