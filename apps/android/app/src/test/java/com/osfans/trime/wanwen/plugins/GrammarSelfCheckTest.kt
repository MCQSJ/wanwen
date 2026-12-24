/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GrammarSelfCheckTest {
    private fun fakeCase(
        probe: GrammarSelfCheck.Probe,
        top1: String,
        latencyMs: Long = 3L,
    ) = GrammarSelfCheck.CaseResult(
        probe = probe,
        top1 = top1,
        top3 = listOf(top1),
        hitTop1 = top1 == probe.expected,
        hitTop3 = top1 == probe.expected,
        latencyMs = latencyMs,
    )

    @Test
    fun `all probes hit with active model reports EFFECTIVE`() {
        val cases = GrammarSelfCheck.DEFAULT_PROBES.map { fakeCase(it, it.expected, latencyMs = 4L) }
        val report =
            GrammarSelfCheck.evaluate(
                activeModelName = "万文轻量语法模型（内置）",
                fileExists = true,
                configWritten = true,
                engineReady = true,
                cases = cases,
                error = null,
            )
        assertEquals(GrammarSelfCheck.Verdict.EFFECTIVE, report.verdict)
        assertEquals(4, report.top1Hits)
        assertEquals(4, report.total)
        assertEquals(4L, report.avgLatencyMs)
        assertTrue(report.summary.contains("4/4"))
    }

    @Test
    fun `no active model reports NO_MODEL while keeping baseline cases`() {
        val cases = GrammarSelfCheck.DEFAULT_PROBES.map { fakeCase(it, "拆碎结果") }
        val report =
            GrammarSelfCheck.evaluate(
                activeModelName = null,
                fileExists = false,
                configWritten = false,
                engineReady = true,
                cases = cases,
                error = null,
            )
        assertEquals(GrammarSelfCheck.Verdict.NO_MODEL, report.verdict)
        assertEquals(0, report.top1Hits)
        assertEquals(4, report.total)
    }

    @Test
    fun `partial hits report PARTIAL`() {
        val probes = GrammarSelfCheck.DEFAULT_PROBES
        val cases =
            probes.mapIndexed { idx, p ->
                fakeCase(p, if (idx < 2) p.expected else "其他候选")
            }
        val report =
            GrammarSelfCheck.evaluate(
                activeModelName = "万文轻量语法模型（内置）",
                fileExists = true,
                configWritten = true,
                engineReady = true,
                cases = cases,
                error = null,
            )
        assertEquals(GrammarSelfCheck.Verdict.PARTIAL, report.verdict)
        assertEquals(2, report.top1Hits)
    }

    @Test
    fun `missing file or engine error reports ERROR`() {
        val missingFile =
            GrammarSelfCheck.evaluate(
                activeModelName = "外部模型",
                fileExists = false,
                configWritten = true,
                engineReady = true,
                cases = emptyList(),
                error = null,
            )
        assertEquals(GrammarSelfCheck.Verdict.ERROR, missingFile.verdict)

        val engineDown =
            GrammarSelfCheck.evaluate(
                activeModelName = "万文轻量语法模型（内置）",
                fileExists = true,
                configWritten = true,
                engineReady = false,
                cases = emptyList(),
                error = "timeout",
            )
        assertEquals(GrammarSelfCheck.Verdict.ERROR, engineDown.verdict)
    }
}
