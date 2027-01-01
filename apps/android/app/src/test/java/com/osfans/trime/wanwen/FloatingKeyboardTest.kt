/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

/**
 * 悬浮键盘的四条判据（权限 / 开关幂等 / 位置夹取 / 无连接拒键）。
 *
 * 都是纯函数：不碰 `WindowManager`、不碰 `Settings.canDrawOverlays`，
 * 所以能在这台机器上直接跑，不需要模拟器。
 */
class FloatingKeyboardTest :
    FunSpec({
        context("权限状态") {
            test("权限 + 窗口都在才算开：本地布尔值不能单独把开关点亮") {
                FloatingKeyboardRules.isOn(canDrawOverlays = true, showing = true) shouldBe true
                FloatingKeyboardRules.isOn(canDrawOverlays = false, showing = true) shouldBe false
                FloatingKeyboardRules.isOn(canDrawOverlays = true, showing = false) shouldBe false
            }

            test("设置页说明按事实说话：未授权 / 未运行 / 已浮 / 未开") {
                FloatingKeyboardRules.statusLine(canDrawOverlays = false, available = true, showing = false) shouldContain "未授权"
                FloatingKeyboardRules.statusLine(canDrawOverlays = true, available = false, showing = false) shouldContain "未运行"
                FloatingKeyboardRules.statusLine(canDrawOverlays = true, available = true, showing = true) shouldContain "已浮"
                FloatingKeyboardRules.statusLine(canDrawOverlays = true, available = true, showing = false) shouldContain "浮在其他应用上方"
            }

            test("没有权限时说明里绝不出现「已浮在屏幕上」") {
                val line = FloatingKeyboardRules.statusLine(canDrawOverlays = false, available = true, showing = true)
                line shouldContain "未授权"
                line shouldNotContain "已浮"
            }
        }

        context("位置夹取") {
            val screenW = 1080
            val screenH = 2400
            val width = 900
            val height = 700
            val margin = 24

            test("已经在屏幕内：一个像素都不动") {
                FloatingKeyboardGeometry.clamp(100, 200, width, height, screenW, screenH, margin).toList() shouldBe
                    listOf(100, 200)
            }

            test("拖出右边 / 下边：夹回到屏幕内并留 margin") {
                val pos = FloatingKeyboardGeometry.clamp(900, 2300, width, height, screenW, screenH, margin)
                pos[0] shouldBe screenW - width - margin
                pos[1] shouldBe screenH - height - margin
            }

            test("拖出左边 / 上边：夹回 margin，不出现负数") {
                val pos = FloatingKeyboardGeometry.clamp(-500, -80, width, height, screenW, screenH, margin)
                pos[0] shouldBe margin
                pos[1] shouldBe margin
            }

            test("窗口比屏幕还大：退化成 margin，不把窗口甩到屏幕外") {
                val pos = FloatingKeyboardGeometry.clamp(300, 300, screenW + 400, screenH + 400, screenW, screenH, margin)
                pos[0] shouldBe margin
                pos[1] shouldBe margin
            }

            test("默认位置：水平居中、离底边一个 bottomGap，且一定在屏幕内") {
                val pos =
                    FloatingKeyboardGeometry.defaultPosition(
                        width,
                        height,
                        screenW,
                        screenH,
                        margin,
                        bottomGap = 180,
                    )
                pos[0] shouldBe (screenW - width) / 2
                pos[1] shouldBe screenH - height - 180
                (pos[0] >= margin) shouldBe true
                (pos[1] >= margin) shouldBe true
            }

            test("默认位置不压底部输入区：留白 ≥ 屏高 30%（聊天框与发送键要看得见）") {
                val gap = maxOf((120f * 2.625f).toInt(), (screenH * 0.30f).toInt())
                val pos =
                    FloatingKeyboardGeometry.defaultPosition(width, height, screenW, screenH, margin, gap)
                // 窗口底边 ≤ 屏高 - 留白：底部那一条留给输入框
                (pos[1] + height) shouldBe (screenH - gap)
            }

            test("默认位置在小屏上也会被夹住（bottomGap 再大也不出屏）") {
                val pos =
                    FloatingKeyboardGeometry.defaultPosition(
                        width = 900,
                        height = 2200,
                        screenWidth = 1080,
                        screenHeight = 2400,
                        margin = 24,
                        bottomGap = 400,
                    )
                pos[1] shouldBe 24
            }
        }

        context("开关幂等") {
            test("已开再点开 = 什么都不做（不重建窗口、位置不回默认）") {
                FloatingKeyboardRules.toggleAction(requested = true, showing = true, canDrawOverlays = true) shouldBe
                    FloatingToggle.NONE
            }

            test("已关再点关 = 什么都不做") {
                FloatingKeyboardRules.toggleAction(requested = false, showing = false, canDrawOverlays = true) shouldBe
                    FloatingToggle.NONE
            }

            test("未开 → 开 = 加窗口；已开 → 关 = 移窗口") {
                FloatingKeyboardRules.toggleAction(requested = true, showing = false, canDrawOverlays = true) shouldBe
                    FloatingToggle.SHOW
                FloatingKeyboardRules.toggleAction(requested = false, showing = true, canDrawOverlays = true) shouldBe
                    FloatingToggle.HIDE
            }

            test("没授权时点开只跳授权页，不许先显示成开") {
                FloatingKeyboardRules.toggleAction(requested = true, showing = false, canDrawOverlays = false) shouldBe
                    FloatingToggle.REQUEST_PERMISSION
                // 没权限、窗口也没开：点「关」不该把人送去授权页
                FloatingKeyboardRules.toggleAction(requested = false, showing = false, canDrawOverlays = false) shouldBe
                    FloatingToggle.NONE
            }
        }

        context("无输入连接时拒绝按键") {
            test("窗口在、连接在：收键") {
                FloatingKeyboardRules.acceptKey(showing = true, hasConnection = true) shouldBe true
            }

            test("没有输入连接：一个键都不许上屏（不能看起来打了、其实没上）") {
                FloatingKeyboardRules.acceptKey(showing = true, hasConnection = false) shouldBe false
            }

            test("窗口根本不在：也不收键") {
                FloatingKeyboardRules.acceptKey(showing = false, hasConnection = true) shouldBe false
                FloatingKeyboardRules.acceptKey(showing = false, hasConnection = false) shouldBe false
            }
        }

        context("横屏浮窗尺寸（T-200：半屏、右对齐、不贴底）") {
            val density = 2.75f
            val margin = (FloatingKeyboardSpec.WINDOW_MARGIN_DP * density).toInt()

            test("横屏宽度 ≈ 屏宽 58%（搜狗横屏浮窗口径 0.56–0.60）") {
                val screenW = 2400
                val width = FloatingKeyboardSize.width(screenW, landscape = true, density = density, marginPx = margin)
                val ratio = width.toFloat() / screenW
                println("READOUT FLOAT landscape width=${width}px ratio=${"%.3f".format(ratio)}")
                (ratio in 0.56f..0.60f) shouldBe true
            }

            test("大屏封顶 520dp：折叠屏 / 平板不随屏宽线性放大") {
                val screenW = 3600
                val width = FloatingKeyboardSize.width(screenW, landscape = true, density = density, marginPx = margin)
                (width <= (FloatingKeyboardSpec.LANDSCAPE_MAX_WIDTH_DP * density).toInt()) shouldBe true
            }

            test("竖屏手动浮窗仍可较宽（0.92 口径不变）") {
                val screenW = 1080
                val width = FloatingKeyboardSize.width(screenW, landscape = false, density = density, marginPx = margin)
                (width.toFloat() / screenW >= 0.90f) shouldBe true
            }

            test("横屏默认落点贴右、离底边 ≥24dp") {
                val screenW = 2400
                val screenH = 1080
                val width = FloatingKeyboardSize.width(screenW, true, density, margin)
                val height = 700
                val bottomGap = (FloatingKeyboardSpec.LANDSCAPE_BOTTOM_GAP_DP * density).toInt()
                val pos =
                    FloatingKeyboardSize.defaultPosition(
                        width, height, screenW, screenH, margin, bottomGap, alignRight = true,
                    )
                println("READOUT FLOAT pos=${pos[0]},${pos[1]} size=${width}x$height bottomGap=${screenH - (pos[1] + height)}px")
                pos[0] shouldBe screenW - width - margin
                (screenH - (pos[1] + height) >= bottomGap) shouldBe true
            }

            test("竖屏默认落点仍水平居中（手动浮窗不被横屏口径带跑）") {
                val screenW = 1080
                val width = FloatingKeyboardSize.width(screenW, false, density, margin)
                val pos =
                    FloatingKeyboardSize.defaultPosition(width, 700, screenW, 2400, margin, 800, alignRight = false)
                pos[0] shouldBe (screenW - width) / 2
            }

            test("缩放比例生效且受上下限夹取（0.82–1.22）") {
                val screenW = 2400
                val base = FloatingKeyboardSize.width(screenW, landscape = true, density = density, marginPx = margin, scale = 1.0f)
                val small = FloatingKeyboardSize.width(screenW, landscape = true, density = density, marginPx = margin, scale = 0.85f)
                val large = FloatingKeyboardSize.width(screenW, landscape = true, density = density, marginPx = margin, scale = 1.20f)
                val clampedLow = FloatingKeyboardSize.width(screenW, landscape = true, density = density, marginPx = margin, scale = 0.20f)
                val minValid = FloatingKeyboardSize.width(screenW, landscape = true, density = density, marginPx = margin, scale = FloatingKeyboardSpec.MIN_SCALE)
                (small < base) shouldBe true
                (large > base) shouldBe true
                clampedLow shouldBe minValid
            }

            test("横屏分体键盘：左右两半中间留足拇指间隙、零重叠且带左右双空格") {
                val boxes = KeyLayout.lettersSplit.placeBoxes(widthPx = 2400f, heightPx = 620f, density = density)
                val tBox = boxes.first { it.key.label == "t" }
                val yBox = boxes.first { it.key.label == "y" }
                val centerGap = yBox.left - tBox.right
                (centerGap >= 96f * density) shouldBe true

                val spaces = boxes.filter { it.key.action is KeyAction.Space }
                spaces.size shouldBe 2
                (spaces[1].left - spaces[0].right >= 96f * density) shouldBe true

                // 同行所有键严格不重叠
                val byRow = boxes.groupBy { it.top }
                for ((_, rowBoxes) in byRow) {
                    val sorted = rowBoxes.sortedBy { it.left }
                    for (i in 0 until sorted.size - 1) {
                        (sorted[i].right <= sorted[i + 1].left + 0.5f) shouldBe true
                    }
                }

                // 5 排密码分体键盘同样保留双空格与中间分体空隙
                val pwdBoxes = KeyLayout.passwordLettersSplit.placeBoxes(widthPx = 2400f, heightPx = 720f, density = density)
                pwdBoxes.count { it.key.action is KeyAction.Space } shouldBe 2
                val n5 = pwdBoxes.first { it.key.label == "5" }
                val n6 = pwdBoxes.first { it.key.label == "6" }
                (n6.left - n5.right >= 96f * density) shouldBe true
            }
        }

        context("横屏自动悬浮策略") {
            test("横屏 + 有权限 + 开关开 + 没显示 → 自动弹") {
                FloatingLandscapePolicy.shouldAutoShow(
                    landscape = true, permission = true, setting = true, showing = false,
                ) shouldBe true
            }

            test("没权限 / 用户关过 / 已经显示 → 都不弹（没权限不弹授权页）") {
                FloatingLandscapePolicy.shouldAutoShow(true, false, true, false) shouldBe false
                FloatingLandscapePolicy.shouldAutoShow(true, true, false, false) shouldBe false
                FloatingLandscapePolicy.shouldAutoShow(true, true, true, true) shouldBe false
                FloatingLandscapePolicy.shouldAutoShow(false, true, true, false) shouldBe false
            }

            test("竖屏只收自动开的那个；手动开的保留（不在横竖屏之间抖）") {
                FloatingLandscapePolicy.shouldHideOnPortrait(landscape = false, showing = true, byAuto = true) shouldBe true
                FloatingLandscapePolicy.shouldHideOnPortrait(landscape = false, showing = true, byAuto = false) shouldBe false
                FloatingLandscapePolicy.shouldHideOnPortrait(landscape = true, showing = true, byAuto = true) shouldBe false
            }

            test("用户在键盘选择里关掉 → 设置落 false，自动逻辑不再弹回来") {
                FloatingLandscapePolicy.settingAfterToggle(showNow = false, current = true) shouldBe false
            }

            test("输入框重新聚焦：用户悬浮偏好跨会话恢复，横屏自动按策略恢复，无权限静默回退") {
                FloatingLandscapePolicy.shouldShowOnStart(
                    landscape = false, permission = true, setting = true, showing = false, userPreferred = true,
                ) shouldBe true
                FloatingLandscapePolicy.shouldShowOnStart(
                    landscape = true, permission = true, setting = true, showing = false, userPreferred = false,
                ) shouldBe true
                FloatingLandscapePolicy.shouldShowOnStart(
                    landscape = false, permission = true, setting = false, showing = false, userPreferred = false,
                ) shouldBe false
                FloatingLandscapePolicy.shouldShowOnStart(
                    landscape = true, permission = false, setting = true, showing = false, userPreferred = true,
                ) shouldBe false
                FloatingLandscapePolicy.shouldShowOnStart(
                    landscape = true, permission = true, setting = true, showing = true, userPreferred = true,
                ) shouldBe false
            }
            test("F2：没有活动输入会话时，横屏 + 权限 + 开关全开也绝不弹出") {
                FloatingLandscapePolicy.shouldShowOnStart(
                    landscape = true,
                    permission = true,
                    setting = true,
                    showing = false,
                    userPreferred = true,
                    inputViewLive = false,
                ) shouldBe false
                FloatingLandscapePolicy.shouldAutoShow(
                    landscape = true,
                    permission = true,
                    setting = true,
                    showing = false,
                    inputViewLive = false,
                ) shouldBe false
            }

            test("F2：关闭浮窗先直接 hide 窗口，再收起输入法") {
                val calls = ArrayList<String>()
                FloatingKeyboardClose.perform(
                    hideWindow = { calls += "hideWindow" },
                    hideIme = { calls += "hideIme" },
                )
                calls shouldBe listOf("hideWindow", "hideIme")
            }

            test("输入会话结束：显示中的浮窗一律隐藏，不留僵尸窗") {
                FloatingLandscapePolicy.shouldHideOnSessionEnd(showing = true) shouldBe true
                FloatingLandscapePolicy.shouldHideOnSessionEnd(showing = false) shouldBe false
            }

            test("横屏自动悬浮默认开") {
                com.osfans.trime.wanwen.WanwenSettings.DEFAULT_LANDSCAPE_AUTO_FLOATING shouldBe true
            }
        }
    })
