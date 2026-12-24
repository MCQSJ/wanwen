/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import java.util.Locale

/**
 * 读数格式化。纯函数（不碰 Android），单测直接覆盖。
 *
 * 规则：数字千分位；时长按「秒 / 分 / 时」取最短可读；没有数据给 0，不编造。
 */
object WanwenFormat {
    /** `12345` → `12,345`；负数保留符号 */
    fun number(value: Int): String = String.format(Locale.US, "%,d", value)

    /** `12345` → `12,345`（长整数，图表用） */
    fun count(value: Long): String = String.format(Locale.US, "%,d", value)

    /**
     * 活跃时长：
     * - `< 60s` → `N 秒`
     * - `< 60min` → `N 分`
     * - 其余 → `H 时 M 分`（M=0 时只写 `H 时`）
     */
    fun duration(ms: Long): String {
        if (ms <= 0L) return "0 分"
        val seconds = ms / 1000L
        if (seconds < 60L) return "$seconds 秒"
        val minutes = seconds / 60L
        if (minutes < 60L) return "$minutes 分"
        val hours = minutes / 60L
        val rest = minutes % 60L
        return if (rest == 0L) "$hours 时" else "$hours 时 $rest 分"
    }

    /** 百分比：0–100 截断 */
    fun percent(value: Int): String = "${value.coerceIn(0, 100)}%"

    /** 词条数这类大数：≥10000 时写「万」，保留一位小数 */
    fun compact(value: Long): String =
        if (value >= 10_000L) {
            val w = value / 10_000.0
            String.format(Locale.US, "%.1f 万", w)
        } else {
            count(value)
        }

    /** 相对时间（如上次检查词库更新）：刚刚 / N 分钟前 / N 小时前 / N 天前 */
    fun relativeTime(
        epochMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        if (epochMs <= 0L) return "从未"
        val diff = (nowMs - epochMs).coerceAtLeast(0L)
        val minutes = diff / 60_000L
        return when {
            minutes < 1L -> "刚刚"
            minutes < 60L -> "$minutes 分钟前"
            minutes < 24L * 60L -> "${minutes / 60L} 小时前"
            else -> "${minutes / (24L * 60L)} 天前"
        }
    }
}
