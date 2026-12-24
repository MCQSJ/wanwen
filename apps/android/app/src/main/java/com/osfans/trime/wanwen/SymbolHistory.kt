/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import com.osfans.trime.wanwen.predict.SymbolRules

/**
 * 「最近用过的符号」——符号面板第一页的数据源。
 *
 * 只有一份列表，落 `SharedPreferences("wanwen_symbol_history")` 的 `recent` 键。
 * 分隔符取不可见控制字符 `\u001F`：符号里本来就有 `|` `/` `,` `.` 这些当分隔符会被误切。
 *
 * 不并进词库、不参与同步：这是本机的使用习惯，不是要跨端对齐的词频。
 */
object SymbolHistory {
    /** 最多留几个：面板一行 8 格，24 条正好三行 */
    const val MAX = 24

    private const val PREFS_NAME = "wanwen_symbol_history"
    private const val KEY_RECENT = "recent"
    private const val SEP = "\u001F"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 最近用过的符号，**新的在前**；最多 [MAX] 条，空串与重复项丢掉 */
    fun recent(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_RECENT, null).orEmpty()
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<String>(MAX)
        for (part in raw.split(SEP)) {
            val value = part.trim()
            if (value.isEmpty() || value in out) continue
            out.add(value)
            if (out.size >= MAX) break
        }
        return out
    }

    /**
     * 记一次使用：纯符号才记，已经在表里的**移到最前**，超出 [MAX] 的从尾部丢。
     *
     * @return 列表有没有真的变（没变就不写盘，调用方也就不必刷新页面）
     */
    fun record(
        context: Context,
        symbol: String,
    ): Boolean {
        val value = symbol.trim()
        if (!isPureSymbol(value)) return false
        val current = recent(context)
        if (current.firstOrNull() == value) return false
        val next = ArrayList<String>(MAX)
        next.add(value)
        for (item in current) {
            if (item == value) continue
            next.add(item)
            if (next.size >= MAX) break
        }
        prefs(context).edit().putString(KEY_RECENT, next.joinToString(SEP)).apply()
        return true
    }

    /** 清空最近符号记录 */
    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_RECENT).apply()
    }

    /**
     * 是不是「一个纯符号」：不含字母 / 数字 / 汉字 / 空白，长度 1–2。
     *
     * [SymbolRules.isSymbol] 是给「词 → 标点」学习用的，只认 16 个全角中文标点；
     * 符号面板还有 currency / 数学 / 箭头，那些也是符号，不能因为不在那张白名单里
     * 就永远进不了「最近」。所以先认它，再放宽到「不含字母数字」这一条。
     */
    fun isPureSymbol(text: String?): Boolean {
        val value = text?.trim().orEmpty()
        if (value.isEmpty() || value.length > 2) return false
        if (SymbolRules.isSymbol(value)) return true
        return value.none { it.isLetterOrDigit() || it.isWhitespace() }
    }
}
