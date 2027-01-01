/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.Typeface
import android.provider.Settings
import android.util.TypedValue
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.osfans.trime.R
import kotlin.math.roundToInt

/**
 * 一套字阶：字号 / 行高 / 字重。
 *
 * 字重只有 400 / 500 / 600 三档（方向文件 §4.1）；一屏最多出现三档字号（§4.2）。
 */
data class WanwenTextStyle(
    val sizeSp: Float,
    val lineHeightSp: Float,
    val weight: Int,
)

/**
 * 万文 UI2 的唯一 token 源。
 *
 * 与 `docs/design` 里冻结的 1A2B3A 一一对应：
 * - **1A**：黑 + 低饱和薄荷绿点状强调（`accent` 只做面，`accentText` 才做字）；
 * - **2B**：随包 MiSans（400 / 600 两份文件，500 由 400 合成）；
 * - **3A**：常规玻璃（白 68% / blur 24 / saturate 180%）。
 *
 * 规则：页面与组件只从这里取值；`ui2` 之外不得出现本文件的裸等价物。
 * 取值与 `out_file/Code/wanwen-ui-kit/tokens.css` 同源，改一处必须同时改另一处。
 */
object WanwenTheme {
    /** App UI2 动态色板（随系统深浅色与用户主题模式同步切换） */
    data class Ui2Palette(
        val isDark: Boolean,
        val canvas: Int,
        val keyboardCanvas: Int,
        val keyCap: Int,
        val keyCapPressed: Int,
        val functionCap: Int,
        val functionCapPressed: Int,
        val card: Int,
        val sunken: Int,
        val ink: Int,
        val inkSecondary: Int,
        val inkTitle: Int,
        val inkSunken: Int,
        val inkTertiary: Int,
        val onInk: Int,
        val line: Int,
        val lineStrong: Int,
        val accent: Int,
        val accentText: Int,
        val accentPressed: Int,
        val accentSoft: Int,
        val danger: Int,
        val dangerText: Int,
        val dangerSoft: Int,
        val track: Int,
        val glass: Int,
        val glassEdge: Int,
        val scrim: Int,
        val pressedInk: Int,
        val pressedDanger: Int,
        val pressedSecondary: Int,
        val shadowControl: Int,
        val shadowKnob: Int,
        val thumbRing: Int,
        val toastSurface: Int,
        val frosted: Int,
        val frostedStrong: Int,
        val glassFillTop: Int,
        val glassFillBottom: Int,
        val glassStrokeTop: Int,
        val glassStrokeBottom: Int,
        val glassFallback: Int,
        val dockSelected: Int,
        val dockInactiveInk: Int,
        val chartEmptyBar: Int,
        val chartMutedBar: Int,
        val diagramStage: Int,
        val diagramOutline: Int,
        val shadowAmbient: Int,
        val shadowSpot: Int,
    )

