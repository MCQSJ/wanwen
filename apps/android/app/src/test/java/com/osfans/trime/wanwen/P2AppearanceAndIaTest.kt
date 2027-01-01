/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.PinyinScheme
import com.osfans.trime.wanwen.ui2.model.SettingsCatalog
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

class P2AppearanceAndIaTest :
    FunSpec({
        test("剪贴板上限已提升到 100 条") {
            WanwenSpec.CLIP_HISTORY_MAX shouldBe 100
        }

        test("几何护栏：默认参数在 390dp 屏宽下不触发钳制") {
            val safe =
                KeyLayout.clampGeometryForMinKeyWidth(
                    layoutWidthDp = 390f,
                    sideDp = WanwenSpec.KEYBOARD_SIDE_PADDING_DP,
                    gapHDp = WanwenSpec.KEY_GAP_H_DP,
                )
            safe.clamped.shouldBeFalse()
            safe.sideDp shouldBe WanwenSpec.KEYBOARD_SIDE_PADDING_DP
            safe.gapHDp shouldBe WanwenSpec.KEY_GAP_H_DP
            safe.effectiveKeyWidthDp.let { it >= WanwenSpec.MIN_EFFECTIVE_KEY_WIDTH_DP }.shouldBeTrue()
        }

        test("几何护栏：极端留白与键距在 390dp / 360dp / 单手模式下守住 ≥28dp") {
            listOf(390f, 360f, 390f * 0.84f).forEach { widthDp ->
                val safe =
                    KeyLayout.clampGeometryForMinKeyWidth(
                        layoutWidthDp = widthDp,
                        sideDp = WanwenSpec.KEYBOARD_SIDE_PADDING_MAX_DP,
                        gapHDp = WanwenSpec.KEY_GAP_H_MAX_DP,
                    )
                safe.clamped.shouldBeTrue()
                (safe.effectiveKeyWidthDp >= WanwenSpec.MIN_EFFECTIVE_KEY_WIDTH_DP - 0.01f).shouldBeTrue()
            }
        }

        test("KeyLayout.letters.placeBoxes 在极限留白与键距下仍保持单键 ≥28dp") {
            val density = 2.75f
            val boxes =
                KeyLayout.letters.placeBoxes(
                    widthPx = 390f * density,
                    heightPx = 220f * density,
                    density = density,
                    geometry =
                        KbdGeometry(
                            sideDp = WanwenSpec.KEYBOARD_SIDE_PADDING_MAX_DP,
                            gapHDp = WanwenSpec.KEY_GAP_H_MAX_DP,
                        ),
                )
            val letterBoxes = boxes.filter { it.key.kind == KeyKind.LETTER && it.key.action is KeyAction.ToRime }
            letterBoxes.isNotEmpty().shouldBeTrue()
            letterBoxes.forEach { box ->
                (box.width / density >= WanwenSpec.MIN_EFFECTIVE_KEY_WIDTH_DP - 0.1f).shouldBeTrue()
            }
        }

        test("ImeThemeEngine 默认浅色调色板与历史令牌完全一致") {
            val light = ImeThemeEngine.defaultLight()
            light.isDark.shouldBeFalse()
            light.canvas shouldBe 0xFFF5F6F8.toInt()
            light.keyboardCanvas shouldBe 0xFFEAECEF.toInt()
            light.candidateSurface shouldBe 0xFFFFFFFF.toInt()
            light.accent shouldBe 0xFF1FC472.toInt()
            light.accentText shouldBe 0xFF0E7A44.toInt()
            (((light.glass ushr 24) and 0xFF) in 0xEB..0xF2).shouldBeTrue()
        }

        test("ImeThemeEngine 支持 DARK / OLED / WARM_PAPER / RETRO_MECH / AUTO") {
            val dark = ImeThemeEngine.resolve(ImeThemeMode.DARK, ImeSurfaceStyle.DEFAULT, AccentPreset.MINT, 0, systemNight = false)
            dark.isDark.shouldBeTrue()

            val oled = ImeThemeEngine.resolve(ImeThemeMode.OLED, ImeSurfaceStyle.DEFAULT, AccentPreset.MINT, 0, systemNight = false)
            oled.isDark.shouldBeTrue()
            oled.keyboardCanvas shouldBe 0xFF000000.toInt()

            val warm = ImeThemeEngine.resolve(ImeThemeMode.LIGHT, ImeSurfaceStyle.WARM_PAPER, AccentPreset.AMBER, 0, systemNight = false)
            warm.isDark.shouldBeFalse()
            (warm.keyboardCanvas != ImeThemeEngine.defaultLight().keyboardCanvas).shouldBeTrue()

            val retro = ImeThemeEngine.resolve(ImeThemeMode.LIGHT, ImeSurfaceStyle.RETRO_MECH, AccentPreset.CORAL, 0, systemNight = false)
            retro.isDark.shouldBeFalse()
            (retro.keyboardCanvas != warm.keyboardCanvas).shouldBeTrue()

            val autoDay = ImeThemeEngine.resolve(ImeThemeMode.AUTO, ImeSurfaceStyle.DEFAULT, AccentPreset.BLUE, 0, systemNight = false)
            val autoNight = ImeThemeEngine.resolve(ImeThemeMode.AUTO, ImeSurfaceStyle.DEFAULT, AccentPreset.BLUE, 0, systemNight = true)
            autoDay.isDark.shouldBeFalse()
            autoNight.isDark.shouldBeTrue()
        }

        test("ImeThemeEngine 极端强调色自动满足 WCAG ≥4.5:1 对比度") {
            val extremes = listOf(0xFFFFFF00.toInt(), 0xFF050505.toInt())
            val modes = listOf(ImeThemeMode.LIGHT, ImeThemeMode.DARK, ImeThemeMode.OLED)
            extremes.forEach { color ->
                modes.forEach { mode ->
                    val p = ImeThemeEngine.resolve(mode, ImeSurfaceStyle.DEFAULT, AccentPreset.CUSTOM, color, systemNight = false)
                    (ImeThemeEngine.contrastRatio(p.accentText, p.card) >= 4.5).shouldBeTrue()
                    (ImeThemeEngine.contrastRatio(p.onAccent, p.accent) >= 4.5).shouldBeTrue()
                }
            }
        }

        test("ShuangpinHints 全拼为空，小鹤与自然码覆盖全部 26 字母且短于等于 4 字符") {
            ShuangpinHints.hintsFor(PinyinScheme.FULL).isEmpty().shouldBeTrue()
            val alphabet = ('a'..'z').toSet()
            listOf(PinyinScheme.XIAOHE, PinyinScheme.ZIRANMA).forEach { scheme ->
                val map = ShuangpinHints.hintsFor(scheme)
                map.keys shouldBe alphabet
                map.size shouldBe 26
                map.values.forEach { hint ->
                    (hint.isNotEmpty() && hint.length <= 4).shouldBeTrue()
                }
            }
        }

        test("SettingsCatalog 已补齐死链修复与 P2 新路由及外观行") {
            listOf(
                "me/background",
                "keyboard/form",
                "keyboard/gestures",
                "me/autofill",
                "me/extensions",
                "me/dicts",
            ).forEach { route ->
                SettingsCatalog.page(route).shouldNotBeNull()
            }
            listOf(
                "appearance.themeMode",
                "appearance.surfaceStyle",
                "appearance.accent",
                "appearance.capStyle",
                "appearance.fontScale",
                "appearance.candFontScale",
                "appearance.fontWeight",
                "appearance.letterCase",
                "appearance.cornerHints",
                "appearance.shuangpinHints",
            ).forEach { id ->
                SettingsCatalog.row(id).id shouldBe id
            }
        }
    })
