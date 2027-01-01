/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.PinyinScheme
import kotlin.math.pow
import kotlin.math.roundToInt

/** 键帽风格预设：标准圆角 / 极简无边框 / 微立体描边 */
enum class KeyCapStyle(
    val key: String,
    val label: String,
) {
    STANDARD("standard", "标准圆角"),
    BORDERLESS("borderless", "极简无边框"),
    EMBOSSED("embossed", "微立体描边"),
    ;

    companion object {
        fun fromKey(raw: String?): KeyCapStyle =
            entries.firstOrNull { it.key == raw } ?: STANDARD
    }
}

/** 按键主字字重 */
enum class KeyFontWeight(
    val key: String,
    val label: String,
    val weight: Int,
) {
    LIGHT("light", "轻盈", 300),
    REGULAR("regular", "标准", 400),
    BOLD("bold", "粗体", 600),
    ;

    companion object {
        fun fromKey(raw: String?): KeyFontWeight =
            entries.firstOrNull { it.key == raw } ?: REGULAR
    }
}

/** 输入法主题基底模式（默认跟随系统深浅色） */
enum class ImeThemeMode(
    val key: String,
    val label: String,
) {
    LIGHT("light", "浅色"),
    AUTO("auto", "跟随系统"),
    DARK("dark", "深色"),
    OLED("oled", "纯黑 OLED"),
    DYNAMIC("dynamic", "动态取色"),
    ;

    companion object {
        fun fromKey(raw: String?): ImeThemeMode =
            entries.firstOrNull { it.key == raw } ?: AUTO
    }
}

/** 跟随系统或动态取色进入深色态时使用的深色基底 */
enum class ImeDarkStyle(
    val key: String,
    val label: String,
) {
    DARK("dark", "深灰"),
    OLED("oled", "纯黑 OLED"),
    ;

    companion object {
        fun fromKey(raw: String?): ImeDarkStyle =
            entries.firstOrNull { it.key == raw } ?: DARK
    }
}

/** 浅色质感色盘（暖纸护眼 / 复古机械） */
enum class ImeSurfaceStyle(
    val key: String,
    val label: String,
) {
    DEFAULT("default", "默认"),
    WARM_PAPER("warm_paper", "暖纸护眼"),
    RETRO_MECH("retro_mech", "复古机械"),
    ;

    companion object {
        fun fromKey(raw: String?): ImeSurfaceStyle =
            entries.firstOrNull { it.key == raw } ?: DEFAULT
    }
}

/** 精选强调色板 + 自定义 HEX */
enum class AccentPreset(
    val key: String,
    val label: String,
    val argb: Int,
) {
    MINT("mint", "薄荷翠", 0xFF1FC472.toInt()),
    BLUE("blue", "晴空蓝", 0xFF2B7FFF.toInt()),
    VIOLET("violet", "暮霭紫", 0xFF7B66F8.toInt()),
    AMBER("amber", "琥珀橙", 0xFFE08214.toInt()),
    CORAL("coral", "珊瑚红", 0xFFE64840.toInt()),
    SLATE("slate", "石墨灰", 0xFF3A414C.toInt()),
    PINK("pink", "樱花粉", 0xFFDD4E88.toInt()),
    DYNAMIC("dynamic", "动态取色", 0xFF1FC472.toInt()),
    CUSTOM("custom", "自定义", 0xFF1FC472.toInt()),
    ;

    companion object {
        val selectable: List<AccentPreset> = entries.filter { it != CUSTOM && it != DYNAMIC }

        fun fromKey(raw: String?): AccentPreset =
            entries.firstOrNull { it.key == raw } ?: MINT
    }
}

/** 一键精选预设皮肤 */
enum class ThemeSkinPreset(
    val label: String,
    val mode: ImeThemeMode,
    val surfaceStyle: ImeSurfaceStyle,
    val accentPreset: AccentPreset,
    val capStyle: KeyCapStyle,
) {
    MINT_LIGHT("薄荷白", ImeThemeMode.LIGHT, ImeSurfaceStyle.DEFAULT, AccentPreset.MINT, KeyCapStyle.STANDARD),
    OLED_NIGHT("极夜 OLED", ImeThemeMode.OLED, ImeSurfaceStyle.DEFAULT, AccentPreset.MINT, KeyCapStyle.STANDARD),
    WARM_PAPER("暖纸护眼", ImeThemeMode.LIGHT, ImeSurfaceStyle.WARM_PAPER, AccentPreset.AMBER, KeyCapStyle.STANDARD),
    RETRO_MECH("复古机械", ImeThemeMode.LIGHT, ImeSurfaceStyle.RETRO_MECH, AccentPreset.CORAL, KeyCapStyle.EMBOSSED),
    SYSTEM_AUTO("跟随系统", ImeThemeMode.AUTO, ImeSurfaceStyle.DEFAULT, AccentPreset.BLUE, KeyCapStyle.STANDARD),
}

