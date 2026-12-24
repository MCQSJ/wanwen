/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 中英态切换的唯一判据（纯函数，JVM 单测直接锁行为）。
 *
 * 规则：
 * - 用户主动切到英文键盘（[userToggle]）＝持久英文，直到用户再切回中文；
 * - 中文态点 Shift（[enterOneShot]）＝临时英文，只在空格 / 标点 / 回车后由 [endOneShot] 回中文；
 * - **退格永远不改中英态**（[afterBackspace]）——空输入连按退格、删空当前词再退格都保持原态；
 * - 同一个输入框的 restartInput（如删空最后一个字母后宿主重启输入）不得把英文态重置回中文；
 *   只有真正换到新输入框且新框不是强制英文档时，才回到中文（[onFieldStart]）。
 */
object AsciiModePolicy {
    data class State(
        val ascii: Boolean = false,
        val oneShot: Boolean = false,
    )

    fun userToggle(current: State): State =
        if (current.ascii && !current.oneShot) {
            State(ascii = false, oneShot = false)
        } else {
            State(ascii = true, oneShot = false)
        }

    fun enterOneShot(): State = State(ascii = true, oneShot = true)

    fun endOneShot(current: State): State =
        if (current.oneShot) State(ascii = false, oneShot = false) else current

    /** 退格不改变中英态（也绝不提前结束临时英文） */
    fun afterBackspace(current: State): State = current

    /**
     * 输入连接建立 / restartInput 时该落到哪种中英态。
     * @param profileAscii 当前输入框是否强制英文（密码 / 邮箱 / URL / 数字）
     * @param restarting 系统是否在同一次输入连接里重启输入
     */
    fun onFieldStart(
        current: State,
        profileAscii: Boolean,
        restarting: Boolean,
    ): State =
        when {
            profileAscii -> State(ascii = true, oneShot = false)
            restarting -> current
            else -> State(ascii = false, oneShot = false)
        }
}
