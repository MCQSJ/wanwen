/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.inline.InlineAutofillApi30
import com.osfans.trime.wanwen.net.AsrClient
import com.osfans.trime.wanwen.net.AsrException
import com.osfans.trime.wanwen.stats.LocalStats
import com.osfans.trime.wanwen.stats.StatsAnalytics
import com.osfans.trime.wanwen.ui2.pages.KbdPreviewMetrics
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe

/**
 * 真机实测反馈专项回归测试：
 * 1. ASR：JSON 错误体（含 Mediapipe / OneAPI 格式）显式识别并抛异常，不静默误报「没听清」
 * 2. Bitwarden 内联填充上限提升（≥10 条），可横滑展示全部账号
 * 3. 剪贴板验证码识别（4–8 位纯数字标为「验证码」，普通文本保持「粘贴」）
 * 4. 外观预览舞台采用固定高度常量（拖动滑块不再推跳控件）
 * 5. 统计引擎算法：加权均速、准确率、码效、24 小时高峰、连续打卡、环比
 */
class RealDeviceFeedbackRegressionTest :
    FunSpec({
        test("AsrClient 显式识别 HTTP 200 下的 JSON error 体，不静默返回空串") {
            val mediapipeErr = """{"error":"Mediapipe execution failed. MP status - INVALID_ARGUMENT"}"""
            AsrClient.extractJsonError(mediapipeErr) shouldBe "Mediapipe execution failed. MP status - INVALID_ARGUMENT"
            shouldThrow<AsrException> {
                AsrClient.parseText(mediapipeErr)
            }

            val nestedErr = """{"error":{"message":"invalid api key"}}"""
            AsrClient.extractJsonError(nestedErr) shouldBe "invalid api key"

            AsrClient.extractJsonError("""{"text":"你好"}""") shouldBe null
            AsrClient.parseText("""{"text":"你好"}""") shouldBe "你好"
        }

        test("Bitwarden 内联自动填充条数上限放宽到 ≥10 条") {
            InlineAutofillApi30.MAX_SUGGESTIONS shouldBeGreaterThanOrEqual 10
        }

        test("剪贴板策略识别 4–8 位验证码并保留普通粘贴标签") {
            val policy = ClipboardSuggestionPolicy()
            val otp = policy.evaluate("482910", sensitive = false, passwordField = false, currentInput = "")!!
            otp.isOtp shouldBe true
            otp.label shouldBe "验证码"

            val normal = policy.evaluate("今天天气不错", sensitive = false, passwordField = false, currentInput = "")!!
            normal.isOtp shouldBe false
            normal.label shouldBe "粘贴"
        }

        test("外观预览采用固定高度舞台常量，避免拖动滑块时页面跳动") {
            KbdPreviewMetrics.FIXED_STAGE_HEIGHT_DP shouldBeGreaterThan 200f
        }

        test("StatsAnalytics 准确计算加权均速、准确率、码效、高峰时段、连续打卡与环比") {
            val prior =
                listOf(
                    LocalStats.Day(date = "2026-12-01", typedChars = 100, committedWords = 40, words = emptyMap()),
                )
            val h1 = MutableList(24) { 0 }.apply { this[21] = 120 }
            val h2 = MutableList(24) { 0 }.apply { this[21] = 80; this[9] = 50 }
            val current =
                listOf(
                    LocalStats.Day(
                        date = "2026-12-13",
                        typedChars = 120,
                        committedWords = 50,
                        words = emptyMap(),
                        hourly = h1,
                        peakCpm = 180,
                        keyPresses = 150,
                        activeMs = 60_000,
                        backspaces = 15,
                        speedTracked = true,
                    ),
                    LocalStats.Day(
                        date = "2026-12-14",
                        typedChars = 130,
                        committedWords = 50,
                        words = emptyMap(),
                        hourly = h2,
                        peakCpm = 210,
                        keyPresses = 150,
                        activeMs = 60_000,
                        backspaces = 0,
                        speedTracked = true,
                    ),
                    // 今天刚打开还没打字：连续天数应从昨天延续，不直接清零
                    LocalStats.Day(date = "2026-12-15", typedChars = 0, committedWords = 0, words = emptyMap()),
                )
            val s = StatsAnalytics.summarize(current, priorDays = prior)
            s.typedChars shouldBe 250L
            s.committedWords shouldBe 100L
            s.avgCpm shouldBe 150 // 300 keys / 2 min
            s.peakCpm shouldBe 210
            s.accuracyPercent shouldBe 95 // (300 - 15) / 300 = 95%
            s.keysPerWord shouldBe 3.0f // 300 / 100
            s.peakHour shouldBe 21
            s.hourlyTotals[21] shouldBe 200
            s.streakDays shouldBe 2
            s.deltaPercent shouldBe 150 // (250 - 100) / 100 = +150%
        }
    })
