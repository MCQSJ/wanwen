/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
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
import com.osfans.trime.wanwen.ui2.model.HapticBuckets
import java.util.Locale
import kotlin.math.roundToInt

/** 按键：按键气泡 / 触感反馈（切换即时震动预览）/ 边缘触控入口 */
class KeysScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/keys", isRoot = false, title = "按键") {
    private val settings = host.settings
    private val card = HyperCardGroup(ctx)

    override fun build() {
        column.addView(card, fullWidth(0))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        card.removeAllViews()
        card.addSwitchRow(
            title = "按键气泡",
            subtitle = "按下字母键时弹出提示，上滑角标时预览上档字符",
            checked = settings.bubbleEnabled,
        ) { settings.bubbleEnabled = it }

        val haptic =
            card.addSegmentedBlock(
                title = "触感反馈",
                items = HapticBuckets.labels,
                selected = HapticBuckets.bucket(settings.hapticMode),
            ) { _ -> }
        haptic.setItems(HapticBuckets.labels, HapticBuckets.bucket(settings.hapticMode)) { index ->
            val mode = HapticBuckets.mode(index)
            settings.hapticMode = mode
            // 切换档位立即按所选强度触发真实触感反馈，与键盘输入手感一致
            HapticEngine.perform(ctx, haptic, mode)
        }
        val touchSummary =
            when {
                settings.touchBias -> "智能热区偏置已开启"
                settings.touchEnhance -> "已开启"
                else -> "已关闭"
            }
        card.addNavRow(
            title = "边缘触控",
            status = touchSummary,
        ) {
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
        val demoSeg = Segmented(ctx)
        val currentDemo =
            when {
                settings.touchEnhance && settings.touchBias -> 2
                settings.touchEnhance -> 1
                else -> 0
            }
        demoSeg.setItems(listOf("标准键帽", "热区扩展", "智能偏置"), currentDemo) { idx ->
            diag.enhanceOn = idx >= 1
            diag.biasOn = idx == 2
            diag.invalidate()
        }
        visualCard.addView(demoSeg, fullWidth(ctx.dp(WanwenTheme.S3)))
        column.addView(visualCard, fullWidth(0))

        // Bento 2 列大数字救回统计
        column.addView(ctx.sectionHeader("边缘救回"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val rescueGrid =
            ctx.bentoPairRow(
                left =
                    ctx.bentoMetricCard(
                        title = "今日救回",
                        value = WanwenFormat.number(stats.touchRescuesToday()),
                        unit = "次",
                        icon = WanwenIcon.TREND,
                        color = WanwenTheme.jellyAmber,
                        accentValue = true,
                    ),
                right =
                    ctx.bentoMetricCard(
                        title = "累计救回",
                        value = WanwenFormat.number(stats.touchRescuesTotal()),
                        unit = "次",
                        icon = WanwenIcon.CHART_COLUMN,
                        color = WanwenTheme.jellySlate,
                    ),
            )
        column.addView(rescueGrid, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("触控能力"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val switchCard = HyperCardGroup(ctx)
        switchCard.addSwitchRow(
            title = "触控热区自适应",
            subtitle = "命中区外扩至键缝，落点靠边自动归属最近按键",
            checked = settings.touchEnhance,
        ) {
            settings.touchEnhance = it
            diag.enhanceOn = it
            diag.invalidate()
            demoSeg.select(
                when {
                    it && settings.touchBias -> 2
                    it -> 1
                    else -> 0
                },
            )
        }
        switchCard.addSwitchRow(
            title = "智能热区偏置",
            subtitle = "结合拼音与英文习惯实时微调 26 键边带热区",
            checked = settings.touchBias,
        ) {
            settings.touchBias = it
            diag.biasOn = it
            diag.invalidate()
        }
        switchCard.addSwitchRow(
            title = "误触防护",
            subtitle = "快速打字时减少边缘功能键误触",
            checked = settings.touchGuard,
        ) { settings.touchGuard = it }
        column.addView(switchCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }
}

/** 布局：等比键位预览 + 键位规格说明（无重复悬浮入口） */
class LayoutScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/layout", isRoot = false, title = "布局") {
    private val settings = host.settings
    private val card = HyperCardGroup(ctx)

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
        card.addSwitchRow(
            title = "9 键拼音",
            subtitle = "开启后中文使用九宫格布局，英文仍使用 26 键",
            checked = settings.nineKey,
        ) {
            settings.nineKey = it
            rebuild()
        }
        val handLabels = listOf("关闭", "贴左", "贴右")
        val handIndex = when (settings.oneHand) { OneHandSetting.LEFT -> 1; OneHandSetting.RIGHT -> 2; else -> 0 }
        card.addSegmentedBlock(
            title = "单手模式",
            subtitle = "缩小键盘并贴靠一侧，可一键换边或恢复全宽",
            items = handLabels,
            selected = handIndex,
        ) { index ->
            settings.oneHand =
                when (index) {
                    1 -> OneHandSetting.LEFT
                    2 -> OneHandSetting.RIGHT
                    else -> OneHandSetting.OFF
                }
        }
        card.addSwitchRow(
            title = "显示独立数字行",
            subtitle = "26 键顶部增加 1–0 独立数字排",
            checked = settings.numberRow,
        ) { settings.numberRow = it }
        card.addAlignedRow(
            title = "当前布局",
            trailing = ctx.text(if (settings.nineKey) "9 键拼音" else "26 键全拼", WanwenTheme.label, WanwenTheme.inkSecondary),
        )
        card.addAlignedRow(
            title = "空格手势",
            subtitle = "点按选词 · 横滑移光标 · 长按语音",
        )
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
    private val adjustCard = HyperCardGroup(ctx)
    private val actionCard = HyperCardGroup(ctx)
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
                "",
            ) { v -> "${v.roundToInt()}" }.apply {
                value = settings.floatingMarginDp.toFloat()
                onChange { v -> settings.floatingMarginDp = v.roundToInt() }
            }
        scaleSlider = sSlider
        marginSlider = mSlider
        adjustCard.addRow(sSlider)
        adjustCard.addRow(mSlider)
        column.addView(adjustCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(actionCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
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
        policyCard.addSwitchRow(
            title = "横屏自动悬浮",
            subtitle = "横屏进入输入框自动弹出右侧悬浮键盘，切回竖屏自动收回",
            checked = settings.landscapeAutoFloating,
        ) { on ->
            settings.landscapeAutoFloating = on
            if (on && !canDraw) openOverlayPermission()
        }
        if (canDraw) {
            policyCard.addAlignedRow(
                title = "悬浮窗权限",
                subtitle = "已授予「显示在其他应用上层」权限",
                trailing = ctx.text("已授权", WanwenTheme.label, WanwenTheme.inkSecondary),
            )
        } else {
            policyCard.addActionRow(
                title = "悬浮窗权限",
                subtitle = "启用横屏自动悬浮需授予「显示在其他应用上层」权限",
                actionLabel = "去授权",
                primaryAction = true,
                onClick = { openOverlayPermission() },
            )
        }

        scaleSlider?.value = settings.floatingScale * 100f
        marginSlider?.value = settings.floatingMarginDp.toFloat()

        actionCard.removeAllViews()
        actionCard.addActionRow(
            title = "重置默认位置与大小",
            subtitle = "恢复默认停靠位置、大小与边距",
            actionLabel = "重置",
            destructiveAction = true,
            onClick = {
                settings.resetFloatingDefaults()
                scaleSlider?.value = settings.floatingScale * 100f
                marginSlider?.value = settings.floatingMarginDp.toFloat()
                host.toast("已重置悬浮键盘默认位置与大小")
            },
        )
    }
}

/**
 * 边缘触控与动态偏置原理图（精致立体键帽 + 虚线热区轮廓 + 键缝落点救回指示 + 顶部图例）。
 */
private class TouchZoneDiagramView(
    context: Context,
) : View(context) {
    var enhanceOn: Boolean = true
    var biasOn: Boolean = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.sunken }
    private val stageStroke =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WanwenTheme.lineStrong
        }
    private val keyFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.shadowControl }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WanwenTheme.lineStrong
        }
    private val specularPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = if (WanwenTheme.isDark) 0x22FFFFFF else 0xCCFFFFFF.toInt()
        }
    private val zoneFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val zoneBorder =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WanwenTheme.accent
        }
    private val corePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = WanwenTheme.accent
        }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.accent }
    private val arrowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = WanwenTheme.accentText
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
    private val arrowPath = android.graphics.Path()
    private val dashZone = DashPathEffect(floatArrayOf(dpF(3.5f), dpF(2.5f)), 0f)
    private val dashCore = DashPathEffect(floatArrayOf(dpF(2.5f), dpF(2.5f)), 0f)
    private var lastKeyTop = -1f
    private var lastKeyBottom = -1f

    private fun dpF(v: Float) = v * resources.displayMetrics.density

    private fun colorWithAlpha(argb: Int, alpha: Int): Int = (alpha.coerceIn(0, 255) shl 24) or (argb and 0x00FFFFFF)

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dpF(148f).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 柔和凹底舞台 + 发丝描边
        rect.set(dpF(0.5f), dpF(0.5f), w - dpF(0.5f), h - dpF(0.5f))
        canvas.drawRoundRect(rect, dpF(16f), dpF(16f), bgPaint)
        stageStroke.strokeWidth = dpF(0.75f)
        canvas.drawRoundRect(rect, dpF(16f), dpF(16f), stageStroke)

        // 顶部图例（居中对齐）
        legendPaint.textSize = WanwenTheme.sp(context, 11f)
        val fmL = legendPaint.fontMetrics
        val ly = dpF(20f)
        val lBase = ly - (fmL.ascent + fmL.descent) / 2f
        val item1 = "键心保护"
        val item2 =
            when {
                biasOn -> "智能偏置热区"
                enhanceOn -> "扩展命中热区"
                else -> "标准键帽命中"
            }
        val chipW = dpF(11f)
        val chipH = dpF(8f)
        val gapIcon = dpF(5f)
        val gapItem = dpF(18f)
        val w1 = chipW + gapIcon + legendPaint.measureText(item1)
        val w2 = chipW + gapIcon + legendPaint.measureText(item2)
        var lx = (w - w1 - gapItem - w2) / 2f
        // 图例 1：虚线键心框
        corePaint.pathEffect = dashCore
        corePaint.strokeWidth = dpF(1.2f)
        rect.set(lx, ly - chipH / 2f, lx + chipW, ly + chipH / 2f)
        canvas.drawRoundRect(rect, dpF(2.5f), dpF(2.5f), corePaint)
        corePaint.pathEffect = null
        canvas.drawText(item1, lx + chipW + gapIcon, lBase, legendPaint)
        lx += w1 + gapItem
        // 图例 2：热区色块 + 描边
        rect.set(lx, ly - chipH / 2f, lx + chipW, ly + chipH / 2f)
        zoneFill.color = colorWithAlpha(WanwenTheme.accent, if (enhanceOn) 60 else 24)
        canvas.drawRoundRect(rect, dpF(2.5f), dpF(2.5f), zoneFill)
        zoneBorder.pathEffect = if (enhanceOn) dashZone else null
        zoneBorder.strokeWidth = dpF(1.0f)
        zoneBorder.alpha = if (enhanceOn) 210 else 80
        canvas.drawRoundRect(rect, dpF(2.5f), dpF(2.5f), zoneBorder)
        zoneBorder.pathEffect = null
        canvas.drawText(item2, lx + chipW + gapIcon, lBase, legendPaint)

        // 中部三枚立体比例键帽（48×58dp，间距 22dp，充足空间展示键缝与救回落点）
        val letters = listOf("N", "I", "H")
        val keyW = dpF(48f)
        val keyH = dpF(58f)
        val gap = dpF(22f)
        val totalW = keyW * 3 + gap * 2
        val startX = (w - totalW) / 2f
        val top = dpF(52f)
        val bottom = top + keyH
        if (lastKeyTop != top || lastKeyBottom != bottom) {
            lastKeyTop = top
            lastKeyBottom = bottom
            keyFill.shader =
                android.graphics.LinearGradient(
                    0f,
                    top,
                    0f,
                    bottom,
                    if (WanwenTheme.isDark) intArrayOf(0xFF343843.toInt(), 0xFF282C35.toInt())
                    else intArrayOf(0xFFFFFFFF.toInt(), 0xFFF4F6F9.toInt()),
                    null,
                    android.graphics.Shader.TileMode.CLAMP,
                )
        }
        lipPaint.color = if (WanwenTheme.isDark) 0xFF1A1D24.toInt() else 0xFFD9DEE7.toInt()

        // 先统一画底层扩展热区（保证热区在键帽阴影下方、层次干净）
        if (enhanceOn) {
            letters.forEachIndexed { idx, _ ->
                val left = startX + idx * (keyW + gap)
                val isFocus = idx == 1
                val exLeft = if (isFocus && biasOn) dpF(9.5f) else dpF(6.5f)
                val exRight = if (isFocus && biasOn) dpF(11.5f) else dpF(6.5f)
                val exY = dpF(7.5f)
                rect.set(left - exLeft, top - exY, left + keyW + exRight, bottom + exY)
                zoneFill.color = colorWithAlpha(WanwenTheme.accent, if (isFocus && biasOn) 68 else 38)
                canvas.drawRoundRect(rect, dpF(14f), dpF(14f), zoneFill)
                zoneBorder.color = colorWithAlpha(WanwenTheme.accent, if (isFocus && biasOn) 215 else 115)
                zoneBorder.strokeWidth = dpF(if (isFocus && biasOn) 1.3f else 0.9f)
                zoneBorder.pathEffect = dashZone
                canvas.drawRoundRect(rect, dpF(14f), dpF(14f), zoneBorder)
                zoneBorder.pathEffect = null
            }
        }

        // 再画立体键帽 + 字母
        letters.forEachIndexed { idx, ch ->
            val left = startX + idx * (keyW + gap)
            val isFocus = idx == 1
            val kr = dpF(11f)
            // 软投影
            rect.set(left, top + dpF(3f), left + keyW, bottom + dpF(3.5f))
            canvas.drawRoundRect(rect, kr, kr, shadowPaint)
            // 键底厚度唇边（模拟真实机械/手机键帽落差）
            rect.set(left, top + dpF(1.6f), left + keyW, bottom + dpF(1.8f))
            canvas.drawRoundRect(rect, kr, kr, lipPaint)
            // 渐变键面
            rect.set(left, top, left + keyW, bottom)
            canvas.drawRoundRect(rect, kr, kr, keyFill)
            // 细边框 + 顶部高光
            strokePaint.strokeWidth = dpF(0.75f)
            canvas.drawRoundRect(rect, kr, kr, strokePaint)
            specularPaint.strokeWidth = dpF(1.0f)
            rect.set(left + dpF(1.5f), top + dpF(1.0f), left + keyW - dpF(1.5f), bottom - dpF(2.0f))
            canvas.drawRoundRect(rect, kr - dpF(1f), kr - dpF(1f), specularPaint)

            // 焦点键内嵌键心保护虚线框
            if (isFocus) {
                corePaint.pathEffect = dashCore
                corePaint.strokeWidth = dpF(1.1f)
                corePaint.alpha = 190
                val inset = dpF(8f)
                rect.set(left + inset, top + inset, left + keyW - inset, bottom - inset)
                canvas.drawRoundRect(rect, dpF(7f), dpF(7f), corePaint)
                corePaint.pathEffect = null
                corePaint.alpha = 255
            }

            textPaint.textSize = WanwenTheme.sp(context, 16.5f)
            val fm = textPaint.fontMetrics
            canvas.drawText(ch, left + keyW / 2f, top + keyH / 2f - (fm.ascent + fm.descent) / 2f, textPaint)
        }

        // 键缝落点救回微观示意（I 与 H 之间的触控落点 + 向 I 吸附小箭头）
        if (enhanceOn) {
            val iRight = startX + keyW * 2 + gap
            val tapX = iRight + if (biasOn) dpF(7.5f) else dpF(4.5f)
            val tapY = top + keyH * 0.62f
            // 外扩散触控涟漪
            dotPaint.color = colorWithAlpha(WanwenTheme.accent, 65)
            canvas.drawCircle(tapX, tapY, dpF(8.5f), dotPaint)
            dotPaint.color = colorWithAlpha(WanwenTheme.accent, 145)
            canvas.drawCircle(tapX, tapY, dpF(5f), dotPaint)
            dotPaint.color = WanwenTheme.accent
            canvas.drawCircle(tapX, tapY, dpF(2.6f), dotPaint)
            // 向左吸附到 I 的微型箭头
            val tipX = iRight - dpF(3f)
            arrowPaint.strokeWidth = dpF(1.4f)
            arrowPath.reset()
            arrowPath.moveTo(tapX - dpF(5.5f), tapY)
            arrowPath.lineTo(tipX, tapY)
            arrowPath.moveTo(tipX + dpF(3f), tapY - dpF(2.6f))
            arrowPath.lineTo(tipX, tapY)
            arrowPath.lineTo(tipX + dpF(3f), tapY + dpF(2.6f))
            canvas.drawPath(arrowPath, arrowPaint)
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

/** 键盘形态二级页：收敛单手模式、悬浮键盘与横屏分体键盘 */
class KeyboardFormScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/form", isRoot = false, title = "键盘形态") {
    private val settings = host.settings

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        val card = HyperCardGroup(ctx)
        val handOptions = listOf("关闭", "左手", "右手")
        val handIdx =
            when (settings.oneHand) {
                OneHandSetting.LEFT -> 1
                OneHandSetting.RIGHT -> 2
                else -> 0
            }
        card.addSegmentedBlock(
            title = "单手模式",
            subtitle = "缩小键盘并靠左或靠右贴边，方便单手拇指输入",
            items = handOptions,
            selected = handIdx,
        ) { idx ->
            settings.oneHand =
                when (idx) {
                    1 -> OneHandSetting.LEFT
                    2 -> OneHandSetting.RIGHT
                    else -> OneHandSetting.OFF
                }
        }
        val canOverlay = FloatingKeyboardPermission.canDraw(ctx)
        val floatStatus =
            when {
                !canOverlay -> "未授权"
                settings.landscapeAutoFloating -> "${(settings.floatingScale * 100f).roundToInt()}%"
                else -> "去配置"
            }
        card.addNavRow(
            title = "悬浮键盘",
            subtitle = "自由拖动位置、调整缩放与边距",
            status = floatStatus,
            onClick = { host.navigate("keyboard/floating") },
        )
        card.addSwitchRow(
            title = "横屏分体键盘",
            subtitle = "横屏非悬浮时将按键分置左右两侧，双手横握拇指更顺手",
            checked = settings.landscapeSplitKeyboard,
        ) { settings.landscapeSplitKeyboard = it }
        column.addView(card, fullWidth(0))
    }
}