/** 双拼方案键面韵母/声母助记表（复用现有角标槽） */
object ShuangpinHints {
    private val XIAOHE_MAP: Map<Char, String> =
        mapOf(
            'q' to "iu",
            'w' to "ei",
            'e' to "e",
            'r' to "uan",
            't' to "ue",
            'y' to "un",
            'u' to "sh",
            'i' to "ch",
            'o' to "uo",
            'p' to "ie",
            'a' to "a",
            's' to "ong",
            'd' to "ai",
            'f' to "en",
            'g' to "eng",
            'h' to "ang",
            'j' to "an",
            'k' to "ing",
            'l' to "iang",
            'z' to "ou",
            'x' to "ia",
            'c' to "ao",
            'v' to "zh",
            'b' to "in",
            'n' to "iao",
            'm' to "ian",
        )

    private val ZIRANMA_MAP: Map<Char, String> =
        mapOf(
            'q' to "iu",
            'w' to "ia",
            'e' to "e",
            'r' to "uan",
            't' to "ue",
            'y' to "uai",
            'u' to "sh",
            'i' to "ch",
            'o' to "uo",
            'p' to "un",
            'a' to "a",
            's' to "ong",
            'd' to "iang",
            'f' to "en",
            'g' to "eng",
            'h' to "ang",
            'j' to "an",
            'k' to "ao",
            'l' to "ai",
            'z' to "ei",
            'x' to "ie",
            'c' to "iao",
            'v' to "zh",
            'b' to "ou",
            'n' to "in",
            'm' to "ian",
        )

    fun hintsFor(scheme: PinyinScheme): Map<Char, String> =
        when (scheme) {
            PinyinScheme.FULL -> emptyMap()
            PinyinScheme.XIAOHE -> XIAOHE_MAP
            PinyinScheme.ZIRANMA -> ZIRANMA_MAP
        }
}

/** 输入法键盘窗完整调色板（纯数据，零 Android 依赖） */
data class ImePalette(
    val isDark: Boolean,
    val canvas: Int,
    val keyboardCanvas: Int,
    val card: Int,
    val candidateSurface: Int,
    val sunken: Int,
    val keyCap: Int,
    val keyCapPressed: Int,
    val functionCap: Int,
    val functionCapPressed: Int,
    val primaryCap: Int,
    val primaryCapPressed: Int,
    val onPrimary: Int,
    val line: Int,
    val lineStrong: Int,
    val glass: Int,
    val glassEdge: Int,
    val ink: Int,
    val inkSecondary: Int,
    val inkSunken: Int,
    val inkTertiary: Int,
    val accent: Int,
    val accentText: Int,
    val accentPressed: Int,
    val accentSoft: Int,
    val onAccent: Int,
    val danger: Int,
    val dangerSoft: Int,
    val keyShadow: Int,
    val keyShadowSoft: Int,
    val keyOutline: Int,
)

/**
 * 纯 Kotlin 动态主题解析与对比度保护引擎。
 *
 * - [defaultLight] 与原有 `WanwenTheme` / `ImeTheme` 浅色令牌逐字节一致；
 * - [safeAccentText] 与 [safeOnAccent] 自动保障 ≥4.5:1 WCAG 对比度。
 */
