/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.view.Gravity
import android.view.SoundEffectConstants
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.wanwen.FloatingKeyboardPermission
import com.osfans.trime.wanwen.HapticEngine
import com.osfans.trime.wanwen.OneHandSetting
import kotlin.math.roundToInt
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.DeployRunner
import com.osfans.trime.wanwen.config.InsertRegistry
import com.osfans.trime.wanwen.config.PinyinScheme
import com.osfans.trime.wanwen.ui2.*
import com.osfans.trime.wanwen.ui2.model.HapticBuckets

/** 输入 Tab：紧凑实时预览 + 方案布局 + 触控/纠错入口 + 外观反馈（四页统一 32dp 彩色徽章） */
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
        val preview = KbdPreview(ctx, compact = true)
        val previewHeader =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        previewHeader.addView(
            ctx.sectionHeader("实时预览"),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        previewHeader.addView(
            ctx.text(
                "${if (settings.nineKey) "9 键" else "26 键"}，${scheme.label}",
                WanwenTheme.caption,
                WanwenTheme.inkTertiary,
            ).apply { setPadding(0, 0, ctx.dp(4), 0) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        column.addView(previewHeader, fullWidth(ctx.dp(4)))
        column.addView(preview, fullWidth(ctx.dp(8)))

        // 1. 方案与布局
        column.addView(ctx.sectionHeader("方案与布局"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val layoutCard = HyperCardGroup(ctx)
        val schemes = PinyinScheme.entries
        layoutCard.addView(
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
        val layoutSeg = Segmented(ctx)
        layoutSeg.setItems(listOf("26 键", "9 键"), if (settings.nineKey) 1 else 0) { idx ->
            val nextNine = idx == 1
            if (settings.nineKey != nextNine) {
                settings.nineKey = nextNine
                rebuild()
            }
        }
        layoutCard.addBlock(
            segmentedBlock(
                title = "键盘布局",
                badgeIcon = WanwenIcon.KEYBOARD,
                badgeColor = WanwenTheme.jellyBlue,
                segmented = layoutSeg,
            ),
            topMargin = WanwenTheme.S2,
        )
        if (!settings.nineKey) {
            val numSwitch = WenSwitch(settings.numberRow) {
                settings.numberRow = it
                preview.refresh()
            }
            layoutCard.addAlignedRow(
                "独立数字行",
                badgeIcon = WanwenIcon.LAYOUT_GRID,
                badgeColor = WanwenTheme.jellyAmber,
                trailing = numSwitch,
            )
        }
        val shuffleSwitch = WenSwitch(settings.passwordShuffleDigits) {
            settings.passwordShuffleDigits = it
        }
        layoutCard.addAlignedRow(
            title = "数字密码乱序键盘",
            subtitle = "输入数字密码时随机打乱 0–9 键位，防止旁观窥屏",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellyBlue,
            trailing = shuffleSwitch,
        )
        val handOptions = listOf("关闭", "左手", "右手")
        val handIdx =
            when (settings.oneHand) {
                OneHandSetting.LEFT -> 1
                OneHandSetting.RIGHT -> 2
                else -> 0
            }
        val handSeg = Segmented(ctx)
        handSeg.setItems(handOptions, handIdx) { idx ->
            val next =
                when (idx) {
                    1 -> OneHandSetting.LEFT
                    2 -> OneHandSetting.RIGHT
                    else -> OneHandSetting.OFF
                }
            if (settings.oneHand != next) {
                settings.oneHand = next
                preview.refresh()
            }
        }
        layoutCard.addBlock(
            segmentedBlock(
                title = "单手模式",
                badgeIcon = WanwenIcon.MOVE,
                badgeColor = WanwenTheme.jellyGreen,
                segmented = handSeg,
            ),
            topMargin = WanwenTheme.S2,
        )
        val canOverlay = FloatingKeyboardPermission.canDraw(ctx)
        val floatSub =
            when {
                !canOverlay -> "未授权悬浮窗权限，点击配置"
                settings.landscapeAutoFloating -> "横屏自动悬浮已开启，缩放 ${(settings.floatingScale * 100f).roundToInt()}%"
                else -> "横屏自动悬浮已关闭，可调整大小与边距"
            }
        layoutCard.addAlignedRow(
            title = "悬浮键盘",
            subtitle = floatSub,
            badgeIcon = WanwenIcon.LAYERS,
            badgeColor = WanwenTheme.jellyViolet,
            onClick = { host.navigate("keyboard/floating") },
        )
        val splitSwitch = WenSwitch(settings.landscapeSplitKeyboard) { settings.landscapeSplitKeyboard = it }
        layoutCard.addAlignedRow(
            title = "横屏分体键盘",
            subtitle = "横屏非悬浮时将按键分置左右两侧，双手横握拇指更顺手",
            badgeIcon = WanwenIcon.KEYBOARD,
            badgeColor = WanwenTheme.jellyBlue,
            trailing = splitSwitch,
        )
        column.addView(layoutCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 2. 智能输入与触控
        column.addView(ctx.sectionHeader("智能输入与触控"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val smartCard = HyperCardGroup(ctx)
        val touchSub =
            buildString {
                append(
                    when {
                        settings.touchBias -> "已开启（动态偏置）"
                        settings.touchEnhance -> "已开启（热区增强）"
                        else -> "已关闭"
                    },
                )
                if (settings.touchGuard) append("，误触防护已开")
            }
        smartCard.addAlignedRow(
            title = "触控增强",
            subtitle = touchSub,
            badgeIcon = WanwenIcon.DEVICE,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = { host.navigate("keyboard/touch") },
        )
        val cfg = runCatching { ConfigEngine.current(ctx) }.getOrNull()
        val corrOn = cfg?.correction ?: settings.correction
        val predOn = cfg?.isInsertOn(InsertRegistry.PREDICT) ?: settings.prediction
        val smartSub =
            (if (corrOn) "纠错已开启" else "纠错已关闭") + "，" +
                (if (predOn) "联想已开启" else "联想已关闭")
        smartCard.addAlignedRow(
            title = "智能纠错与预测",
            subtitle = smartSub,
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyViolet,
            onClick = { host.navigate("keyboard/smart") },
        )
        column.addView(smartCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        // 3. 外观与反馈
        column.addView(ctx.sectionHeader("外观与反馈"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val keyCard = HyperCardGroup(ctx)
        keyCard.addAlignedRow(
            title = "外观与键盘高度",
            subtitle = "键高 ${settings.keyboardHeightDp}dp",
            badgeIcon = WanwenIcon.SLIDERS,
            badgeColor = WanwenTheme.jellyBlue,
        ) { host.navigate("keyboard/appearance") }
        val bubbleSwitch = WenSwitch(settings.bubbleEnabled) { settings.bubbleEnabled = it }
        keyCard.addAlignedRow(
            title = "按键气泡",
            subtitle = "按下字母键时在键帽上方弹出提示浮卡",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyGreen,
            trailing = bubbleSwitch,
        )
        val soundSwitch =
            WenSwitch(settings.keySoundEnabled) { on ->
                settings.keySoundEnabled = on
                if (on) keyCard.playSoundEffect(SoundEffectConstants.CLICK)
            }
        keyCard.addAlignedRow(
            title = "按键音效",
            subtitle = "开启时即时试听按键反馈音",
            badgeIcon = WanwenIcon.FLAME,
            badgeColor = WanwenTheme.jellyAmber,
            trailing = soundSwitch,
        )
        val hapticLabels = HapticBuckets.labels
        val hapticIdx = HapticBuckets.bucket(settings.hapticMode)
        val hapticSeg = Segmented(ctx)
        hapticSeg.setItems(hapticLabels, hapticIdx) { idx ->
            val mode = HapticBuckets.mode(idx)
            settings.hapticMode = mode
            // 切换档位立即按所选强度触发真实触感反馈，所见即所得
            HapticEngine.perform(ctx, hapticSeg, mode)
        }
        keyCard.addBlock(
            segmentedBlock(
                title = "振动反馈",
                subtitle = "点选档位即可实时感受震动强度",
                badgeIcon = WanwenIcon.VIBRATE,
                badgeColor = WanwenTheme.jellyViolet,
                segmented = hapticSeg,
            ),
            topMargin = WanwenTheme.S2,
        )
        val spaceSlide = WenSwitch(settings.spaceSlideCursor) { settings.spaceSlideCursor = it }
        keyCard.addAlignedRow(
            "空格滑动光标",
            badgeIcon = WanwenIcon.MOVE,
            badgeColor = WanwenTheme.jellyGreen,
            trailing = spaceSlide,
        )
        val backspaceSlide = WenSwitch(settings.backspaceSwipeDelete) { settings.backspaceSwipeDelete = it }
        keyCard.addAlignedRow(
            "退格左滑删除",
            badgeIcon = WanwenIcon.DELETE,
            badgeColor = WanwenTheme.jellyCoral,
            trailing = backspaceSlide,
        )
        column.addView(keyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun segmentedBlock(
        title: String,
        subtitle: String? = null,
        badgeIcon: WanwenIcon,
        badgeColor: Int,
        segmented: Segmented,
    ): LinearLayout =
        ctx.column().apply {
            addView(
                row().apply {
                    addView(
                        ctx.jellyBadge(badgeIcon, badgeColor),
                        LinearLayout.LayoutParams(dp(WanwenTheme.D_BADGE), dp(WanwenTheme.D_BADGE)).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(14)
                        },
                    )
                    addView(
                        ctx.column().apply {
                            addView(ctx.text(title, WanwenTheme.rowTitle, WanwenTheme.ink))
                            if (!subtitle.isNullOrBlank()) {
                                addView(
                                    ctx.text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary),
                                    fullWidth(dp(2)),
                                )
                            }
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                },
                fullWidth(0),
            )
            addView(segmented, fullWidth(ctx.dp(WanwenTheme.S2)))
        }

    private fun WenSwitch(
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): WanwenSwitch =
        WanwenSwitch(ctx).apply {
            isChecked = checked
            onCheckedChange = onChange
        }

    private fun applyScheme(scheme: PinyinScheme) {
        val appCtx = ctx.applicationContext
        host.toast("正在应用${scheme.label}")
        Thread {
            val written = ConfigEngine.setPinyinScheme(scheme, appCtx)
            if (written.isSuccess) DeployRunner.deploy(appCtx)
            host.activity.runOnUiThread {
                if (!host.activity.isDestroyed && !host.activity.isFinishing) {
                    host.toast(if (written.isSuccess) "已切换为${scheme.label}" else "切换失败")
                    rebuild()
                }
            }
        }.start()
    }
}
