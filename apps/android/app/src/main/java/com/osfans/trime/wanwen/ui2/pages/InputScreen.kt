/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.view.Gravity
import android.view.SoundEffectConstants
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.wanwen.HapticEngine
import com.osfans.trime.wanwen.HapticMode
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.DeployRunner
import com.osfans.trime.wanwen.config.PinyinScheme
import com.osfans.trime.wanwen.ui2.*
import com.osfans.trime.wanwen.ui2.model.HapticBuckets

/**
 * 输入 Tab：极简 3 组结构（输入与外观 / 手感与反馈 / 智能与手势）。
 * 预览、布局、配色、字样与尺寸已全部收拢至二级工作室页 `AppearanceScreen`（`keyboard/appearance`）。
 */
class InputScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard", isRoot = true) {
    private val settings = host.settings

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        column.addView(ctx.pageTitle("输入"))

        val scheme = runCatching { ConfigEngine.current(ctx).pinyinScheme }.getOrDefault(PinyinScheme.FULL)

        // 1. 输入与外观
        column.addView(ctx.sectionHeader("输入与外观"), fullWidth(0))
        val coreCard = HyperCardGroup(ctx)
        val schemes = PinyinScheme.entries
        coreCard.addView(
            ctx.hyperDropdownRow(
                "拼音方案",
                scheme.label,
                schemes.map { it.label },
                schemes.indexOf(scheme),
                badgeIcon = WanwenIcon.TYPE,
                badgeColor = WanwenTheme.jellyViolet,
            ) { idx ->
                val target = schemes[idx]
                if (target != scheme) applyScheme(target)
            },
            fullWidth(0),
        )
        coreCard.addNavRow(
            title = "外观与布局",
            subtitle = "自定义键盘布局与外观样式",
            badgeIcon = WanwenIcon.SLIDERS,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = { host.navigate("keyboard/appearance") },
        )
        column.addView(coreCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 2. 手感与反馈
        column.addView(ctx.sectionHeader("手感与反馈"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val feedbackCard = HyperCardGroup(ctx)
        val systemHapticOff = HapticEngine.isSystemHapticDisabled(ctx)
        val hapticSub =
            if (settings.hapticMode != HapticMode.NONE && systemHapticOff) {
                "系统「触摸反馈」已关闭，按键振动可能不生效"
            } else {
                null
            }
        val hapticSeg =
            feedbackCard.addSegmentedBlock(
                title = "振动反馈",
                subtitle = hapticSub,
                badgeIcon = WanwenIcon.VIBRATE,
                badgeColor = WanwenTheme.jellyViolet,
                items = HapticBuckets.labels,
                selected = HapticBuckets.bucket(settings.hapticMode),
            ) { _ -> }
        hapticSeg.setItems(HapticBuckets.labels, HapticBuckets.bucket(settings.hapticMode)) { idx ->
            val mode = HapticBuckets.mode(idx)
            settings.hapticMode = mode
            HapticEngine.perform(ctx, hapticSeg, mode)
        }
        feedbackCard.addSwitchRow(
            title = "振动兼容模式",
            subtitle = "部分机型无振动时开启",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellySlate,
            checked = settings.hapticCompatMode,
        ) { on ->
            settings.hapticCompatMode = on
            HapticEngine.setCompatMode(on)
            if (settings.hapticMode != HapticMode.NONE) {
                HapticEngine.perform(ctx, feedbackCard, settings.hapticMode)
            }
        }
        feedbackCard.addSwitchRow(
            title = "按键气泡",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyGreen,
            checked = settings.bubbleEnabled,
        ) { settings.bubbleEnabled = it }
        feedbackCard.addSwitchRow(
            title = "按键音效",
            badgeIcon = WanwenIcon.FLAME,
            badgeColor = WanwenTheme.jellyAmber,
            checked = settings.keySoundEnabled,
        ) { on ->
            settings.keySoundEnabled = on
            if (on) feedbackCard.playSoundEffect(SoundEffectConstants.CLICK)
        }
        column.addView(feedbackCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 3. 智能与手势
        column.addView(ctx.sectionHeader("智能与手势"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val smartCard = HyperCardGroup(ctx)
        smartCard.addNavRow(
            title = "触控增强",
            subtitle = "提升按键命中率并减少误触",
            badgeIcon = WanwenIcon.DEVICE,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = { host.navigate("keyboard/touch") },
        )
        smartCard.addNavRow(
            title = "智能纠错与预测",
            subtitle = "提升拼写纠错与候选联想准确度",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyViolet,
            onClick = { host.navigate("keyboard/smart") },
        )
        smartCard.addNavRow(
            title = "快捷手势与安全",
            subtitle = "配置滑动手势与密码输入安全",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellyCoral,
            onClick = { host.navigate("keyboard/gestures") },
        )
        column.addView(smartCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun applyScheme(scheme: PinyinScheme) {
        val appCtx = ctx.applicationContext
        val screenRef = java.lang.ref.WeakReference(this)
        host.toast("正在应用${scheme.label}")
        Thread({
            val written = ConfigEngine.setPinyinScheme(scheme, appCtx)
            if (written.isSuccess) DeployRunner.deploy(appCtx)
            val screen = screenRef.get() ?: return@Thread
            screen.host.activity.runOnUiThread {
                if (!screen.host.activity.isDestroyed && !screen.host.activity.isFinishing) {
                    screen.host.toast(if (written.isSuccess) "已切换为${scheme.label}" else "切换失败")
                    screen.rebuild()
                }
            }
        }, "wanwen-apply-scheme").apply { isDaemon = true }.start()
    }
}
