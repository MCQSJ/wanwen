/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class DiagnosticLogBufferTest :
    FunSpec({
        beforeTest {
            DiagnosticLogBuffer.resetForTest(newCapacity = 4)
        }

        afterSpec {
            DiagnosticLogBuffer.resetForTest()
        }

        test("ignores DEBUG/VERBOSE entries and retains newest INFO+ entries in ring order") {
            DiagnosticLogBuffer.append(priority = 3, tag = "Key", message = "debug keystroke")
            DiagnosticLogBuffer.size() shouldBe 0

            for (i in 1..6) {
                DiagnosticLogBuffer.append(DiagnosticLogBuffer.LEVEL_INFO, "RimeDaemon", "event-$i", nowMillis = 1000L * i)
            }
            val lines = DiagnosticLogBuffer.snapshot(10)
            lines shouldHaveSize 4
            lines.first() shouldContain "event-3"
            lines.last() shouldContain "event-6"
        }

        test("sanitizes Bearer tokens, Basic auth, URL creds, kv secrets, and sk- API keys") {
            DiagnosticLogBuffer.append(
                priority = DiagnosticLogBuffer.LEVEL_ERROR,
                tag = "AsrClient",
                message = "auth failed Bearer secretToken123456 Basic dXNlcjpwYXNz12 https://alice:s3cr3t@dav.example.com password=myPass token=tok123 api_key=key999 with sk-abcdef1234567890",
                throwable = IllegalStateException("bad key sk-999988887777"),
            )
            val line = DiagnosticLogBuffer.snapshot(1).single()
            line shouldNotContain "secretToken123456"
            line shouldNotContain "dXNlcjpwYXNz12"
            line shouldNotContain "alice:s3cr3t"
            line shouldNotContain "myPass"
            line shouldNotContain "tok123"
            line shouldNotContain "key999"
            line shouldNotContain "sk-abcdef1234567890"
            line shouldNotContain "sk-999988887777"
            line shouldContain "Bearer ***"
            line shouldContain "Basic ***"
            line shouldContain "://***:***@"
            line shouldContain "password=***"
            line shouldContain "sk-***"
            line shouldContain "IllegalStateException"
        }

        test("sanitizes quoted JSON secrets and Authorization headers") {
            DiagnosticLogBuffer.append(
                priority = DiagnosticLogBuffer.LEVEL_ERROR,
                tag = "LlmClient",
                message = """{"api_key": "jsonSecretVal9", 'password': 'singleQuotedPw', "token":"tightTok88"} Authorization: customRawKey99""",
            )
            val line = DiagnosticLogBuffer.snapshot(1).single()
            line shouldNotContain "jsonSecretVal9"
            line shouldNotContain "singleQuotedPw"
            line shouldNotContain "tightTok88"
            line shouldNotContain "customRawKey99"
            line shouldContain "\"api_key\": \"***\""
            line shouldContain "Authorization: ***"
        }

        test("expanded candidate batch size is raised to 60") {
            WanwenSpec.CANDIDATE_EXPAND_PAGE_SIZE shouldBe 60
        }
    })
