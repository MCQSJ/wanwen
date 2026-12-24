/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * 按键角色（H1）：普通字母数字 / 确认动作 / 极轻 tick。
 *
 * - [CHAR]：字母、数字、标点 —— LOW_TICK / TICK / EFFECT_TICK → 4–8ms oneShot；
 * - [ACTION]：退格、空格、回车、中英 / 层切换、功能键 —— CLICK / EFFECT_CLICK → 7–11ms；
 * - [TICK]：九键左槽、长按、顶栏与面板点击 —— LOW_TICK / EFFECT_TICK → 4–6ms。
 */
enum class HapticRole {
    CHAR,
    ACTION,
    TICK,
}

/**
 * 统一的按键触感反馈引擎（H1 · 国产线性马达调教）。
 *
 * 1. **Android 13+ 强制 `VibrationAttributes.USAGE_TOUCH`**：所有 `vibrate` 都带系统触感
 *    属性，走低延迟通道，不被当媒体震动压闷、也不被勿扰模式吞；
 * 2. **角色分级 + 四级清脆阶梯**：
 *    - CHAR：`PRIMITIVE_LOW_TICK`(31+) → `PRIMITIVE_TICK`(30+) → `EFFECT_TICK`(29+) → oneShot；
 *    - ACTION：`PRIMITIVE_CLICK`(30+) → `EFFECT_CLICK`(29+) → oneShot；
 *    - TICK：`PRIMITIVE_LOW_TICK`(31+) → `EFFECT_TICK`(29+) → oneShot；
 * 3. **兜底 oneShot 上限 12ms**（弱 4 / 轻 6 / 中 8 / 强 10 / 极强 12 的清脆区间），
 *    严禁 15ms+ 长脉冲把线性马达拉闷；
 * 4. 所有分支都经 [vibrateTouch] 收口；NONE 静音、SYSTEM 走系统 `performHapticFeedback`。
 */
object HapticEngine {
    fun perform(
        context: Context,
        view: View?,
        mode: HapticMode,
        role: HapticRole = HapticRole.ACTION,
        longPress: Boolean = false,
    ) {
        when (mode) {
            HapticMode.NONE -> return
            HapticMode.SYSTEM -> {
                view?.performHapticFeedback(
                    when {
                        longPress -> HapticFeedbackConstants.LONG_PRESS
                        role == HapticRole.TICK -> HapticFeedbackConstants.CLOCK_TICK
                        else -> HapticFeedbackConstants.KEYBOARD_TAP
                    },
                )
                return
            }
            else -> Unit
        }

        val vibrator = vibratorOf(context)
        if (vibrator == null || !vibrator.hasVibrator()) {
            view?.performHapticFeedback(
                if (role == HapticRole.TICK) HapticFeedbackConstants.CLOCK_TICK else HapticFeedbackConstants.KEYBOARD_TAP,
            )
            return
        }

        runCatching {
            val duration = HapticPolicy.oneShotDurationMs(mode, role, longPress)
            // 1) 自定义 5 档优先走硬件振幅控制 oneShot：确保每档振幅与时长梯度真实生效，
            //    绝不落入无强度参数的 createPredefined 导致 5 档无区别
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator.hasAmplitudeControl()) {
                val amp = HapticPolicy.amplitude(mode, role, longPress)
                vibrateTouch(vibrator, VibrationEffect.createOneShot(duration, amp))
                return
            }
            // 2) 无振幅控制时，API 30+ 尝试组合原语按 scale 分级
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && tryComposition(vibrator, mode, role, longPress)) {
                return
            }
            // 3) 兜底：4–12ms 短脉冲按时长阶梯区分
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrateTouch(vibrator, VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(duration)
            }
        }
    }

    private fun vibrateTouch(
        vibrator: Vibrator,
        effect: VibrationEffect,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
            vibrator.vibrate(effect, attrs)
        } else {
            vibrator.vibrate(effect)
        }
    }

    private fun tryComposition(
        vibrator: Vibrator,
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val primitives = ArrayList<Int>(2)
        when (role) {
            HapticRole.ACTION -> primitives += VibrationEffect.Composition.PRIMITIVE_CLICK
            HapticRole.CHAR -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    primitives += VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                }
                primitives += VibrationEffect.Composition.PRIMITIVE_TICK
            }
            HapticRole.TICK -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    primitives += VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                }
            }
        }
        val primitive =
            primitives.firstOrNull { p ->
                runCatching { vibrator.areAllPrimitivesSupported(p) }.getOrDefault(false)
            } ?: return false
        val scale = HapticPolicy.compositionScale(mode, role, longPress)
        if (scale <= 0f) return false
        val effect =
            VibrationEffect.startComposition()
                .addPrimitive(primitive, scale)
                .compose()
        vibrateTouch(vibrator, effect)
        return true
    }

    private fun tryPredefined(
        vibrator: Vibrator,
        role: HapticRole,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val effect =
            VibrationEffect.createPredefined(
                if (role == HapticRole.ACTION) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK,
            )
        vibrateTouch(vibrator, effect)
        return true
    }

    private fun vibratorOf(context: Context): Vibrator? =
        runCatching {
            val app = context.applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                (app.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            }
        }.getOrNull()
}
