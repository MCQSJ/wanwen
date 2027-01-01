/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class PcmStartResultTest :
    FunSpec({
        test("V3：起录结果区分四类并保留明确原因") {
            PcmStartResult.Ok.failureMessage shouldBe null
            PcmStartResult.NoPermission.failureMessage shouldBe "麦克风未授权：请到 万文 App → 配置 → 语音 授权麦克风"
            PcmStartResult.MicUnavailable("未检测到麦克风").failureMessage shouldBe "麦克风被占用或初始化失败：未检测到麦克风"
            PcmStartResult.MicUnavailable("").failureMessage shouldBe "麦克风被占用或初始化失败"
            PcmStartResult.StartException("SecurityException").failureMessage shouldBe "AudioRecord 启动异常：SecurityException"
        }
    })
