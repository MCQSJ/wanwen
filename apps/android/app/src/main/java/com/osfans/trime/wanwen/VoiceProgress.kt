/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 语音层「正在识别」时那行小字（**纯字符串**，JVM 单测直接断言）。
 *
 * 两条口径：
 * - 段号**从 1 起**，并且被夹在 `1..total` 里——旧代码把 0 基的 index 直接画出来，
 *   第一帧闪的是「第 0/1 段」；
 * - **单段不显示计数**：只有一段时「1/1」不提供任何信息，显示「已识别」即可。
 *   主人短句场景几乎全是单段，这条比修 0/1 更显眼。
 */
internal object VoiceProgress {
    fun segmentLabel(
        completed: Int,
        total: Int,
    ): String {
        if (total <= 1) return "已识别"
        return "第 ${completed.coerceIn(1, total)}/$total 段"
    }
}
