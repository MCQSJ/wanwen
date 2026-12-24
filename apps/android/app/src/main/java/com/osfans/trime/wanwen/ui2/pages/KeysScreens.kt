/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.widget.LinearLayout
import com.osfans.trime.wanwen.FloatingKeyboardBridge
import com.osfans.trime.wanwen.FloatingKeyboardPermission
import com.osfans.trime.wanwen.HapticEngine
import com.osfans.trime.wanwen.OneHandSetting
import com.osfans.trime.wanwen.stats.LocalStats
import com.osfans.trime.wanwen.touch.ThumbOffsetCalibrator
import com.osfans.trime.wanwen.ui2.model.HapticBuckets
import java.util.Locale
import kotlin.math.roundToInt

/** 按键：按键气泡 / 触感反馈（切换即时震动预览）/ 边缘触控入口 */
class KeysScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/keys", isRoot = false, title = "按键") {
    private val settings = host.settings
    private val card = SettingsGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        card.switchRow(
            "按键气泡",
            settings.bubbleEnabled,
            help = "按下字母键时在键帽上方弹出提示浮卡，上滑角标时同步预览上档字符。",
        ) { settings.bubbleEnabled = it }

        val haptic = Segmented(ctx)
        haptic.setItems(HapticBuckets.labels, HapticBuckets.bucket(settings.hapticMode)) { index ->
            val mode = HapticBuckets.mode(index)
            settings.hapticMode = mode
            // 切换档位立即按所选强度触发真实触感反馈，与键盘输入手感一致
            HapticEngine.perform(ctx, haptic, mode)
        }
        card.addBlock(
            ctx.column().apply {
                addView(ctx.text("触感反馈", WanwenTheme.body, WanwenTheme.ink))
                addView(haptic, fullWidth(ctx.dp(WanwenTheme.S2)))
            },
            topMargin = WanwenTheme.S3,
        )
        val touchSummary =
            when {
                settings.touchBias -> "动态偏置已开启"
                settings.touchEnhance -> "已开启"
                else -> "已关闭"
            }
        card.navRow("边缘触控", touchSummary) {
            host.navigate("keyboard/touch")
        }
        refreshHeader()
    }
}

