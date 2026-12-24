/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.core.CandidateProto
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe

/** alpha79.4：原位展开选词面板筛选（全部 / 单字）与弹性换行布局单测 */
class Alpha79ExpandedCandidateTest :
    FunSpec({
        test("filter exposes only ALL and CHARS and preserves original global indices including surrogate pairs") {
            CandidateFilterMode.entries.map { it.label } shouldBe listOf("全部", "单字")

            val list =
                listOf(
                    CandidateProto("你好世界", "", ""),
                    CandidateProto("你", "", ""),
                    CandidateProto("你好", "", ""),
                    CandidateProto("👋", "", ""),
                    CandidateProto("𠀀", "", ""),
                )

            val all = ExpandedCandidateLogic.filter(list, CandidateFilterMode.ALL)
            all.map { it.globalIndex } shouldBe listOf(0, 1, 2, 3, 4)

            val chars = ExpandedCandidateLogic.filter(list, CandidateFilterMode.CHARS)
            chars.map { it.globalIndex to it.candidate.text } shouldBe listOf(1 to "你", 3 to "👋", 4 to "𠀀")
        }

        test("flex row layout wraps cleanly, never exceeds contentWidth, and justifies non-final rows") {
            val items =
                listOf("一", "二", "三", "四字成语", "五", "六").mapIndexed { i, text ->
                    FilteredCandidate(i, CandidateProto(text, "", ""))
                }
            val contentW = 300f
            val (cells, totalH) =
                ExpandedCandidateLogic.layoutRows(
                    items = items,
                    highlightedGlobal = 3,
                    contentWidth = contentW,
                    rowHeight = 44f,
                    gapH = 6f,
                    gapV = 6f,
                    minCellWidth = 60f,
                    measureWidth = { s -> s.length * 36f + 24f },
                )

            cells.size shouldBe 6
            cells.forEach { cell ->
                (cell.left + cell.width) shouldBeLessThanOrEqual (contentW + 0.01f)
            }
            cells.first { it.globalIndex == 3 }.highlighted shouldBe true
            // 至少换成了 2 行
            (totalH > 44f) shouldBe true
            // 第一行铺满 contentW（右缘对齐）
            val firstRow = cells.filter { it.top == 0f }
            val firstRowRight = firstRow.maxOf { it.left + it.width }
            (kotlin.math.abs(firstRowRight - contentW) < 0.5f) shouldBe true
        }

        test("decideAppend caps consecutive deduplicated empty segments and resets on non-empty append") {
            val e1 = ExpandedCandidateLogic.decideAppend(0, 60, hasMoreHint = true, prevEmptyAppends = 0)
            e1 shouldBe AppendDecision(hasMore = true, consecutiveEmptyAppends = 1, shouldRequestMore = true)

            val e2 = ExpandedCandidateLogic.decideAppend(0, 60, hasMoreHint = true, prevEmptyAppends = e1.consecutiveEmptyAppends)
            e2 shouldBe AppendDecision(hasMore = true, consecutiveEmptyAppends = 2, shouldRequestMore = true)

            val e3 = ExpandedCandidateLogic.decideAppend(0, 60, hasMoreHint = true, prevEmptyAppends = e2.consecutiveEmptyAppends)
            e3 shouldBe AppendDecision(hasMore = false, consecutiveEmptyAppends = 3, shouldRequestMore = false)

            val recovered = ExpandedCandidateLogic.decideAppend(5, 60, hasMoreHint = true, prevEmptyAppends = e2.consecutiveEmptyAppends)
            recovered shouldBe AppendDecision(hasMore = true, consecutiveEmptyAppends = 0, shouldRequestMore = true)

            val exhausted = ExpandedCandidateLogic.decideAppend(5, 60, hasMoreHint = false, prevEmptyAppends = 0)
            exhausted shouldBe AppendDecision(hasMore = false, consecutiveEmptyAppends = 0, shouldRequestMore = false)

            val fallbackFull = ExpandedCandidateLogic.decideAppend(60, 60, hasMoreHint = null, prevEmptyAppends = 0)
            fallbackFull shouldBe AppendDecision(hasMore = true, consecutiveEmptyAppends = 0, shouldRequestMore = true)

            val fallbackShort = ExpandedCandidateLogic.decideAppend(12, 60, hasMoreHint = null, prevEmptyAppends = 0)
            fallbackShort shouldBe AppendDecision(hasMore = false, consecutiveEmptyAppends = 0, shouldRequestMore = false)
        }
    })
