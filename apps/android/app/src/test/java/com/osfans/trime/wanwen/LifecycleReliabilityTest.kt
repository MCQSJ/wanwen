/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.UiDeployHelper
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue

class LifecycleReliabilityTest :
    FunSpec({
        test("resolveForceDeployOutcome returns true only on success") {
            WanwenWarmupService.resolveForceDeployOutcome(Result.success(Unit)).shouldBeTrue()
            WanwenWarmupService.resolveForceDeployOutcome(Result.failure(IllegalStateException("boom"))).shouldBeFalse()
        }

        test("shouldPersistBundledModelFlag blocks flag write when enable fails") {
            MainActivity.shouldPersistBundledModelFlag(enableSucceeded = true).shouldBeTrue()
            MainActivity.shouldPersistBundledModelFlag(enableSucceeded = false).shouldBeFalse()
        }

        test("shouldUseForegroundService requires active activity") {
            UiDeployHelper.shouldUseForegroundService(isFinishing = false, isDestroyed = false).shouldBeTrue()
            UiDeployHelper.shouldUseForegroundService(isFinishing = true, isDestroyed = false).shouldBeFalse()
            UiDeployHelper.shouldUseForegroundService(isFinishing = false, isDestroyed = true).shouldBeFalse()
        }
    })
