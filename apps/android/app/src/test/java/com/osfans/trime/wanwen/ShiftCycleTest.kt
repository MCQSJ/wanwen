/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 英文上档三态循环。
 *
 * 旧实现在 ONCE 上再点仍落 ONCE——「关不掉」，主人说的「大小写切换经常卡住」就是它。
 * 这里把四条转移逐条钉死（间隔 400ms 为界）。
 */
class ShiftCycleTest :
    FunSpec({
        val doubleTap = 400L

        fun tap(
            current: ShiftState,
            gap: Long,
        ) = ShiftCycle.next(current, gap, doubleTap)

        test("慢点：OFF → ONCE → OFF（第一次单击单次大写，第二次单击取消）") {
            tap(ShiftState.OFF, Long.MAX_VALUE) shouldBe ShiftState.ONCE
            tap(ShiftState.ONCE, 1_200L) shouldBe ShiftState.OFF
        }

        test("快点：OFF → ONCE → LOCKED → OFF（双击锁定、再点解除）") {
            tap(ShiftState.OFF, Long.MAX_VALUE) shouldBe ShiftState.ONCE
            tap(ShiftState.ONCE, 200L) shouldBe ShiftState.LOCKED
            tap(ShiftState.LOCKED, 200L) shouldBe ShiftState.OFF
            // 解除之后再单击（慢）仍是单次大写，不会又跳回锁定
            tap(ShiftState.OFF, 5_000L) shouldBe ShiftState.ONCE
        }

        test("锁定状态下无论间隔多短，单击即解除") {
            tap(ShiftState.LOCKED, 50L) shouldBe ShiftState.OFF
            tap(ShiftState.LOCKED, 10_000L) shouldBe ShiftState.OFF
        }

        test("OFF 状态下的快速点击仍进 ONCE（避免取消自动大写后立刻再点误锁全大写）") {
            tap(ShiftState.OFF, 100L) shouldBe ShiftState.ONCE
            // 模拟句首自动大写 ONCE → 点掉变 OFF → 100ms 内反悔再点 → ONCE
            val cancelled = tap(ShiftState.ONCE, 800L)
            cancelled shouldBe ShiftState.OFF
            tap(cancelled, 100L) shouldBe ShiftState.ONCE
        }

        test("400ms 边界：仅 ONCE 状态下等于窗口算双击锁定，OFF 始终进 ONCE") {
            tap(ShiftState.OFF, 400L) shouldBe ShiftState.ONCE
            tap(ShiftState.OFF, 401L) shouldBe ShiftState.ONCE
            tap(ShiftState.ONCE, 400L) shouldBe ShiftState.LOCKED
            tap(ShiftState.ONCE, 401L) shouldBe ShiftState.OFF
        }

        test("中英切换后首次按 ⇧ 不锁定（调用方把 lastShiftTapMs 清零 → 传 Long.MAX_VALUE）") {
            // 切到英文时状态已复位成 OFF，间隔按「没点过」算
            tap(ShiftState.OFF, Long.MAX_VALUE) shouldBe ShiftState.ONCE
        }
    })
