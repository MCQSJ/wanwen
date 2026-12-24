/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 按键角色（H1）：普通字母数字 / 确认动作 / 极轻 tick。
 *
 * - [CHAR]：字母、数字、标点；
 * - [ACTION]：退格、空格、回车、中英 / 层切换、功能键；
 * - [TICK]：九键左槽、长按、顶栏与面板点击。
 */
enum class HapticRole {
    CHAR,
    ACTION,
    TICK,
}

/** 进程级缓存的震动硬件能力快照，避免每次按键重复触发 IPC 探测 */
private class DeviceHapticCaps(
    val vibrator: Vibrator?,
    val hasVibrator: Boolean,
    val hasAmplitudeControl: Boolean,
    val supportsClick: Boolean,
    val supportsTick: Boolean,
    val supportsLowTick: Boolean,
)

/**
 * 统一的按键触感反馈引擎（H1 · 全球主流安卓厂商自适应）。
 *
 * 适配 Pixel / 三星 One UI / 小米 HyperOS / OPPO 一加 ColorOS / vivo OriginOS / 华为荣耀 / 摩托罗拉 / 索尼：
 * 1. **Tier 1（API 30+ 硬件校准原语优先）**：优先走 `VibrationEffect.Composition`（不再被 `hasAmplitudeControl()` 抢先拦截），
 *    仅支持 `PRIMITIVE_CLICK` 的机型自动按 [HapticPolicy.fallbackClickScale] 分级复用；
 * 2. **Tier 2（API 26+ `createOneShot` 兜底，含 API 26–32 `AudioAttributes` 修复）**：
 *    8–22ms / amp 64–255 清脆起振区间；API 33+ 使用 `VibrationAttributes.USAGE_TOUCH`，
 *    API 26–32 使用 `USAGE_ASSISTANCE_SONIFICATION`，防止静音 / 勿扰 / IME 后台窗口态吞震动；
 * 3. **Tier 3（系统触感 & 异常兜底）**：使用 `FLAG_IGNORE_VIEW_SETTING`，确保 View 设置不会拦截按键震动。
 */
object HapticEngine {
    private class HapticRequest(
        val appContext: Context,
        val mode: HapticMode,
        val role: HapticRole,
        val longPress: Boolean,
        val enqueuedAtMs: Long,
        val fallbackView: WeakReference<View>?,
    )

    private const val STALE_HAPTIC_MS = 60L

