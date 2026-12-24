/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.string.shouldContain

class BatteryOptimizationHelperTest :
    FunSpec({
        test("oemGuideFor 精准区分主流安卓品牌与最新系统省电路径") {
            BatteryOptimizationHelper.oemGuideFor("Xiaomi", "Redmi").let { (name, path) ->
                name shouldContain "HyperOS"
                path shouldContain "无限制"
                path shouldContain "自启动"
            }
            BatteryOptimizationHelper.oemGuideFor("OnePlus", "OnePlus").let { (name, path) ->
                name shouldContain "ColorOS"
                path shouldContain "允许完全后台行为"
            }
            BatteryOptimizationHelper.oemGuideFor("vivo", "iQOO").let { (name, path) ->
                name shouldContain "OriginOS"
                path shouldContain "允许后台高耗电"
            }
            // 荣耀必须优先于华为判断（部分老荣耀机型 manufacturer 可能含 HUAWEI）
            BatteryOptimizationHelper.oemGuideFor("HUAWEI", "HONOR").let { (name, path) ->
                name shouldContain "MagicOS"
                path shouldContain "应用启动管理"
            }
            BatteryOptimizationHelper.oemGuideFor("HUAWEI", "HUAWEI").let { (name, path) ->
                name shouldContain "HarmonyOS"
                path shouldContain "应用启动管理"
            }
            BatteryOptimizationHelper.oemGuideFor("samsung", "samsung").let { (name, path) ->
                name shouldContain "One UI"
                path shouldContain "不受限制"
            }
            BatteryOptimizationHelper.oemGuideFor("Meizu", "Meizu").let { (name, path) ->
                name shouldContain "Flyme"
                path shouldContain "允许后台运行"
            }
            BatteryOptimizationHelper.oemGuideFor("Google", "google").let { (name, path) ->
                name shouldContain "Pixel"
                path shouldContain "允许后台使用"
            }
            BatteryOptimizationHelper.oemGuideFor("Unknown", "Generic").let { (name, path) ->
                name shouldContain "当前设备"
                path shouldContain "不受限制"
            }
        }
    })
