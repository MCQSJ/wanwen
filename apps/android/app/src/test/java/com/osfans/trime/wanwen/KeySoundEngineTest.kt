/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.media.AudioManager
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

class KeySoundEngineTest :
    FunSpec({
        test("effectTypeFor 将普通/退格/空格/回车映射到对应系统键盘原生音效") {
            KeySoundEngine.effectTypeFor(KeyAction.ToRime('a'.code)) shouldBe AudioManager.FX_KEYPRESS_STANDARD
            KeySoundEngine.effectTypeFor(KeyAction.T9Digit(2)) shouldBe AudioManager.FX_KEYPRESS_STANDARD
            KeySoundEngine.effectTypeFor(KeyAction.ToggleAscii) shouldBe AudioManager.FX_KEYPRESS_STANDARD
            KeySoundEngine.effectTypeFor(KeyAction.Backspace) shouldBe AudioManager.FX_KEYPRESS_DELETE
            KeySoundEngine.effectTypeFor(KeyAction.T9Clear) shouldBe AudioManager.FX_KEYPRESS_DELETE
            KeySoundEngine.effectTypeFor(KeyAction.Space) shouldBe AudioManager.FX_KEYPRESS_SPACEBAR
            KeySoundEngine.effectTypeFor(KeyAction.Enter) shouldBe AudioManager.FX_KEYPRESS_RETURN
        }

        test("shouldPlayForRingerMode 仅在正常响铃模式下发声") {
            KeySoundEngine.shouldPlayForRingerMode(AudioManager.RINGER_MODE_NORMAL).shouldBeTrue()
            KeySoundEngine.shouldPlayForRingerMode(AudioManager.RINGER_MODE_VIBRATE).shouldBeFalse()
            KeySoundEngine.shouldPlayForRingerMode(AudioManager.RINGER_MODE_SILENT).shouldBeFalse()
        }
    })
