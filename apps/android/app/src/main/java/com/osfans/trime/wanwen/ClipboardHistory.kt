/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 「最近」这一页的剪贴板历史：去重、上限、敏感过滤，外加落盘用的字符串编解码。
 *
 * 单独一层的原因：面板里原来那份 `mutableListOf` 既没法单测，也说不清「什么算一条」。
 * 这里不碰 Android（`SharedPreferences` 由 [WanwenSettings] 与面板负责），判据就能用
 * 普通 JVM 单测钉住。
 *
 * 隐私：系统标记为敏感（`EXTRA_IS_SENSITIVE`）的剪贴板、空白、超长文本一律不收；
 * 落盘只在「记录剪贴板历史」开关打开时发生，开关关掉时调用方会把这份列表清空。
 */
class ClipboardHistory(
    private val maxEntries: Int = WanwenSpec.CLIP_HISTORY_MAX,
) {
    private val entries = ArrayList<String>(maxEntries)

    val size: Int get() = entries.size

    /** 只读快照：面板按它重建列表，外部改不到内部状态 */
    fun snapshot(): List<String> = entries.toList()

    /**
     * 收一条：去掉首尾空白，重复的挪到最前，超出上限挤掉最旧的。
     *
     * @return 真的收下了才是 true；敏感 / 空白 / 超长返回 false，调用方据此决定要不要落盘。
     */
    fun add(
        text: String?,
        sensitive: Boolean = false,
    ): Boolean {
        if (sensitive) return false
        val value = text?.trim().orEmpty()
        if (value.isEmpty() || value.length > MAX_ENTRY_CHARS) return false
        entries.removeAll { it == value }
        entries.add(0, value)
        while (entries.size > maxEntries) entries.removeAt(entries.size - 1)
        return true
    }

    /** 关闭开关 / 结束会话：整份清掉 */
    fun clear() {
        entries.clear()
    }

    /** 从落盘读回：同样过一遍 [add]，坏行、重复、超限都不会把列表撑爆 */
    fun load(items: List<String>) {
        entries.clear()
        for (item in items.asReversed()) add(item)
    }

    companion object {
        /**
         * 单条最长收几个字符。
         *
         * 剪贴板里可能是整篇文章；历史是「顺手再粘一次」的入口，不是剪贴板管理器，
         * 50 条 × 几十 KB 塞进 `SharedPreferences` 只会拖慢输入法启动。
         */
        const val MAX_ENTRY_CHARS = 4_000

        /** 一条一行，`\` / 换行 / 回车转义；其余字符原样保留 */
        fun encode(items: List<String>): String = items.joinToString("\n") { escape(it) }

        fun decode(raw: String?): List<String> {
            if (raw.isNullOrEmpty()) return emptyList()
            return raw.split('\n').mapNotNull { line ->
                unescape(line).takeIf { it.isNotEmpty() }
            }
        }

        private fun escape(text: String): String {
            val out = StringBuilder(text.length + 8)
            for (ch in text) {
                when (ch) {
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    else -> out.append(ch)
                }
            }
            return out.toString()
        }

        private fun unescape(line: String): String {
            if (line.indexOf('\\') < 0) return line
            val out = StringBuilder(line.length)
            var index = 0
            while (index < line.length) {
                val ch = line[index]
                if (ch == '\\' && index + 1 < line.length) {
                    when (val next = line[index + 1]) {
                        '\\' -> out.append('\\')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        else -> out.append(next)
                    }
                    index += 2
                } else {
                    out.append(ch)
                    index++
                }
            }
            return out.toString()
        }
    }
}