    private val LIGHT_PALETTE =
        Ui2Palette(
            isDark = false,
            canvas = 0xFFF5F6F8.toInt(),
            keyboardCanvas = 0xFFEAECEF.toInt(),
            keyCap = 0xFFFFFFFF.toInt(),
            keyCapPressed = 0xFFDCE0E6.toInt(),
            functionCap = 0xFFD5D9E0.toInt(),
            functionCapPressed = 0xFFC3C8D1.toInt(),
            card = 0xFFFFFFFF.toInt(),
            sunken = 0xFFEEF0F3.toInt(),
            ink = 0xFF141518.toInt(),
            inkSecondary = 0xFF6C7076.toInt(),
            inkTitle = 0xFF7A7E87.toInt(),
            inkSunken = 0xFF5F6369.toInt(),
            inkTertiary = 0xFF9A9EA4.toInt(),
            onInk = 0xFFFFFFFF.toInt(),
            line = 0xFFF0F2F5.toInt(),
            lineStrong = 0x1F141518,
            accent = 0xFF1FC472.toInt(),
            accentText = 0xFF0E7A44.toInt(),
            accentPressed = 0xFF17A85E.toInt(),
            accentSoft = 0xFFE6F8EE.toInt(),
            danger = 0xFFC4473A.toInt(),
            dangerText = 0xFFA3342A.toInt(),
            dangerSoft = 0xFFFBEDEB.toInt(),
            track = 0xFFE3E4E2.toInt(),
            glass = 0xF0FFFFFF.toInt(),
            glassEdge = 0xFFFFFFFF.toInt(),
            scrim = 0x47141518,
            pressedInk = 0xFF2A2B2F.toInt(),
            pressedDanger = 0xFFF6DEDB.toInt(),
            pressedSecondary = 0xFFE1E4EA.toInt(),
            shadowControl = 0x14101828,
            shadowKnob = 0x22101828,
            thumbRing = 0xFFD5DAE2.toInt(),
            toastSurface = 0xF2FFFFFF.toInt(),
            frosted = 0xF0FFFFFF.toInt(),
            frostedStrong = 0xF2FFFFFF.toInt(),
            glassFillTop = 0xEBFDFEFF.toInt(),
            glassFillBottom = 0xDCFFFFFF.toInt(),
            glassStrokeTop = 0xFFFFFFFF.toInt(),
            glassStrokeBottom = 0x1F101828.toInt(),
            glassFallback = 0xF2FFFFFF.toInt(),
            dockSelected = 0xFFECEEF2.toInt(),
            dockInactiveInk = 0xFF555963.toInt(),
            chartEmptyBar = 0xFFE6EAF0.toInt(),
            chartMutedBar = 0xFFE6E9EE.toInt(),
            diagramStage = 0xFFF2F4F7.toInt(),
            diagramOutline = 0xFFD0D5DD.toInt(),
            shadowAmbient = 0x1A101828.toInt(),
            shadowSpot = 0x1A101828.toInt(),
        )

    private val DARK_PALETTE =
        Ui2Palette(
            isDark = true,
            canvas = 0xFF111317.toInt(),
            keyboardCanvas = 0xFF17191F.toInt(),
            keyCap = 0xFF2B2E36.toInt(),
            keyCapPressed = 0xFF3A3F4B.toInt(),
            functionCap = 0xFF20232B.toInt(),
            functionCapPressed = 0xFF303440.toInt(),
            card = 0xFF1C1F26.toInt(),
            sunken = 0xFF262A33.toInt(),
            ink = 0xFFECEEF2.toInt(),
            inkSecondary = 0xFFA4ABB6.toInt(),
            inkTitle = 0xFF8E95A2.toInt(),
            inkSunken = 0xFFC0C5D0.toInt(),
            inkTertiary = 0xFF6F7682.toInt(),
            onInk = 0xFF141518.toInt(),
            line = 0xFF2C303A.toInt(),
            lineStrong = 0x33FFFFFF,
            accent = 0xFF1FC472.toInt(),
            accentText = 0xFF42DC8E.toInt(),
            accentPressed = 0xFF17A85E.toInt(),
            accentSoft = 0xFF1A3527.toInt(),
            danger = 0xFFFF7A6E.toInt(),
            dangerText = 0xFFFF8F85.toInt(),
            dangerSoft = 0xFF3A201E.toInt(),
            track = 0xFF343944.toInt(),
            glass = 0xE61C1F26.toInt(),
            glassEdge = 0x26FFFFFF,
            scrim = 0x80000000.toInt(),
            pressedInk = 0xFFD5D9E2.toInt(),
            pressedDanger = 0xFF4A2826.toInt(),
            pressedSecondary = 0xFF323744.toInt(),
            shadowControl = 0x38000000,
            shadowKnob = 0x48000000,
            thumbRing = 0xFF434A57.toInt(),
            toastSurface = 0xF222262F.toInt(),
            frosted = 0xE81E222A.toInt(),
            frostedStrong = 0xF022262F.toInt(),
            glassFillTop = 0xEB262A31.toInt(),
            glassFillBottom = 0xDC1A1D24.toInt(),
            glassStrokeTop = 0x33FFFFFF,
            glassStrokeBottom = 0x66000000,
            glassFallback = 0xF01E222A.toInt(),
            dockSelected = 0xFF2B303A.toInt(),
            dockInactiveInk = 0xFFA2A9B5.toInt(),
            chartEmptyBar = 0xFF2A2F3A.toInt(),
            chartMutedBar = 0xFF282D37.toInt(),
            diagramStage = 0xFF22262F.toInt(),
            diagramOutline = 0xFF3A404D.toInt(),
            shadowAmbient = 0x40000000.toInt(),
            shadowSpot = 0x4D000000.toInt(),
        )

