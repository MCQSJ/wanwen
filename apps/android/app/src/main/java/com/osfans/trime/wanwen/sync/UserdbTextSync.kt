/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import java.io.File

/** 用户词频增量条目：词、次数、最后使用时刻（ms） */
data class UserWordEntry(
    val word: String,
    val count: Int,
    val lastUsedMs: Long,
)

/**
 * RIME 增量文本词频同步（`.userdb.txt`）+ 低频脏词清理（alpha76）。
 *
 * 文本格式每行 `word<TAB>count<TAB>lastUsedMs`，纯文本可 JVM 单测；
 * 只做增量合并，不触发全量 Deploy。
 */
object UserdbTextSync {
    const val MAX_LINE_WORDS = 200_000

    fun encode(entries: Collection<UserWordEntry>): String =
        entries
            .filter { it.word.isNotBlank() && !it.word.contains('\t') && !it.word.contains('\n') && it.count > 0 }
            .sortedByDescending { it.count }
            .take(MAX_LINE_WORDS)
            .joinToString("\n") { "${it.word}\t${it.count}\t${it.lastUsedMs}" }

    fun parse(text: String): List<UserWordEntry> =
        text.lineSequence()
            .mapNotNull { line ->
                val parts = line.trim().split('\t')
                if (parts.size < 2) return@mapNotNull null
                val word = parts[0].trim()
                val count = parts[1].toIntOrNull() ?: return@mapNotNull null
                val ts = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                if (word.isEmpty() || count <= 0) null else UserWordEntry(word, count, ts)
            }
            .toList()

    /** 取每个词较大次数、较大时间戳合并 */
    fun merge(
        local: List<UserWordEntry>,
        remote: List<UserWordEntry>,
    ): List<UserWordEntry> {
        val map = HashMap<String, UserWordEntry>()
        fun absorb(items: List<UserWordEntry>) {
            for (e in items) {
                val old = map[e.word]
                map[e.word] =
                    if (old == null) {
                        e
                    } else {
                        UserWordEntry(e.word, maxOf(old.count, e.count), maxOf(old.lastUsedMs, e.lastUsedMs))
                    }
            }
        }
        absorb(local)
        absorb(remote)
        return map.values.sortedByDescending { it.count }
    }

    /** 落盘到 rime 用户目录（原子 rename）；不碰 assets/shared */
    fun writeTextFile(
        file: File,
        entries: Collection<UserWordEntry>,
    ) {
        val parent = file.parentFile
        if (parent != null && !parent.isDirectory) parent.mkdirs()
        val tmp = File(parent, file.name + ".tmp")
        tmp.writeText(encode(entries), Charsets.UTF_8)
        if (tmp.renameTo(file)) return
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            tmp.delete()
            error("cannot write userdb text")
        }
    }
}
