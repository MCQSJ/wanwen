/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.core.RimeKeyMapping

/** 单个按键在队列里的可合并类型：普通字母 / 九键数字 / 退格 / 单独处理 */
enum class KeyBatchKind {
    LETTER,
    T9_DIGIT,
    BACKSPACE,
    SINGLE,
}

/** 一次交给引擎的按键批次；同类型连续键合并成一帧，只构图一次 */
data class KeyBatch(
    val values: IntArray,
    val keyInAt: Long,
    val kind: KeyBatchKind,
) {
    val size: Int get() = values.size
}

/**
 * P4.1 引擎按键队列（纯 Kotlin，JVM 单测直接断言）。
 *
 * 普通字母连续键 / 九键数字连续键 / 连续退格按队列顺序合并为一批；
 * 遇到其它键或不同类型立即断开，保持按键语义与顺序不变。
 */
class KeyBatchQueue(
    /** 新按键入队时通知底层引擎取消正在进行的构图（默认 no-op，纯 JVM 单测零依赖） */
    private val onComposeCancel: () -> Unit = {},
    /** 消费新批次前复位取消位（只在真正 poll 出批次时触发） */
    private val onComposeReset: () -> Unit = {},
) {
    private data class Entry(val value: Int, val keyInAt: Long)

    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun enqueue(
        value: Int,
        keyInAt: Long,
    ): Int {
        // 新按键到来：先请求当前构图中断（若引擎仍在跑上一批），避免长串极端情况下积压卡死
        onComposeCancel()
        entries.addLast(Entry(value, keyInAt))
        return entries.size
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun clear() = entries.clear()

    /** 原子清空并返回实际丢弃的条目数，避免 size()+clear() 的 TOCTOU 竞态 */
    @Synchronized
    fun clearAndCount(): Int {
        val n = entries.size
        entries.clear()
        return n
    }

    /** 取出队首的一批；队空返回 null */
    @Synchronized
    fun pollBatch(): KeyBatch? {
        val first = entries.removeFirstOrNull() ?: return null
        // 真正消费新批次前复位取消位；后面同批按键属于这一次构图，不应被旧取消标记打断
        onComposeReset()
        val kind = kindOf(first.value)
        val values = ArrayList<Int>(8)
        values += first.value
        while (kind != KeyBatchKind.SINGLE && entries.isNotEmpty()) {
            val next = entries.first()
            if (kindOf(next.value) != kind) break
            entries.removeFirst()
            values += next.value
        }
        return KeyBatch(values.toIntArray(), first.keyInAt, kind)
    }

    companion object {
        /** 仅 26 键普通字母、九键 2–9 数字、退格可合并；其它键单键处理 */
        fun kindOf(value: Int): KeyBatchKind =
            when {
                value in 'a'.code..'z'.code -> KeyBatchKind.LETTER
                value in '2'.code..'9'.code -> KeyBatchKind.T9_DIGIT
                value == RimeKeyMapping.RimeKey_BackSpace -> KeyBatchKind.BACKSPACE
                else -> KeyBatchKind.SINGLE
            }
    }
}
