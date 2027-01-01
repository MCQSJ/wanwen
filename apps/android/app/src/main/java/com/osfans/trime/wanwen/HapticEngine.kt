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
 * 1. **vivo / iQOO（OriginOS）或兼容模式**：优先走 `View.performHapticFeedback(KEYBOARD_TAP, IGNORE_VIEW | IGNORE_GLOBAL)`
 *    （与 Trime / fcitx5-android / HeliBoard / Gboard 一致；AOSP 会为 `TYPE_INPUT_METHOD` 窗口自动打上 IME 反馈属性）；
 *    若返回 `false` 或 View 未 attach，则回退**不传 `VibrationAttributes`** 的 `createOneShot(>=18ms, amp)`；
 * 2. **Tier 1（其他机型 API 30+ 硬件校准原语优先）**：走 `VibrationEffect.Composition`，
 *    仅支持 `PRIMITIVE_CLICK` 的机型按 [HapticPolicy.fallbackClickScale] 分级复用；
 * 3. **Tier 2（API 26+ `createOneShot` 兜底）**：API 33+ 使用 `USAGE_TOUCH`（**不再使用 `USAGE_HARDWARE_FEEDBACK`**，
 *    后者官方定义为指纹等硬件组件反馈，易被 OriginOS 静默过滤），API 26–32 使用 `USAGE_ASSISTANCE_SONIFICATION`；
 * 4. **Tier 3（系统触感 & 异常兜底）**：使用 `FLAG_IGNORE_VIEW_SETTING | FLAG_IGNORE_GLOBAL_SETTING`。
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

    @Volatile
    private var lastPath: String = "none"

    fun setCompatMode(enabled: Boolean) {
        cachedCompatMode = enabled
    }

    /** 只读诊断摘要：供「导出脱敏诊断报告」排查 vivo/iQOO/各厂商触感异常 */
    fun diagnosticSummary(context: Context): String {
        val app = context.applicationContext
        val caps = capsOf(app)
        val sysHaptic =
            runCatching { Settings.System.getInt(app.contentResolver, "haptic_feedback_enabled", -1) }.getOrDefault(-1)
        val vibrateOn =
            runCatching { Settings.System.getInt(app.contentResolver, "vibrate_on", -1) }.getOrDefault(-1)
        val intensity =
            runCatching { Settings.System.getInt(app.contentResolver, "haptic_feedback_intensity", -1) }.getOrDefault(-1)
        return "brand=${Build.BRAND}/${Build.MANUFACTURER}, compat=${isCompatMode(app)}, " +
            "preferView=${HapticPolicy.shouldPreferViewFeedback(Build.MANUFACTURER, Build.BRAND, isCompatMode(app), caps.hasAmplitudeControl)}, " +
            "sysHaptic=$sysHaptic, vibrateOn=$vibrateOn, intensity=$intensity, " +
            "hasVib=${caps.hasVibrator}, amp=${caps.hasAmplitudeControl}, " +
            "prim=[click=${caps.supportsClick},tick=${caps.supportsTick},lowTick=${caps.supportsLowTick}], lastPath=$lastPath"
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
                val ok = performSystemFeedback(view, role, longPress)
                lastPath = if (ok) "sys_ok" else "sys_miss"
                return
            }
            else -> Unit
        }

        val forceCompat = isCompatMode(context)
        val hasAmp = capsOf(context.applicationContext).hasAmplitudeControl
        if (HapticPolicy.shouldPreferViewFeedback(Build.MANUFACTURER, Build.BRAND, forceCompat, hasAmp)) {
            // 与 Trime / fcitx5-android / HeliBoard 一致：在 IME 窗口 View 上同步优先走系统按键反馈
            if (performSystemFeedback(view, role, longPress)) {
                lastPath = "view_ok"
                return
            }
            lastPath = "view_miss"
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
        val compat = forceCompat || HapticPolicy.shouldSkipComposition(Build.MANUFACTURER, Build.BRAND, caps.hasAmplitudeControl)
        val succeeded =
            runCatching {
                // Tier 1：非兼容机型 API 30+ 优先走硬件校准的 Composition 原语
                if (!compat &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    tryComposition(req.appContext, caps, vibrator, req.mode, req.role, req.longPress)
                ) {
                    lastPath = "composition"
                    return@runCatching true
                }
                // Tier 2：API 26+ oneShot（compat 模式无 attrs，与 Trime / fcitx5-android / FlorisBoard 一致）
                val duration =
                    HapticPolicy.effectiveOneShotDurationMs(
                        req.mode,
                        req.role,
                        req.longPress,
                        Build.MANUFACTURER,
                        Build.BRAND,
                        forceCompat = forceCompat,
                        hasAmplitudeControl = caps.hasAmplitudeControl,
                    )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val amp =
                        if (caps.hasAmplitudeControl) {
                            HapticPolicy.amplitude(req.mode, req.role, req.longPress)
                        } else {
                            VibrationEffect.DEFAULT_AMPLITUDE
                        }
                    val effect = VibrationEffect.createOneShot(duration, amp)
                    if (compat) {
                        vibrator.vibrate(effect)
                        lastPath = "oneshot_no_attrs(${duration}ms)"
                    } else {
                        vibrateTouch(vibrator, effect)
                        lastPath = "oneshot_touch(${duration}ms)"
                    }
                } else {
                    @Suppress("DEPRECATION")
                    if (compat) {
                        vibrator.vibrate(duration)
                        lastPath = "legacy_vibrate(${duration}ms)"
                    } else {
                        vibrator.vibrate(duration, touchAudioAttrs)
                        lastPath = "legacy_audio(${duration}ms)"
                    }
                }
                true
            }.getOrDefault(false)

        // Tier 3：异常兜底到系统触感通道
        if (!succeeded) {
            lastPath = "err_fallback"
            postSystemFallback(req)
        }
    }

    private fun postSystemFallback(req: HapticRequest) {
        val v = req.fallbackView?.get() ?: return
        v.post { performSystemFeedback(v, req.role, req.longPress) }
    }

    @Suppress("DEPRECATION")
    private fun performSystemFeedback(
        view: View?,
        role: HapticRole,
        longPress: Boolean,
    ): Boolean {
        if (view == null || !view.isAttachedToWindow || !view.isShown) return false
        val constant =
            when {
                longPress -> HapticFeedbackConstants.LONG_PRESS
                role == HapticRole.TICK -> HapticFeedbackConstants.CLOCK_TICK
                else -> HapticFeedbackConstants.KEYBOARD_TAP
            }
        val flags =
            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        return view.performHapticFeedback(constant, flags)
    }

    private fun vibrateTouch(
        vibrator: Vibrator,
        effect: VibrationEffect,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = touchVibrationAttrs ?: VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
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
        vibrateTouch(vibrator, effect)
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
