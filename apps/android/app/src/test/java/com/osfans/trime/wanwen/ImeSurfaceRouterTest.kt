/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class ImeSurfaceRouterTest :
    FunSpec({
        test("resolveBaseSurface 按宿主属性与用户偏好唯一映射底层输入面") {
            ImeSurfaceRouter.resolveBaseSurface(
                numeric = true,
                sensitive = true,
                passwordShuffleDigits = true,
                ascii = false,
                nineKey = true,
            ) shouldBe BaseSurface.PASSWORD_NUMERIC_SHUFFLED

            ImeSurfaceRouter.resolveBaseSurface(
                numeric = true,
                sensitive = true,
                passwordShuffleDigits = false,
                ascii = true,
                nineKey = true,
            ) shouldBe BaseSurface.PASSWORD_NUMERIC

            ImeSurfaceRouter.resolveBaseSurface(
                numeric = true,
                sensitive = false,
                passwordShuffleDigits = true,
                ascii = true,
                nineKey = true,
            ) shouldBe BaseSurface.NUMBERS

            ImeSurfaceRouter.resolveBaseSurface(
                numeric = false,
                sensitive = true,
                passwordShuffleDigits = false,
                ascii = false,
                nineKey = true,
            ) shouldBe BaseSurface.PASSWORD_ALPHA

            ImeSurfaceRouter.resolveBaseSurface(
                numeric = false,
                sensitive = false,
                passwordShuffleDigits = false,
                ascii = true,
                nineKey = true,
            ) shouldBe BaseSurface.QWERTY_EN

            ImeSurfaceRouter.resolveBaseSurface(
                numeric = false,
                sensitive = false,
                passwordShuffleDigits = false,
                ascii = false,
                nineKey = true,
            ) shouldBe BaseSurface.T9_ZH

            ImeSurfaceRouter.resolveBaseSurface(
                numeric = false,
                sensitive = false,
                passwordShuffleDigits = false,
                ascii = false,
                nineKey = false,
            ) shouldBe BaseSurface.QWERTY_ZH
        }

        test("defaultAlphaSurface 与数字层返回栈判断") {
            ImeSurfaceRouter.defaultAlphaSurface(nineKey = true) shouldBe BaseSurface.T9_ZH
            ImeSurfaceRouter.defaultAlphaSurface(nineKey = true, ascii = true) shouldBe BaseSurface.QWERTY_EN
            ImeSurfaceRouter.defaultAlphaSurface(nineKey = false, ascii = true) shouldBe BaseSurface.QWERTY_EN
            ImeSurfaceRouter.defaultAlphaSurface(nineKey = false) shouldBe BaseSurface.QWERTY_ZH

            ImeSurfaceRouter.shouldPushNumbersBackLayer(enteringNumbers = true, fieldIsNumeric = false).shouldBeTrue()
            ImeSurfaceRouter.shouldPushNumbersBackLayer(enteringNumbers = true, fieldIsNumeric = true).shouldBeFalse()
            ImeSurfaceRouter.shouldPushNumbersBackLayer(enteringNumbers = false, fieldIsNumeric = false).shouldBeFalse()
        }

        test("exclusiveOverlaysToClose 保证任意覆盖层与其余全部覆盖层互斥") {
            for (opening in OverlaySurface.entries) {
                val toClose = ImeSurfaceRouter.exclusiveOverlaysToClose(opening)
                toClose.contains(opening).shouldBeFalse()
                toClose.size shouldBe OverlaySurface.entries.size - 1
            }
            ImeSurfaceRouter.exclusiveOverlaysToClose(OverlaySurface.AI_ASSIST)
                .contains(OverlaySurface.COMMAND_MENU)
                .shouldBeTrue()
            ImeSurfaceRouter.exclusiveOverlaysToClose(OverlaySurface.COMMAND_MENU)
                .contains(OverlaySurface.EMOJI)
                .shouldBeTrue()
        }
    })