object ImeThemeEngine {
    private val LIGHT_DEFAULT =
        ImePalette(
            isDark = false,
            canvas = 0xFFF5F6F8.toInt(),
            keyboardCanvas = 0xFFEAECEF.toInt(),
            card = 0xFFFFFFFF.toInt(),
            candidateSurface = 0xFFFFFFFF.toInt(),
            sunken = 0xFFEEF0F3.toInt(),
            keyCap = 0xFFFFFFFF.toInt(),
            keyCapPressed = 0xFFDCE0E6.toInt(),
            functionCap = 0xFFD5D9E0.toInt(),
            functionCapPressed = 0xFFC3C8D1.toInt(),
            primaryCap = 0xFF141518.toInt(),
            primaryCapPressed = 0xFF2A2B2F.toInt(),
            onPrimary = 0xFFFFFFFF.toInt(),
            line = 0xFFF0F2F5.toInt(),
            lineStrong = 0x1F141518,
            glass = 0xF0FFFFFF.toInt(),
            glassEdge = 0xFFFFFFFF.toInt(),
            ink = 0xFF141518.toInt(),
            inkSecondary = 0xFF6C7076.toInt(),
            inkSunken = 0xFF5F6369.toInt(),
            inkTertiary = 0xFF9A9EA4.toInt(),
            accent = 0xFF1FC472.toInt(),
            accentText = 0xFF0E7A44.toInt(),
            accentPressed = 0xFF17A85E.toInt(),
            accentSoft = 0xFFE6F8EE.toInt(),
            onAccent = 0xFFFFFFFF.toInt(),
            danger = 0xFFA3342A.toInt(),
            dangerSoft = 0xFFFBEDEB.toInt(),
            keyShadow = withAlpha(0.09f, 0xFF141518.toInt()),
            keyShadowSoft = withAlpha(0.05f, 0xFF141518.toInt()),
            keyOutline = withAlpha(0.08f, 0xFF141518.toInt()),
        )

    fun defaultLight(): ImePalette = LIGHT_DEFAULT

    fun isDynamicAccent(
        mode: ImeThemeMode,
        accentPreset: AccentPreset,
    ): Boolean = mode == ImeThemeMode.DYNAMIC || accentPreset == AccentPreset.DYNAMIC

    fun resolveDarkState(
        mode: ImeThemeMode,
        systemNight: Boolean,
    ): Boolean =
        when (mode) {
            ImeThemeMode.LIGHT -> false
            ImeThemeMode.DARK, ImeThemeMode.OLED -> true
            ImeThemeMode.AUTO, ImeThemeMode.DYNAMIC -> systemNight
        }

    fun resolveOledState(
        mode: ImeThemeMode,
        isDark: Boolean,
        darkStyle: ImeDarkStyle,
    ): Boolean =
        isDark && (
            mode == ImeThemeMode.OLED ||
                ((mode == ImeThemeMode.AUTO || mode == ImeThemeMode.DYNAMIC) && darkStyle == ImeDarkStyle.OLED)
        )

    fun resolve(
        mode: ImeThemeMode,
        surfaceStyle: ImeSurfaceStyle,
        accentPreset: AccentPreset,
        customAccentArgb: Int,
        systemNight: Boolean,
        dynamicAccentArgb: Int? = null,
        darkStyle: ImeDarkStyle = ImeDarkStyle.DARK,
    ): ImePalette {
        val isDark = resolveDarkState(mode, systemNight)
        val useOled = resolveOledState(mode, isDark, darkStyle)
        val useDynamicAccent = isDynamicAccent(mode, accentPreset)
        val baseAccent =
            when {
                useDynamicAccent && dynamicAccentArgb != null -> dynamicAccentArgb or 0xFF000000.toInt()
                accentPreset == AccentPreset.CUSTOM -> customAccentArgb or 0xFF000000.toInt()
                useDynamicAccent -> AccentPreset.MINT.argb
                else -> accentPreset.argb
            }
        val isDefaultMint =
            !isDark &&
                surfaceStyle == ImeSurfaceStyle.DEFAULT &&
                accentPreset == AccentPreset.MINT &&
                !useDynamicAccent
        if (isDefaultMint) return LIGHT_DEFAULT

        val basePalette =
            when {
                useOled -> oledBase()
                isDark -> darkBase()
                surfaceStyle == ImeSurfaceStyle.WARM_PAPER -> warmPaperBase()
                surfaceStyle == ImeSurfaceStyle.RETRO_MECH -> retroMechBase()
                else -> LIGHT_DEFAULT
            }

        val useExactMint = accentPreset == AccentPreset.MINT && !useDynamicAccent && !isDark && surfaceStyle == ImeSurfaceStyle.DEFAULT
        val accent = if (useExactMint) LIGHT_DEFAULT.accent else baseAccent
        val accentText =
            if (useExactMint) {
                LIGHT_DEFAULT.accentText
            } else {
                safeAccentText(accent, basePalette.card, isDark)
            }
        val accentPressed =
            if (useExactMint) {
                LIGHT_DEFAULT.accentPressed
            } else {
                blend(accent, if (isDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), 0.14f)
            }
        val accentSoft =
            if (useExactMint) {
                LIGHT_DEFAULT.accentSoft
            } else {
                blend(basePalette.card, accent, if (isDark) 0.24f else 0.13f)
            }
        val onAccent =
            if (useExactMint) {
                LIGHT_DEFAULT.onAccent
            } else {
                safeOnAccent(accent)
            }

        return basePalette.copy(
            accent = accent,
            accentText = accentText,
            accentPressed = accentPressed,
            accentSoft = accentSoft,
            onAccent = onAccent,
        )
    }

