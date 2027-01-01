/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock

/**
 * 神经语义模型实机生效检测与硬件测速（必须在后台线程调用）。
 */
object NeuralSelfCheck {
    data class Probe(
        val label: String,
        val preferred: String,
        val rival: String,
        val prefix: String = "",
    )

    data class CaseResult(
        val probe: Probe,
        val margin: Float,
        val passed: Boolean,
        val latencyMs: Long,
    )

    data class Report(
        val hardware: NeuralHardwarePolicy.HardwareReport,
        val cases: List<CaseResult>,
        val error: String? = null,
    ) {
        val passedCount: Int get() = cases.count { it.passed }
        val total: Int get() = cases.size
        val avgLatencyMs: Long
            get() = if (cases.isEmpty()) 0L else cases.sumOf { it.latencyMs } / cases.size
    }

    /** 均已在 V8.1_gold + wanwen-char-lm-v76-40m-int8.wlm 真 C++ 校验全部通过（边际 +1.32 ~ +8.01，含跨子句标点上下文探针） */
    val DEFAULT_PROBES: List<Probe> =
        listOf(
            Probe("办公句纠偏", "代码提交前记得格式化", "代码提交前几的格式化"),
            Probe("财务句纠偏", "财务设计稿记得抄送给我", "财务涉及高级的抄送给我"),
            Probe("沟通句纠偏", "方案领导需要同步给团队", "反感领导需要同步给团队"),
            Probe("日常句纠偏", "我会尽快给你回复", "我会尽快给你恢复"),
            Probe("前文消歧", "排期很紧", "排气很紧", prefix = "下周上线前要压测，"),
        )

    fun isArm64Device(): Boolean =
        Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }

    fun totalRamMb(context: Context): Long =
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            mi.totalMem / (1024L * 1024L)
        }.getOrDefault(0L)

    /** 轻量硬件探针（供引导页自动检测，仅跑 1 次典型句对测速） */
    fun probeHardware(context: Context): NeuralHardwarePolicy.HardwareReport {
        val appCtx = context.applicationContext
        val arm64 = isArm64Device()
        val ramMb = totalRamMb(appCtx)
        if (!arm64) {
            return NeuralHardwarePolicy.HardwareReport(
                isArm64 = false,
                hasSdot = false,
                totalRamMb = ramMb,
                loaded = false,
                latencyMs = -1L,
                recommendation = NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF,
                accelLabel = "不支持",
            )
        }
        val loaded = WanwenCharLm.loadSync(appCtx)
        if (!loaded) {
            return NeuralHardwarePolicy.HardwareReport(
                isArm64 = true,
                hasSdot = false,
                totalRamMb = ramMb,
                loaded = false,
                latencyMs = -1L,
                recommendation = NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF,
                accelLabel = "不可用",
            )
        }
        val info = WanwenCharLm.info()
        val hasSdot = info.contains("dotprod=1")
        val hasI8mm = info.contains("i8mm=1")
        // 先热身 1 次消除页缓存与 CPU 升频抖动，再正式计时测速（绕开结果缓存）
        WanwenCharLm.compareDiffUncached("你好世界", "你嚎世界", maxMs = 600)
        val t0 = SystemClock.elapsedRealtime()
        val diff = WanwenCharLm.compareDiffUncached("我会尽快给你回复", "我会尽快给你恢复", maxMs = 600)
        val ms = if (!diff.isNaN()) (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L) else 999L
        val rec = NeuralHardwarePolicy.recommend(arm64, hasSdot, ramMb, loaded = true, latencyMs = ms, hasI8mm = hasI8mm)
        return NeuralHardwarePolicy.HardwareReport(
            isArm64 = arm64,
            hasSdot = hasSdot,
            totalRamMb = ramMb,
            loaded = true,
            latencyMs = ms,
            recommendation = rec,
            accelLabel = NeuralHardwarePolicy.accelLabel(arm64, hasSdot, loaded = true, hasI8mm = hasI8mm),
            hasI8mm = hasI8mm,
        )
    }

    /** 完整 5 题实机生效检测（含前文上下文消歧，供「候选模型」页「检测」按钮使用） */
    fun run(
        context: Context,
        probes: List<Probe> = DEFAULT_PROBES,
    ): Report {
        val appCtx = context.applicationContext
        val arm64 = isArm64Device()
        val ramMb = totalRamMb(appCtx)
        if (!arm64) {
            val hw =
                NeuralHardwarePolicy.HardwareReport(
                    isArm64 = false,
                    hasSdot = false,
                    totalRamMb = ramMb,
                    loaded = false,
                    latencyMs = -1L,
                    recommendation = NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF,
                    accelLabel = "不支持",
                )
            return Report(hw, emptyList(), error = "仅支持 64 位设备")
        }
        val loaded = WanwenCharLm.loadSync(appCtx)
        if (!loaded) {
            val hw =
                NeuralHardwarePolicy.HardwareReport(
                    isArm64 = true,
                    hasSdot = false,
                    totalRamMb = ramMb,
                    loaded = false,
                    latencyMs = -1L,
                    recommendation = NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF,
                    accelLabel = "不可用",
                )
            return Report(hw, emptyList(), error = WanwenCharLm.lastErrorMessage() ?: "模型加载失败")
        }
        val info = WanwenCharLm.info()
        val hasSdot = info.contains("dotprod=1")
        val hasI8mm = info.contains("i8mm=1")
        // 先热身 1 次消除页缓存与 CPU 升频抖动，避免首题冷启误报超时
        WanwenCharLm.compareDiffUncached("你好世界", "你嚎世界", maxMs = 800)
        val results = ArrayList<CaseResult>(probes.size)
        for (p in probes) {
            val t0 = SystemClock.elapsedRealtime()
            val diff = WanwenCharLm.compareDiffUncached(p.preferred, p.rival, maxMs = 800, prefix = p.prefix)
            val ms = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
            val ok = NeuralRerankPolicy.shouldPromoteAlt(diff)
            results += CaseResult(p, diff, ok, ms)
        }
        val avgMs = if (results.isEmpty()) -1L else results.sumOf { it.latencyMs } / results.size
        val hw =
            NeuralHardwarePolicy.HardwareReport(
                isArm64 = arm64,
                hasSdot = hasSdot,
                totalRamMb = ramMb,
                loaded = true,
                latencyMs = avgMs,
                recommendation = NeuralHardwarePolicy.recommend(arm64, hasSdot, ramMb, true, avgMs, hasI8mm = hasI8mm),
                accelLabel = NeuralHardwarePolicy.accelLabel(arm64, hasSdot, true, hasI8mm = hasI8mm),
                hasI8mm = hasI8mm,
            )
        return Report(hw, results)
    }
}
