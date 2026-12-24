/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.ui2.model.SettingsCatalog
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import kotlin.math.abs

class ImeWallpaperTest :
    FunSpec({
        fun near(actual: Float, expected: Float, eps: Float = 0.001f): Boolean = abs(actual - expected) <= eps

        test("computeEffectiveLuminance 支持压暗、提亮与越界钳制") {
            near(ImeWallpaperLogic.computeEffectiveLuminance(1.0f, 0), 1.0f).shouldBeTrue()
            near(ImeWallpaperLogic.computeEffectiveLuminance(1.0f, 50), 0.5f).shouldBeTrue()
            near(ImeWallpaperLogic.computeEffectiveLuminance(0.0f, -50), 0.5f).shouldBeTrue()
            near(ImeWallpaperLogic.computeEffectiveLuminance(0.5f, 20), 0.4f).shouldBeTrue()
            near(ImeWallpaperLogic.computeEffectiveLuminance(2.0f, 999), 0.3f).shouldBeTrue()
            near(ImeWallpaperLogic.computeEffectiveLuminance(-1.0f, -999), 0.5f).shouldBeTrue()
        }

        test("shouldUseLightInk 与 needsTextStroke 按亮度及透明度判定") {
            ImeWallpaperLogic.shouldUseLightInk(0.20f).shouldBeTrue()
            ImeWallpaperLogic.shouldUseLightInk(0.51f).shouldBeTrue()
            ImeWallpaperLogic.shouldUseLightInk(0.52f).shouldBeFalse()
            ImeWallpaperLogic.shouldUseLightInk(0.85f).shouldBeFalse()

            // 低透明度且落在中等灰区时启用描边兜底
            ImeWallpaperLogic.needsTextStroke(0.50f, 40).shouldBeTrue()
            ImeWallpaperLogic.needsTextStroke(0.30f, 0).shouldBeTrue()
            ImeWallpaperLogic.needsTextStroke(0.72f, 54).shouldBeTrue()
            // 高不透明度或极端亮暗背景无需描边
            ImeWallpaperLogic.needsTextStroke(0.50f, 55).shouldBeFalse()
            ImeWallpaperLogic.needsTextStroke(0.50f, 82).shouldBeFalse()
            ImeWallpaperLogic.needsTextStroke(0.15f, 20).shouldBeFalse()
            ImeWallpaperLogic.needsTextStroke(0.90f, 20).shouldBeFalse()
        }

        test("overlayColor 正数黑遮罩、负数白遮罩、零透明") {
            ImeWallpaperLogic.overlayColor(0) shouldBe 0
            val dim = ImeWallpaperLogic.overlayColor(20)
            (dim and 0x00FFFFFF) shouldBe 0x000000
            ((dim ushr 24) and 0xFF) shouldBe 51

            val bright = ImeWallpaperLogic.overlayColor(-50)
            (bright and 0x00FFFFFF) shouldBe 0xFFFFFF
            ((bright ushr 24) and 0xFF) shouldBe 128
        }

        test("applyKeyCapAlpha 缩放 alpha 且保留 RGB") {
            val white = 0xFFFFFFFF.toInt()
            ImeWallpaperLogic.applyKeyCapAlpha(white, 0) shouldBe 0x00FFFFFF
            ImeWallpaperLogic.applyKeyCapAlpha(white, 100) shouldBe white
            val half = ImeWallpaperLogic.applyKeyCapAlpha(0xFF1FC472.toInt(), 50)
            (half and 0x00FFFFFF) shouldBe 0x1FC472
            ((half ushr 24) and 0xFF) shouldBe 128
            ImeWallpaperLogic.applyKeyCapAlpha(white, -10) shouldBe 0x00FFFFFF
            ImeWallpaperLogic.applyKeyCapAlpha(white, 150) shouldBe white
        }

        test("computeBaseLuma 按 Rec.709 计算平均亮度") {
            near(ImeWallpaperLogic.computeBaseLuma(intArrayOf()), 0.5f).shouldBeTrue()
            near(ImeWallpaperLogic.computeBaseLuma(intArrayOf(0xFF000000.toInt())), 0.0f).shouldBeTrue()
            near(ImeWallpaperLogic.computeBaseLuma(intArrayOf(0xFFFFFFFF.toInt())), 1.0f).shouldBeTrue()
            val green = ImeWallpaperLogic.computeBaseLuma(intArrayOf(0xFF00FF00.toInt()))
            val red = ImeWallpaperLogic.computeBaseLuma(intArrayOf(0xFFFF0000.toInt()))
            val blue = ImeWallpaperLogic.computeBaseLuma(intArrayOf(0xFF0000FF.toInt()))
            (green > red && red > blue).shouldBeTrue()
        }

        test("blurDownsampleFactor 随模糊度单调递增并受限于安全范围") {
            ImeWallpaperLogic.blurDownsampleFactor(0f) shouldBe 1
            ImeWallpaperLogic.blurDownsampleFactor(0.4f) shouldBe 1
            val mid = ImeWallpaperLogic.blurDownsampleFactor(10f)
            val high = ImeWallpaperLogic.blurDownsampleFactor(24f)
            (mid in 2..high).shouldBeTrue()
            (high <= 14).shouldBeTrue()
        }

        test("SettingsCatalog 已登记壁纸相关全部行") {
            listOf(
                "appearance.wallpaper",
                "appearance.wallpaperBlur",
                "appearance.wallpaperDim",
                "appearance.wallpaperAlpha",
            ).forEach { id ->
                SettingsCatalog.row(id).id shouldBe id
            }
        }
    })
