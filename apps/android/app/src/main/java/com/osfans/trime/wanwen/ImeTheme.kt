/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * 输入法键盘窗的唯一取色入口（支持浅色 / 跟随系统 / 深色 / 纯黑 OLED / Material You 动态取色）。
 *
 * 所有色槽由 [ImeThemeEngine] 计算得出并缓存在 [palette] 中；
 * 规则：IME 的 Kotlin 文件里不得出现颜色字面量，全部统一从这里读取。
 */
object ImeTheme {
    @Volatile
    private var palette: ImePalette = ImeThemeEngine.defaultLight()

    /** 当前是否激活自定义键盘壁纸 */
    @Volatile
    var hasWallpaper: Boolean = false
        private set

    /** 壁纸态下键帽不透明度（0–100；非壁纸态恒为 100） */
    @Volatile
    var wallpaperKeyAlpha: Int = 100
        private set

    /** 半透明键帽处于低对比度背景时的文字描边色（0 = 不描边） */
    @Volatile
    var wallpaperTextStrokeColor: Int = 0
        private set

    /** 上次应用主题时观察到的系统深色态，用于在 onWindowShown 等时机检测漂移 */
    @Volatile
    var lastSystemNight: Boolean? = null
        private set

    /** 当前生效的是否为深色基底 */
    val isDark: Boolean get() = palette.isDark

    // ---- 面 ----

    /** 键盘画布 = `surface.canvas` */
    val canvas: Int get() = palette.canvas

    /** 键盘专用画布：比页面画布暗一档，白键帽 / 工具栏才立得住 */
    val keyboardCanvas: Int get() = palette.keyboardCanvas

    /** 卡片 / 菜单格 / 面板内容底 = `surface.card` */
    val card: Int get() = palette.card

    /** 候选槽 / 候选展开层的底（纯实心，压在任何背景上都读得清） */
    val candidateSurface: Int get() = palette.candidateSurface

    /** 凹面 = `surface.sunken`（按下态、面板左栏、分段槽） */
    val sunken: Int get() = palette.sunken

    /** 键帽 */
    val keyCap: Int get() = palette.keyCap

    /** 键帽按下 */
    val keyCapPressed: Int get() = palette.keyCapPressed

    /** 功能键键帽 */
    val functionCap: Int get() = palette.functionCap

    /** 功能键按下 */
    val functionCapPressed: Int get() = palette.functionCapPressed

    /** 主行动底（数字层返回键） */
    val primaryCap: Int get() = palette.primaryCap

    /** 主行动按下 */
    val primaryCapPressed: Int get() = palette.primaryCapPressed

    /** 主行动上的字 */
    val onPrimary: Int get() = palette.onPrimary

    /** 发丝线 */
    val line: Int get() = palette.line

    /** 真边界（面板分栏、焦点） */
    val lineStrong: Int get() = palette.lineStrong

    /** 玻璃底（顶栏 / 语音浮卡） */
    val glass: Int get() = palette.glass

    /** 玻璃 1px 内高光 */
    val glassEdge: Int get() = palette.glassEdge

    // ---- 字与图标 ----

    /** 主文字 / 主图标 */
    val ink: Int get() = palette.ink

    /** 副行、拼音、右值、未选中 */
    val inkSecondary: Int get() = palette.inkSecondary

    /** 凹底上的文字 */
    val inkSunken: Int get() = palette.inkSunken

    /** 只做图形，不承载文字 */
    val inkTertiary: Int get() = palette.inkTertiary

    /** 强调色「面」 */
    val accent: Int get() = palette.accent

    /** 强调色「字」（已保证 ≥4.5:1 对比度） */
    val accentText: Int get() = palette.accentText

    /** 强调色按下态 */
    val accentPressed: Int get() = palette.accentPressed

    /** 选中底 / 浅色提示底 */
    val accentSoft: Int get() = palette.accentSoft

    /** 强调色底上的文字（自动白字或深墨） */
    val onAccent: Int get() = palette.onAccent

    /** 错误 */
    val danger: Int get() = palette.danger

    /** 危险动作的浅红底 */
    val dangerSoft: Int get() = palette.dangerSoft

    /** 键帽投影 */
    val keyShadow: Int get() = palette.keyShadow

