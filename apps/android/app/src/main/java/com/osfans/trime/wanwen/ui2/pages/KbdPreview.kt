/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import com.osfans.trime.R
import com.osfans.trime.wanwen.ImePalette
import com.osfans.trime.wanwen.ImeThemeEngine
import com.osfans.trime.wanwen.ImeThemeMode
import com.osfans.trime.wanwen.ImeWallpaperLogic
import com.osfans.trime.wanwen.KeyCapStyle
import com.osfans.trime.wanwen.KeyLayout
import com.osfans.trime.wanwen.OneHandSetting
import com.osfans.trime.wanwen.ShuangpinHints
import com.osfans.trime.wanwen.WallpaperStorage
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.PinyinScheme
import com.osfans.trime.wanwen.ui2.WanwenTheme
import com.osfans.trime.wanwen.ui2.dp

/** 预览里的一枚键：文字或图标 + 宽度口径（纯数据，单测直接用） */
data class PreviewKey(
    val label: String = "",
    /** 矢量图标资源；0 = 画 [label] */
    val icon: Int = 0,
    /** 宽度：`units × 1.0 键` */
    val units: Float = 1f,
    /** 吃掉本行余量（字母键与回车）：一行里多个 FILL 平分，与真键盘同一套算法 */
    val fill: Boolean = true,
    /** 三个字母连缝宽（空格）：与 `c / v / b` 三键合计像素级等宽 */
    val threeLetters: Boolean = false,
    /** 显式角标（例如九键数字 0–9，优先于默认 26 键角标） */
    val corner: String = "",
)