    private val OLED_PALETTE =
        DARK_PALETTE.copy(
            canvas = 0xFF000000.toInt(),
            keyboardCanvas = 0xFF000000.toInt(),
            card = 0xFF0E1014.toInt(),
            sunken = 0xFF1A1D24.toInt(),
            line = 0xFF1F222A.toInt(),
            dockSelected = 0xFF22252E.toInt(),
            diagramStage = 0xFF14171D.toInt(),
            accentSoft = 0xFF122B1E.toInt(),
            dangerSoft = 0xFF2E1716.toInt(),
        )

    @Volatile
    private var palette: Ui2Palette = LIGHT_PALETTE

    val isDark: Boolean get() = palette.isDark

    /** 根据系统深色态与用户明暗模式 / 深色基底 / 强调色（含动态取色）更新 App 色板，返回是否发生可见变化 */
    fun apply(
        context: Context,
        systemNightOverride: Boolean? = null,
    ): Boolean {
        val systemNight =
            systemNightOverride ?: (
                (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
            )
        val settings = com.osfans.trime.wanwen.WanwenSettings(context)
        val targetDark = com.osfans.trime.wanwen.ImeThemeEngine.resolveDarkState(settings.themeMode, systemNight)
        val targetOled = com.osfans.trime.wanwen.ImeThemeEngine.resolveOledState(settings.themeMode, targetDark, settings.darkStyle)
        val useDynamicAccent = com.osfans.trime.wanwen.ImeThemeEngine.isDynamicAccent(settings.themeMode, settings.accentPreset)
        val dynamicAccent =
            if (useDynamicAccent && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                val resId =
                    if (targetDark) {
                        android.R.color.system_accent1_200
                    } else {
                        android.R.color.system_accent1_500
                    }
                runCatching { androidx.core.content.ContextCompat.getColor(context, resId) }.getOrNull()
            } else {
                null
            }
        val base =
            when {
                !targetDark -> LIGHT_PALETTE
                targetOled -> OLED_PALETTE
                else -> DARK_PALETTE
            }
        val useDefaultMint = settings.accentPreset == com.osfans.trime.wanwen.AccentPreset.MINT && !useDynamicAccent
        val next =
            if (useDefaultMint) {
                base
            } else {
                val accent =
                    when {
                        useDynamicAccent && dynamicAccent != null -> dynamicAccent or 0xFF000000.toInt()
                        settings.accentPreset == com.osfans.trime.wanwen.AccentPreset.CUSTOM ->
                            settings.customAccentArgb or 0xFF000000.toInt()
                        useDynamicAccent -> com.osfans.trime.wanwen.AccentPreset.MINT.argb
                        else -> settings.accentPreset.argb
                    }
                base.copy(
                    accent = accent,
                    accentText = com.osfans.trime.wanwen.ImeThemeEngine.safeAccentText(accent, base.card, targetDark),
                    accentPressed =
                        com.osfans.trime.wanwen.ImeThemeEngine.blend(
                            accent,
                            if (targetDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(),
                            0.14f,
                        ),
                    accentSoft =
                        com.osfans.trime.wanwen.ImeThemeEngine.blend(
                            base.card,
                            accent,
                            if (targetDark) 0.24f else 0.13f,
                        ),
                )
            }
        val changed = next != palette
        palette = next
        return changed
    }

    internal fun resetForTest() {
        palette = LIGHT_PALETTE
    }

    // ---- 颜色（ARGB，运行时从动态色板读取）----

    /** 画布 */
    val canvas: Int get() = palette.canvas

    /** 键盘画布 */
    val keyboardCanvas: Int get() = palette.keyboardCanvas

    /** 键盘键帽 */
    val keyCap: Int get() = palette.keyCap

    /** 键盘键帽按下态 */
    val keyCapPressed: Int get() = palette.keyCapPressed

    /** 功能键 */
    val functionCap: Int get() = palette.functionCap

    /** 功能键按下态 */
    val functionCapPressed: Int get() = palette.functionCapPressed

    /** 卡片 / 分组 / 正文底 */
    val card: Int get() = palette.card

    /** 凹面：输入框底、分段槽、按下态 */
    val sunken: Int get() = palette.sunken

    /** 主文字 / 主图标 / 主按钮底 */
    val ink: Int get() = palette.ink

    /** 副行、右值、未选中 */
    val inkSecondary: Int get() = palette.inkSecondary

    /** 二级文字 / 分组标题 */
    val inkTitle: Int get() = palette.inkTitle

    /** 凹面（sunken）上的文字 */
    val inkSunken: Int get() = palette.inkSunken

    /** 只做图标描边与占位图形，不得承载文字 */
    val inkTertiary: Int get() = palette.inkTertiary

    /** 墨底上的字 */
    val onInk: Int get() = palette.onInk

    /** 发丝分隔线 */
    val line: Int get() = palette.line

    /** 真边界（焦点环 / 分栏） */
    val lineStrong: Int get() = palette.lineStrong

    /** 强调色「面」 */
    val accent: Int get() = palette.accent

    /** 强调色「字」 */
    val accentText: Int get() = palette.accentText

    /** 强调色按下态 */
    val accentPressed: Int get() = palette.accentPressed

    /** 选中底、提示底 */
    val accentSoft: Int get() = palette.accentSoft

    /** 错误描边与图标 */
    val danger: Int get() = palette.danger

    /** 错误文字 */
    val dangerText: Int get() = palette.dangerText

    /** 错误底 */
    val dangerSoft: Int get() = palette.dangerSoft

    /** 开关关闭态轨道 */
    val track: Int get() = palette.track

    /** 玻璃主色 */
    val glass: Int get() = palette.glass

    /** 玻璃 1px 内高光 */
    val glassEdge: Int get() = palette.glassEdge

    /** 遮罩 */
    val scrim: Int get() = palette.scrim

    /** 主按钮按下态 */
    val pressedInk: Int get() = palette.pressedInk

    /** 破坏性按钮按下态 */
    val pressedDanger: Int get() = palette.pressedDanger

    /** 次按钮按下态 */
    val pressedSecondary: Int get() = palette.pressedSecondary

    /** 控件阴影 */
    val shadowControl: Int get() = palette.shadowControl

    /** 开关钮阴影 */
    val shadowKnob: Int get() = palette.shadowKnob

    /** 滑杆拇指描边 */
    val thumbRing: Int get() = palette.thumbRing

    /** 短提示底 */
    val toastSurface: Int get() = palette.toastSurface

    /** 透明 */
    val transparent = 0x00000000

    /** 磨砂底 */
    val frosted: Int get() = palette.frosted
    val frostedStrong: Int get() = palette.frostedStrong

    /** 真柔光玻璃 */
    val glassFillTop: Int get() = palette.glassFillTop
    val glassFillBottom: Int get() = palette.glassFillBottom
    val glassStrokeTop: Int get() = palette.glassStrokeTop
    val glassStrokeBottom: Int get() = palette.glassStrokeBottom
    val glassFallback: Int get() = palette.glassFallback

    /** 底栏选中内嵌胶囊 */
    val dockSelected: Int get() = palette.dockSelected
    val dockInactiveInk: Int get() = palette.dockInactiveInk

    /** 图表与示意图语义色 */
    val chartEmptyBar: Int get() = palette.chartEmptyBar
    val chartMutedBar: Int get() = palette.chartMutedBar
    val diagramStage: Int get() = palette.diagramStage
    val diagramOutline: Int get() = palette.diagramOutline

    /** HyperOS 风格纯色图标徽章色板（平涂纯色，对齐系统设置图标质感） */
    val jellyGreen = 0xFF1FC472.toInt()
    val jellyBlue = 0xFF2B7FFF.toInt()
    val jellyAmber = 0xFFFF9A2E.toInt()
    val jellyViolet = 0xFF7B66F8.toInt()
    val jellyCoral = 0xFFF45145.toInt()
    val jellySlate = 0xFF8B93A0.toInt()

    /** 卡片柔和阴影 */
    val shadowAmbient: Int get() = palette.shadowAmbient
    val shadowSpot: Int get() = palette.shadowSpot

    // ---- 玻璃配方（3A）----
    const val GLASS_BLUR_DP = 24f
    const val GLASS_SATURATE = 1.8f
    const val GLASS_ALPHA = 0.68f

    // ---- 字阶 ----
    val display = WanwenTextStyle(30f, 36f, 600)
    val WanwenNumbers = WanwenTextStyle(36f, 40f, 600)
    val title = WanwenTextStyle(22f, 28f, 600)
    val section = WanwenTextStyle(17f, 24f, 600)
    val rowTitle = WanwenTextStyle(15.5f, 22f, 500)
    val body = WanwenTextStyle(15f, 22f, 400)
    val label = WanwenTextStyle(13f, 18f, 500)
    val labelStrong = WanwenTextStyle(13f, 18f, 600)
    val caption = WanwenTextStyle(12f, 16f, 500)
    val micro = WanwenTextStyle(11f, 14f, 500)

    /**
     * 符号 / 表情格里的**单个字符**：20sp / 400。
     *
     * 符号面板不能加粗（主人：「符号不要加粗，容易不好分辨」）：笔画粗了以后
     * 「、」与「。」「｜」与「I」这类细笔画字符会粘在一起，只能靠字腔分辨。
     */
    val cell = WanwenTextStyle(20f, 26f, 400)

    // ---- 间距（七档，页面与组件都只取这些）----
    const val S1 = 4
    const val S2 = 8
    const val S3 = 12
    const val S4 = 16
    const val S5 = 20
    const val S6 = 24
    const val S8 = 32

    /** 页面左右安全线 */
    const val PAD_PAGE = S4

    /** 卡片内距 */
    const val PAD_CARD = S5

    /** 行左右内距 */
    const val PAD_ROW = 18

    /** 组间：一张卡 → 下一个分组标题 */
    const val GAP_GROUP = S6

    /** 段间 */
    const val GAP_SECTION = S8

    /** 块间（卡内两块内容之间） */
    const val GAP_BLOCK = S5

    /**
     * 卡片之间（页面顶层唯一合法的卡片间距）。
     *
     * 页面里 `column.addView(card, fullWidth(…))` 只允许 0 / [GAP_CARD] / [GAP_GROUP] / [GAP_TITLE]：
     * 用 `S1`–`S4` 当卡间距会做出「卡片挤在一起」的成品（这是 T-190 修掉的原状）。
     * 卡内元素（label → 控件、控件 → 下一行）继续用 `S1`–`S4`。
     */
    const val GAP_CARD = 14

    /** 分组标题 → 它下面那张卡：标题贴身，不留块间距 */
    const val GAP_TITLE = S2

    // ---- 圆角 ----
    const val R_CARD = 22f
    const val R_CONTROL = 16f
    const val R_KEY = 14f
    const val R_CHECK = 7f

    /** 胶囊：高度一半 */
    const val R_PILL = 999f

    // ---- 阴影（2 档）----
    const val ELEV_CARD = 1.5f
    const val ELEV_FLOAT = 8f

    // ---- 尺寸 ----
    const val H_ROW = 54
    const val H_ROW_MIN = 48
    const val H_HIT = 44
    const val H_CONTROL = 48
    const val H_SEG = 36
    const val H_BAR = 52
    const val H_SWITCH = 30
    const val W_SWITCH = 50
    const val D_KNOB = 26
    const val D_ICON_S = 16
    const val D_ICON_M = 20
    const val D_ICON_L = 24
    const val H_DOCK = 60
    const val H_TOPBAR = 56
    const val D_TOPBAR_BUTTON = 42
    const val D_BADGE = 32
    const val H_DOCK_SCRIM = 96
    const val ROOT_BOTTOM_MIN = 112

    // ---- 运动（毫秒；尊重系统动画缩放）----
    const val T_PRESS = 90L
    const val T_SWITCH = 180L
    const val T_FADE = 160L
    const val T_PAGE = 220L
    const val T_SHEET = 260L

    /** 系统「动画缩放」为 0 时全部归零：不做动画，也能用 */
    fun duration(
        context: Context,
        ms: Long,
    ): Long {
        val scale =
            runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }.getOrDefault(1f)
        return (ms * scale).roundToInt().toLong().coerceAtLeast(0L)
    }

    // ---- 单位换算 ----
    fun dp(
        context: Context,
        value: Float,
    ): Int = (value * context.resources.displayMetrics.density).roundToInt()

    fun dp(
        context: Context,
        value: Int,
    ): Int = dp(context, value.toFloat())

    fun dpF(
        context: Context,
        value: Float,
    ): Float = value * context.resources.displayMetrics.density

    fun sp(
        context: Context,
        value: Float,
    ): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics)

