/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View

/**
 * HyperOS 双层镶边柔光玻璃底（纯白背景与彩色卡片背景均通透立体）：
 * 1. 微微冷调乳白垂直渐变填充（让内侧纯白高光环与底面形成细腻明度差）；
 * 2. 内侧 1.5dp 纯白厚高光环（顶亮底柔，模拟打磨过的水晶/白瓷厚边）；
 * 3. 最外缘 0.75dp 极淡冷灰收边（确保在 100% 纯白背景上轮廓依然清晰，绝不融为一体）。
 */
class GlassSurfaceDrawable(
    context: Context,
    private val radiusPx: Float,
    private val hasBlurBackdrop: Boolean = false,
    private val dark: Boolean = WanwenTheme.isDark,
) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val outerEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillPath = Path()
    private val innerPath = Path()
    private val outerPath = Path()
    private val rect = RectF()
    private val outerStrokePx = (0.75f * density).coerceAtLeast(1f)
    private val innerStrokePx = (1.5f * density).coerceAtLeast(1.5f)

    /** 浅色＝HyperOS 乳白双层柔光；深色＝烟熏暗玻璃（柔和淡白内高光环 + 极细暗外描边） */
    data class Palette(
        val topFill: Int,
        val bottomFill: Int,
        val innerTop: Int,
        val innerBottom: Int,
        val outerTop: Int,
        val outerBottom: Int,
    )

    companion object {
        val LIGHT_TOP_FILL = 0xF5FCFDFF.toInt()
        val LIGHT_BOTTOM_FILL = 0xEEF3F5F8.toInt()
        val LIGHT_BLUR_TOP_FILL = 0xB3FFFFFF.toInt()
        val LIGHT_BLUR_BOTTOM_FILL = 0xA3F4F6FA.toInt()
        val LIGHT_INNER_TOP = 0xFFFFFFFF.toInt()
        val LIGHT_INNER_BOTTOM = 0xE0FFFFFF.toInt()
        val LIGHT_OUTER_TOP = 0x14101828
        val LIGHT_OUTER_BOTTOM = 0x22101828

        val DARK_TOP_FILL = 0xE6262A31.toInt()
        val DARK_BOTTOM_FILL = 0xCC14171C.toInt()
        val DARK_INNER_TOP = 0x40FFFFFF.toInt()
        val DARK_INNER_BOTTOM = 0x14FFFFFF.toInt()
        val DARK_OUTER_TOP = 0x66000000.toInt()
        val DARK_OUTER_BOTTOM = 0x99000000.toInt()

        fun palette(
            dark: Boolean,
            hasBlurBackdrop: Boolean,
        ): Palette =
            if (!dark) {
                val blur = hasBlurBackdrop && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                Palette(
                    topFill = if (blur) LIGHT_BLUR_TOP_FILL else LIGHT_TOP_FILL,
                    bottomFill = if (blur) LIGHT_BLUR_BOTTOM_FILL else LIGHT_BOTTOM_FILL,
                    innerTop = LIGHT_INNER_TOP,
                    innerBottom = LIGHT_INNER_BOTTOM,
                    outerTop = LIGHT_OUTER_TOP,
                    outerBottom = LIGHT_OUTER_BOTTOM,
                )
            } else {
                Palette(
                    topFill = DARK_TOP_FILL,
                    bottomFill = DARK_BOTTOM_FILL,
                    innerTop = DARK_INNER_TOP,
                    innerBottom = DARK_INNER_BOTTOM,
                    outerTop = DARK_OUTER_TOP,
                    outerBottom = DARK_OUTER_BOTTOM,
                )
            }

        /** 当前系统是否深色模式（键盘面板玻璃按它切换明暗配方） */
        fun isDarkTheme(context: Context): Boolean =
            (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 2f || h <= 2f) return
        val colors = palette(dark, hasBlurBackdrop)

        val outerHalf = outerStrokePx / 2f
        val maxR = minOf(w, h) / 2f
        val outerR = minOf(radiusPx, maxR)

        // 1. 乳白柔光主体填充
        rect.set(
            bounds.left + outerHalf,
            bounds.top + outerHalf,
            bounds.right - outerHalf,
            bounds.bottom - outerHalf,
        )
        fillPath.reset()
        fillPath.addRoundRect(rect, outerR, outerR, Path.Direction.CW)
        fillPaint.shader =
            LinearGradient(
                rect.left,
                rect.top,
                rect.left,
                rect.bottom,
                intArrayOf(colors.topFill, colors.bottomFill),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawPath(fillPath, fillPaint)
        fillPaint.shader = null

        // 2. 内侧 1.5dp 纯白厚高光环（HyperOS 玻璃灵魂）
        val innerInset = outerStrokePx + innerStrokePx / 2f
        rect.set(
            bounds.left + innerInset,
            bounds.top + innerInset,
            bounds.right - innerInset,
            bounds.bottom - innerInset,
        )
        val innerR = (outerR - innerInset).coerceAtLeast(0f)
        innerPath.reset()
        innerPath.addRoundRect(rect, innerR, innerR, Path.Direction.CW)
        innerRimPaint.strokeWidth = innerStrokePx
        innerRimPaint.shader =
            LinearGradient(
                rect.left,
                rect.top,
                rect.left,
                rect.bottom,
                intArrayOf(colors.innerTop, colors.innerBottom),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawPath(innerPath, innerRimPaint)
        innerRimPaint.shader = null

        // 3. 最外缘 0.75dp 极淡冷灰细边（保证纯白底也能清晰托出）
        rect.set(
            bounds.left + outerHalf,
            bounds.top + outerHalf,
            bounds.right - outerHalf,
            bounds.bottom - outerHalf,
        )
        outerPath.reset()
        outerPath.addRoundRect(rect, outerR, outerR, Path.Direction.CW)
        outerEdgePaint.strokeWidth = outerStrokePx
        outerEdgePaint.shader =
            LinearGradient(
                rect.left,
                rect.top,
                rect.left,
                rect.bottom,
                intArrayOf(colors.outerTop, colors.outerBottom),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawPath(outerPath, outerEdgePaint)
        outerEdgePaint.shader = null
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        innerRimPaint.alpha = alpha
        outerEdgePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        innerRimPaint.colorFilter = colorFilter
        outerEdgePaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * 悬浮玻璃胶囊专属的广域柔弥散投影底托：
 * 放在玻璃容器正下方、四边各外扩 [HALO_BLEED_DP] 以防裁切，
 * 即使在 100% 纯白背景上也能把悬浮胶囊柔和地托起来。
 */
class GlassHaloShadowView(
    context: Context,
    private val cornerRadiusDp: Float = 31f,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val bleedPx = HALO_BLEED_DP * density
    private val dyPx = 4f * density
    private val radiusPx = cornerRadiusDp * density
    private val rect = RectF()
    private val shadowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x1D101828
            maskFilter = BlurMaskFilter((14f * density).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= bleedPx * 2f || h <= bleedPx * 2f) return
        rect.set(
            bleedPx,
            bleedPx + dyPx,
            w - bleedPx,
            h - bleedPx + dyPx,
        )
        val r = minOf(radiusPx, minOf(rect.width(), rect.height()) / 2f)
        canvas.drawRoundRect(rect, r, r, shadowPaint)
    }

    companion object {
        const val HALO_BLEED_DP = 18f
    }
}

/**
 * 底部导航栏「液态玻璃」选中透镜胶囊：
 * - 静止态（`liquidIntensity = 0f`）：柔和通透的立体玻璃胶囊（浅灰白柔光渐变 + 内侧亮白高光环 + 极淡冷灰外缘）；
 * - 拖动液态态（`liquidIntensity = 1f`）：拉高高光与折射对比，配合容器水滴形变缩放，营造液态玻璃拖动感。
 */
class LiquidGlassPillDrawable(
    context: Context,
) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val outerEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val path = Path()
    private val outerStrokePx = (0.75f * density).coerceAtLeast(1f)
    private val innerStrokePx = (1.25f * density).coerceAtLeast(1.25f)
    private var radiusPx = 0f
    private var liquidIntensity = 0f

    fun setCornerRadius(radius: Float) {
        if (radiusPx != radius) {
            radiusPx = radius
            invalidateSelf()
        }
    }

    fun setLiquidIntensity(t: Float) {
        val clamped = t.coerceIn(0f, 1f)
        if (kotlin.math.abs(liquidIntensity - clamped) > 0.01f) {
            liquidIntensity = clamped
            invalidateSelf()
        }
    }

    private fun blend(
        c1: Int,
        c2: Int,
        t: Float,
    ): Int = androidx.core.graphics.ColorUtils.blendARGB(c1, c2, t)

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 2f || h <= 2f) return
        val maxR = minOf(w, h) / 2f
        val outerR = if (radiusPx > 0f) minOf(radiusPx, maxR) else maxR
        val t = liquidIntensity

        val topFill = blend(0x14101828, 0x99FFFFFF.toInt(), t)
        val midFill = blend(0x14101828, 0x24182230, t)
        val bottomFill = blend(0x14101828, 0x2E141C28, t)
        val innerTop = blend(0x40FFFFFF.toInt(), 0xF2FFFFFF.toInt(), t)
        val innerBottom = blend(0x20FFFFFF.toInt(), 0x99FFFFFF.toInt(), t)
        val outerTop = blend(0x00101828, 0x18101828, t)
        val outerBottom = blend(0x00101828, 0x26101828, t)

        val outerHalf = outerStrokePx / 2f
        rect.set(
            bounds.left + outerHalf,
            bounds.top + outerHalf,
            bounds.right - outerHalf,
            bounds.bottom - outerHalf,
        )
        path.reset()
        path.addRoundRect(rect, outerR, outerR, Path.Direction.CW)
        fillPaint.shader =
            LinearGradient(
                rect.left,
                rect.top,
                rect.left,
                rect.bottom,
                intArrayOf(topFill, midFill, bottomFill),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP,
            )
        canvas.drawPath(path, fillPaint)
        fillPaint.shader = null

        val innerInset = outerStrokePx + innerStrokePx / 2f
        rect.set(
            bounds.left + innerInset,
            bounds.top + innerInset,
            bounds.right - innerInset,
            bounds.bottom - innerInset,
        )
        val innerR = (outerR - innerInset).coerceAtLeast(0f)
        path.reset()
        path.addRoundRect(rect, innerR, innerR, Path.Direction.CW)
        innerRimPaint.strokeWidth = innerStrokePx
        innerRimPaint.shader =
            LinearGradient(
                rect.left,
                rect.top,
                rect.left,
                rect.bottom,
                intArrayOf(innerTop, innerBottom),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawPath(path, innerRimPaint)
        innerRimPaint.shader = null

        rect.set(
            bounds.left + outerHalf,
            bounds.top + outerHalf,
            bounds.right - outerHalf,
            bounds.bottom - outerHalf,
        )
        path.reset()
        path.addRoundRect(rect, outerR, outerR, Path.Direction.CW)
        outerEdgePaint.strokeWidth = outerStrokePx
        outerEdgePaint.shader =
            LinearGradient(
                rect.left,
                rect.top,
                rect.left,
                rect.bottom,
                intArrayOf(outerTop, outerBottom),
                null,
                Shader.TileMode.CLAMP,
            )
        canvas.drawPath(path, outerEdgePaint)
        outerEdgePaint.shader = null
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        innerRimPaint.alpha = alpha
        outerEdgePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        innerRimPaint.colorFilter = colorFilter
        outerEdgePaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
