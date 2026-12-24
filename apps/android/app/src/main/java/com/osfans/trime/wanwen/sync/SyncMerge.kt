/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import com.osfans.trime.wanwen.predict.BigramExport

/**
 * 个人联想词对同步合并（alpha76，纯逻辑可 JVM 单测）。
 *
 * - 只同步 `count >= 2` 的稳定词对（过滤一次性的隐私输入）；
 * - 同 `(prev, next)` 取 `max(count)` 无冲突合并；
 * - 30 天内删除墓碑优先：墓碑时间 >= 词对更新时间则不拉回。
 */
object BigramSyncMerge {
    const val MIN_COUNT = 2
    const val TOMBSTONE_TTL_MS = 30L * 24 * 3600 * 1000

    data class PairEntry(
        val prev: String,
        val next: String,
        val count: Int,
        val updatedAtMs: Long,
    )

    data class Merged(
        val pairs: List<PairEntry>,
        val tombstones: Map<String, Long>,
    )

    fun keyOf(
        prev: String,
        next: String,
    ): String = "$prev\u0001$next"

    fun merge(
        local: List<PairEntry>,
        remote: List<PairEntry>,
        localTombstones: Map<String, Long>,
        remoteTombstones: Map<String, Long>,
        nowMs: Long,
        ttlMs: Long = TOMBSTONE_TTL_MS,
    ): Merged {
        val tombstones = HashMap<String, Long>()
        fun absorbTomb(source: Map<String, Long>) {
            source.forEach { (k, ts) ->
                if (nowMs - ts <= ttlMs && ts > (tombstones[k] ?: 0L)) tombstones[k] = ts
            }
        }
        absorbTomb(localTombstones)
        absorbTomb(remoteTombstones)

        val counts = HashMap<String, Int>()
        val times = HashMap<String, Long>()
        fun absorb(source: List<PairEntry>) {
            for (e in source) {
                if (e.count < MIN_COUNT) continue
                val key = keyOf(e.prev, e.next)
                val tomb = tombstones[key]
                if (tomb != null && tomb >= e.updatedAtMs) continue
                if (e.count > (counts[key] ?: 0)) counts[key] = e.count
                if (e.updatedAtMs > (times[key] ?: 0L)) times[key] = e.updatedAtMs
            }
        }
        absorb(local)
        absorb(remote)
        val pairs =
            counts.entries.map { (key, count) ->
                val sep = key.indexOf('\u0001')
                val prev = key.substring(0, sep)
                val next = key.substring(sep + 1)
                PairEntry(prev, next, count, times[key] ?: nowMs)
            }
        return Merged(pairs, tombstones)
    }

    fun fromExports(
        exports: List<BigramExport>,
        tombstones: Map<String, Long>,
        nowMs: Long,
    ): Merged =
        Merged(
            exports.map { PairEntry(it.prev, it.next, it.count, nowMs) },
            tombstones.filter { (_, ts) -> nowMs - ts <= TOMBSTONE_TTL_MS },
        )
}
