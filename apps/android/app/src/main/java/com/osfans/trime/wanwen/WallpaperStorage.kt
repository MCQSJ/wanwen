/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.view.View
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 键盘自定义壁纸的私有目录存储、安全降采样导入、全 API 模糊缓存与背景视图。
 *
 * - 图像仅保存于 `filesDir/wallpaper/kbd_bg.jpg`，不依赖外部存储权限；
 * - 模糊采用全 API 通用双遍降采样双线性滤波（零 RenderScript、无 API 31 限制）；
 * - 缓存更换时仅释放引用不主动 `recycle()`，避免 UI 线程在途绘制崩溃。
 */
object WallpaperStorage {
    private const val DIR_NAME = "wallpaper"
    private const val FILE_NAME = "kbd_bg.jpg"
    private const val TMP_NAME = "kbd_bg.jpg.tmp"
    private const val RAW_TMP_NAME = "kbd_raw.tmp"
    private const val MAX_LONG_EDGE_PX = 1440

    private class CacheEntry(
        val lastModified: Long,
        val fileLength: Long,
        val blurStep: Int,
        val bitmap: Bitmap,
    )

    private val lock = Any()
    private var cached: CacheEntry? = null

    fun wallpaperDir(context: Context): File = File(context.applicationContext.filesDir, DIR_NAME)

    fun wallpaperFile(context: Context): File = File(wallpaperDir(context), FILE_NAME)

    fun exists(context: Context): Boolean {
        val f = wallpaperFile(context)
        return f.isFile && f.length() > 0L
    }

    /** 清理自定义壁纸文件并失效内存缓存 */
    fun clear(context: Context) {
        synchronized(lock) {
            cached = null
        }
        runCatching {
            val dir = wallpaperDir(context)
            File(dir, FILE_NAME).delete()
            File(dir, TMP_NAME).delete()
        }.onFailure { Timber.w(it, "failed to clear wallpaper files") }
    }

