/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 底层主输入面（与五轴模型 `ActiveSurface` 对齐，严格互斥：同一时刻只允许存在一个）。
 *
 * 保持纯 Kotlin（零 Android 依赖），后续 `HandwritingSurface` 或新语言键位可直接扩充枚举并由 JVM 单测覆盖。
 */
enum class BaseSurface {
    QWERTY_ZH,
    T9_ZH,
    QWERTY_EN,
    NUMBERS,
    PASSWORD_ALPHA,
    PASSWORD_NUMERIC,
    PASSWORD_NUMERIC_SHUFFLED,
    SYMBOLS,
}

/**
 * 上层覆盖面板（盖在 [BaseSurface] 之上，严格互斥，打开新面板时统一关闭其它覆盖层）。
 */
enum class OverlaySurface {
    CLIPBOARD,
    PHRASE,
    EMOJI,
    SYMBOL_PANEL,
    AI_ASSIST,
    COMMAND_MENU,
    KEYBOARD_SELECT,
    TEXT_EDIT,
}

/**
 * 输入法显示面纯路由器（零 Android 依赖，不包含任何 View 引用或 RIME 调用）。
 *
 * 所有基础层选择、数字返回栈规则与覆盖层互斥关系统一收口在此，杜绝 `WanwenImeService`
 * 中各按钮与生命周期回调各自写散落的 `if/when` 导致层栈打架或面板叠加。
 */
object ImeSurfaceRouter {
    /** 当前用户偏好的默认主键盘面（英文态优先回 26 键英文，避免九键英文退回死键盘） */
    fun defaultAlphaSurface(
        nineKey: Boolean,
        ascii: Boolean = false,
    ): BaseSurface =
        when {
            ascii -> BaseSurface.QWERTY_EN
            nineKey -> BaseSurface.T9_ZH
            else -> BaseSurface.QWERTY_ZH
        }

    /**
     * 按宿主输入框特征与中英状态解析唯一应展示的 [BaseSurface]。
     *
     * 优先级：
     * 1. 纯数字密码 + 乱序开关 → [BaseSurface.PASSWORD_NUMERIC_SHUFFLED]
     * 2. 纯数字密码 → [BaseSurface.PASSWORD_NUMERIC]
     * 3. 纯数字 → [BaseSurface.NUMBERS]
     * 4. 非数字密码/敏感框 → [BaseSurface.PASSWORD_ALPHA]
     * 5. 英文直出态（含邮箱/URL/用户手动切英） → [BaseSurface.QWERTY_EN]
     * 6. 九键偏好 → [BaseSurface.T9_ZH]
     * 7. 默认 → [BaseSurface.QWERTY_ZH]
     */
    fun resolveBaseSurface(
        numeric: Boolean,
        sensitive: Boolean,
        passwordShuffleDigits: Boolean,
        ascii: Boolean,
        nineKey: Boolean,
    ): BaseSurface =
        when {
            numeric && sensitive && passwordShuffleDigits -> BaseSurface.PASSWORD_NUMERIC_SHUFFLED
            numeric && sensitive -> BaseSurface.PASSWORD_NUMERIC
            numeric -> BaseSurface.NUMBERS
            sensitive -> BaseSurface.PASSWORD_ALPHA
            ascii -> BaseSurface.QWERTY_EN
            nineKey -> BaseSurface.T9_ZH
            else -> BaseSurface.QWERTY_ZH
        }

    /** 是否应把数字层压入返回栈：仅在非纯数字输入框手动切到数字键盘时允许返回回字母/九键 */
    fun shouldPushNumbersBackLayer(
        enteringNumbers: Boolean,
        fieldIsNumeric: Boolean,
    ): Boolean = enteringNumbers && !fieldIsNumeric

    /** 打开 [opening] 之前必须关闭的其它覆盖面板集合（确保严格互斥不叠加） */
    fun exclusiveOverlaysToClose(opening: OverlaySurface): Set<OverlaySurface> =
        OverlaySurface.entries.filterTo(LinkedHashSet()) { it != opening }
}
