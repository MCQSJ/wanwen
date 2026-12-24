/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.ui2.WanwenTheme

/**
 * 输入法键盘窗的唯一取色入口。
 *
 * 键盘是 **View 自绘**（不是 ui2 的 Compose-free 组件树），但颜色只允许来自这里——
 * 这里再全部指向 [WanwenTheme]（App 与输入法同一套 1A2B3A token）。
 * 规则：IME 的 Kotlin 文件里不得出现颜色字面量；要新色先加到 `WanwenTheme`，再在这里取。
 *
 * 与设计文档的对应：
 * - 画布 [canvas] = `surface.canvas`；键帽 [keyCap] = `Key` 层「白 94%」；
 * - 功能键 [functionCap] = `surface.sunken` 系（比画布深一档，否则功能键在画布上会消失）；
 * - 玻璃 [glass] / [glassEdge] = `GlassBar` 配方，只给顶栏、候选槽、面板头；
 * - 强调只做面（[accent]）与字（[accentText]），主行动用黑底白字（[primaryCap]）。
 */
object ImeTheme {
    // ---- 面 ----

    /** 键盘画布 = `surface.canvas` */
    val canvas: Int get() = WanwenTheme.canvas

    /** 键盘专用画布：比页面画布暗一档，白键帽 / 工具栏才立得住 */
    val keyboardCanvas: Int get() = WanwenTheme.keyboardCanvas

    /** 卡片 / 菜单格 / 面板内容底 = `surface.card` */
    val card: Int get() = WanwenTheme.card

    /**
     * 候选槽 / 候选展开层的底 = `surface.card`（纯白不透明）。
     *
     * 与 [glass] 分开取：玻璃给顶栏（品牌面），候选这一条要压在任何背景上都读得清。
     */
    val candidateSurface: Int get() = WanwenTheme.card

    /** 凹面 = `surface.sunken`（按下态、面板左栏、分段槽） */
    val sunken: Int get() = WanwenTheme.sunken

    /** 键帽：100% 纯白，不透底色发灰 */
    val keyCap: Int get() = WanwenTheme.keyCap

    /** 键帽按下：干净冷浅灰（#DCE0E6） */
    val keyCapPressed: Int get() = WanwenTheme.keyCapPressed

    /** 功能键键帽：明确深一档的冷灰（#D5D9E0） */
    val functionCap: Int get() = WanwenTheme.functionCap

    /** 功能键按下：更深一档冷灰（#C3C8D1） */
    val functionCapPressed: Int get() = WanwenTheme.functionCapPressed

    /** 主行动底（动作型回车、数字层返回键）：黑底白字，一屏只有一处 */
    val primaryCap: Int get() = WanwenTheme.ink

    /** 主行动按下 */
    val primaryCapPressed: Int get() = WanwenTheme.pressedInk

    /** 主行动上的字 */
    val onPrimary: Int get() = WanwenTheme.onInk

    /** 发丝线 */
    val line: Int get() = WanwenTheme.line

    /** 真边界（面板分栏、焦点） */
    val lineStrong: Int get() = WanwenTheme.lineStrong

    /** 玻璃底：白 68%（顶栏 / 候选槽 / 面板头） */
    val glass: Int get() = WanwenTheme.glass

    /** 玻璃 1px 内高光 */
    val glassEdge: Int get() = WanwenTheme.glassEdge

    // ---- 字与图标 ----

    /** 主文字 / 主图标 */
    val ink: Int get() = WanwenTheme.ink

    /** 副行、拼音、右值、未选中 */
    val inkSecondary: Int get() = WanwenTheme.inkSecondary

    /** 凹底上的文字 */
    val inkSunken: Int get() = WanwenTheme.inkSunken

    /** 只做图形，不承载文字 */
    val inkTertiary: Int get() = WanwenTheme.inkTertiary

    /** 强调色「面」 */
    val accent: Int get() = WanwenTheme.accent

    /** 强调色「字」 */
    val accentText: Int get() = WanwenTheme.accentText

    /** 强调色按下态：稍深一档（动作型回车） */
    val accentPressed: Int get() = WanwenTheme.accentPressed

    /** 选中底 / 浅绿提示底 */
    val accentSoft: Int get() = WanwenTheme.accentSoft

    /** 错误 */
    val danger: Int get() = WanwenTheme.dangerText

    /** 危险动作的浅红底（「全部清空」按钮）：只在需要和普通动作分开时用 */
    val dangerSoft: Int get() = WanwenTheme.dangerSoft

    /** 键帽投影：画布变深后稍微加一点，键帽下沿仍有 3–4px 的渐隐 */
    val keyShadow: Int = alphaOver(0.09f, WanwenTheme.ink)

    /** 投影外圈 */
    val keyShadowSoft: Int = alphaOver(0.05f, WanwenTheme.ink)

    /** 键帽 1dp 描边：让白键帽在暖灰画布上有明确边界（不是卡片，可以有边界） */
    val keyOutline: Int = alphaOver(0.08f, WanwenTheme.ink)

    /** 白 alpha 合成：`white(0.94f)` = 白 94%（out of 255，四舍五入） */
    fun white(alpha: Float): Int = (((alpha * 255f).toInt() and 0xFF) shl 24) or 0xFFFFFF

    /** 取某色的 alpha 版本（保持 RGB） */
    fun alphaOver(
        alpha: Float,
        color: Int,
    ): Int = (((alpha * 255f).toInt() and 0xFF) shl 24) or (color and 0xFFFFFF)
}
