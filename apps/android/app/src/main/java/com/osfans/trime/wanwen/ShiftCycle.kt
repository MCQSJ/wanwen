/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/** 上档状态 */
enum class ShiftState {
    /** 未按下 */
    OFF,

    /** 单次大写：下一个字母大写，之后自动复位 */
    ONCE,

    /** 锁定大写：连打全大写，再点一次解除 */
    LOCKED,
}

/**
 * 英文上档（⇧）的**三态循环**——纯函数，不碰 Android，JVM 单测直接钉死每一条转移。
 *
 * 主人说的是「英文的大小写切换经常卡住」。旧实现只有两条分支：
 * ```
 * LOCKED → OFF
 * ≤400ms  → LOCKED
 * else    → ONCE          // ONCE 再点也落这里 ⇒ 永远关不掉
 * ```
 * 于是「ONCE 了想取消」只能连点两下——而连点两下又被判成锁定，看起来就是卡住。
 *
 * 现在四态口径（与 iPhone / 微信输入法一致的可预期循环）：
 *
 * | 当前 | 距上次点 ⇧ | 结果 |
 * |:---|:---|:---|
 * | LOCKED | 任意 | OFF（锁定状态下单击即解除） |
 * | ONCE | ≤ [doubleTapMs] | LOCKED（快速二连 = 锁） |
 * | ONCE | > [doubleTapMs] | OFF（慢慢再点 = 取消） |
 * | OFF | ≤ [doubleTapMs] | LOCKED |
 * | OFF | > [doubleTapMs] | ONCE |
 *
 * 调用方负责把「上一次点 ⇧ 的时刻」在**每次中英切换时清零**（[WanwenImeService.setAsciiMode]）：
 * 中文态那一下 ⇧ 是「进临时英文」，不该算成英文态双击的第一下。
 */
object ShiftCycle {
    /**
     * 点一下 ⇧ 之后的状态。
     *
     * @param current 当前状态
     * @param sinceLastTapMs 距上一次点 ⇧ 的毫秒数（没点过传 [Long.MAX_VALUE]）
     * @param doubleTapMs 双击判定窗口
     */
    fun next(
        current: ShiftState,
        sinceLastTapMs: Long,
        doubleTapMs: Long,
    ): ShiftState =
        when {
            current == ShiftState.LOCKED -> ShiftState.OFF
            sinceLastTapMs <= doubleTapMs -> ShiftState.LOCKED
            current == ShiftState.ONCE -> ShiftState.OFF
            else -> ShiftState.ONCE
        }
}