    private fun darkBase(): ImePalette {
        val ink = 0xFFECEEF2.toInt()
        return ImePalette(
            isDark = true,
            canvas = 0xFF13151A.toInt(),
            keyboardCanvas = 0xFF17191F.toInt(),
            card = 0xFF20232B.toInt(),
            candidateSurface = 0xFF20232B.toInt(),
            sunken = 0xFF2A2E38.toInt(),
            keyCap = 0xFF2B2E36.toInt(),
            keyCapPressed = 0xFF3A3F4B.toInt(),
            functionCap = 0xFF20232B.toInt(),
            functionCapPressed = 0xFF303440.toInt(),
            primaryCap = ink,
            primaryCapPressed = 0xFFD5D9E2.toInt(),
            onPrimary = 0xFF141518.toInt(),
            line = 0xFF2E323C.toInt(),
            lineStrong = 0x33FFFFFF,
            glass = 0xE620232B.toInt(),
            glassEdge = 0x26FFFFFF,
            ink = ink,
            inkSecondary = 0xFFA6ABB6.toInt(),
            inkSunken = 0xFFC0C5D0.toInt(),
            inkTertiary = 0xFF727885.toInt(),
            accent = LIGHT_DEFAULT.accent,
            accentText = LIGHT_DEFAULT.accent,
            accentPressed = LIGHT_DEFAULT.accentPressed,
            accentSoft = 0xFF1E382C.toInt(),
            onAccent = 0xFF0A1410.toInt(),
            danger = 0xFFFF7A6E.toInt(),
            dangerSoft = 0xFF3D2220.toInt(),
            keyShadow = withAlpha(0.32f, 0xFF000000.toInt()),
            keyShadowSoft = withAlpha(0.18f, 0xFF000000.toInt()),
            keyOutline = withAlpha(0.16f, 0xFFFFFFFF.toInt()),
        )
    }

    private fun oledBase(): ImePalette {
        val ink = 0xFFF2F4F8.toInt()
        return ImePalette(
            isDark = true,
            canvas = 0xFF000000.toInt(),
            keyboardCanvas = 0xFF000000.toInt(),
            card = 0xFF0C0D11.toInt(),
            candidateSurface = 0xFF0C0D11.toInt(),
            sunken = 0xFF1A1C22.toInt(),
            keyCap = 0xFF17191F.toInt(),
            keyCapPressed = 0xFF282C36.toInt(),
            functionCap = 0xFF0F1116.toInt(),
            functionCapPressed = 0xFF20242D.toInt(),
            primaryCap = ink,
            primaryCapPressed = 0xFFD0D5DF.toInt(),
            onPrimary = 0xFF000000.toInt(),
            line = 0xFF1F222A.toInt(),
            lineStrong = 0x2EFFFFFF,
            glass = 0xEB0A0B0E.toInt(),
            glassEdge = 0x24FFFFFF,
            ink = ink,
            inkSecondary = 0xFFA5AAB5.toInt(),
            inkSunken = 0xFFC2C6D0.toInt(),
            inkTertiary = 0xFF6E7380.toInt(),
            accent = LIGHT_DEFAULT.accent,
            accentText = LIGHT_DEFAULT.accent,
            accentPressed = LIGHT_DEFAULT.accentPressed,
            accentSoft = 0xFF132D20.toInt(),
            onAccent = 0xFF05120B.toInt(),
            danger = 0xFFFF7A6E.toInt(),
            dangerSoft = 0xFF311816.toInt(),
            keyShadow = withAlpha(0.40f, 0xFF000000.toInt()),
            keyShadowSoft = withAlpha(0.20f, 0xFF000000.toInt()),
            keyOutline = withAlpha(0.18f, 0xFFFFFFFF.toInt()),
        )
    }

