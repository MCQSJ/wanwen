/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.DictFileBuilder
import com.osfans.trime.wanwen.ui2.GlassSurfaceDrawable
import com.osfans.trime.wanwen.ui2.model.RowSpec
import com.osfans.trime.wanwen.ui2.model.SettingsCatalog
import com.osfans.trime.wanwen.ui2.pages.LuaToolsUiCatalog
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/** alpha79.1：英文空删不回中文 · 玻璃深浅色 · Lua / 词库触屏清理 · 目录一致 */
class Alpha791PolishTest :
    FunSpec({
        context("AsciiModePolicy：英文键盘空输入/删空退格不回中文") {
            test("持久英文态：空输入退格、删空当前词再退格都保持 ascii=true") {
                val english = AsciiModePolicy.State(ascii = true, oneShot = false)
                AsciiModePolicy.afterBackspace(english) shouldBe english
                AsciiModePolicy.afterBackspace(AsciiModePolicy.afterBackspace(english)) shouldBe english
                // 重复退格（空输入连按）仍不回中文
                var s = english
                repeat(5) { s = AsciiModePolicy.afterBackspace(s) }
                s.ascii shouldBe true
                s.oneShot shouldBe false
            }

            test("临时英文退格不提前结束；仅空格/标点/回车（endOneShot）才回中文") {
                val one = AsciiModePolicy.enterOneShot()
                one shouldBe AsciiModePolicy.State(ascii = true, oneShot = true)
                AsciiModePolicy.afterBackspace(one) shouldBe one
                AsciiModePolicy.endOneShot(one) shouldBe AsciiModePolicy.State(ascii = false, oneShot = false)
                // 持久英文调 endOneShot 是空操作（不会把主动切的英文踢回中文）
                val english = AsciiModePolicy.State(ascii = true, oneShot = false)
                AsciiModePolicy.endOneShot(english) shouldBe english
            }

            test("用户主动切换：中文→持久英文→中文") {
                val zh = AsciiModePolicy.State(false, false)
                val en = AsciiModePolicy.userToggle(zh)
                en shouldBe AsciiModePolicy.State(true, false)
                AsciiModePolicy.userToggle(en) shouldBe zh
                // 临时英文下点中英：直接落持久英文（不是回到中文）
                AsciiModePolicy.userToggle(AsciiModePolicy.enterOneShot()) shouldBe AsciiModePolicy.State(true, false)
            }

            test("同框 restartInput 保留英文态与临时英文；真正换框才回中文") {
                val english = AsciiModePolicy.State(true, false)
                AsciiModePolicy.onFieldStart(english, profileAscii = false, restarting = true) shouldBe english
                val one = AsciiModePolicy.State(true, true)
                AsciiModePolicy.onFieldStart(one, profileAscii = false, restarting = true) shouldBe one
                // 新输入框：普通框回中文
                AsciiModePolicy.onFieldStart(english, profileAscii = false, restarting = false) shouldBe
                    AsciiModePolicy.State(false, false)
                // 强制英文档（密码/邮箱/URL）任何时候都落英文非临时
                AsciiModePolicy.onFieldStart(AsciiModePolicy.State(false, false), profileAscii = true, restarting = false) shouldBe
                    AsciiModePolicy.State(true, false)
            }
        }

        context("GlassSurfaceDrawable 深浅色") {
            test("浅色配方与既有乳白双层高光一致") {
                val light = GlassSurfaceDrawable.palette(dark = false, hasBlurBackdrop = false)
                light.topFill shouldBe GlassSurfaceDrawable.LIGHT_TOP_FILL
                light.bottomFill shouldBe GlassSurfaceDrawable.LIGHT_BOTTOM_FILL
                light.innerTop shouldBe GlassSurfaceDrawable.LIGHT_INNER_TOP
                light.outerTop shouldBe GlassSurfaceDrawable.LIGHT_OUTER_TOP
                // 单测 JVM 的 SDK_INT 为 0：blur 分支不升级，仍落在同一浅色配方
                val blur = GlassSurfaceDrawable.palette(dark = false, hasBlurBackdrop = true)
                blur.topFill shouldBe light.topFill
                (GlassSurfaceDrawable.LIGHT_BLUR_TOP_FILL != GlassSurfaceDrawable.LIGHT_TOP_FILL) shouldBe true
            }

            test("深色配方：烟熏暗玻璃 + 淡白内高光 + 暗外描边，且与浅色不同") {
                val dark = GlassSurfaceDrawable.palette(dark = true, hasBlurBackdrop = false)
                val light = GlassSurfaceDrawable.palette(dark = false, hasBlurBackdrop = false)
                dark shouldNotBe light
                // 填充是半透明烟熏（alpha 不透明到底、但比浅色暗）
                val topAlpha = (dark.topFill ushr 24) and 0xFF
                val botAlpha = (dark.bottomFill ushr 24) and 0xFF
                (topAlpha in 1..254) shouldBe true
                (botAlpha in 1..254) shouldBe true
                ((dark.topFill and 0xFFFFFF) < (light.topFill and 0xFFFFFF)) shouldBe true
                // 内高光是淡白（明显弱于浅色的纯白厚边）
                val innerAlpha = (dark.innerTop ushr 24) and 0xFF
                (innerAlpha in 1..0x80) shouldBe true
                // 外描边是暗色
                val outerAlpha = (dark.outerTop ushr 24) and 0xFF
                (outerAlpha in 0x40..0xFF) shouldBe true
                // 同一深色配方不受 blur 影响（烟熏不依赖高斯模糊）
                GlassSurfaceDrawable.palette(dark = true, hasBlurBackdrop = true) shouldBe dark
            }
        }

        context("触屏减法：Lua 工具与自带扩展词库清理") {
            test("LuaToolsUiCatalog 移除快捷计算器 / 金额大写，拆字反查不再写 Shift Uu/Ui") {
                val keys = LuaToolsUiCatalog.tools.map { it.key }
                keys shouldContainExactly listOf("datetime", "lunar", "corrector", "radical")
                keys shouldNotContain "calculator"
                keys shouldNotContain "number_unicode"
                val radical = LuaToolsUiCatalog.tools.first { it.key == "radical" }
                listOf("Shift", "Uu", "Ui").forEach { banned ->
                    radical.triggers.contains(banned) shouldBe false
                    radical.desc.contains(banned) shouldBe false
                }
            }

            test("SettingsCatalog 与 LuaToolsUiCatalog 同步：移除两行、保留 4 行") {
                val page = SettingsCatalog.page("extensions/lua")
                page shouldNotBe null
                val rows: List<RowSpec> = page!!.rows
                rows.map { it.id } shouldContainExactly listOf("lua.datetime", "lua.lunar", "lua.corrector", "lua.radical")
                rows.map { it.title } shouldContainExactly listOf("日期与时间", "农历节气", "错音提示", "拆字反查")
                rows.map { it.id } shouldNotContain "lua.calculator"
                rows.map { it.id } shouldNotContain "lua.number"
            }

            test("自带扩展词库界面隐藏 VV 颜文字（词库本身仍保留，不改 assets）") {
                val visible = DictFileBuilder.visibleBuiltinExtensions()
                visible.map { it.id } shouldContainExactly listOf("places", "famous", "artists")
                visible.map { it.id } shouldNotContain "kaomoji"
                // 词库数据与 import_tables 能力不变
                DictFileBuilder.BUILTIN_EXTENSIONS.map { it.id } shouldContain "kaomoji"
                // 搜索别名不再指向已移除的颜文字入口
                val builtinRow = SettingsCatalog.page("me/dicts")!!.rows.first { it.id == "dicts.builtin" }
                builtinRow.aliases shouldNotContain "颜文字"
            }
        }
    })