/** 触控增强：热区示意 + 自适应/误触开关 + 26/9 键落点学习状态 + 带确认的重置 */
class TouchScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/touch", isRoot = false, title = "触控增强") {
    private val settings = host.settings
    private val stats = LocalStats(ctx)

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        val visualCard = SquircleCard(ctx)
        visualCard.addView(ctx.text("热区示意", WanwenTheme.labelStrong, WanwenTheme.ink))
        val diag =
            TouchZoneDiagramView(ctx).apply {
                enhanceOn = settings.touchEnhance
                biasOn = settings.touchBias
            }
        visualCard.addView(diag, fullWidth(ctx.dp(WanwenTheme.S3)))
        column.addView(visualCard, fullWidth(0))

        column.addView(ctx.sectionHeader("触控能力"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val switchCard = HyperCardGroup(ctx)
        val enhance = WanwenSwitch(ctx).apply { isChecked = settings.touchEnhance }
        enhance.onCheckedChange = {
            settings.touchEnhance = it
            diag.enhanceOn = it
            diag.invalidate()
        }
        switchCard.addAlignedRow(
            "触控热区自适应",
            subtitle = "命中区外扩至键缝，落点靠边自动归属最近按键",
            badgeIcon = WanwenIcon.DEVICE,
            badgeColor = WanwenTheme.jellyBlue,
            trailing = enhance,
        )
        val bias = WanwenSwitch(ctx).apply { isChecked = settings.touchBias }
        bias.onCheckedChange = {
            settings.touchBias = it
            diag.biasOn = it
            diag.invalidate()
            rebuild()
        }
        switchCard.addAlignedRow(
            "动态偏置",
            subtitle = "按拼音先验微调边缘热区并学习拇指偏移",
            badgeIcon = WanwenIcon.MOVE,
            badgeColor = WanwenTheme.jellyGreen,
            trailing = bias,
        )
        val guard = WanwenSwitch(ctx).apply { isChecked = settings.touchGuard }
        guard.onCheckedChange = { settings.touchGuard = it }
        switchCard.addAlignedRow(
            "误触防护",
            subtitle = "快打时模式键边缘防蹭锁与邻近字母转交",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellyCoral,
            trailing = guard,
        )
        column.addView(switchCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        val landscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val letters = settings.loadTouchCalibration(landscape, density, com.osfans.trime.wanwen.touch.TouchCalibrationSlot.LETTERS)
        val t9 = settings.loadTouchCalibration(landscape, density, com.osfans.trime.wanwen.touch.TouchCalibrationSlot.T9)

        column.addView(ctx.sectionHeader("落点学习数据"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val learningCard = HyperCardGroup(ctx)
        learningCard.addAlignedRow(
            "校准状态",
            subtitle = statusLabel(letters),
            badgeIcon = WanwenIcon.CHECK_CIRCLE,
            badgeColor = WanwenTheme.jellyGreen,
        )
        learningCard.addAlignedRow(
            "已学习按键",
            subtitle = "按干净点按样本累计",
            badgeIcon = WanwenIcon.EDIT,
            badgeColor = WanwenTheme.jellyBlue,
            trailing = ctx.text("${(letters?.leftSamples ?: 0) + (letters?.rightSamples ?: 0)} 次", WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() },
        )
        learningCard.addAlignedRow(
            "26键落点",
            subtitle = formatSide(letters?.leftSamples ?: 0, letters?.rightSamples ?: 0),
            badgeIcon = WanwenIcon.KEYBOARD,
            badgeColor = WanwenTheme.jellyBlue,
        )
        learningCard.addAlignedRow(
            "9键落点",
            subtitle = formatSide(t9?.leftSamples ?: 0, t9?.rightSamples ?: 0),
            badgeIcon = WanwenIcon.LAYOUT_GRID,
            badgeColor = WanwenTheme.jellyViolet,
        )
        column.addView(learningCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("边缘救回"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val rescueCard = HyperCardGroup(ctx)
        rescueCard.addAlignedRow(
            "今日救回",
            badgeIcon = WanwenIcon.TREND,
            badgeColor = WanwenTheme.jellyAmber,
            trailing = ctx.text("${WanwenFormat.number(stats.touchRescuesToday())} 次", WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() },
        )
        rescueCard.addAlignedRow(
            "累计救回",
            badgeIcon = WanwenIcon.CHART_COLUMN,
            badgeColor = WanwenTheme.jellySlate,
            trailing = ctx.text("${WanwenFormat.number(stats.touchRescuesTotal())} 次", WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() },
        )
        column.addView(rescueCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("校准重置"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val resetCard = HyperCardGroup(ctx)
        resetCard.addAlignedRow(
            "重置 26 键校准",
            subtitle = "清除 26 键已学习的落点偏移",
            badgeIcon = WanwenIcon.KEYBOARD,
            badgeColor = WanwenTheme.jellyCoral,
            onClick = { confirmReset(com.osfans.trime.wanwen.touch.TouchCalibrationSlot.LETTERS, "26 键") },
        )
        resetCard.addAlignedRow(
            "重置 9 键校准",
            subtitle = "清除 9 键已学习的落点偏移",
            badgeIcon = WanwenIcon.LAYOUT_GRID,
            badgeColor = WanwenTheme.jellyCoral,
            onClick = { confirmReset(com.osfans.trime.wanwen.touch.TouchCalibrationSlot.T9, "9 键") },
        )
        resetCard.addAlignedRow(
            "重置全部校准",
            subtitle = "一键清除所有布局的落点学习并生效",
            badgeIcon = WanwenIcon.TRASH,
            badgeColor = WanwenTheme.jellySlate,
            onClick = { confirmReset(null, "全部布局") },
        )
        column.addView(resetCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }

    private fun statusLabel(state: ThumbOffsetCalibrator.State?): String {
        val n = (state?.leftSamples ?: 0) + (state?.rightSamples ?: 0)
        val minN = ThumbOffsetCalibrator.MIN_SAMPLES
        return when {
            !settings.touchBias -> "未启用（开启动态偏置后采集）"
            (state?.leftSamples ?: 0) >= minN || (state?.rightSamples ?: 0) >= minN -> "已生效"
            n > 0 -> "采集中（单侧满 $minN 次生效）"
            else -> "暂无样本"
        }
    }

    private fun formatSide(
        left: Int,
        right: Int,
    ): String = "左手 $left 次，右手 $right 次"

    private fun confirmReset(
        slot: com.osfans.trime.wanwen.touch.TouchCalibrationSlot?,
        label: String,
    ) {
        WanwenDialog.show(
            ctx,
            "重置触控校准",
            "将清除${label}已学习的落点偏移并立即生效。",
            confirm = "重置",
            destructive = true,
        ) {
            settings.clearTouchCalibration(slot)
            FloatingKeyboardBridge.resetTouchCalibration()
            rebuild()
            host.toast("已重置触控校准")
        }
    }
}

/** 布局：等比键位预览 + 键位规格说明（无重复悬浮入口） */
class LayoutScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/layout", isRoot = false, title = "布局") {
    private val settings = host.settings
    private val card = SettingsGroup(ctx)

    override fun build() {
        val stage = SquircleCard(ctx, paddingDp = WanwenTheme.S3)
        stage.addView(KbdPreview(ctx), fullWidth(0))
        column.addView(stage, fullWidth(0))
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        card.switchRow(
            "9 键拼音",
            settings.nineKey,
            help = "打开后中文使用 3×3 九宫格（T9）；数字串自动解成最可能的拼音交给 Rime，候选仍在候选栏。英文仍使用 26 键。",
        ) { settings.nineKey = it }
        val hand = Segmented(ctx)
        val handLabels = listOf("关闭", "贴左", "贴右")
        val handIndex = when (settings.oneHand) { OneHandSetting.LEFT -> 1; OneHandSetting.RIGHT -> 2; else -> 0 }
        hand.setItems(handLabels, handIndex) { index ->
            settings.oneHand =
                when (index) {
                    1 -> OneHandSetting.LEFT
                    2 -> OneHandSetting.RIGHT
                    else -> OneHandSetting.OFF
                }
        }
        card.addBlock(
            ctx.column().apply {
                addView(ctx.text("单手模式", WanwenTheme.body, WanwenTheme.ink))
                addView(ctx.text("键盘缩至约 84% 贴靠一侧，留空侧可一键换边或恢复全宽。", WanwenTheme.caption, WanwenTheme.inkSecondary))
                addView(hand, fullWidth(ctx.dp(WanwenTheme.S2)))
            },
            topMargin = WanwenTheme.S3,
        )
        card.switchRow(
            "显示独立数字行",
            settings.numberRow,
            help = "26 键顶部增加 1–0 独立数字行；字母键角标随之隐藏，单手模式同样生效。",
        ) { settings.numberRow = it }
        card.keyValueRow("键盘布局", if (settings.nineKey) "9 键拼音" else "26 键全拼")
        card.keyValueRow("底排按键", if (settings.nineKey) "符 · 26键 · 0 · ⌫ · ↵" else "7 键")
        card.keyValueRow("空格手势", "点按选词 · 横滑移光标 · 长按语音")
        card.keyValueRow("回车键", "随输入框自动切换")
    }
}

/**
 * 悬浮键盘：专用于横屏输入场景的配置页。
 *
 * 不在 App 界面内提供呼出悬浮窗的按钮（App 内无输入场景且会遮挡设置界面），
 * 只管理横屏自动悬浮策略、系统悬浮窗权限与位置复位。
 */
class FloatingScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/floating", isRoot = false, title = "悬浮键盘") {
    private val settings = host.settings
    private val policyCard = HyperCardGroup(ctx)
    private val adjustCard = SettingsGroup(ctx)
    private val actionCard = HyperCardGroup(ctx)
    private val permissionCard = SquircleCard(ctx)
    private var scaleSlider: SliderRow? = null
    private var marginSlider: SliderRow? = null

    override fun build() {
        val preview = SquircleCard(ctx)
        preview.addView(ctx.text("横屏悬浮布局", WanwenTheme.labelStrong, WanwenTheme.ink))
        preview.addView(
            ctx.text(
                "横屏默认停靠右侧半屏，拖动顶栏可移动位置，拖动底部左右角可自由缩放大小",
                WanwenTheme.caption,
                WanwenTheme.inkSecondary,
            ),
            fullWidth(ctx.dp(WanwenTheme.S1)),
        )
        preview.addView(FloatingDiagramView(ctx), fullWidth(ctx.dp(WanwenTheme.S3)))
        column.addView(preview, fullWidth(0))

        column.addView(ctx.sectionHeader("触发策略与权限"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(policyCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("大小与边距"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val sSlider =
            SliderRow(
                ctx,
                "键盘缩放",
                (com.osfans.trime.wanwen.FloatingKeyboardSpec.MIN_SCALE * 100f),
                (com.osfans.trime.wanwen.FloatingKeyboardSpec.MAX_SCALE * 100f),
                2f,
                "%",
            ) { v -> "${v.roundToInt()}%" }.apply {
                value = settings.floatingScale * 100f
                onChange { v -> settings.floatingScale = v / 100f }
            }
        val mSlider =
            SliderRow(
                ctx,
                "屏幕边缘留白",
                com.osfans.trime.wanwen.FloatingKeyboardSpec.MIN_MARGIN_DP.toFloat(),
                com.osfans.trime.wanwen.FloatingKeyboardSpec.MAX_MARGIN_DP.toFloat(),
                2f,
                "dp",
            ) { v -> "${v.roundToInt()} dp" }.apply {
                value = settings.floatingMarginDp.toFloat()
                onChange { v -> settings.floatingMarginDp = v.roundToInt() }
            }
        scaleSlider = sSlider
        marginSlider = mSlider
        adjustCard.addRow(sSlider)
        adjustCard.addRow(mSlider)
        column.addView(adjustCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(actionCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

        permissionCard.addView(
            ctx.text("启用横屏自动悬浮需授予「显示在其他应用上层」权限。", WanwenTheme.caption, WanwenTheme.inkSecondary),
            fullWidth(0),
        )
        permissionCard.addView(
            wanwenButton(ctx, "前往系统授权", WanwenButtonStyle.PRIMARY) {
                openOverlayPermission()
            },
            fullWidth(ctx.dp(WanwenTheme.S3)),
        )
        column.addView(permissionCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        refreshState()
    }

    private fun openOverlayPermission() {
        runCatching { host.activity.startActivity(WanwenAppUi.overlayIntent(ctx.packageName)) }
            .onFailure { host.toast("无法打开系统悬浮窗设置") }
    }

    override fun onShown() = refreshState()

    private fun refreshState() {
        val canDraw = FloatingKeyboardPermission.canDraw(ctx)
        policyCard.removeAllViews()
        val autoSwitch =
            WanwenSwitch(ctx).apply {
                isChecked = settings.landscapeAutoFloating
                onCheckedChange = { on ->
                    settings.landscapeAutoFloating = on
                    if (on && !canDraw) openOverlayPermission()
                }
            }
        policyCard.addAlignedRow(
            title = "横屏自动悬浮",
            subtitle = "横屏进入输入框自动弹出右侧悬浮键盘，切回竖屏自动收回",
            badgeIcon = WanwenIcon.LAYERS,
            badgeColor = WanwenTheme.jellyViolet,
            trailing = autoSwitch,
        )
        policyCard.addAlignedRow(
            title = "悬浮窗权限",
            subtitle = if (canDraw) "已授予「显示在其他应用上层」权限" else "未授权，点击前往系统设置开启",
            badgeIcon = if (canDraw) WanwenIcon.CHECK_CIRCLE else WanwenIcon.SHIELD,
            badgeColor = if (canDraw) WanwenTheme.jellyGreen else WanwenTheme.jellyAmber,
            trailing =
                ctx.text(
                    if (canDraw) "已授权" else "去授权",
                    WanwenTheme.label,
                    if (canDraw) WanwenTheme.inkSecondary else WanwenTheme.accentText,
                ),
            onClick = if (canDraw) null else ({ openOverlayPermission() }),
        )

        scaleSlider?.value = settings.floatingScale * 100f
        marginSlider?.value = settings.floatingMarginDp.toFloat()

        actionCard.removeAllViews()
        actionCard.addAlignedRow(
            title = "重置默认位置与大小",
            subtitle = "恢复默认停靠位置、100% 缩放与 12dp 边缘留白",
            badgeIcon = WanwenIcon.REFRESH,
            badgeColor = WanwenTheme.jellyBlue,
            onClick = {
                settings.resetFloatingDefaults()
                scaleSlider?.value = settings.floatingScale * 100f
                marginSlider?.value = settings.floatingMarginDp.toFloat()
                host.toast("已重置悬浮键盘默认位置与大小")
            },
        )
        permissionCard.visibility = if (canDraw) View.GONE else View.VISIBLE
    }
}

/**
 * 边缘触控与动态偏置原理图（严格比例：3 枚真机竖长键帽 46×54dp + 顶部独立图例 + 充足留白，绝不重叠）。
 */
private class TouchZoneDiagramView(
    context: Context,
) : View(context) {
    var enhanceOn: Boolean = true
    var biasOn: Boolean = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.canvas }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.card }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.shadowControl }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WanwenTheme.lineStrong
        }
    private val zonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.accentSoft }
    private val corePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WanwenTheme.accent
        }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = WanwenTheme.ink
            typeface = WanwenTheme.typeface(context, 600)
        }
    private val legendPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            color = WanwenTheme.inkSecondary
            typeface = WanwenTheme.typeface(context, 500)
        }
    private val rect = RectF()
    private val dashEffect = DashPathEffect(floatArrayOf(dpF(3f), dpF(3f)), 0f)

    private fun dpF(v: Float) = v * resources.displayMetrics.density

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dpF(132f).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, dpF(14f), dpF(14f), bgPaint)

        // 顶部独立图例行（y = 18dp），与下方键帽留足 16dp 呼吸间距
        legendPaint.textSize = WanwenTheme.sp(context, 11f)
        val fmL = legendPaint.fontMetrics
        val ly = dpF(18f)
        val lBase = ly - (fmL.ascent + fmL.descent) / 2f
        val dotR = dpF(4f)
        val item1 = "键心保护"
        val item2 = if (biasOn) "动态偏置热区" else if (enhanceOn) "边缘扩展热区" else "标准键帽区"
        val w1 = dotR * 2 + dpF(5f) + legendPaint.measureText(item1)
        val w2 = dotR * 2 + dpF(5f) + legendPaint.measureText(item2)
        val gapL = dpF(16f)
        var lx = (w - w1 - gapL - w2) / 2f
        // 图例 1：键心保护环
        corePaint.pathEffect = null
        corePaint.strokeWidth = dpF(1.5f)
        canvas.drawCircle(lx + dotR, ly, dotR, corePaint)
        canvas.drawText(item1, lx + dotR * 2 + dpF(5f), lBase, legendPaint)
        lx += w1 + gapL
        // 图例 2：热区色点
        zonePaint.alpha = if (enhanceOn) 220 else 90
        canvas.drawCircle(lx + dotR, ly, dotR, zonePaint)
        canvas.drawText(item2, lx + dotR * 2 + dpF(5f), lBase, legendPaint)

        // 中部三枚真机竖长比例键帽（46×56dp，间距 18dp）
        val letters = listOf("N", "I", "H")
        val keyW = dpF(46f)
        val keyH = dpF(56f)
        val gap = dpF(18f)
        val totalW = keyW * 3 + gap * 2
        val startX = (w - totalW) / 2f
        val top = dpF(46f)

        letters.forEachIndexed { idx, ch ->
            val left = startX + idx * (keyW + gap)
            val isFocus = idx == 1
            if (enhanceOn) {
                val expandX = if (isFocus && biasOn) dpF(8.5f) else dpF(5.5f)
                val expandY = dpF(5.5f)
                rect.set(left - expandX, top - expandY, left + keyW + expandX, top + keyH + expandY)
                zonePaint.alpha = if (isFocus && biasOn) 235 else 145
                canvas.drawRoundRect(rect, dpF(13f), dpF(13f), zonePaint)
            }
            // 微投影 + 白键帽 + 描边
            rect.set(left, top + dpF(1.5f), left + keyW, top + keyH + dpF(1.5f))
            canvas.drawRoundRect(rect, dpF(10f), dpF(10f), shadowPaint)
            rect.set(left, top, left + keyW, top + keyH)
            canvas.drawRoundRect(rect, dpF(10f), dpF(10f), keyPaint)
            strokePaint.strokeWidth = dpF(1f)
            canvas.drawRoundRect(rect, dpF(10f), dpF(10f), strokePaint)

            // 焦点键绘 3dp 键心保护虚线框
            if (isFocus) {
                corePaint.pathEffect = dashEffect
                corePaint.strokeWidth = dpF(1.2f)
                val inset = dpF(7f)
                rect.set(left + inset, top + inset, left + keyW - inset, top + keyH - inset)
                canvas.drawRoundRect(rect, dpF(6f), dpF(6f), corePaint)
                corePaint.pathEffect = null
            }

            textPaint.textSize = WanwenTheme.sp(context, 16f)
            val fm = textPaint.fontMetrics
            canvas.drawText(ch, left + keyW / 2f, top + keyH / 2f - (fm.ascent + fm.descent) / 2f, textPaint)
        }
    }
}

/**
 * 横屏半屏悬浮键盘示意图（2:1 现代全面屏比例，左右留白与内部对齐精准）。
 */
private class FloatingDiagramView(
    context: Context,
) : View(context) {
    private val phoneBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.canvas }
    private val stroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WanwenTheme.lineStrong
        }
    private val contentBar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.sunken }
    private val floatBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.card }
    private val floatShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.shadowControl }
    private val floatKey = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.keyboardCanvas }
    private val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.accent }
    private val rect = RectF()

    private fun dpF(v: Float) = v * resources.displayMetrics.density

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dpF(132f).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val phoneH = dpF(112f)
        val phoneW = minOf(w - dpF(16f), phoneH * 2.0f)
        val px = (w - phoneW) / 2f
        val py = (h - phoneH) / 2f

        rect.set(px, py, px + phoneW, py + phoneH)
        canvas.drawRoundRect(rect, dpF(16f), dpF(16f), phoneBg)
        stroke.strokeWidth = dpF(1.2f)
        canvas.drawRoundRect(rect, dpF(16f), dpF(16f), stroke)

        // 左侧文档区（4 条规整文本行 + 模拟光标）
        val lineLeft = px + dpF(14f)
        val ratios = floatArrayOf(0.36f, 0.32f, 0.38f, 0.22f)
        ratios.forEachIndexed { i, r ->
            val ly = py + dpF(20f + i * 16f)
            val lw = phoneW * r
            rect.set(lineLeft, ly, lineLeft + lw, ly + dpF(6f))
            canvas.drawRoundRect(rect, dpF(3f), dpF(3f), contentBar)
            if (i == ratios.lastIndex) {
                canvas.drawRect(lineLeft + lw + dpF(3f), ly - dpF(2f), lineLeft + lw + dpF(4.8f), ly + dpF(8f), accent)
            }
        }

        // 右下角半屏浮窗键盘（52% 宽 × 68% 高，严格留 10dp 边距）
        val margin = dpF(10f)
        val fw = phoneW * 0.50f
        val fh = phoneH * 0.68f
        val fx = px + phoneW - fw - margin
        val fy = py + phoneH - fh - margin
        rect.set(fx, fy + dpF(2f), fx + fw, fy + fh + dpF(2f))
        canvas.drawRoundRect(rect, dpF(10f), dpF(10f), floatShadow)
        rect.set(fx, fy, fx + fw, fy + fh)
        canvas.drawRoundRect(rect, dpF(10f), dpF(10f), floatBg)
        stroke.strokeWidth = dpF(0.9f)
        canvas.drawRoundRect(rect, dpF(10f), dpF(10f), stroke)

        // 顶部居中拖动抓手
        val gripW = fw * 0.24f
        rect.set(fx + (fw - gripW) / 2f, fy + dpF(5f), fx + (fw + gripW) / 2f, fy + dpF(7.5f))
        canvas.drawRoundRect(rect, dpF(1.5f), dpF(1.5f), accent)

        // 4×7 迷你键盘矩阵
        val cols = 7
        val rows = 4
        val pad = dpF(6f)
        val gap = dpF(2.5f)
        val gridTop = fy + dpF(13f)
        val kw = (fw - pad * 2 - gap * (cols - 1)) / cols
        val kh = (fh - (gridTop - fy) - pad - gap * (rows - 1)) / rows
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val kl = fx + pad + c * (kw + gap)
                val kt = gridTop + r * (kh + gap)
                rect.set(kl, kt, kl + kw, kt + kh)
                val isEnter = r == rows - 1 && c == cols - 1
                canvas.drawRoundRect(rect, dpF(2.5f), dpF(2.5f), if (isEnter) accent else floatKey)
            }
        }
    }
}
