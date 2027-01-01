/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class GrammarSelfCheckPerfTest :
    FunSpec({
        test("formatPerfLine 在未采样时返回空串") {
            GrammarSelfCheck.formatPerfLine(GrammarSelfCheck.StagePerf()) shouldBe ""
        }

        test("formatPerfLine 按有无纠错耗时格式化各阶段微秒明细") {
            val noTol =
                GrammarSelfCheck.StagePerf(
                    buildGraphUs = 120L,
                    toleranceUs = 0L,
                    prepareUs = 340L,
                    poetUs = 560L,
                    composeCalls = 3L,
                )
            val lineNoTol = GrammarSelfCheck.formatPerfLine(noTol)
            lineNoTol shouldBe "构图 120µs · 查表 340µs · 语法打分 560µs · 构图次数 3"
            lineNoTol shouldNotContain "纠错"

            val withTol = noTol.copy(toleranceUs = 45L)
            GrammarSelfCheck.formatPerfLine(withTol) shouldContain "纠错 45µs"
        }

        test("Report.avgPoetUs 只平均已采样的探针") {
            val probes = GrammarSelfCheck.DEFAULT_PROBES
            val cases =
                listOf(
                    GrammarSelfCheck.CaseResult(
                        probe = probes[0],
                        top1 = probes[0].expected,
                        top3 = listOf(probes[0].expected),
                        hitTop1 = true,
                        hitTop3 = true,
                        latencyMs = 2L,
                        perf = GrammarSelfCheck.StagePerf(poetUs = 400L, composeCalls = 2L),
                    ),
                    GrammarSelfCheck.CaseResult(
                        probe = probes[1],
                        top1 = probes[1].expected,
                        top3 = listOf(probes[1].expected),
                        hitTop1 = true,
                        hitTop3 = true,
                        latencyMs = 4L,
                        perf = GrammarSelfCheck.StagePerf(poetUs = 800L, composeCalls = 4L),
                    ),
                    GrammarSelfCheck.CaseResult(
                        probe = probes[2],
                        top1 = probes[2].expected,
                        top3 = listOf(probes[2].expected),
                        hitTop1 = true,
                        hitTop3 = true,
                        latencyMs = 3L,
                        perf = GrammarSelfCheck.StagePerf(),
                    ),
                )
            val report =
                GrammarSelfCheck.evaluate(
                    activeModelName = "万文轻量语法模型（内置）",
                    fileExists = true,
                    configWritten = true,
                    engineReady = true,
                    cases = cases,
                    error = null,
                )
            report.avgPoetUs shouldBe 600L
        }
    })