    /** 投影外圈 */
    val keyShadowSoft: Int get() = palette.keyShadowSoft

    /** 键帽 1dp 描边 */
    val keyOutline: Int get() = palette.keyOutline

    /** 按系统夜间态与用户外观偏好刷新当前动态调色板；`onConfigurationChanged` 可直传 `newConfig` 夜间态避开 ROM 延迟 */
    fun apply(
        context: Context,
        settings: WanwenSettings,
        systemNightOverride: Boolean? = null,
    ) {
        val systemNight =
            systemNightOverride ?: (
                (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            )
        lastSystemNight = systemNight
        val targetDark = ImeThemeEngine.resolveDarkState(settings.themeMode, systemNight)
        val useDynamicAccent = ImeThemeEngine.isDynamicAccent(settings.themeMode, settings.accentPreset)
        val dynamicAccent =
            if (useDynamicAccent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val resId =
                    if (targetDark) {
                        android.R.color.system_accent1_200
                    } else {
                        android.R.color.system_accent1_500
                    }
                runCatching { ContextCompat.getColor(context, resId) }.getOrNull()
            } else {
                null
            }
        val resolved =
            ImeThemeEngine.resolve(
                mode = settings.themeMode,
                surfaceStyle = settings.surfaceStyle,
                accentPreset = settings.accentPreset,
                customAccentArgb = settings.customAccentArgb,
                systemNight = systemNight,
                dynamicAccentArgb = dynamicAccent,
                darkStyle = settings.darkStyle,
            )
        val wpActive = settings.wallpaperEnabled && WallpaperStorage.exists(context)
        if (wpActive) {
            val keyAlpha = settings.wallpaperKeyAlpha.coerceIn(ImeWallpaperLogic.KEY_ALPHA_MIN, ImeWallpaperLogic.KEY_ALPHA_MAX)
            val effLuma = ImeWallpaperLogic.computeEffectiveLuminance(settings.wallpaperLuma, settings.wallpaperDimPercent)
            val useLightInk = ImeWallpaperLogic.shouldUseLightInk(effLuma)
            val needsStroke = ImeWallpaperLogic.needsTextStroke(effLuma, keyAlpha)
            hasWallpaper = true
            wallpaperKeyAlpha = keyAlpha
            wallpaperTextStrokeColor =
                if (needsStroke) {
                    if (useLightInk) 0xB8000000.toInt() else 0xB8FFFFFF.toInt()
                } else {
                    0
                }
            palette =
                if (keyAlpha < ImeWallpaperLogic.TRANSPARENT_INK_ALPHA_THRESHOLD) {
                    if (useLightInk) {
                        resolved.copy(
                            ink = 0xFFFFFFFF.toInt(),
                            inkSecondary = 0xFFE6EAF0.toInt(),
                            inkTertiary = 0xFFC8CFD9.toInt(),
                            accentText = ImeThemeEngine.safeAccentText(resolved.accent, 0xFF1A1C22.toInt(), true),
                        )
                    } else {
                        resolved.copy(
                            ink = 0xFF141518.toInt(),
                            inkSecondary = 0xFF2D3138.toInt(),
                            inkTertiary = 0xFF4C525C.toInt(),
                            accentText = ImeThemeEngine.safeAccentText(resolved.accent, 0xFFF2F4F8.toInt(), false),
                        )
                    }
                } else {
                    resolved
                }
        } else {
            hasWallpaper = false
            wallpaperKeyAlpha = 100
            wallpaperTextStrokeColor = 0
            palette = resolved
        }
    }

    /** JVM 单测复位为默认浅色令牌 */
    internal fun resetForTest() {
        lastSystemNight = null
        hasWallpaper = false
        wallpaperKeyAlpha = 100
        wallpaperTextStrokeColor = 0
        palette = ImeThemeEngine.defaultLight()
    }

    /** 白 alpha 合成：`white(0.94f)` = 白 94% */
    fun white(alpha: Float): Int = (((alpha * 255f).toInt() and 0xFF) shl 24) or 0xFFFFFF

    /** 任意色叠 alpha：`alphaOver(0.06f, ink)` */
    fun alphaOver(
        alpha: Float,
        rgb: Int,
    ): Int = (((alpha * 255f).toInt() and 0xFF) shl 24) or (rgb and 0xFFFFFF)
}