    /**
     * 从相册 URI 安全导入壁纸：
     * 1. **仅打开一次** URI 流拷入私有临时文件（兼容国产 ROM 一次性临时权限与三方相册 Provider）；
     * 2. 全部基于本地文件读取尺寸 / EXIF / 解码，若 `BitmapFactory` 失败则在 API 28+ 用 `ImageDecoder` 兜底（兼容 HEIC/WebP）；
     * 3. **等比缩放到最大边 1440px**（保留原图上下内容，配合 [drawCenterCrop] 的靠上/居中/靠下取景）；
     * 4. 计算 Rec.709 原图亮度 → JPEG(88) 原子写盘。
     */
    fun importFromUri(
        context: Context,
        uri: Uri,
    ): Result<Float> =
        runCatching {
            val app = context.applicationContext
            val resolver = app.contentResolver
            val dir = wallpaperDir(app).apply { mkdirs() }
            val rawTmp = File(dir, RAW_TMP_NAME)
            try {
                copyUriToFile(resolver, uri, rawTmp)

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(rawTmp.absolutePath, bounds)

                var usedImageDecoder = false
                var decoded: Bitmap? = null
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    val sampleSize =
                        computeInSampleSize(
                            srcW = bounds.outWidth,
                            srcH = bounds.outHeight,
                            reqW = MAX_LONG_EDGE_PX,
                            reqH = MAX_LONG_EDGE_PX,
                        )
                    val decodeOpts =
                        BitmapFactory.Options().apply {
                            inSampleSize = sampleSize
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                    decoded = BitmapFactory.decodeFile(rawTmp.absolutePath, decodeOpts)
                }
                if (decoded == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    decoded = decodeWithImageDecoder(rawTmp, MAX_LONG_EDGE_PX)
                    if (decoded != null) usedImageDecoder = true
                }
                val rawDecoded = decoded ?: error("所选文件无法解码或不是有效图片")

                val oriented =
                    if (usedImageDecoder) {
                        rawDecoded
                    } else {
                        val orientation =
                            runCatching {
                                ExifInterface(rawTmp.absolutePath).getAttributeInt(
                                    ExifInterface.TAG_ORIENTATION,
                                    ExifInterface.ORIENTATION_NORMAL,
                                )
                            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                        applyExifOrientation(rawDecoded, orientation)
                    }
                if (oriented !== rawDecoded) rawDecoded.recycle()

                val resized = scaleDownKeepingAspect(oriented, MAX_LONG_EDGE_PX)
                if (resized !== oriented) oriented.recycle()

                val luma = sampleBaseLuma(resized)

                val tmpFile = File(dir, TMP_NAME)
                val finalFile = File(dir, FILE_NAME)
                if (tmpFile.exists()) tmpFile.delete()
                FileOutputStream(tmpFile).use { fos ->
                    if (!resized.compress(Bitmap.CompressFormat.JPEG, ImeWallpaperLogic.JPEG_QUALITY, fos)) {
                        error("壁纸保存失败")
                    }
                    fos.flush()
                }
                resized.recycle()

                if (!tmpFile.renameTo(finalFile)) {
                    tmpFile.copyTo(finalFile, overwrite = true)
                    tmpFile.delete()
                }
                synchronized(lock) {
                    cached = null
                }
                luma
            } finally {
                runCatching { if (rawTmp.exists()) rawTmp.delete() }
            }
        }

    /** 单次读取 URI 至本地文件：依次尝试 `openInputStream`、`openAssetFileDescriptor`、`openFileDescriptor` */
    private fun copyUriToFile(
        resolver: android.content.ContentResolver,
        uri: Uri,
        target: File,
    ) {
        if (target.exists()) target.delete()
        val buf = ByteArray(16 * 1024)
        val copied =
            runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { output ->
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            total += n
                        }
                        output.flush()
                        total > 0L
                    }
                } ?: false
            }.getOrDefault(false)
        if (copied) return

        val copiedAfd =
            runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    afd.createInputStream().use { input ->
                        FileOutputStream(target).use { output ->
                            var total = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                total += n
                            }
                            output.flush()
                            total > 0L
                        }
                    }
                } ?: false
            }.getOrDefault(false)
        if (copiedAfd) return

        val copiedPfd =
            runCatching {
                resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    FileInputStream(pfd.fileDescriptor).use { input ->
                        FileOutputStream(target).use { output ->
                            var total = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                total += n
                            }
                            output.flush()
                            total > 0L
                        }
                    }
                } ?: false
            }.getOrDefault(false)
        if (!copiedPfd) error("无法读取所选图片，请改从系统相册选择")
    }

    private fun decodeWithImageDecoder(
        file: File,
        maxLongEdge: Int,
    ): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val w = info.size.width
                val h = info.size.height
                val longEdge = max(w, h)
                if (longEdge > maxLongEdge && longEdge > 0) {
                    val s = maxLongEdge.toFloat() / longEdge
                    decoder.setTargetSize(
                        (w * s).roundToInt().coerceAtLeast(1),
                        (h * s).roundToInt().coerceAtLeast(1),
                    )
                }
            }
        }.getOrNull()
    }

    private fun scaleDownKeepingAspect(
        src: Bitmap,
        maxLongEdge: Int,
    ): Bitmap {
        val longEdge = max(src.width, src.height)
        if (longEdge <= maxLongEdge || longEdge <= 0) return src
        val scale = maxLongEdge.toFloat() / longEdge
        val dstW = (src.width * scale).roundToInt().coerceAtLeast(1)
        val dstH = (src.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, dstW, dstH, true)
    }

    /** 按当前模糊半径读取（并缓存单张）壁纸位图；文件不存在或损坏返回 null */
    fun loadBitmap(
        context: Context,
        blurDp: Float,
    ): Bitmap? {
        val file = wallpaperFile(context)
        if (!file.isFile || file.length() <= 0L) return null
        val mod = file.lastModified()
        val len = file.length()
        val blurStep = blurDp.coerceIn(ImeWallpaperLogic.BLUR_MIN_DP, ImeWallpaperLogic.BLUR_MAX_DP).roundToInt()

        synchronized(lock) {
            val hit = cached
            if (hit != null && hit.lastModified == mod && hit.fileLength == len && hit.blurStep == blurStep) {
                return hit.bitmap
            }
        }

        val decoded =
            runCatching {
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 },
                )
            }.getOrNull() ?: return null

        val result =
            if (blurStep <= 0) {
                decoded
            } else {
                val blurred = blurByDownsample(decoded, blurStep.toFloat())
                if (blurred !== decoded) decoded.recycle()
                blurred
            }

        synchronized(lock) {
            cached = CacheEntry(mod, len, blurStep, result)
        }
        return result
    }

    private fun computeInSampleSize(
        srcW: Int,
        srcH: Int,
        reqW: Int,
        reqH: Int,
    ): Int {
        var sample = 1
        while (srcW / (sample * 2) >= reqW && srcH / (sample * 2) >= reqH) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun readExifOrientation(
        resolver: android.content.ContentResolver,
        uri: Uri,
    ): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return ExifInterface.ORIENTATION_NORMAL
        return runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun applyExifOrientation(
        src: Bitmap,
        orientation: Int,
    ): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.postScale(-1f, 1f)
            }
            else -> return src
        }
        return runCatching { Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true) }.getOrDefault(src)
    }

    private fun centerCropScale(
        src: Bitmap,
        maxW: Int,
        maxH: Int,
    ): Bitmap {
        val targetRatio = maxW.toFloat() / maxH.toFloat()
        val srcRatio = src.width.toFloat() / src.height.toFloat()
        val cropW: Int
        val cropH: Int
        if (srcRatio > targetRatio) {
            cropH = src.height
            cropW = (cropH * targetRatio).roundToInt().coerceIn(1, src.width)
        } else {
            cropW = src.width
            cropH = (cropW / targetRatio).roundToInt().coerceIn(1, src.height)
        }
        val cropX = ((src.width - cropW) / 2).coerceAtLeast(0)
        val cropY = ((src.height - cropH) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(src, cropX, cropY, cropW, cropH)
        if (cropW <= maxW && cropH <= maxH) return cropped
        val scale = minOf(maxW.toFloat() / cropW, maxH.toFloat() / cropH)
        val dstW = (cropW * scale).roundToInt().coerceAtLeast(1)
        val dstH = (cropH * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(cropped, dstW, dstH, true)
        if (scaled !== cropped) cropped.recycle()
        return scaled
    }

    private fun sampleBaseLuma(bmp: Bitmap): Float {
        val cols = 24
        val rows = 16
        val samples = IntArray(cols * rows)
        val w = bmp.width
        val h = bmp.height
        var idx = 0
        for (r in 0 until rows) {
            val y = (((r + 0.5f) / rows) * h).toInt().coerceIn(0, h - 1)
            for (c in 0 until cols) {
                val x = (((c + 0.5f) / cols) * w).toInt().coerceIn(0, w - 1)
                samples[idx++] = bmp.getPixel(x, y)
            }
        }
        return ImeWallpaperLogic.computeBaseLuma(samples)
    }

    /** 双遍降采样双线性平滑模糊：零 RenderScript、全 API 流畅无方块感 */
    private fun blurByDownsample(
        src: Bitmap,
        blurDp: Float,
    ): Bitmap {
        val factor = ImeWallpaperLogic.blurDownsampleFactor(blurDp)
        if (factor <= 1) return src
        val w1 = (src.width / factor).coerceAtLeast(12)
        val h1 = (src.height / factor).coerceAtLeast(8)
        val pass1 = Bitmap.createScaledBitmap(src, w1, h1, true)
        val mid =
            if (blurDp >= 10f && w1 > 16 && h1 > 12) {
                val p2 = Bitmap.createScaledBitmap(pass1, max(12, w1 / 2), max(8, h1 / 2), true)
                if (p2 !== pass1) pass1.recycle()
                p2
            } else {
                pass1
            }
        val targetW = max(src.width / 2, mid.width)
        val targetH = max(src.height / 2, mid.height)
        val smooth = Bitmap.createScaledBitmap(mid, targetW, targetH, true)
        if (smooth !== mid) mid.recycle()
        return smooth
    }

    /**
     * 按填充裁切语义把位图画进 [dstRect]（输入法与预览共用）。
     * @param cropAlign 取景对齐：`0` = 居中、`1` = 靠上、`2` = 靠下（保护人像/宠物头部不被截断）
     */
    fun drawCenterCrop(
        canvas: Canvas,
        bitmap: Bitmap,
        dstRect: RectF,
        srcRectScratch: Rect,
        cropAlign: Int = 0,
    ) {
        val bw = bitmap.width
        val bh = bitmap.height
        val dw = dstRect.width()
        val dh = dstRect.height()
        if (bw <= 0 || bh <= 0 || dw <= 0f || dh <= 0f) return
        val bRatio = bw.toFloat() / bh.toFloat()
        val dRatio = dw / dh
        if (bRatio > dRatio) {
            val cropW = (bh * dRatio).roundToInt().coerceIn(1, bw)
            val left = (bw - cropW) / 2
            srcRectScratch.set(left, 0, left + cropW, bh)
        } else {
            val cropH = (bw / dRatio).roundToInt().coerceIn(1, bh)
            val top =
                when (cropAlign) {
                    1 -> 0
                    2 -> (bh - cropH).coerceAtLeast(0)
                    else -> (bh - cropH) / 2
                }
            srcRectScratch.set(0, top, bw, top + cropH)
        }
        canvas.drawBitmap(bitmap, srcRectScratch, dstRect, null)
    }
}

/**
 * 输入法根视图底层的壁纸承载视图（挂载于 `root` 下标 0，盖在圆角背景之上、顶栏与键盘之下）。
 */
class WallpaperBackdropView(
    context: Context,
) : View(context) {
    private var bitmap: Bitmap? = null
    private var overlayColor: Int = 0
    private var cropAlign: Int = 0
    private val srcRect = Rect()
    private val dstRect = RectF()

    fun refresh(settings: WanwenSettings) {
        if (ImeTheme.hasWallpaper) {
            bitmap = WallpaperStorage.loadBitmap(context, settings.wallpaperBlurDp)
            overlayColor = ImeWallpaperLogic.overlayColor(settings.wallpaperDimPercent)
            cropAlign = settings.wallpaperCropAlign
            visibility = if (bitmap != null) VISIBLE else GONE
        } else {
            bitmap = null
            overlayColor = 0
            cropAlign = 0
            visibility = GONE
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0) return
        dstRect.set(0f, 0f, width.toFloat(), height.toFloat())
        WallpaperStorage.drawCenterCrop(canvas, bmp, dstRect, srcRect, cropAlign)
        if (overlayColor != 0) {
            canvas.drawColor(overlayColor)
        }
    }
}
