/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class WanwenSettingsDefaultsTest :
    FunSpec({
        test("C1：动态触控纠偏 touch_bias 默认开启") {
            WanwenSettings.DEFAULT_TOUCH_BIAS shouldBe true
            WanwenSettings.KEY_TOUCH_BIAS shouldBe "touch_bias"
        }

        test("英文纯字母模式默认关闭，保留默认英文辅助体验") {
            WanwenSettings.DEFAULT_ENGLISH_RAW_MODE shouldBe false
            WanwenSettings.KEY_ENGLISH_RAW_MODE shouldBe "english_raw_mode"
            WanwenSettings.DEFAULT_ENGLISH_SUGGEST shouldBe true
            WanwenSettings.KEY_ENGLISH_SUGGEST shouldBe "english_suggest"
            WanwenSettings.DEFAULT_ENGLISH_AUTO_SPACE shouldBe true
            WanwenSettings.KEY_ENGLISH_AUTO_SPACE shouldBe "english_auto_space"
        }
    })