    private fun warmPaperBase(): ImePalette {
        val ink = 0xFF2A251E.toInt()
        return LIGHT_DEFAULT.copy(
            canvas = 0xFFF3EEE2.toInt(),
            keyboardCanvas = 0xFFEAE3D2.toInt(),
            card = 0xFFFBF8F0.toInt(),
            candidateSurface = 0xFFFBF8F0.toInt(),
            sunken = 0xFFEFE9DA.toInt(),
            keyCap = 0xFFFCF9F1.toInt(),
            keyCapPressed = 0xFFE2DAC8.toInt(),
            functionCap = 0xFFDFD7C4.toInt(),
            functionCapPressed = 0xFFCCC3AD.toInt(),
            primaryCap = ink,
            primaryCapPressed = 0xFF423A30.toInt(),
            onPrimary = 0xFFFBF8F0.toInt(),
            line = 0xFFE5DEC9.toInt(),
            lineStrong = 0x242A251E,
            glass = 0xF0FBF8F0.toInt(),
            glassEdge = 0xFFFFFFFF.toInt(),
            ink = ink,
            inkSecondary = 0xFF6E6557.toInt(),
            inkSunken = 0xFF5D5549.toInt(),
            inkTertiary = 0xFF9C9282.toInt(),
            keyShadow = withAlpha(0.10f, ink),
            keyShadowSoft = withAlpha(0.05f, ink),
            keyOutline = withAlpha(0.12f, ink),
        )
    }

    private fun retroMechBase(): ImePalette {
        val ink = 0xFF21201D.toInt()
        return LIGHT_DEFAULT.copy(
            canvas = 0xFFE6E3DB.toInt(),
            keyboardCanvas = 0xFFD4D0C7.toInt(),
            card = 0xFFF4F2EC.toInt(),
            candidateSurface = 0xFFF4F2EC.toInt(),
            sunken = 0xFFDFDCD3.toInt(),
            keyCap = 0xFFF2EFE8.toInt(),
            keyCapPressed = 0xFFD7D3C9.toInt(),
            functionCap = 0xFFB8B3A7.toInt(),
            functionCapPressed = 0xFFA49E91.toInt(),
            primaryCap = ink,
            primaryCapPressed = 0xFF393732.toInt(),
            onPrimary = 0xFFF4F2EC.toInt(),
            line = 0xFFCBC6BA.toInt(),
            lineStrong = 0x2E21201D,
            glass = 0xF0F4F2EC.toInt(),
            glassEdge = 0xFFFFFFFF.toInt(),
            ink = ink,
            inkSecondary = 0xFF5E5A52.toInt(),
            inkSunken = 0xFF4D4942.toInt(),
            inkTertiary = 0xFF8C867B.toInt(),
            keyShadow = withAlpha(0.14f, ink),
            keyShadowSoft = withAlpha(0.08f, ink),
            keyOutline = withAlpha(0.20f, ink),
        )
    }

    fun relativeLuminance(argb: Int): Double {
        fun linear(channel: Int): Double {
            val s = (channel and 0xFF) / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = linear(argb ushr 16)
        val g = linear(argb ushr 8)
        val b = linear(argb)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(fg: Int, bg: Int): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val bright = maxOf(l1, l2)
        val dark = minOf(l1, l2)
        return (bright + 0.05) / (dark + 0.05)
    }

    fun blend(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val a = (((c1 ushr 24) and 0xFF) * (1f - t) + ((c2 ushr 24) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val r = (((c1 ushr 16) and 0xFF) * (1f - t) + ((c2 ushr 16) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val g = (((c1 ushr 8) and 0xFF) * (1f - t) + ((c2 ushr 8) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val b = ((c1 and 0xFF) * (1f - t) + (c2 and 0xFF) * t).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun withAlpha(alpha: Float, rgb: Int): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
        return (a shl 24) or (rgb and 0x00FFFFFF)
    }

    /** 调整强调色明度，确保在 [background] 上至少达到 4.5:1 可读对比度 */
    fun safeAccentText(
        accent: Int,
        background: Int,
        isDark: Boolean,
    ): Int {
        val opaqueAccent = accent or 0xFF000000.toInt()
        if (contrastRatio(opaqueAccent, background) >= 4.5) return opaqueAccent
        val target = if (isDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        var step = 0.08f
        while (step <= 1.0f) {
            val candidate = blend(opaqueAccent, target, step)
            if (contrastRatio(candidate, background) >= 4.5) return candidate
            step += 0.08f
        }
        return target
    }

    /** 为实心强调色底（如动作型回车）选择对比度最高的文字色 */
    fun safeOnAccent(accent: Int): Int {
        val white = 0xFFFFFFFF.toInt()
        val dark = 0xFF141518.toInt()
        return if (contrastRatio(white, accent) >= contrastRatio(dark, accent)) white else dark
    }
}
