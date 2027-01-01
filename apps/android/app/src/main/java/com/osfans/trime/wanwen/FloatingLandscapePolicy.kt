/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 横屏自动悬浮的**纯策略**（JVM 单测直接断言，不碰 `WindowManager` / `Settings`）。
 *
 * 三条硬口径：
 * 1. **只在横屏自动开**，而且要求「输入会话活着 + 有权限 + 用户没关掉 + 现在没开」四件事同时成立；
 * 2. **没权限就退回普通键盘**，绝不弹授权页（授权是用户在设置里按的，不在打字时弹）；
 * 3. 竖屏只收起**自动开的**那一个：用户手动在竖屏开的浮窗，转来转去也留着（不来回抖）。
 */
object FloatingLandscapePolicy {
    /**
     * 现在该不该弹浮窗（输入框重新获得焦点 / 旋屏时调用）。
     *
     * 两条独立来源取并集：
     * - `userPreferred`：用户主动开启过悬浮（跨输入框记得他的选择）；
     * - `landscape && setting`：横屏自动悬浮（有权限才生效，默认开）。
     * 无权限一律不弹，静默回退普通键盘。
     */
    fun shouldShowOnStart(
        landscape: Boolean,
        permission: Boolean,
        setting: Boolean,
        showing: Boolean,
        userPreferred: Boolean,
        inputViewLive: Boolean = true,
    ): Boolean = inputViewLive && !showing && permission && (userPreferred || (landscape && setting))

    /** 兼容旧调用：只按横屏自动策略判断 */
    fun shouldAutoShow(
        landscape: Boolean,
        permission: Boolean,
        setting: Boolean,
        showing: Boolean,
        inputViewLive: Boolean = true,
    ): Boolean =
        shouldShowOnStart(
            landscape,
            permission,
            setting,
            showing,
            userPreferred = false,
            inputViewLive = inputViewLive,
        )

    /** 输入会话结束（窗口隐藏 / finishInput / finishInputView）：显示中的浮窗必须立刻收起 */
    fun shouldHideOnSessionEnd(showing: Boolean): Boolean = showing

    /**
     * 竖屏时该不该把浮窗收掉。
     *
     * 只收**自动开的**（[byAuto] = true）；手动开的保留 —— 否则用户自己摆好的浮窗
     * 一旋屏就消失，再旋回来又弹一个，看起来像在抖。
     */
    fun shouldHideOnPortrait(
        landscape: Boolean,
        showing: Boolean,
        byAuto: Boolean,
    ): Boolean = !landscape && showing && byAuto

    /**
     * 用户点了「悬浮键盘」那一项之后该把它当成什么。
     *
     * 开 → 关：设置置 false（留在普通键盘，自动逻辑不再弹回来）；
     * 关 → 开：设置置 true 并显示（用户在横屏手动打开时，不该被下一轮自动逻辑判成「多余」）。
     */
    fun settingAfterToggle(
        showNow: Boolean,
        current: Boolean,
    ): Boolean = if (showNow) current else false
}
