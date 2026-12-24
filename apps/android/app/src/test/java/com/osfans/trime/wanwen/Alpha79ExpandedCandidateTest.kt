/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.core.CandidateProto
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe

/** alpha79.4：原位展开选词面板筛选（全部 / 词 / 字）与弹性换行布局单测 */
class Alpha79ExpandedCandidateTest :
    FunSpec({
        test("filter preserves original global indices for ALL, WORDS, and CHARS including surrogate pairs") {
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

            val words = ExpandedCandidateLogic.filter(list, CandidateFilterMode.WORDS)
            words.map { it.globalIndex to it.candidate.text } shouldBe listOf(0 to "你好世界", 2 to "你好")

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
    })
