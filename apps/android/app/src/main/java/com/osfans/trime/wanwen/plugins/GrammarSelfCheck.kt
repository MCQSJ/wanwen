/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import android.content.Context
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.wanwen.config.ConfigEngine
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong

/**
 * 语法模型「实机生效自检」：
 *
 * 1. 核对本地激活记录、`.gram` 文件完整性与 `config.json` 挂载状态；
 * 2. 通过独立命名的 [RimeDaemon] 会话，直接向真机运行中的 RIME 引擎输入 4 条
 *    L2 评测验证过的长句 / 专名拼音，读取真实 Top-1 / Top-3 候选与耗时；
 * 3. 测试结束后自动恢复 `ascii_mode` 并清空组合，不污染当前输入状态。
 */
object GrammarSelfCheck {
    private val seq = AtomicLong(0)
    private const val ENGINE_TIMEOUT_MS = 8_000L

    data class Probe(
        val label: String,
        val pinyin: String,
        val expected: String,
    )

    data class StagePerf(
        val buildGraphUs: Long = 0L,
        val toleranceUs: Long = 0L,
        val prepareUs: Long = 0L,
        val poetUs: Long = 0L,
        val composeCalls: Long = 0L,
    )

    data class CaseResult(
        val probe: Probe,
        val top1: String,
        val top3: List<String>,
        val hitTop1: Boolean,
        val hitTop3: Boolean,
        val latencyMs: Long,
        val perf: StagePerf = StagePerf(),
    )

    fun formatPerfLine(perf: StagePerf): String {
        if (perf.composeCalls <= 0L) return ""
        val parts = ArrayList<String>(5)
        parts += "构图 ${perf.buildGraphUs}µs"
        if (perf.toleranceUs > 0L) parts += "纠错 ${perf.toleranceUs}µs"
        parts += "查表 ${perf.prepareUs}µs"
        parts += "语法打分 ${perf.poetUs}µs"
        parts += "构图次数 ${perf.composeCalls}"
        return parts.joinToString(" · ")
    }

    enum class Verdict {
        /** 模型已挂载且真机长句全部首位命中 */
        EFFECTIVE,

        /** 模型已挂载但仅部分命中（可继续观察或重新启用部署） */
        PARTIAL,

        /** 当前未启用语法模型（展示无模型基线对照结果） */
        NO_MODEL,

        /** 模型文件缺失或引擎未就绪 */
        ERROR,
    }

    data class Report(
        val activeModelName: String?,
        val fileExists: Boolean,
        val configWritten: Boolean,
        val engineReady: Boolean,
        val cases: List<CaseResult>,
        val verdict: Verdict,
        val summary: String,
        val error: String? = null,
    ) {
        val top1Hits: Int get() = cases.count { it.hitTop1 }
        val total: Int get() = cases.size
        val avgLatencyMs: Long
            get() = if (cases.isEmpty()) 0L else cases.sumOf { it.latencyMs } / cases.size
        val avgPoetUs: Long
            get() {
                val measured = cases.filter { it.perf.composeCalls > 0L }
                return if (measured.isEmpty()) 0L else measured.sumOf { it.perf.poetUs } / measured.size
            }
    }

    /** 实测无模型 0/4 → v3_strict 4/4 的高区分度同音消歧探针（均已 PC librime 验证） */
    val DEFAULT_PROBES: List<Probe> =
        listOf(
            Probe("日常长句 1", "wojintianxiangqugongyuansanbu", "我今天想去公园散步"),
            Probe("日常长句 2", "tazuijinzhengzaizhunbeikaoshi", "他最近正在准备考试"),
            Probe("日常长句 3", "mingtianzaoshangbadianbanzailouxiajihe", "明天早上八点半在楼下集合"),
            Probe("日常长句 4", "tameitianzaoshangqidianqichuangpaobu", "他每天早上七点起床跑步"),
        )