    private val hapticExecutor =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "wanwen-haptic").apply { isDaemon = true }
        }
    private val pendingRequest = AtomicReference<HapticRequest?>(null)
    private val draining = AtomicBoolean(false)

    @Volatile
    private var cachedCaps: DeviceHapticCaps? = null

    @Volatile
    private var cachedCompatMode: Boolean? = null

    fun setCompatMode(enabled: Boolean) {
        cachedCompatMode = enabled
    }

    private fun isCompatMode(context: Context): Boolean {
        cachedCompatMode?.let { return it }
        return runCatching { WanwenSettings(context.applicationContext).hapticCompatMode }
            .getOrDefault(false)
            .also { cachedCompatMode = it }
    }

    private val touchAudioAttrs: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }

    private val touchVibrationAttrs: VibrationAttributes? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
        } else {
            null
        }
    }

    private val hardwareFeedbackVibrationAttrs: VibrationAttributes? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK)
        } else {
            null
        }
    }

    /** 只读探测系统「触摸反馈」总开关是否被关闭（异常时保守返回 false） */
    fun isSystemHapticDisabled(context: Context): Boolean =
        runCatching {
            Settings.System.getInt(
                context.contentResolver,
                Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1,
            ) == 0
        }.getOrDefault(false)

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
                performSystemFeedback(view, role, longPress)
                return
            }
            else -> Unit
        }

        val req =
            HapticRequest(
                appContext = context.applicationContext,
                mode = mode,
                role = role,
                longPress = longPress,
                enqueuedAtMs = SystemClock.uptimeMillis(),
                fallbackView = view?.let { WeakReference(it) },
            )
        // 单槽合并异步执行：避免 VibratorManager / vibrator.vibrate() 同步 IPC 堵住 UI 主线程
        pendingRequest.set(req)
        scheduleDrain()
    }

    private fun scheduleDrain() {
        if (!draining.compareAndSet(false, true)) return
        hapticExecutor.execute {
            try {
                while (true) {
                    val req = pendingRequest.getAndSet(null) ?: break
                    if (SystemClock.uptimeMillis() - req.enqueuedAtMs > STALE_HAPTIC_MS) continue
                    performAsync(req)
                }
            } finally {
                draining.set(false)
                if (pendingRequest.get() != null) {
                    scheduleDrain()
                }
            }
        }
    }

    private fun performAsync(req: HapticRequest) {
        val caps = capsOf(req.appContext)
        val vibrator = caps.vibrator
        if (vibrator == null || !caps.hasVibrator) {
            postSystemFallback(req)
            return
        }

        val forceCompat = isCompatMode(req.appContext)
        val compat = forceCompat || HapticPolicy.shouldSkipComposition(Build.MANUFACTURER, Build.BRAND)
        val succeeded =
            runCatching {
                // Tier 1：API 30+ 优先走硬件校准的 Composition 原语（兼容模式 / vivo / iQOO 跳过防 HAL 静默吞震动）
                if (!compat &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    tryComposition(req.appContext, caps, vibrator, req.mode, req.role, req.longPress)
                ) {
                    return@runCatching true
                }
                // Tier 2：API 26+ oneShot（兼容模式 / vivo / iQOO 保底 12ms 起振；有振幅控制则传真实振幅，否则走 DEFAULT_AMPLITUDE）
                val duration =
                    HapticPolicy.effectiveOneShotDurationMs(
                        req.mode,
                        req.role,
                        req.longPress,
                        Build.MANUFACTURER,
                        Build.BRAND,
                        forceCompat = forceCompat,
                    )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val amp =
                        if (caps.hasAmplitudeControl) {
                            HapticPolicy.amplitude(req.mode, req.role, req.longPress)
                        } else {
                            VibrationEffect.DEFAULT_AMPLITUDE
                        }
                    vibrateTouch(req.appContext, vibrator, VibrationEffect.createOneShot(duration, amp))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(duration, touchAudioAttrs)
                }
                true
            }.getOrDefault(false)

        // Tier 3：异常兜底到系统触感通道
        if (!succeeded) {
            postSystemFallback(req)
        }
    }

    private fun postSystemFallback(req: HapticRequest) {
        val v = req.fallbackView?.get() ?: return
        v.post { performSystemFeedback(v, req.role, req.longPress) }
    }

    private fun performSystemFeedback(
        view: View?,
        role: HapticRole,
        longPress: Boolean,
    ) {
        val constant =
            when {
                longPress -> HapticFeedbackConstants.LONG_PRESS
                role == HapticRole.TICK -> HapticFeedbackConstants.CLOCK_TICK
                else -> HapticFeedbackConstants.KEYBOARD_TAP
            }
        view?.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
    }

    private fun vibrateTouch(
        context: Context,
        vibrator: Vibrator,
        effect: VibrationEffect,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val useHardwareFeedback =
                isCompatMode(context) ||
                    HapticPolicy.shouldSkipComposition(Build.MANUFACTURER, Build.BRAND) ||
                    isSystemHapticDisabled(context)
            val attrs =
                if (useHardwareFeedback) {
                    hardwareFeedbackVibrationAttrs ?: VibrationAttributes.createForUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK)
                } else {
                    touchVibrationAttrs ?: VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
                }
            vibrator.vibrate(effect, attrs)
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, touchAudioAttrs)
        }
    }

    private fun tryComposition(
        context: Context,
        caps: DeviceHapticCaps,
        vibrator: Vibrator,
        mode: HapticMode,
        role: HapticRole,
        longPress: Boolean,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val primitive: Int
        val scale: Float
        when (role) {
            HapticRole.ACTION -> {
                if (!caps.supportsClick) return false
                primitive = VibrationEffect.Composition.PRIMITIVE_CLICK
                scale = HapticPolicy.compositionScale(mode, role, longPress)
            }
            HapticRole.CHAR, HapticRole.TICK -> {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && caps.supportsLowTick -> {
                        primitive = VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                        scale = HapticPolicy.compositionScale(mode, role, longPress)
                    }
                    caps.supportsTick -> {
                        primitive = VibrationEffect.Composition.PRIMITIVE_TICK
                        scale = HapticPolicy.compositionScale(mode, role, longPress)
                    }
                    caps.supportsClick -> {
                        // 仅支持 PRIMITIVE_CLICK 的机型（三星 One UI / 早期 Android 11 等）分级复用
                        primitive = VibrationEffect.Composition.PRIMITIVE_CLICK
                        scale = HapticPolicy.fallbackClickScale(mode, role, longPress)
                    }
                    else -> return false
                }
            }
        }
        if (scale <= 0f) return false
        val effect =
            VibrationEffect.startComposition()
                .addPrimitive(primitive, scale)
                .compose()
        vibrateTouch(context, vibrator, effect)
        return true
    }

    private fun capsOf(context: Context): DeviceHapticCaps {
        cachedCaps?.let { return it }
        val app = context.applicationContext
        val vibrator =
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    (app.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
                }
            }.getOrNull()
        val hasVibrator = runCatching { vibrator?.hasVibrator() == true }.getOrDefault(false)
        val hasAmp =
            hasVibrator &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                runCatching { vibrator?.hasAmplitudeControl() == true }.getOrDefault(false)
        val supportsClick =
            hasVibrator &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                runCatching {
                    vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK) == true
                }.getOrDefault(false)
        val supportsTick =
            hasVibrator &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                runCatching {
                    vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK) == true
                }.getOrDefault(false)
        val supportsLowTick =
            hasVibrator &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching {
                    vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK) == true
                }.getOrDefault(false)
        return DeviceHapticCaps(
            vibrator = vibrator,
            hasVibrator = hasVibrator,
            hasAmplitudeControl = hasAmp,
            supportsClick = supportsClick,
            supportsTick = supportsTick,
            supportsLowTick = supportsLowTick,
        ).also { cachedCaps = it }
    }
}
