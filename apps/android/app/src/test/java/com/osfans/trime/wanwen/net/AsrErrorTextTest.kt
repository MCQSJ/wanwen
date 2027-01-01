/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.net

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class AsrErrorTextTest :
    FunSpec({
        test("V3：HTTP 状态映射为精准中文") {
            AsrErrorText.describe(AsrException(401, "bad key")) shouldBe "识别失败：API 密钥无效或无权限"
            AsrErrorText.describe(AsrException(403, "forbidden")) shouldBe "识别失败：API 密钥无效或无权限"
            AsrErrorText.describe(AsrException(404, "not found")) shouldBe "识别失败：接口地址或模型名不对（404）"
            AsrErrorText.describe(AsrException(429, "rate limit")) shouldBe "识别失败：请求过于频繁或额度不足（429）"
            AsrErrorText.describe(AsrException(500, "boom")) shouldBe "识别失败：语音服务端异常（HTTP 5xx）"
            AsrErrorText.describe(AsrException(503, "down")) shouldBe "识别失败：语音服务端异常（HTTP 5xx）"
        }

        test("V3：网络异常分类") {
            AsrErrorText.describe(SocketTimeoutException("read timed out")) shouldBe "识别失败：请求超时，请检查网络或服务"
            AsrErrorText.describe(UnknownHostException("asr.invalid")) shouldBe "识别失败：网络不通或服务地址无法连接"
            AsrErrorText.describe(ConnectException("Connection refused")) shouldBe "识别失败：网络不通或服务地址无法连接"
        }

        test("V3：其它原因精简且不泄漏 API Key / 音频") {
            val leak = "invalid request Bearer sk-supersecret123 api_key=sk-another987"
            val text = AsrErrorText.describe(AsrException(400, leak))
            text shouldNotContain "supersecret123"
            text shouldNotContain "another987"
            text.startsWith("识别失败：") shouldBe true
            AsrErrorText.describe(RuntimeException("ordinary failure")) shouldBe "识别失败：ordinary failure"
            AsrErrorText.describe(RuntimeException("")) shouldBe "识别失败：RuntimeException"
        }

        test("V3：包装异常仍能识别 AsrException") {
            val wrapped = RuntimeException("wrap", AsrException(404, "nope"))
            AsrErrorText.describe(wrapped) shouldBe "识别失败：接口地址或模型名不对（404）"
        }
    })
