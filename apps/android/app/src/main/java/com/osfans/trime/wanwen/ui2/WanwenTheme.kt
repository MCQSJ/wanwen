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
    // ---- 颜色（ARGB）----

    /** 画布：暖中性白，不用淡紫灰 */
    val canvas = 0xFFF5F6F8.toInt()

    /**
     * 键盘画布：比页面画布**暗一档**。
     *
     * 键帽是白 94%，页面画布也是暖白，叠在一起边界只差 1/255；键盘需要自己的底色，
     * 白键帽才立得起来。页面仍用 [canvas]，不把整套 App 压灰。
     */
    val keyboardCanvas = 0xFFEAECEF.toInt()

    /** 键盘键帽：100% 纯白，不再半透发灰 */
    val keyCap = 0xFFFFFFFF.toInt()

    /** 键盘键帽按下态：干净冷浅灰 */
    val keyCapPressed = 0xFFDCE0E6.toInt()

    /** 功能键：比画布深一档的冷灰 */
    val functionCap = 0xFFD5D9E0.toInt()

    /** 功能键按下态：再深一档 */
    val functionCapPressed = 0xFFC3C8D1.toInt()

    /** 卡片 / 分组 / 正文底：纯白，永远无描边 */
    val card = 0xFFFFFFFF.toInt()

    /** 凹面：输入框底、分段槽、按下态 */
    val sunken = 0xFFEEF0F3.toInt()

    /** 主文字 / 主图标 / 主按钮底 */
    val ink = 0xFF141518.toInt()

    /** 副行、右值、未选中（白底 4.98:1） */
    val inkSecondary = 0xFF6C7076.toInt()

    /** 二级文字 / 分组标题 */
    val inkTitle = 0xFF7A7E87.toInt()

    /** 凹面（sunken）上的文字：5.29:1；tertiary 在灰底只有 2.35:1，不可读 */
    val inkSunken = 0xFF5F6369.toInt()

    /** 只做图标描边与占位图形，**不得承载文字**（白底 2.69:1） */
    val inkTertiary = 0xFF9A9EA4.toInt()

    /** 黑底上的字 */
    val onInk = 0xFFFFFFFF.toInt()

    /** 发丝分隔线：白 6% 黑 */
    val line = 0xFFF0F2F5.toInt()

    /** 真边界（焦点环 / 分栏） */
    val lineStrong = 0x1F141518

    /** 强调色「面」：清透薄荷翠绿（统一开关、滑条、选中描边与首页绿卡） */
    val accent = 0xFF1FC472.toInt()

    /** 强调色「字」：白底 5.41:1 / 浅绿底 4.97:1 */
    val accentText = 0xFF0E7A44.toInt()

    /** 强调色按下态：比 accent 深一档（动作型回车按下用） */
    val accentPressed = 0xFF17A85E.toInt()

    /** 选中底、提示底 */
    val accentSoft = 0xFFE6F8EE.toInt()

    /** 错误描边与图标（白底 4.87:1） */
    val danger = 0xFFC4473A.toInt()

    /** 错误文字（浅红底 5.98:1） */
    val dangerText = 0xFFA3342A.toInt()

    /** 错误底 */
    val dangerSoft = 0xFFFBEDEB.toInt()

    /** 开关关闭态轨道 */
    val track = 0xFFE3E4E2.toInt()

    /** 玻璃主色：白 68% */
    val glass = 0xF0FFFFFF.toInt()

    /** 玻璃 1px 内高光：白 62% */
    val glassEdge = 0xFFFFFFFF.toInt()

    /** 遮罩 */
    val scrim = 0x47141518

    /** 主按钮按下态（比 ink 略亮一档，不改变几何） */
    val pressedInk = 0xFF2A2B2F.toInt()

    /** 破坏性按钮按下态 */
    val pressedDanger = 0xFFF6DEDB.toInt()

    /** 控件阴影 */
    val shadowControl = 0x14101828

    /** 开关钮阴影 */
    val shadowKnob = 0x22101828

    /** 滑杆拇指描边 */
    val thumbRing = 0xFFD5DAE2.toInt()

    /** 短提示底 */
    val toastSurface = 0xF2FFFFFF.toInt()

    /** 透明（按下态底、停靠态描边） */
    val transparent = 0x00000000

    /** 亮白微磨砂（悬浮圆钮 / 药丸底栏），弃用发灰假玻璃 */
    val frosted = 0xF0FFFFFF.toInt()
    val frostedStrong = 0xF2FFFFFF.toInt()

    /** alpha78 真柔光玻璃：顶亮底柔乳白渐变 + 1dp 顶白底灰高光描边 */
    val glassFillTop = 0xEBFDFEFF.toInt()
    val glassFillBottom = 0xDCFFFFFF.toInt()
    val glassStrokeTop = 0xFFFFFFFF.toInt()
    val glassStrokeBottom = 0x1F101828.toInt()
    val glassFallback = 0xF2FFFFFF.toInt()

    /** 底栏选中内嵌胶囊 */
    val dockSelected = 0xFFECEEF2.toInt()

    /** HyperOS 风格纯色图标徽章色板（平涂纯色，对齐系统设置图标质感） */
    val jellyGreen = 0xFF1FC472.toInt()
    val jellyBlue = 0xFF2B7FFF.toInt()
    val jellyAmber = 0xFFFF9A2E.toInt()
    val jellyViolet = 0xFF7B66F8.toInt()
    val jellyCoral = 0xFFF45145.toInt()
    val jellySlate = 0xFF8B93A0.toInt()

    /** 卡片柔和冷灰投影 */
    val shadowAmbient = 0x1A101828.toInt()
    val shadowSpot = 0x1A101828.toInt()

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