/** 快捷手势与安全二级页：收敛空格移光标、退格左滑删词、数字密码乱序与密码自动填充 */
class GesturesSecurityScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/gestures", isRoot = false, title = "快捷手势与安全") {
    private val settings = host.settings

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        column.addView(ctx.sectionHeader("快捷手势"), fullWidth(0))
        val gestureCard = HyperCardGroup(ctx)
        gestureCard.addSwitchRow(
            title = "空格滑动光标",
            subtitle = "在空格键上左右滑动，精细移动输入框光标",
            checked = settings.spaceSlideCursor,
        ) { settings.spaceSlideCursor = it }
        gestureCard.addSwitchRow(
            title = "退格左滑删词",
            subtitle = "按住退格键左滑连续选中并删除，滑回可取消",
            checked = settings.backspaceSwipeDelete,
        ) { settings.backspaceSwipeDelete = it }
        column.addView(gestureCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))

        column.addView(ctx.sectionHeader("输入安全"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        val secCard = HyperCardGroup(ctx)
        secCard.addSwitchRow(
            title = "数字密码乱序键盘",
            subtitle = "输入数字密码时随机打乱 0–9 键位，防止旁观窥屏",
            checked = settings.passwordShuffleDigits,
        ) { settings.passwordShuffleDigits = it }
        secCard.addNavRow(
            title = "密码自动填充",
            subtitle = "管理密码与验证码自动填充服务",
            onClick = { host.navigate("me/autofill") },
        )
        column.addView(secCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
    }
}
