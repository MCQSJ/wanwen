/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import com.osfans.trime.R
import com.osfans.trime.wanwen.OneHandSetting
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.WanwenSpec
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

    /** 预览舞台固定高度（dp）：拖「键盘高度 / 底部区域」滑块时舞台外框纹丝不动，滑块绝不再跳动 */
    const val FIXED_STAGE_HEIGHT_DP = 244f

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

    private val stageBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF3F5F9.toInt() }
    private val stageStrokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x10101828
        }
    private val kbdCanvasPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFECEFF4.toInt() }
    private val bottomZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x0E101828 }
    private val letterCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val funcCapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDADFE7.toInt() }
    private val enterCapPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenTheme.accent
            alpha = 224
        }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1C101828 }
    private val homeBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x38101828 }
    private val labelPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = WanwenTheme.typeface(context, WanwenTheme.label.weight)
        }
    private val cornerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = WanwenTheme.inkSecondary
            typeface = WanwenTheme.typeface(context, 400)
        }
    private val rect = RectF()
    private val clipPath = android.graphics.Path()
    private val glyphsInk = HashMap<Int, Drawable?>()
    private val glyphsOnAccent = HashMap<Int, Drawable?>()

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

        // 2. 横纵统一等比缩放：按参考手机宽 390dp 与最大键盘总高双约束取 min，保证键帽绝不拉扁
        val maxKbdDp =
            KbdPreviewMetrics.heightDp(
                keyHeightDp = WanwenSpec.KEYBOARD_HEIGHT_MAX_DP.toFloat(),
                gapVDp = WanwenSpec.KEY_GAP_V_DP,
                bottomAreaDp = WanwenSpec.BOTTOM_AREA_MAX_DP.toFloat(),
            )
        val curKeyHDp = settings.keyboardHeightDp.toFloat()
        val curBottomDp = settings.bottomAreaDp.toFloat()
        val curSideDp = settings.sidePaddingDp
        val curGapHDp = settings.keyGapDp
        val curRadiusDp = settings.keyRadiusDp
        val curKbdDp = KbdPreviewMetrics.heightDp(curKeyHDp, WanwenSpec.KEY_GAP_V_DP, curBottomDp)

        val scale = minOf((w - dp(12f)) / REF_PHONE_WIDTH_DP, (h * 0.86f) / maxKbdDp)
        val phoneW = REF_PHONE_WIDTH_DP * scale
        val phoneLeft = (w - phoneW) / 2f
        val kbdHeightPx = curKbdDp * scale
        val kbdTop = (h - kbdHeightPx).coerceAtLeast(dp(14f).toFloat())

        // 3. 居中拟真键盘底板（顶部柔和圆角，去掉生硬竖线）
        val kbdRight = phoneLeft + phoneW
        val plateR = dp(12f).toFloat()
        rect.set(phoneLeft, kbdTop, kbdRight, h + plateR)
        canvas.drawRoundRect(rect, plateR, plateR, kbdCanvasPaint)

        // 4. 底部手势安全区：克制淡灰分隔带 + 手势指示条（取代刺眼绿色块）
        val bottomPx = curBottomDp * scale
        if (bottomPx >= dp(2f)) {
            val bzTop = h - bottomPx
            canvas.drawRect(phoneLeft, bzTop, kbdRight, h, bottomZonePaint)
            val barW = phoneW * 0.30f
            val barH = dp(2.5f).toFloat()
            val barY = h - (bottomPx * 0.45f).coerceIn(dp(4f).toFloat(), dp(10f).toFloat())
            rect.set((w - barW) / 2f, barY, (w + barW) / 2f, barY + barH)
            canvas.drawRoundRect(rect, barH / 2f, barH / 2f, homeBarPaint)
        }

        // 5. 实时键帽（支持 26 键 / 9 键 / 独立数字行 / 单手模式）
        val padTopPx = (KbdPreviewMetrics.PAD_V_DP * 0.72f) * scale
        val keyHeightPx = curKeyHDp * scale
        val gapVPx = WanwenSpec.KEY_GAP_V_DP * scale
        val gapHPx = curGapHDp * scale
        val sidePx = curSideDp * scale
        val radiusPx = curRadiusDp * scale
        val strokePx = dp(0.75f).coerceAtLeast(1).toFloat()
        drawActiveKeyboard(
            canvas = canvas,
            phoneLeft = phoneLeft,
            phoneW = phoneW,
            top = kbdTop + padTopPx,
            totalH = (h - bottomPx - kbdTop - padTopPx * 1.35f).coerceAtLeast(1f),
            sidePx = sidePx,
            gapHPx = gapHPx,
            gapVPx = gapVPx,
            keyHeightPx = keyHeightPx,
            radiusPx = radiusPx,
            strokePx = strokePx,
        )

        canvas.restore()

        // 6. 极淡外框收边
        stageStrokePaint.strokeWidth = dp(1f).coerceAtLeast(1).toFloat()
        rect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f)
        canvas.drawRoundRect(rect, stageRadius, stageRadius, stageStrokePaint)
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

        val pad = dp(12f).toFloat()
        val innerW = (w - pad * 2f).coerceAtLeast(1f)
        val availH = (h - pad * 2f).coerceAtLeast(1f)
        val scale = innerW / REF_PHONE_WIDTH_DP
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
            drawLabel(canvas, arrow, rect.centerX(), rect.centerY(), barW - dp(2f), WanwenTheme.inkSecondary, 0.45f, barW)
        }

        canvas.save()
        canvas.translate(kbdOffsetX, 0f)
        if (settings.nineKey) {
            drawNineKey(canvas, kbdW, top, totalH, sidePx, gapHPx, gapVPx, radiusPx, strokePx)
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
                val rowW = kbdW - sidePx * 2f
                val cellW = (rowW - gapHPx * 9f) / 10f
                if (cellW > 0f && nh > 0f) {
                    "1234567890".forEachIndexed { idx, ch ->
                        val x = sidePx + idx * (cellW + gapHPx)
                        val box = PreviewKeyBox(PreviewKey(label = ch.toString()), x, yStart, cellW, nh)
                        drawKey(canvas, -1, box, radiusPx * 0.85f, strokePx, showCornerDigit = false)
                    }
                }
                yStart += nh + effGapV
            }
            val boxes =
                KbdPreviewLayout.place(
                    width = kbdW,
                    side = sidePx,
                    gapH = gapHPx,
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

    /** 实时 9 键（T9）微缩预览：左标点列 + 3×3 拼音主网格 + 右删/回车 + 底排 */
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
        val sideColW = innerW * 0.16f
        val rightColW = innerW * 0.18f
        val midW = (innerW - sideColW - rightColW - gapHPx * 4f) / 3f
        val t9Labels = listOf("@", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ")
        val puncts = listOf("，", "。", "？")
        for (r in 0..2) {
            val y = top + r * (rowH + gapVPx)
            drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = puncts[r], fill = false), sidePx, y, sideColW, rowH), radiusPx, strokePx, false)
            for (c in 0..2) {
                val x = sidePx + sideColW + gapHPx + c * (midW + gapHPx)
                drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = t9Labels[r * 3 + c]), x, y, midW, rowH), radiusPx, strokePx, false)
            }
        }
        val rx = sidePx + sideColW + gapHPx + 3f * (midW + gapHPx)
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(icon = R.drawable.ic_ww_backspace, fill = false), rx, top, rightColW, rowH), radiusPx, strokePx, false)
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = "重输", fill = false), rx, top + rowH + gapVPx, rightColW, rowH), radiusPx, strokePx, false)
        val enterY = top + 2f * (rowH + gapVPx)
        val enterH = rowH * 2f + gapVPx
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(icon = R.drawable.ic_ww_enter), rx, enterY, rightColW, enterH), radiusPx, strokePx, false)

        val by = top + 3f * (rowH + gapVPx)
        val bSymW = sideColW
        val bNumW = midW * 0.85f
        val bEnW = midW * 0.85f
        val bSpaceW = (innerW - rightColW - bSymW - bNumW - bEnW - gapHPx * 4f).coerceAtLeast(midW)
        var bx = sidePx
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = "符", fill = false), bx, by, bSymW, rowH), radiusPx, strokePx, false)
        bx += bSymW + gapHPx
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = "123", fill = false), bx, by, bNumW, rowH), radiusPx, strokePx, false)
        bx += bNumW + gapHPx
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(threeLetters = true, fill = false), bx, by, bSpaceW, rowH), radiusPx, strokePx, false)
        bx += bSpaceW + gapHPx
        drawKey(canvas, -1, PreviewKeyBox(PreviewKey(label = "中英", fill = false), bx, by, bEnW, rowH), radiusPx, strokePx, false)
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

        rect.set(box.left, box.top + dp(1.2f), box.left + box.width, box.top + box.height + dp(1.2f))
        canvas.drawRoundRect(rect, r, r, shadowPaint)

        rect.set(box.left, box.top, box.left + box.width, box.top + box.height)
        val fill =
            when {
                isEnter -> enterCapPaint
                isFunc -> funcCapPaint
                else -> letterCapPaint
            }
        canvas.drawRoundRect(rect, r, r, fill)

        if (showCornerDigit && index in 0..9 && box.height >= dp(18f)) {
            cornerPaint.textSize = (box.height * 0.22f).coerceIn(WanwenTheme.sp(context, 5.5f), WanwenTheme.sp(context, 7.5f))
            val num = if (index == 9) "0" else (index + 1).toString()
            canvas.drawText(num, rect.centerX(), rect.top + cornerPaint.textSize + dp(1f), cornerPaint)
        }

        if (box.key.icon != 0) {
            drawGlyph(canvas, box.key.icon, rect.centerX(), rect.centerY(), minOf(box.width, box.height) * 0.42f, onAccent = isEnter)
        } else if (box.key.threeLetters) {
            drawLabel(canvas, "空格", rect.centerX(), rect.centerY(), box.width - dp(6f), WanwenTheme.inkSecondary, 0.30f, box.height)
        } else {
            val ink = if (isFunc) WanwenTheme.inkSecondary else WanwenTheme.ink
            val cy = if (showCornerDigit && index in 0..9) rect.centerY() + box.height * 0.08f else rect.centerY()
            drawLabel(canvas, box.key.label, rect.centerX(), cy, box.width - dp(3f), ink, if (isFunc) 0.30f else 0.38f, box.height)
        }
    }

    private fun drawGlyph(
        canvas: Canvas,
        res: Int,
        cx: Float,
        cy: Float,
        size: Float,
        onAccent: Boolean,
    ) {
        val map = if (onAccent) glyphsOnAccent else glyphsInk
        val tint = if (onAccent) WanwenTheme.onInk else WanwenTheme.ink
        val glyph =
            map.getOrPut(res) {
                ContextCompat.getDrawable(context, res)?.mutate()?.also {
                    DrawableCompat.setTint(it, tint)
                }
            } ?: return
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
        var size = (keyHeightPx * scaleHint).coerceIn(WanwenTheme.sp(context, 6.5f), WanwenTheme.sp(context, 12f))
        val minSize = WanwenTheme.sp(context, 6f)
        labelPaint.color = color
        labelPaint.textSize = size
        while (size > minSize && labelPaint.measureText(text) > maxWidth) {
            size -= WanwenTheme.sp(context, 0.5f)
            labelPaint.textSize = size
        }
        canvas.drawText(text, cx, cy - (labelPaint.ascent() + labelPaint.descent()) / 2f, labelPaint)
    }

    companion object {
        private const val REF_PHONE_WIDTH_DP = 390f
        private val FUNC_LABELS = setOf("符", "123", "中英", "，", "。", "？", "重输")
    }
}
