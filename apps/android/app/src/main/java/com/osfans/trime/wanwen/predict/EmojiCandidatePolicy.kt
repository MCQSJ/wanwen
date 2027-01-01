/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

/**
 * 候选栏 Emoji 伴随展示护栏（纯 Kotlin，零 Android 依赖，JVM 单测直接断言）。
 *
 * 设计原则：
 * - 中文黄金位优先：前 [minSlot]（默认 3）个位置绝不被纯 Emoji 抢占；
 * - 克制防刷屏：首屏窗口 [window]（默认 10）内最多保留 [maxCount]（默认 1）个纯 Emoji，
 *   其余 Emoji 顺延到窗口之后（不静默丢弃候选，保留原引擎索引）；
 * - 若列表里全为 Emoji 或中文不足 [minSlot] 个，安全退化为原样追加。
 */
object EmojiCandidatePolicy {
    const val DEFAULT_MIN_SLOT = 3
    const val DEFAULT_MAX_COUNT = 1
    const val DEFAULT_WINDOW = 10

    /** 判断候选文本是否为纯 Emoji / 图形符号（不含任何汉字、字母或数字） */
    fun isPureEmoji(text: String): Boolean {
        if (text.isEmpty()) return false
        var hasPictograph = false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            // 跳过 ZWJ、变体选择符、肤色修饰符、组合键帽符号
            if (cp == 0x200D || cp == 0xFE0F || cp == 0xFE0E || cp == 0x20E3 || cp in 0x1F3FB..0x1F3FF) {
                continue
            }
            if (cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF) return false
            if (cp in '0'.code..'9'.code || cp in 'A'.code..'Z'.code || cp in 'a'.code..'z'.code) return false
            if (isEmojiCodePoint(cp)) {
                hasPictograph = true
            } else {
                return false
            }
        }
        return hasPictograph
    }

    private fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x2B00..0x2BFF ||
            cp in 0x2190..0x21FF ||
            cp == 0x203C ||
            cp == 0x2049 ||
            cp == 0x2122 ||
            cp == 0x2139 ||
            cp == 0x3030 ||
            cp == 0x303D ||
            cp == 0x3297 ||
            cp == 0x3299

    /**
     * 在前 [window] 个候选中保护前 [minSlot] 位不被 Emoji 抢占，并限制最多 [maxCount] 个 Emoji；
     * 超出的 Emoji 顺延到窗口末尾，所有原始对象及其引擎索引完全保留。
     */
    fun <T> deferAndLimit(
        items: List<T>,
        textOf: (T) -> String,
        minSlot: Int = DEFAULT_MIN_SLOT,
        maxCount: Int = DEFAULT_MAX_COUNT,
        window: Int = DEFAULT_WINDOW,
    ): List<T> {
        if (items.size <= 1) return items
        val limitWindow = minOf(items.size, window)
        var anyEmoji = false
        for (i in 0 until limitWindow) {
            if (isPureEmoji(textOf(items[i]))) {
                anyEmoji = true
                break
            }
        }
        if (!anyEmoji) return items

        val words = ArrayList<T>(limitWindow)
        val keptEmojis = ArrayList<T>(maxCount.coerceAtLeast(0))
        val deferredEmojis = ArrayList<T>()
        for (i in 0 until limitWindow) {
            val item = items[i]
            if (isPureEmoji(textOf(item))) {
                if (keptEmojis.size < maxCount) {
                    keptEmojis += item
                } else {
                    deferredEmojis += item
                }
            } else {
                words += item
            }
        }
        val out = ArrayList<T>(items.size)
        val insertPos = minOf(minSlot.coerceAtLeast(0), words.size)
        for (i in 0 until insertPos) out += words[i]
        out.addAll(keptEmojis)
        for (i in insertPos until words.size) out += words[i]
        out.addAll(deferredEmojis)
        for (i in limitWindow until items.size) out += items[i]
        return out
    }
}