/** 落好位置的一枚键（px；纯数据，不含 Android 图形类型） */
data class PreviewKeyBox(
    val key: PreviewKey,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

/**
 * 迷你键盘的键位表与摆放算法：与真键盘同一条网格，只是画在卡片宽度里。
 *
 * 口径照 [com.osfans.trime.wanwen.KeyLayout.place]：
 * - 1.0 键 = (行宽 − 左右留白×2 − 9×键距) / 10，四行共用这条竖向基准；
 * - 功能键定宽 1.4 键，不参与均摊；本行余量由 FILL 键（字母 / 回车）平分；
 * - 第 2 行九键居中，按设计不撑满；
 * - 空格 = 第 3 行三个字母连缝的合计宽度；
 * - 一行装不下时（键距很小 + 卡片很窄）整行等比缩进卡片，绝不越过左右留白画到卡外。
 */
object KbdPreviewLayout {
    /** 一行按 10 个 1.0 键划分 */
    const val COLUMNS = 10f

    /** 功能键宽度（上档 / 123 / 中英 / 回车）：1.4 键 */
    const val FUNCTION_UNITS = 1.4f

    /** 第 2 行九键居中（与真键盘一致，不撑满） */
    private const val CENTERED_ROW = 1

    /**
     * 四行键：QWERTY / ASDF / ZXCV / 底排七键。
     *
     * 图标用真键盘那两份矢量（`ic_ww_shift_key` / `ic_ww_backspace` / `ic_ww_enter`），
     * 不另画一套，也不拿字符硬凑——MiSans 里没有 ⇧ ⌫ ↵ 这些码位，写字符就是豆腐块。
     */
    val rows: List<List<PreviewKey>> =
        listOf(
            "QWERTYUIOP".map { PreviewKey(it.toString()) },
            "ASDFGHJKL".map { PreviewKey(it.toString()) },
            listOf(PreviewKey(icon = R.drawable.ic_ww_shift_key, units = FUNCTION_UNITS, fill = false)) +
                "ZXCVBNM".map { PreviewKey(it.toString()) } +
                PreviewKey(icon = R.drawable.ic_ww_backspace, units = FUNCTION_UNITS, fill = false),
            listOf(
                PreviewKey(label = "符", units = 1.2f, fill = false),
                PreviewKey(label = "123", units = 1.2f, fill = false),
                PreviewKey(label = "，", units = 0.9f, fill = false),
                PreviewKey(threeLetters = true, fill = false),
                PreviewKey(label = "。", units = 0.9f, fill = false),
                PreviewKey(label = "中英", units = 1.2f, fill = false),
                PreviewKey(icon = R.drawable.ic_ww_enter, units = FUNCTION_UNITS),
            ),
        )

    /**
     * 把四行键摆进画布：输入画布宽与各项 dp 换算后的 px，输出每枚键的矩形。
     *
     * 输入非法（宽度不够、键高为 0）时返回空列表——调用方画不出东西，但也不会画出界。
     */
    fun place(
        width: Float,
        side: Float,
        gapH: Float,
        gapV: Float,
        keyHeight: Float,
        top: Float,
    ): List<PreviewKeyBox> {
        val rowWidth = width - side * 2f
        if (rowWidth <= 0f || keyHeight <= 0f) return emptyList()
        val unit = (rowWidth - gapH * (COLUMNS - 1f)) / COLUMNS
        if (unit <= 0f) return emptyList()
        val threeLetters = threeLettersWidth(rowWidth, gapH, unit)
        val boxes = ArrayList<PreviewKeyBox>(rows.sumOf { it.size })
        rows.forEachIndexed { rowIndex, keys ->
            val gaps = gapH * (keys.size - 1)
            val base = keys.map { if (it.threeLetters) threeLetters else it.units * unit }
            val slack = (rowWidth - gaps - base.sum()).coerceAtLeast(0f)
            // 居中行不吸收余量：那点宽度由居中位置吃掉（同 KeyLayout）
            val fillCount = if (rowIndex == CENTERED_ROW) 0 else keys.count { it.fill }
            val widths =
                keys.mapIndexed { index, key ->
                    if (key.fill && fillCount > 0) base[index] + slack / fillCount else base[index]
                }
            val used = widths.sum() + gaps
            // 兜底：极端参数（键距压到 4、卡片又窄）下整行等比收进卡片——
            // 宁可整行窄一点，也不让最后一枚键画到卡片外面
            val scale = if (used > rowWidth) rowWidth / used else 1f
            val rowGap = gapH * scale
            var x = if (rowIndex == CENTERED_ROW) side + (rowWidth - used * scale) / 2f else side
            val y = top + rowIndex * (keyHeight + gapV)
            keys.forEachIndexed { index, key ->
                val keyWidth = widths[index] * scale
                boxes += PreviewKeyBox(key, x, y, keyWidth, keyHeight)
                x += keyWidth + rowGap
            }
        }
        return boxes
    }

    /** 三个相邻字母键**连缝**的合计宽度（空格键的口径，与 `KeyLayout.threeLetterWidth` 同式） */
    private fun threeLettersWidth(
        rowWidth: Float,
        gapH: Float,
        unit: Float,
    ): Float {
        val letterWidth = (rowWidth - gapH * 8f - FUNCTION_UNITS * 2f * unit) / 7f
        return letterWidth * 3f + gapH * 2f
    }
}

/** 预览画布的尺寸公式（纯函数，单测直接钉住） */
object KbdPreviewMetrics {
    /** 行数：QWERTY / ASDF / ZXCV / 底排 */
    const val ROWS = 4

    /** 画布上下内距 = S3（12dp） */
    const val PAD_V_DP = WanwenTheme.S3

    /**
     * 画布高度（dp）= 4 行键高 + 3 条垂直键距 + 底部区域 + 上下各 12。
     *
     * 纵向按真值 1:1：键高就是设置里那一格（44–56，默认 49），垂直键距用
     * [WanwenSpec.KEY_GAP_V_DP]（固定 11）——设置页那一格「键距」只改**水平**间隙
     * （见 `WanwenSettings.keyGapDp` 的注释），纵向跟着变会预览出一个不存在的键盘。
     */
    fun heightDp(
        keyHeightDp: Float,
        gapVDp: Float,
        bottomAreaDp: Float,
    ): Float = ROWS * keyHeightDp + (ROWS - 1) * gapVDp + bottomAreaDp + 2 * PAD_V_DP

    /** 预览舞台固定高度（dp）：容纳顶部候选条 + 四/五排键帽 + 底部手势区，拖动滑块外框绝不跳动 */
    const val FIXED_STAGE_HEIGHT_DP = 276f

    /** 输入页紧凑预览高度（dp）：候选条 30dp + 居中微缩键盘，去掉灰框与顶部大空白 */
    const val COMPACT_HEIGHT_DP = 196f
}

/**
 * 外观页的等比键盘舞台预览：
 * - **固定高度**（[KbdPreviewMetrics.FIXED_STAGE_HEIGHT_DP]）：拖动任何滑块时外框一像素不动，
 *   下方滑块永远稳定跟手；
 * - **横纵严格等比**：以标准手机宽度 390dp 为基准与舞台可用高共同取最小等比缩放系数，
 *   键盘宽高比、键帽长宽比、留白、键距、圆角与真机 1:1 一致，绝不拉扁失真；
 * - 极简克制构图：浅暖画布底 + 键盘槽分隔线 + 四排真实键帽（字母白帽 / 功能暖灰 / 回车薄荷绿）
 *   + 底部手势安全区淡色高亮与手势指示条。
 */
class KbdPreview(
    context: Context,
    private val compact: Boolean = false,
) : View(context) {
    private val settings = WanwenSettings(context)

    private val stageBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.diagramStage }
    private val stageStrokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WanwenTheme.lineStrong
        }
    private val kbdCanvasPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.keyboardCanvas }
    private val bottomZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.lineStrong }
    private val letterCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.keyCap }
    private val funcCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.functionCap }
    private val enterCapPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenTheme.accent
        }
    private val outlinePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
    private val capGradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val candPillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val candTextPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
        }
    private val lineArtPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1C101828 }
    private val shadowSoftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x10101828 }
    private val homeBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x38101828 }
    private val labelPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = WanwenTheme.typeface(context, WanwenTheme.label.weight)
        }
    private val textStrokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            textAlign = Paint.Align.CENTER
        }
    private val boldLabelPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
    private val cornerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = WanwenTheme.inkSecondary
            typeface = WanwenTheme.typeface(context, 400)
        }
    private val rect = RectF()
    private val srcRect = Rect()
    private val clipPath = android.graphics.Path()
    private val plateClipPath = android.graphics.Path()
    private val glyphCache = HashMap<Int, Drawable?>()

    /** 仅在预览内部解析局部调色板，不污染 App 壳主题 */
    private var activePalette: ImePalette = ImeThemeEngine.defaultLight()
    private var activeCapStyle: KeyCapStyle = KeyCapStyle.STANDARD
    private var activeFontScale: Float = 1f
    private var activeCandidateFontScale: Float = 1f
    private var activeCornerHints: Boolean = true
    private var activeShuangpinHints: Map<Char, String> = emptyMap()
    private var activeKeyTypeface: Typeface = WanwenTheme.typeface(context, WanwenTheme.label.weight)
    private var wpActive: Boolean = false
    private var wpBitmap: Bitmap? = null
    private var wpOverlayColor: Int = 0
    private var wpCropAlign: Int = 0
    private var wpKeyAlpha: Int = 100
    private var wpTextStrokeColor: Int = 0

    private fun resolvePreviewState() {
        val systemNight =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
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
        val basePalette =
            ImeThemeEngine.resolve(
                mode = settings.themeMode,
                surfaceStyle = settings.surfaceStyle,
                accentPreset = settings.accentPreset,
                customAccentArgb = settings.customAccentArgb,
                systemNight = systemNight,
                dynamicAccentArgb = dynamicAccent,
                darkStyle = settings.darkStyle,
            )
        val hasWp = settings.wallpaperEnabled && WallpaperStorage.exists(context)
        val loadedWp = if (hasWp) WallpaperStorage.loadBitmap(context, settings.wallpaperBlurDp) else null
        wpActive = hasWp && loadedWp != null
        wpBitmap = if (wpActive) loadedWp else null
        val p =
            if (wpActive) {
                val keyAlpha = settings.wallpaperKeyAlpha.coerceIn(ImeWallpaperLogic.KEY_ALPHA_MIN, ImeWallpaperLogic.KEY_ALPHA_MAX)
                val effLuma = ImeWallpaperLogic.computeEffectiveLuminance(settings.wallpaperLuma, settings.wallpaperDimPercent)
                val useLightInk = ImeWallpaperLogic.shouldUseLightInk(effLuma)
                val needsStroke = ImeWallpaperLogic.needsTextStroke(effLuma, keyAlpha)
                wpOverlayColor = ImeWallpaperLogic.overlayColor(settings.wallpaperDimPercent)
                wpCropAlign = settings.wallpaperCropAlign
                wpKeyAlpha = keyAlpha
                wpTextStrokeColor =
                    if (needsStroke) {
                        if (useLightInk) 0xB8000000.toInt() else 0xB8FFFFFF.toInt()
                    } else {
                        0
                    }
                if (keyAlpha < ImeWallpaperLogic.TRANSPARENT_INK_ALPHA_THRESHOLD) {
                    if (useLightInk) {
                        basePalette.copy(
                            ink = 0xFFFFFFFF.toInt(),
                            inkSecondary = 0xFFE6EAF0.toInt(),
                            inkTertiary = 0xFFC8CFD9.toInt(),
                            accentText = ImeThemeEngine.safeAccentText(basePalette.accent, 0xFF1A1C22.toInt(), true),
                        )
                    } else {
                        basePalette.copy(
                            ink = 0xFF141518.toInt(),
                            inkSecondary = 0xFF2D3138.toInt(),
                            inkTertiary = 0xFF4C525C.toInt(),
                            accentText = ImeThemeEngine.safeAccentText(basePalette.accent, 0xFFF2F4F8.toInt(), false),
                        )
                    }
                } else {
                    basePalette
                }
            } else {
                wpOverlayColor = 0
                wpKeyAlpha = 100
                wpTextStrokeColor = 0
                basePalette
            }
        activePalette = p
        activeCapStyle = settings.keyCapStyle
        activeFontScale = settings.keyFontScale
        activeCandidateFontScale = settings.candidateFontScale
        activeCornerHints = settings.showKeyCornerHints
        activeShuangpinHints =
            if (settings.shuangpinKeyHints) {
                val scheme = runCatching { ConfigEngine.current(context).pinyinScheme }.getOrDefault(PinyinScheme.FULL)
                ShuangpinHints.hintsFor(scheme)
            } else {
                emptyMap()
            }
        activeKeyTypeface = WanwenTheme.typeface(context, settings.keyFontWeight.weight)
        stageBgPaint.color = p.canvas
        stageStrokePaint.color = p.lineStrong
        kbdCanvasPaint.color = p.keyboardCanvas
        bottomZonePaint.color = ImeThemeEngine.withAlpha(if (p.isDark) 0.14f else 0.06f, p.ink)
        letterCapPaint.color = p.keyCap
        funcCapPaint.color = p.functionCap
        enterCapPaint.color = p.accent
        outlinePaint.color = p.keyOutline
        shadowPaint.color = p.keyShadow
        shadowSoftPaint.color = p.keyShadowSoft
        candPillPaint.color = p.accentSoft
        homeBarPaint.color = ImeThemeEngine.withAlpha(0.28f, p.ink)
        labelPaint.typeface = activeKeyTypeface
        cornerPaint.color = p.inkTertiary
    }

    /** 只重绘不改测量高度：拖拽滑块期间下方控件一像素不动 */
    fun refresh() {
        invalidate()
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height =
            if (compact && width > 0) {
                val pad = dp(12f).toFloat()
                val innerW = (width - pad * 2f).coerceAtLeast(1f)
                val scale = innerW / REF_PHONE_WIDTH_DP
                val curKeyHDp = settings.keyboardHeightDp.toFloat()
                val rowsH = (KbdPreviewMetrics.ROWS * curKeyHDp + (KbdPreviewMetrics.ROWS - 1) * WanwenSpec.KEY_GAP_V_DP) * scale
                (rowsH + pad * 2f).toInt().coerceIn(dp(148), dp(224))
            } else {
                dp(if (compact) KbdPreviewMetrics.COMPACT_HEIGHT_DP else KbdPreviewMetrics.FIXED_STAGE_HEIGHT_DP)
            }
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        resolvePreviewState()
        if (compact) {
            drawCompact(canvas, w, h)
            return
        }

        val stageRadius = dp(18f).toFloat()
        rect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(rect, stageRadius, stageRadius, android.graphics.Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        // 1. 柔和浅冷灰舞台底色
        canvas.drawRect(0f, 0f, w, h, stageBgPaint)

        // 2. 横纵严格等比：按当前设备真实屏宽 dp 与当前设置键盘总高自适应铺满舞台（不再被 70dp 上限缩成小邮票）
        val dm = resources.displayMetrics
        val deviceWidthDp =
            if (dm.density > 0f) (dm.widthPixels / dm.density).coerceIn(340f, 440f) else REF_PHONE_WIDTH_DP
        val candBarDp = 46f
        val curKeyHDp = settings.keyboardHeightDp.toFloat()
        val curBottomDp = settings.bottomAreaDp.toFloat()
        val curSideDp = settings.sidePaddingDp
        val curGapHDp = settings.keyGapDp
        val curRadiusDp = settings.keyRadiusDp
        val curKbdDp = candBarDp + KbdPreviewMetrics.heightDp(curKeyHDp, WanwenSpec.KEY_GAP_V_DP, curBottomDp)

        val scale = minOf((w - dp(12f)) / deviceWidthDp, (h * 0.94f) / curKbdDp.coerceAtLeast(240f))
        val phoneW = deviceWidthDp * scale
        val phoneLeft = (w - phoneW) / 2f
        val kbdHeightPx = curKbdDp * scale
        val kbdTop = (h - kbdHeightPx).coerceAtLeast(dp(10f).toFloat())

        // 3. 居中拟真键盘外壳（顶部 16dp 等比圆角，与真键盘外壳一致）
        val kbdRight = phoneLeft + phoneW
        val plateR = (16f * scale).coerceAtLeast(dp(10f).toFloat())
        rect.set(phoneLeft, kbdTop, kbdRight, h + plateR)
        canvas.drawRoundRect(rect, plateR, plateR, kbdCanvasPaint)
        val bmp = wpBitmap
        if (wpActive && bmp != null && !bmp.isRecycled) {
            plateClipPath.reset()
            plateClipPath.addRoundRect(rect, plateR, plateR, android.graphics.Path.Direction.CW)
            canvas.save()
            canvas.clipPath(plateClipPath)
            rect.set(phoneLeft, kbdTop, kbdRight, h)
            WallpaperStorage.drawCenterCrop(canvas, bmp, rect, srcRect, wpCropAlign)
            if (wpOverlayColor != 0) {
                canvas.drawColor(wpOverlayColor)
            }
            canvas.restore()
        }

        // 4. 顶部真实候选条（拼音行 + 高亮首候选胶囊 + 次候选 + 展开箭头），实时响应 candidateFontScale
        val candBarPx = candBarDp * scale
        drawCandidateStrip(
            canvas = canvas,
            left = phoneLeft,
            top = kbdTop,
            width = phoneW,
            height = candBarPx,
            scale = scale,
        )

        // 5. 底部手势安全区：克制淡灰分隔带 + 手势指示条
        val bottomPx = curBottomDp * scale
        if (bottomPx >= dp(2f)) {
            val bzTop = h - bottomPx
            if (!wpActive) {
                canvas.drawRect(phoneLeft, bzTop, kbdRight, h, bottomZonePaint)
            }
            val barW = phoneW * 0.30f
            val barH = dp(2.5f).toFloat()
            val barY = h - (bottomPx * 0.45f).coerceIn(dp(4f).toFloat(), dp(10f).toFloat())
            rect.set((w - barW) / 2f, barY, (w + barW) / 2f, barY + barH)
            canvas.drawRoundRect(rect, barH / 2f, barH / 2f, homeBarPaint)
        }

        // 6. 实时键帽（支持 26 键 / 9 键 / 独立数字行 / 单手模式）
        val keysAreaTop = kbdTop + candBarPx
        val padTopPx = (KbdPreviewMetrics.PAD_V_DP * 0.45f) * scale
        val keyHeightPx = curKeyHDp * scale
        val gapVPx = WanwenSpec.KEY_GAP_V_DP * scale
        val gapHPx = curGapHDp * scale
        val sidePx = curSideDp * scale
        val radiusPx = curRadiusDp * scale
        val strokePx = dp(0.85f).coerceAtLeast(1).toFloat()
        drawActiveKeyboard(
            canvas = canvas,
            phoneLeft = phoneLeft,
            phoneW = phoneW,
            top = keysAreaTop + padTopPx,
            totalH = (h - bottomPx - keysAreaTop - padTopPx * 1.4f).coerceAtLeast(1f),
            sidePx = sidePx,
            gapHPx = gapHPx,
            gapVPx = gapVPx,
            keyHeightPx = keyHeightPx,
            radiusPx = radiusPx,
            strokePx = strokePx,
        )

        canvas.restore()

        // 7. 极淡外框收边
        stageStrokePaint.strokeWidth = dp(1f).coerceAtLeast(1).toFloat()
        rect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        canvas.drawRoundRect(rect, stageRadius, stageRadius, stageStrokePaint)
    }

    /** 拟真候选条：顶部拼音行 + 选中胶囊 + 次候选 + 右侧展开箭头 */
    private fun drawCandidateStrip(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        scale: Float,
    ) {
        val padH = 12f * scale
        val pinyinLineH = height * 0.34f
        candTextPaint.typeface = Typeface.DEFAULT
        candTextPaint.color = activePalette.inkSecondary
        candTextPaint.textSize = (11f * scale).coerceIn(WanwenTheme.sp(context, 7f), WanwenTheme.sp(context, 12f))
        val pm = candTextPaint.fontMetrics
        val pyBase = top + pinyinLineH * 0.58f - (pm.ascent + pm.descent) / 2f
        canvas.drawText("wan wen", left + padH, pyBase, candTextPaint)

        val rowTop = top + pinyinLineH
        val rowCenterY = rowTop + (height - pinyinLineH) * 0.5f
        val candSize =
            (17.5f * activeCandidateFontScale * scale)
                .coerceIn(WanwenTheme.sp(context, 8.5f), (height - pinyinLineH) * 0.72f)
        val cands = listOf("万文", "万能", "完美", "婉婉")
        var x = left + padH
        val rightLimit = left + width - padH - 22f * scale
        val pillH = ((height - pinyinLineH) * 0.80f).coerceAtLeast(candSize + 4f * scale)
        val pillPadH = 8f * scale
        val gap = 10f * scale

        cands.forEachIndexed { idx, word ->
            val isFirst = idx == 0
            candTextPaint.textSize = candSize
            candTextPaint.typeface = if (isFirst) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            candTextPaint.color = if (isFirst) activePalette.accentText else activePalette.ink
            val tw = candTextPaint.measureText(word)
            val slotW = if (isFirst) tw + pillPadH * 2f else tw
            if (x + slotW > rightLimit) return@forEachIndexed
            val fm = candTextPaint.fontMetrics
            val baseline = rowCenterY - (fm.ascent + fm.descent) / 2f
            if (isFirst) {
                rect.set(x, rowCenterY - pillH / 2f, x + slotW, rowCenterY + pillH / 2f)
                canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, candPillPaint)
                canvas.drawText(word, x + pillPadH, baseline, candTextPaint)
            } else {
                canvas.drawText(word, x, baseline, candTextPaint)
            }
            x += slotW + gap
        }

        // 右侧展开箭头 ⌄
        val cx = left + width - padH - 8f * scale
        val armW = 4.2f * scale
        val armH = 2.4f * scale
        lineArtPaint.color = activePalette.inkSecondary
        lineArtPaint.strokeWidth = (1.5f * scale).coerceAtLeast(1f)
        canvas.drawLine(cx - armW, rowCenterY - armH / 2f, cx, rowCenterY + armH / 2f, lineArtPaint)
        canvas.drawLine(cx, rowCenterY + armH / 2f, cx + armW, rowCenterY - armH / 2f, lineArtPaint)
    }

    /** 输入页实时预览：单层 22dp 圆角无套娃卡片，四边严格等距 + 同心圆角 */
    private fun drawCompact(
        canvas: Canvas,
        w: Float,
        h: Float,
    ) {
        val plateRadius = dp(WanwenTheme.R_CARD).toFloat()
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, plateRadius, plateRadius, kbdCanvasPaint)
        val bmp = wpBitmap
        if (wpActive && bmp != null && !bmp.isRecycled) {
            plateClipPath.reset()
            plateClipPath.addRoundRect(rect, plateRadius, plateRadius, android.graphics.Path.Direction.CW)
            canvas.save()
            canvas.clipPath(plateClipPath)
            WallpaperStorage.drawCenterCrop(canvas, bmp, rect, srcRect, wpCropAlign)
            if (wpOverlayColor != 0) {
                canvas.drawColor(wpOverlayColor)
            }
            canvas.restore()
        }

        val pad = dp(12f).toFloat()
        val innerW = (w - pad * 2f).coerceAtLeast(1f)
        val availH = (h - pad * 2f).coerceAtLeast(1f)
        val dm = resources.displayMetrics
        val deviceWidthDp =
            if (dm.density > 0f) (dm.widthPixels / dm.density).coerceIn(340f, 440f) else REF_PHONE_WIDTH_DP
        val scale = innerW / deviceWidthDp
        val curKeyHDp = settings.keyboardHeightDp.toFloat()
        val rawKeyH = curKeyHDp * scale
        val rawGapV = WanwenSpec.KEY_GAP_V_DP * scale
        val rawRowsH = KbdPreviewMetrics.ROWS * rawKeyH + (KbdPreviewMetrics.ROWS - 1) * rawGapV
        val fitScale = if (rawRowsH > availH && rawRowsH > 0f) availH / rawRowsH else 1f
        val keyHeightPx = rawKeyH * fitScale
        val gapVPx = rawGapV * fitScale
        val rowsH = KbdPreviewMetrics.ROWS * keyHeightPx + (KbdPreviewMetrics.ROWS - 1) * gapVPx
        val top = pad + (availH - rowsH) / 2f
        val gapHPx = settings.keyGapDp * scale
        val radiusPx = (settings.keyRadiusDp * scale).coerceAtLeast(dp(7f).toFloat())
        val strokePx = dp(0.75f).coerceAtLeast(1).toFloat()

        drawActiveKeyboard(
            canvas = canvas,
            phoneLeft = pad,
            phoneW = innerW,
            top = top,
            totalH = rowsH.coerceAtLeast(1f),
            sidePx = 0f,
            gapHPx = gapHPx,
            gapVPx = gapVPx,
            keyHeightPx = keyHeightPx,
            radiusPx = radiusPx,
            strokePx = strokePx,
        )

        stageStrokePaint.strokeWidth = dp(1f).coerceAtLeast(1).toFloat()
        rect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        canvas.drawRoundRect(rect, plateRadius, plateRadius, stageStrokePaint)
    }

    /** 按当前设置实时绘制 26 键 / 9 键 / 独立数字行 / 单手模式 */
    private fun drawActiveKeyboard(
        canvas: Canvas,
        phoneLeft: Float,
        phoneW: Float,
        top: Float,
        totalH: Float,
        sidePx: Float,
        gapHPx: Float,
        gapVPx: Float,
        keyHeightPx: Float,
        radiusPx: Float,
        strokePx: Float,
    ) {
        val oneHand = settings.oneHand
        val refLayoutWidthDp = if (oneHand == OneHandSetting.OFF) REF_PHONE_WIDTH_DP else REF_PHONE_WIDTH_DP * 0.84f
        val safeDp =
            KeyLayout.clampGeometryForMinKeyWidth(
                layoutWidthDp = refLayoutWidthDp,
                sideDp = settings.sidePaddingDp,
                gapHDp = settings.keyGapDp,
            )
        val scalePerRefDp = if (phoneW > 0f) phoneW / REF_PHONE_WIDTH_DP else 1f
        val effSidePx = if (sidePx > 0f) safeDp.sideDp * scalePerRefDp else 0f
        val effGapHPx = safeDp.gapHDp * scalePerRefDp
        val kbdW = if (oneHand == OneHandSetting.OFF) phoneW else phoneW * 0.84f
        val kbdOffsetX =
            when (oneHand) {
                OneHandSetting.RIGHT -> phoneW - kbdW
                else -> 0f
            }
        canvas.save()
        canvas.translate(phoneLeft, 0f)
        if (oneHand != OneHandSetting.OFF) {
            val barW = (phoneW - kbdW - dp(6f)).coerceAtLeast(dp(8f).toFloat())
            val barX = if (oneHand == OneHandSetting.LEFT) kbdW + dp(3f) else dp(3f).toFloat()
            val barH = (totalH * 0.62f).coerceAtLeast(dp(24f).toFloat())
            val barTop = top + (totalH - barH) / 2f
            rect.set(barX, barTop, barX + barW, barTop + barH)
            canvas.drawRoundRect(rect, dp(6f).toFloat(), dp(6f).toFloat(), funcCapPaint)
            val arrow = if (oneHand == OneHandSetting.LEFT) "›" else "‹"
            drawLabel(canvas, arrow, rect.centerX(), rect.centerY(), barW - dp(2f), activePalette.inkSecondary, 0.45f, barW)
        }

        canvas.save()
        canvas.translate(kbdOffsetX, 0f)
        if (settings.nineKey) {
            drawNineKey(canvas, kbdW, top, totalH, effSidePx, effGapHPx, gapVPx, radiusPx, strokePx)
        } else {
            val showNumRow = settings.numberRow
            var yStart = top
            var effKeyH = keyHeightPx
            var effGapV = gapVPx
            if (showNumRow) {
                val numH = keyHeightPx * 0.72f
                val needed = numH + gapVPx + 4f * keyHeightPx + 3f * gapVPx
                val shrink = if (needed > totalH && needed > 0f) totalH / needed else 1f
                val nh = numH * shrink
                effKeyH = keyHeightPx * shrink
                effGapV = gapVPx * shrink
                val rowW = kbdW - effSidePx * 2f
                val cellW = (rowW - effGapHPx * 9f) / 10f
                if (cellW > 0f && nh > 0f) {
                    "1234567890".forEachIndexed { idx, ch ->
                        val x = effSidePx + idx * (cellW + effGapHPx)
                        val box = PreviewKeyBox(PreviewKey(label = ch.toString()), x, yStart, cellW, nh)
                        drawKey(canvas, -1, box, radiusPx * 0.85f, strokePx, showCornerDigit = false)
                    }
                }
                yStart += nh + effGapV
            }
            val boxes =
                KbdPreviewLayout.place(
                    width = kbdW,
                    side = effSidePx,
                    gapH = effGapHPx,
                    gapV = effGapV,
                    keyHeight = effKeyH,
                    top = yStart,
                )
            boxes.forEachIndexed { idx, box ->
                drawKey(canvas, idx, box, radiusPx, strokePx, showCornerDigit = !showNumRow)
            }
        }
        canvas.restore()
        canvas.restore()
    }

    /** 实时 9 键（T9）拟真预览：严格对齐 KeyLayout.placeT9() 5 列比例 0.17 / 0.215×3 / 0.185 */
    private fun drawNineKey(
        canvas: Canvas,
        width: Float,
        top: Float,
        totalH: Float,
        sidePx: Float,
        gapHPx: Float,
        gapVPx: Float,
        radiusPx: Float,
        strokePx: Float,
    ) {
        val innerW = (width - sidePx * 2f).coerceAtLeast(1f)
        val rowH = ((totalH - gapVPx * 3f) / 4f).coerceAtLeast(1f)
        val weights = floatArrayOf(0.17f, 0.215f, 0.215f, 0.215f, 0.185f)
        val usable = (innerW - gapHPx * 4f).coerceAtLeast(1f)
        val colW = FloatArray(5) { weights[it] * usable }
        val colX = FloatArray(5)
        var cx = sidePx
        for (i in 0 until 5) {
            colX[i] = cx
            cx += colW[i] + gapHPx
        }

        // 左侧合并竖条标点槽（跨越前 3 行，严格占 col 0）
        val railH = rowH * 3f + gapVPx * 2f
        val railR = radiusPx.coerceAtMost(minOf(colW[0], railH) / 2f)
        rect.set(colX[0], top, colX[0] + colW[0], top + railH)
        if (activeCapStyle != KeyCapStyle.BORDERLESS) {
            if (wpActive) {
                capGradPaint.shader = null
                capGradPaint.color = ImeWallpaperLogic.applyKeyCapAlpha(activePalette.functionCap, wpKeyAlpha)
            } else {
                capGradPaint.shader = null
                capGradPaint.color = activePalette.functionCap
            }
            canvas.drawRoundRect(rect, railR, railR, capGradPaint)
            if (activeCapStyle == KeyCapStyle.EMBOSSED) {
                outlinePaint.strokeWidth = strokePx
                canvas.drawRoundRect(rect, railR, railR, outlinePaint)
            }
        }
        val puncts = listOf("，", "。", "？", "！")
        val slotH = railH / puncts.size
        puncts.forEachIndexed { idx, p ->
            drawLabel(
                canvas = canvas,
                text = p,
                cx = colX[0] + colW[0] / 2f,
                cy = top + slotH * (idx + 0.5f),
                maxWidth = colW[0] - dp(2f),
                color = activePalette.inkSecondary,
                scaleHint = 0.42f * activeFontScale,
                keyHeightPx = slotH,
            )
        }

        val t9Keys =
            listOf(
                "分词" to "1",
                "ABC" to "2",
                "DEF" to "3",
                "GHI" to "4",
                "JKL" to "5",
                "MNO" to "6",
                "PQRS" to "7",
                "TUV" to "8",
                "WXYZ" to "9",
            )
        for (r in 0..2) {
            val y = top + r * (rowH + gapVPx)
            for (c in 0..2) {
                val (label, digit) = t9Keys[r * 3 + c]
                drawKey(
                    canvas,
                    -1,
                    PreviewKeyBox(PreviewKey(label = label, corner = digit), colX[c + 1], y, colW[c + 1], rowH),
                    radiusPx,
                    strokePx,
                    false,
                )
            }
        }
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(icon = R.drawable.ic_ww_backspace, fill = false), colX[4], top, colW[4], rowH), radiusPx, strokePx, false)
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = "重输", fill = false), colX[4], top + rowH + gapVPx, colW[4], rowH), radiusPx, strokePx, false)
        val enterY = top + 2f * (rowH + gapVPx)
        val enterH = rowH * 2f + gapVPx
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(icon = R.drawable.ic_ww_enter), colX[4], enterY, colW[4], enterH), radiusPx, strokePx, false)

        val by = top + 3f * (rowH + gapVPx)
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = "符", fill = false), colX[0], by, colW[0], rowH), radiusPx, strokePx, false)
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = "123", fill = false), colX[1], by, colW[1], rowH), radiusPx, strokePx, false)
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(threeLetters = true, fill = false, corner = "0"), colX[2], by, colW[2], rowH), radiusPx, strokePx, false)
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = "中英", fill = false), colX[3], by, colW[3], rowH), radiusPx, strokePx, false)
    }

    private fun drawKey(
        canvas: Canvas,
        index: Int,
        box: PreviewKeyBox,
        radius: Float,
        stroke: Float,
        showCornerDigit: Boolean = true,
    ) {
        val r = radius.coerceAtMost(minOf(box.width, box.height) / 2f)
        val isEnter = box.key.icon == R.drawable.ic_ww_enter
        val isFunc = !isEnter && !box.key.threeLetters && (box.key.icon != 0 || box.key.label in FUNC_LABELS)

        if (activeCapStyle == KeyCapStyle.BORDERLESS) {
            if (isEnter) {
                rect.set(box.left, box.top, box.left + box.width, box.top + box.height)
                canvas.drawRoundRect(rect, r, r, enterCapPaint)
            }
        } else {
            val hideWpShadow = wpActive && wpKeyAlpha < ImeWallpaperLogic.HIDE_SHADOW_ALPHA_THRESHOLD
            if (!hideWpShadow) {
                // 双层柔和下沿阴影（对齐 KeyboardView 真实质感）
                rect.set(box.left, box.top + dp(1.6f), box.left + box.width, box.top + box.height + dp(1.6f))
                canvas.drawRoundRect(rect, r, r, shadowSoftPaint)
                rect.set(box.left, box.top + dp(0.7f), box.left + box.width, box.top + box.height + dp(0.7f))
                canvas.drawRoundRect(rect, r, r, shadowPaint)
            }

            rect.set(box.left, box.top, box.left + box.width, box.top + box.height)
            val baseColor =
                when {
                    isEnter -> activePalette.accent
                    isFunc -> activePalette.functionCap
                    else -> activePalette.keyCap
                }
            if (wpActive && !isEnter && wpKeyAlpha < 100) {
                if (wpKeyAlpha > 0) {
                    capGradPaint.shader = null
                    capGradPaint.color = ImeWallpaperLogic.applyKeyCapAlpha(baseColor, wpKeyAlpha)
                    canvas.drawRoundRect(rect, r, r, capGradPaint)
                }
            } else {
                val gloss = if (isEnter) 0.08f else 0.16f
                val capTop = ColorUtils.blendARGB(baseColor, activePalette.card, gloss)
                val capBottom = ColorUtils.blendARGB(baseColor, activePalette.keyboardCanvas, 0.09f)
                capGradPaint.shader =
                    LinearGradient(0f, rect.top, 0f, rect.bottom, capTop, capBottom, Shader.TileMode.CLAMP)
                canvas.drawRoundRect(rect, r, r, capGradPaint)
            }
            if (activeCapStyle == KeyCapStyle.EMBOSSED) {
                outlinePaint.strokeWidth = stroke
                val half = stroke / 2f
                rect.set(box.left + half, box.top + half, box.left + box.width - half, box.top + box.height - half)
                canvas.drawRoundRect(rect, (r - half).coerceAtLeast(0f), (r - half).coerceAtLeast(0f), outlinePaint)
            }
        }
        rect.set(box.left, box.top, box.left + box.width, box.top + box.height)

        val letterChar = box.key.label.singleOrNull()?.lowercaseChar()
        val spHint = if (letterChar in 'a'..'z') activeShuangpinHints[letterChar] else null
        val defaultCorner =
            when {
                index in 0..9 && showCornerDigit -> if (index == 9) "0" else (index + 1).toString()
                index in 10..18 -> ROW2_CORNERS.getOrNull(index - 10)
                index in 20..26 -> ROW3_CORNERS.getOrNull(index - 20)
                else -> null
            }
        val cornerText =
            when {
                box.key.corner.isNotEmpty() && box.height >= dp(18f) -> box.key.corner
                !spHint.isNullOrEmpty() && box.height >= dp(18f) -> spHint
                activeCornerHints && !defaultCorner.isNullOrEmpty() && box.height >= dp(18f) -> defaultCorner
                else -> null
            }
        if (cornerText != null) {
            cornerPaint.textSize = (box.height * 0.21f).coerceIn(WanwenTheme.sp(context, 4.8f), WanwenTheme.sp(context, 7.0f))
            canvas.drawText(cornerText, rect.centerX(), rect.top + cornerPaint.textSize + dp(0.8f), cornerPaint)
        }

        if (box.key.icon != 0) {
            drawGlyph(canvas, box.key.icon, rect.centerX(), rect.centerY(), minOf(box.width, box.height) * 0.42f, onAccent = isEnter)
        } else if (box.key.threeLetters) {
            // 空格键居中极简麦克风线条图标，与真键盘一致
            drawGlyphTint(
                canvas,
                R.drawable.ic_w_mic,
                rect.centerX(),
                rect.centerY(),
                minOf(box.width, box.height) * 0.44f,
                activePalette.inkTertiary,
            )
        } else if (box.key.label == "中英") {
            drawLangDiagonal(canvas, rect)
        } else {
            val ink = if (isFunc) activePalette.inkSecondary else activePalette.ink
            val cy = if (cornerText != null) rect.centerY() + box.height * 0.08f else rect.centerY()
            drawLabel(
                canvas,
                box.key.label,
                rect.centerX(),
                cy,
                box.width - dp(3f),
                ink,
                (if (isFunc) 0.30f else 0.38f) * activeFontScale,
                box.height,
            )
        }
    }

    /** 单态居中「简」，字号与字重严格对齐旁边功能键「符」「123」 */
    private fun drawLangDiagonal(
        canvas: Canvas,
        rect: RectF,
    ) {
        drawLabel(
            canvas,
            "简",
            rect.centerX(),
            rect.centerY(),
            rect.width() - dp(3f),
            activePalette.inkSecondary,
            0.30f * activeFontScale,
            rect.height(),
        )
    }

    private fun drawGlyph(
        canvas: Canvas,
        res: Int,
        cx: Float,
        cy: Float,
        size: Float,
        onAccent: Boolean,
    ) {
        val tint = if (onAccent) activePalette.onAccent else activePalette.ink
        drawGlyphTint(canvas, res, cx, cy, size, tint)
    }

    private fun drawGlyphTint(
        canvas: Canvas,
        res: Int,
        cx: Float,
        cy: Float,
        size: Float,
        tint: Int,
    ) {
        val glyph =
            glyphCache.getOrPut(res) {
                ContextCompat.getDrawable(context, res)?.mutate()
            } ?: return
        DrawableCompat.setTint(glyph, tint)
        val half = size / 2f
        glyph.setBounds((cx - half).toInt(), (cy - half).toInt(), (cx + half).toInt(), (cy + half).toInt())
        glyph.draw(canvas)
    }

    private fun drawLabel(
        canvas: Canvas,
        text: String,
        cx: Float,
        cy: Float,
        maxWidth: Float,
        color: Int,
        scaleHint: Float,
        keyHeightPx: Float,
    ) {
        var size = (keyHeightPx * scaleHint).coerceIn(WanwenTheme.sp(context, 6.0f), WanwenTheme.sp(context, 14f))
        val minSize = WanwenTheme.sp(context, 6f)
        labelPaint.color = color
        labelPaint.textSize = size
        while (size > minSize && labelPaint.measureText(text) > maxWidth) {
            size -= WanwenTheme.sp(context, 0.5f)
            labelPaint.textSize = size
        }
        val baseline = cy - (labelPaint.ascent() + labelPaint.descent()) / 2f
        if (wpActive && wpTextStrokeColor != 0 && color != activePalette.onAccent) {
            textStrokePaint.color = wpTextStrokeColor
            textStrokePaint.textSize = labelPaint.textSize
            textStrokePaint.typeface = labelPaint.typeface
            textStrokePaint.strokeWidth = dp(1.4f).coerceAtLeast(1).toFloat()
            canvas.drawText(text, cx, baseline, textStrokePaint)
        }
        canvas.drawText(text, cx, baseline, labelPaint)
    }

    companion object {
        private const val REF_PHONE_WIDTH_DP = 390f
        private val FUNC_LABELS = setOf("符", "123", "中英", "，", "。", "？", "重输")
        private val ROW2_CORNERS = listOf("-", "/", "：", "；", "（", "）", "~", "“", "’")
        private val ROW3_CORNERS = listOf("@", "#", "。", "？", "！", "…", "、")
    }
}