    /** 必须在后台线程调用（内部通过 RimeDaemon 阻塞查询真机引擎）。 */
    fun run(
        context: Context,
        probes: List<Probe> = DEFAULT_PROBES,
    ): Report {
        val appCtx = context.applicationContext
        val manager = GrammarPluginManager(appCtx)
        runCatching { manager.refreshBroken() }
        val active = runCatching { manager.enabledEntry() }.getOrNull()
        val activeName = active?.let { runCatching { manager.describe(it).displayName }.getOrNull() ?: it.name }
        val fileExists = active != null && !active.broken
        val configWritten = runCatching { !ConfigEngine.current(appCtx).grammar.isNullOrBlank() }.getOrDefault(false)

        val sessionName = "wanwen-grammar-selfcheck-${seq.incrementAndGet()}"
        val session = RimeDaemon.createSession(sessionName)
        return try {
            val results =
                runBlocking {
                    withTimeout(ENGINE_TIMEOUT_MS) {
                        session.runOnReady {
                            val wasAscii = runCatching { getRuntimeOption("ascii_mode") }.getOrDefault(false)
                            runCatching { setPerfProbeEnabled(true) }
                            try {
                                if (wasAscii) setRuntimeOption("ascii_mode", false)
                                probes.map { probe ->
                                    clearComposition()
                                    runCatching { resetPerfProbe() }
                                    val t0 = System.nanoTime()
                                    simulateKeySequence(probe.pinyin)
                                    val cands = getCandidates(0, 3).map { it.text }.filter { it.isNotBlank() }
                                    val dtMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L)
                                    val raw = runCatching { readPerfProbe() }.getOrNull()
                                    val perf =
                                        if (raw != null && raw.size >= 5) {
                                            StagePerf(
                                                buildGraphUs = (raw[0] / 1_000L).coerceAtLeast(0L),
                                                toleranceUs = (raw[1] / 1_000L).coerceAtLeast(0L),
                                                prepareUs = (raw[2] / 1_000L).coerceAtLeast(0L),
                                                poetUs = (raw[3] / 1_000L).coerceAtLeast(0L),
                                                composeCalls = raw[4].coerceAtLeast(0L),
                                            )
                                        } else {
                                            StagePerf()
                                        }
                                    val top1 = cands.firstOrNull().orEmpty()
                                    CaseResult(
                                        probe = probe,
                                        top1 = top1,
                                        top3 = cands,
                                        hitTop1 = top1 == probe.expected,
                                        hitTop3 = cands.any { it == probe.expected },
                                        latencyMs = dtMs,
                                        perf = perf,
                                    )
                                }
                            } finally {
                                runCatching { setPerfProbeEnabled(false) }
                                clearComposition()
                                if (wasAscii) setRuntimeOption("ascii_mode", true)
                            }
                        }
                    }
                }
            evaluate(
                activeModelName = activeName,
                fileExists = fileExists,
                configWritten = configWritten,
                engineReady = true,
                cases = results,
                error = null,
            )
        } catch (t: Throwable) {
            Timber.w(t, "GrammarSelfCheck 执行失败")
            evaluate(
                activeModelName = activeName,
                fileExists = fileExists,
                configWritten = configWritten,
                engineReady = false,
                cases = emptyList(),
                error = t.message ?: "引擎暂未就绪，请先切到万文键盘激活一次后再试",
            )
        } finally {
            RimeDaemon.destroySession(sessionName)
        }
    }

    /** 纯函数判定，便于单测覆盖所有分支。 */
    internal fun evaluate(
        activeModelName: String?,
        fileExists: Boolean,
        configWritten: Boolean,
        engineReady: Boolean,
        cases: List<CaseResult>,
        error: String?,
    ): Report {
        if (!engineReady || error != null) {
            return Report(
                activeModelName = activeModelName,
                fileExists = fileExists,
                configWritten = configWritten,
                engineReady = false,
                cases = cases,
                verdict = Verdict.ERROR,
                summary = "引擎未就绪：${error ?: "请稍后重试"}",
                error = error,
            )
        }
        val hits = cases.count { it.hitTop1 }
        val total = cases.size
        if (activeModelName == null || !configWritten) {
            return Report(
                activeModelName = activeModelName,
                fileExists = fileExists,
                configWritten = configWritten,
                engineReady = true,
                cases = cases,
                verdict = Verdict.NO_MODEL,
                summary = "当前未启用模型（基线首位命中 $hits/$total），开启模型后再测可直观对比",
            )
        }
        if (!fileExists) {
            return Report(
                activeModelName = activeModelName,
                fileExists = false,
                configWritten = configWritten,
                engineReady = true,
                cases = cases,
                verdict = Verdict.ERROR,
                summary = "模型文件缺失，建议恢复内置轻量模型或重新导入",
                error = "模型文件缺失",
            )
        }
        val verdict = if (total > 0 && hits == total) Verdict.EFFECTIVE else Verdict.PARTIAL
        val summary =
            when {
                verdict == Verdict.EFFECTIVE ->
                    "文件与配置正常，真机引擎首位命中 $hits/$total，模型已生效"
                hits > 0 ->
                    "文件与配置正常，真机引擎首位命中 $hits/$total（若刚切换模型可稍后再测）"
                else ->
                    "配置已开启但长句未命中（0/$total），建议关闭后重新启用以触发部署"
            }
        return Report(
            activeModelName = activeModelName,
            fileExists = true,
            configWritten = true,
            engineReady = true,
            cases = cases,
            verdict = verdict,
            summary = summary,
        )
    }
}
