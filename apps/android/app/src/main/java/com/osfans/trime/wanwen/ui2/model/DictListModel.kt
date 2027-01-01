/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.model

import com.osfans.trime.wanwen.predict.BigramExport

/** 词库列表排序方式 */
enum class DictSortMode(
    val label: String,
) {
    FREQUENCY("按频次"),
    WORD("按词条"),
}

/** 词库列表的一行（个人词库 / 联想词库共用；纯数据、不碰 Android） */
data class DictListRow(
    val title: String,
    val count: Int,
    val word: String? = null,
    val code: String? = null,
    val prev: String? = null,
    val next: String? = null,
)

data class DictListPage(
    val rows: List<DictListRow>,
    val filteredTotal: Int,
    val loadedCount: Int,
    val hasMore: Boolean,
)

/**
 * 词库管理列表的纯逻辑：搜索过滤、排序、每页 40 条的分页切片。
 *
 * 界面只用它算当前可见切片，避免一次往 View 树里塞几千行（alpha78.2 的卡顿源）。
 */
object DictListModel {
    const val PAGE_SIZE = 40

    fun userRows(dict: Map<String, Int>): List<DictListRow> =
        dict.map { (word, count) ->
            DictListRow(title = word, count = count, word = word)
        }

    /** 解析 `Rime.nativeListUserDbEntries` 返回的 `text\tcode\tcommits` 行 */
    fun parseUserDbTsv(raw: String): List<DictListRow> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<DictListRow>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size < 3) continue
            val text = parts[0].trim()
            val code = parts[1].trim()
            val count = parts[2].trim().toIntOrNull() ?: continue
            if (text.isEmpty() || count <= 0) continue
            out += DictListRow(title = text, count = count, word = text, code = code.ifEmpty { null })
        }
        return out
    }

    fun assocRows(pairs: List<BigramExport>): List<DictListRow> =
        pairs.map { pair ->
            DictListRow(
                title = "${pair.prev} → ${pair.next}",
                count = pair.count,
                prev = pair.prev,
                next = pair.next,
            )
        }

    fun filterSort(
        rows: List<DictListRow>,
        query: String,
        mode: DictSortMode,
    ): List<DictListRow> {
        val q = query.trim().lowercase()
        val filtered =
            if (q.isEmpty()) {
                rows
            } else {
                rows.filter { row ->
                    row.title.lowercase().contains(q) ||
                        row.word?.lowercase()?.contains(q) == true ||
                        row.code?.lowercase()?.contains(q) == true ||
                        row.prev?.lowercase()?.contains(q) == true ||
                        row.next?.lowercase()?.contains(q) == true
                }
            }
        return when (mode) {
            DictSortMode.FREQUENCY ->
                filtered.sortedWith(
                    compareByDescending<DictListRow> { it.count }
                        .thenBy { it.title },
                )

            DictSortMode.WORD ->
                filtered.sortedWith(
                    compareBy<DictListRow> { it.title }
                        .thenByDescending { it.count },
                )
        }
    }

    /** [pages] 从 1 开始，表示已加载的页数 */
    fun page(
        rows: List<DictListRow>,
        query: String,
        mode: DictSortMode,
        pages: Int,
        pageSize: Int = PAGE_SIZE,
    ): DictListPage {
        val filtered = filterSort(rows, query, mode)
        val take = (pages.coerceAtLeast(1) * pageSize.coerceAtLeast(1)).coerceAtMost(filtered.size)
        return DictListPage(
            rows = filtered.subList(0, take),
            filteredTotal = filtered.size,
            loadedCount = take,
            hasMore = take < filtered.size,
        )
    }
}
