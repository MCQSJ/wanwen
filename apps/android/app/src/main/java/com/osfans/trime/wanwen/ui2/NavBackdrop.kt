/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View

/**
 * Dock 正下方的独立实时高斯模糊背景层：
 * - 使用 1/4 降采样复用 Bitmap（零频繁 GC、每帧随滚实时刷新不冻帧）；
 * - 施加 18dp 高斯模糊 + 轻度饱和度/亮度提亮（saturate 1.35 + brightness），
 *   让透过玻璃的底层卡片柔和发亮、绝不发灰发脏。
 */
class NavBackdropView(
    context: Context,
) : View(context) {
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            val cm = ColorMatrix().apply { setSaturation(1.35f) }
            val lift =
                ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, 12f,
                        0f, 1f, 0f, 0f, 12f,
                        0f, 0f, 1f, 0f, 12f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                )
            cm.postConcat(lift)
            colorFilter = ColorMatrixColorFilter(cm)
        }
    private val dst = RectF()
    private var buffer: Bitmap? = null
    private var bufferCanvas: Canvas? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val blur = WanwenTheme.dpF(context, 18f)
            setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
        }
    }

    /** 复用 1/4 分辨率画布，直接把底层 [rootHost] 的对应区域绘制进来 */
    fun captureFrom(
        rootHost: View,
        dx: Int,
        dy: Int,
        targetW: Int,
        targetH: Int,
    ) {
        if (targetW <= 0 || targetH <= 0) return
        val bw = (targetW / SCALE_DIV).coerceAtLeast(1)
        val bh = (targetH / SCALE_DIV).coerceAtLeast(1)
        var bmp = buffer
        if (bmp == null || bmp.isRecycled || bmp.width != bw || bmp.height != bh) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            buffer = bmp
            bufferCanvas = Canvas(bmp)
        }
        val c = bufferCanvas ?: return
        val save = c.save()
        c.drawColor(WanwenTheme.canvas)
        val inv = 1f / SCALE_DIV
        c.scale(inv, inv)
        c.translate(-dx.toFloat(), -dy.toFloat())
        rootHost.draw(c)
        c.restoreToCount(save)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = buffer ?: return
        if (bmp.isRecycled) return
        dst.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(bmp, null, dst, paint)
    }

    override fun onDetachedFromWindow() {
        buffer?.recycle()
        buffer = null
        bufferCanvas = null
        super.onDetachedFromWindow()
    }

    companion object {
        private const val SCALE_DIV = 4
    }
}
