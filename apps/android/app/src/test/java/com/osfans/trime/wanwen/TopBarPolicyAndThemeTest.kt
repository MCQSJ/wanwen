/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class TopBarPolicyAndThemeTest :
    FunSpec({
        test("TopBarAction 共 14 项且 key 唯一，HIDE 锁定") {
            TopBarAction.entries.size shouldBe 14
            TopBarAction.entries.map { it.key }.toSet().size shouldBe 14
            TopBarAction.HIDE.locked shouldBe true
            TopBarAction.entries.count { it.locked } shouldBe 1
        }

        test("未配置返回默认 5 项；显式空串保留 HIDE；非法与重复自动清洗") {
            TopBarPolicy.parse(null) shouldContainExactly
                listOf(
                    TopBarAction.KEYBOARD,
                    TopBarAction.EDIT,
                    TopBarAction.EMOJI,
                    TopBarAction.VOICE,
                    TopBarAction.HIDE,
                )
            TopBarPolicy.parse("") shouldContainExactly listOf(TopBarAction.HIDE)
            TopBarPolicy.parse("hide,clipboard,unknown,clipboard,symbol,phrase,emoji,voice,edit") shouldContainExactly
                listOf(
                    TopBarAction.CLIPBOARD,
                    TopBarAction.SYMBOL,
                    TopBarAction.PHRASE,
                    TopBarAction.EMOJI,
                    TopBarAction.VOICE,
                    TopBarAction.HIDE,
                )
        }

        test("add / remove / move 始终保留 HIDE 在最右且总数不超过 6") {
            val base = TopBarPolicy.DEFAULT_ACTIONS
            val added = TopBarPolicy.add(base, TopBarAction.CLIPBOARD)
            added.size shouldBe 6
            added.last() shouldBe TopBarAction.HIDE
            TopBarPolicy.canAdd(added) shouldBe false
            // 已满 6 个再添加不生效
            TopBarPolicy.add(added, TopBarAction.SYMBOL) shouldContainExactly added
            // HIDE 不可移除
            TopBarPolicy.remove(added, TopBarAction.HIDE) shouldContainExactly added
            // 排序不能把 HIDE 移走
            val moved = TopBarPolicy.move(base, 0, 2)
            moved shouldContainExactly
                listOf(
                    TopBarAction.EDIT,
                    TopBarAction.EMOJI,
                    TopBarAction.KEYBOARD,
                    TopBarAction.VOICE,
                    TopBarAction.HIDE,
                )
            TopBarPolicy.move(base, 4, 0) shouldContainExactly base
        }

        test("ImeThemeMode 默认跟随系统，AUTO/DYNAMIC 尊重 ImeDarkStyle OLED 偏好") {
            ImeThemeMode.fromKey(null) shouldBe ImeThemeMode.AUTO
            ImeThemeMode.fromKey("unknown") shouldBe ImeThemeMode.AUTO
            ImeThemeMode.fromKey("light") shouldBe ImeThemeMode.LIGHT
            ImeDarkStyle.fromKey(null) shouldBe ImeDarkStyle.DARK
            ImeDarkStyle.fromKey("oled") shouldBe ImeDarkStyle.OLED

            val autoDay = ImeThemeEngine.resolve(ImeThemeMode.AUTO, ImeSurfaceStyle.DEFAULT, AccentPreset.MINT, 0, systemNight = false)
            autoDay.isDark shouldBe false
            val autoDark = ImeThemeEngine.resolve(ImeThemeMode.AUTO, ImeSurfaceStyle.DEFAULT, AccentPreset.MINT, 0, systemNight = true, darkStyle = ImeDarkStyle.DARK)
            autoDark.isDark shouldBe true
            (autoDark.canvas != 0xFF000000.toInt()) shouldBe true
            val autoOled = ImeThemeEngine.resolve(ImeThemeMode.AUTO, ImeSurfaceStyle.DEFAULT, AccentPreset.MINT, 0, systemNight = true, darkStyle = ImeDarkStyle.OLED)
            autoOled.isDark shouldBe true
            autoOled.canvas shouldBe 0xFF000000.toInt()
            autoOled.keyboardCanvas shouldBe 0xFF000000.toInt()
        }

        test("显式 DARK 不被 darkStyle=OLED 劫持；AccentPreset.DYNAMIC 可正交叠加明暗与 OLED") {
            val forcedDark =
                ImeThemeEngine.resolve(
                    mode = ImeThemeMode.DARK,
                    surfaceStyle = ImeSurfaceStyle.DEFAULT,
                    accentPreset = AccentPreset.MINT,
                    customAccentArgb = 0,
                    systemNight = true,
                    darkStyle = ImeDarkStyle.OLED,
                )
            forcedDark.isDark shouldBe true
            (forcedDark.canvas != 0xFF000000.toInt()) shouldBe true
            (forcedDark.keyboardCanvas != 0xFF000000.toInt()) shouldBe true

            val dynamicColor = 0xFF6A4C93.toInt()
            val lightDyn =
                ImeThemeEngine.resolve(
                    mode = ImeThemeMode.LIGHT,
                    surfaceStyle = ImeSurfaceStyle.WARM_PAPER,
                    accentPreset = AccentPreset.DYNAMIC,
                    customAccentArgb = 0,
                    systemNight = true,
                    dynamicAccentArgb = dynamicColor,
                )
            lightDyn.isDark shouldBe false
            lightDyn.accent shouldBe dynamicColor
            (lightDyn.keyboardCanvas != ImeThemeEngine.defaultLight().keyboardCanvas) shouldBe true

            val oledDyn =
                ImeThemeEngine.resolve(
                    mode = ImeThemeMode.OLED,
                    surfaceStyle = ImeSurfaceStyle.DEFAULT,
                    accentPreset = AccentPreset.DYNAMIC,
                    customAccentArgb = 0,
                    systemNight = false,
                    dynamicAccentArgb = dynamicColor,
                )
            oledDyn.isDark shouldBe true
            oledDyn.canvas shouldBe 0xFF000000.toInt()
            oledDyn.accent shouldBe dynamicColor

            // AccentPreset.selectable 不含 CUSTOM 与 DYNAMIC，保持 7 枚预设圆点
            AccentPreset.selectable.contains(AccentPreset.DYNAMIC) shouldBe false
            AccentPreset.selectable.contains(AccentPreset.CUSTOM) shouldBe false
            AccentPreset.selectable.size shouldBe 7
        }
    })
