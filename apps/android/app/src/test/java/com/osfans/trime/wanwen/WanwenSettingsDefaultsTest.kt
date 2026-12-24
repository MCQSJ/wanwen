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
    })
