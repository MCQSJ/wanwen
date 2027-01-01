/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe

/**
 * T-209 · 顶部固定槽（工具栏 / 候选 / 剪贴板 / 凭据建议复用一条）与编辑格呼吸位。
 *
 * 这两组都是**纯算术 / 纯策略**，不需要模拟器：槽位谁上谁下是 [SlotPolicy]，
 * 编辑格图标多大是 [ImeTileLayout]。
 */
class SlotPolicyTest :
    FunSpec({
        context("槽位优先级：候选 > inline > 剪贴板 > 工具栏") {
            test("空闲 = 工具栏（主人：「无候选时候展示工具栏」）") {
                SlotPolicy.choose(inline = false, candidates = false, suggestion = false) shouldBe SlotContent.TOOLBAR
            }

            test("有候选 = 候选，工具栏让位") {
                SlotPolicy.choose(inline = false, candidates = true, suggestion = false) shouldBe SlotContent.CANDIDATES
            }

            test("剪贴板在无候选时上来；有候选时绝不覆盖候选") {
                SlotPolicy.choose(inline = false, candidates = false, suggestion = true) shouldBe SlotContent.SUGGESTION
                SlotPolicy.choose(inline = false, candidates = true, suggestion = true) shouldBe SlotContent.CANDIDATES
            }

            test("候选优先于内联建议；候选清空后恢复 inline") {
                SlotPolicy.choose(inline = true, candidates = true, suggestion = true) shouldBe SlotContent.CANDIDATES
                SlotPolicy.choose(inline = true, candidates = true, suggestion = false) shouldBe SlotContent.CANDIDATES
                SlotPolicy.choose(inline = true, candidates = false, suggestion = false) shouldBe SlotContent.INLINE
                SlotPolicy.choose(inline = true, candidates = false, suggestion = true) shouldBe SlotContent.INLINE
            }

            test("覆盖层打开时顶槽全部隐藏，杜绝 InlineContentView SurfaceView 穿透盖死返回钮") {
                SlotPolicy.choose(inline = true, candidates = false, suggestion = false, overlayOpen = true) shouldBe SlotContent.HIDDEN
                SlotPolicy.choose(inline = true, candidates = true, suggestion = true, undo = true, overlayOpen = true) shouldBe SlotContent.HIDDEN
                SlotPolicy.choose(inline = false, candidates = false, suggestion = true, overlayOpen = true) shouldBe SlotContent.HIDDEN
                SlotPolicy.choose(inline = false, candidates = false, suggestion = false, overlayOpen = true) shouldBe SlotContent.HIDDEN
            }

            test("撤销条优先于 inline 凭据，但仍让位于候选") {
                SlotPolicy.choose(inline = true, candidates = false, suggestion = true, undo = true) shouldBe SlotContent.SUGGESTION
                SlotPolicy.choose(inline = true, candidates = true, suggestion = true, undo = true) shouldBe SlotContent.CANDIDATES
            }
        }

        context("alpha74 空闲联想阻塞策略：pending 解锁 / 撤销保护") {
            test("普通空闲联想占候选槽") {
                SlotPolicy.localPredictionBlocks(
                    hasLocalPredictions = true,
                    clipboardSuggestionShowing = false,
                    pendingFresh = false,
                    undoActive = false,
                ) shouldBe true
            }

            test("有新鲜待显示剪贴板时，空闲联想不得阻塞 pending 释放") {
                SlotPolicy.localPredictionBlocks(
                    hasLocalPredictions = true,
                    clipboardSuggestionShowing = false,
                    pendingFresh = true,
                    undoActive = false,
                ) shouldBe false
            }

            test("撤销条激活时豁免空闲联想，异步刷新不会把撤销条盖掉") {
                SlotPolicy.localPredictionBlocks(
                    hasLocalPredictions = true,
                    clipboardSuggestionShowing = false,
                    pendingFresh = false,
                    undoActive = true,
                ) shouldBe false
            }

            test("剪贴板提示正在显示 / 没有联想时不阻塞") {
                SlotPolicy.localPredictionBlocks(true, true, false, false) shouldBe false
                SlotPolicy.localPredictionBlocks(false, false, false, false) shouldBe false
            }
        }

        context("槽位高度固定") {
            test("恒为 58，与「槽里放谁」无关（组合 / 候选 / 数字层 / 面板都不变）") {
                SlotPolicy.heightDp() shouldBe 58f
                SlotPolicy.heightDp() shouldBe WanwenSpec.SLOT_BAR_HEIGHT_DP
                SlotPolicy.heightDp() shouldBe WanwenSpec.CANDIDATE_BAR_HEIGHT_DP
            }

            test("拼音行 + 胶囊仍然放得进 58（不再需要 76 的组合加高）") {
                val used = WanwenSpec.PREEDIT_LINE_DP + WanwenSpec.CANDIDATE_PILL_HEIGHT_DP
                used shouldBe 50f
                (SlotPolicy.heightDp() - used) shouldBeGreaterThanOrEqual 8f
            }
        }

        context("编辑面板右列：图标与文字不贴边") {
            /** 11sp MiSans 的墨迹高度约 11.8dp（ascent 0.88em + descent 0.19em） */
            val labelH = 11.8f

            /**
             * 编辑面板内容区 4 格的实际高度：
             * stage 297（槽 58 + 键区 239）− 标题栏 52 − 底栏 44 = 201；
             * 再减上下内距 6×2，减 3 条 6dp 缝，除以 4。
             */
            val tileH = (201f - 12f - 18f) / 4f

            test("按 18dp 图标上限反算：格子约 42.75dp 时图标 ≈17.95dp，上下各留 5dp") {
                val icon = ImeTileLayout.iconSize(tileHeight = tileH, iconMax = 18f, labelHeight = labelH, gap = 3f)
                val block = icon + 3f + labelH
                val pad = (tileH - block) / 2f
                println(
                    "READOUT TILE h=${"%.2f".format(tileH)}dp icon=${"%.2f".format(icon)}dp " +
                        "block=${"%.2f".format(block)}dp pad=${"%.2f".format(pad)}dp",
                )
                (tileH - 42.75f < 0.05f) shouldBe true
                (icon <= 18f) shouldBe true
                (pad >= ImeTileLayout.MIN_SIDE_PAD_DP - 0.01f) shouldBe true
            }

            test("格子更矮时图标自动收，呼吸位不破 5dp（宁可图标小一档，也不贴边）") {
                val icon = ImeTileLayout.iconSize(tileHeight = 40f, iconMax = 18f, labelHeight = labelH, gap = 3f)
                val block = icon + 3f + labelH
                (40f - block) / 2f shouldBeGreaterThanOrEqual ImeTileLayout.MIN_SIDE_PAD_DP - 0.01f
            }

            test("格子高得离谱时图标不超过上限（不放大）") {
                ImeTileLayout.iconSize(tileHeight = 200f, iconMax = 18f, labelHeight = labelH, gap = 3f) shouldBe 18f
            }

            test("内容块垂直居中：上下呼吸位相等") {
                ImeTileLayout.blockTop(40f, 30f) shouldBe 5f
            }
        }
    })