    // ---- 字体（2B：MiSans）----

    private var regular: Typeface? = null
    private var light: Typeface? = null
    private var semibold: Typeface? = null
    private var medium: Typeface? = null

    /**
     * 取字重对应的 MiSans。
     *
     * 只有 400（Regular）与 600（Semibold）两份文件；500 由 400 按系统字重合成，
     * 不再多带一份 8 MB 的字体（包体已经因为字体多了 19 MB）。
     */
    fun typeface(
        context: Context,
        weight: Int,
    ): Typeface {
        val app = context.applicationContext
        return when {
            weight >= 600 -> semibold ?: load(app, R.font.misans_semibold, 600).also { semibold = it }
            weight >= 500 ->
                medium ?: (
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        Typeface.create(typeface(app, 400), 500, false)
                    } else {
                        typeface(app, 400)
                    }
                ).also { medium = it }
            weight <= 350 ->
                light ?: (
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        runCatching { Typeface.create(Typeface.SANS_SERIF, 300, false) }
                            .getOrElse { Typeface.create("sans-serif-light", Typeface.NORMAL) }
                    } else {
                        Typeface.create("sans-serif-light", Typeface.NORMAL)
                    }
                ).also { light = it }
            else -> regular ?: load(app, R.font.misans_regular, 400).also { regular = it }
        }
    }

    private fun load(
        app: Context,
        res: Int,
        weight: Int,
    ): Typeface =
        runCatching { ResourcesCompat.getFont(app, res) }.getOrNull()
            ?: Typeface.create("sans-serif", if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)

    /** 把字阶落到一个 TextView 上：字号 / 行高 / 字重 / 颜色一次给全 */
    fun applyText(
        view: TextView,
        style: WanwenTextStyle,
        color: Int = ink,
    ) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.sizeSp)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            view.lineHeight = sp(view.context, style.lineHeightSp).toInt()
        } else {
            view.setLineSpacing(sp(view.context, (style.lineHeightSp - style.sizeSp) * 0.5f), 1f)
        }
        view.typeface = typeface(view.context, style.weight)
        view.setTextColor(color)
        view.includeFontPadding = false
    }
}
