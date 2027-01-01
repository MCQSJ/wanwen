/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.wanwen.AccentPreset
import com.osfans.trime.wanwen.FloatingKeyboardPermission
import com.osfans.trime.wanwen.ImePalette
import com.osfans.trime.wanwen.ImeSurfaceStyle
import com.osfans.trime.wanwen.ImeThemeEngine
import com.osfans.trime.wanwen.ImeThemeMode
import com.osfans.trime.wanwen.ImeWallpaperLogic
import com.osfans.trime.wanwen.KeyCapStyle
import com.osfans.trime.wanwen.KeyFontWeight
import com.osfans.trime.wanwen.KeyLayout
import com.osfans.trime.wanwen.OneHandSetting
import com.osfans.trime.wanwen.ThemeSkinPreset
import com.osfans.trime.wanwen.WallpaperStorage
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.ui2.*
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * 统一「外观与布局」工作室页：
 * - 顶部固定高度高拟真 [KbdPreview]（含真实候选条、双层键帽微渐变、真实角标与对角中英键，拖动外框绝不跳动）；
 * - 下方 4 页签 [Segmented]：布局 / 配色 / 字样 / 尺寸，单屏零滚动所见即所得。
 */
class AppearanceScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/appearance", isRoot = false, title = "外观与布局") {
    private val settings = host.settings
    private val preview = KbdPreview(ctx)
    private var activeTab = 0
    private var guardHintBlock: StatusBlockView? = null
    private var builtOnce = false

    override fun build() {
        builtOnce = true
        val previewCard = SquircleCard(ctx, paddingDp = WanwenTheme.S3)
        previewCard.addView(preview, fullWidth(0))
        column.addView(previewCard, fullWidth(0))

        val tabBar = Segmented(ctx)
        tabBar.setItems(listOf("布局", "配色", "字样", "尺寸"), activeTab) { idx ->
            if (activeTab != idx) {
                activeTab = idx
                rebuildControls()
            }
        }
        column.addView(tabBar, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
        rebuildControls()
    }

    override fun onShown() {
        if (!builtOnce) return
        rebuildControls()
        preview.refresh()
    }

    /** 只重建页签下的设置卡，保留固定舞台预览与顶部 Segmented 页签 */
    private fun rebuildControls() {
        while (column.childCount > 2) {
            column.removeViewAt(column.childCount - 1)
        }
        guardHintBlock = null
        when (activeTab) {
            0 -> buildLayoutTab()
            1 -> buildColorTab()
            2 -> buildTypographyTab()
            else -> buildSizeTab()
        }
    }

    private fun buildLayoutTab() {
        val card = HyperCardGroup(ctx)
        val layoutRow =
            ctx.bentoPairRow(
                left =
                    ctx.visualChoiceCard(
                        label = "26 键全拼",
                        selected = !settings.nineKey,
                        preview = LayoutSkeletonThumbView(ctx, nineKey = false, oneHand = OneHandSetting.OFF),
                        previewHeightDp = 50,
                    ) {
                        if (settings.nineKey) {
                            settings.nineKey = false
                            preview.refresh()
                            rebuildControls()
                        }
                    },
                right =
                    ctx.visualChoiceCard(
                        label = "9 键九宫格",
                        selected = settings.nineKey,
                        preview = LayoutSkeletonThumbView(ctx, nineKey = true, oneHand = OneHandSetting.OFF),
                        previewHeightDp = 50,
                    ) {
                        if (!settings.nineKey) {
                            settings.nineKey = true
                            preview.refresh()
                            rebuildControls()
                        }
                    },
            )
        card.addBlock(
            labeledBlock("键盘布局", null, layoutRow),
            topMargin = WanwenTheme.S2,
        )
        if (!settings.nineKey) {
            card.addSwitchRow(
                title = "独立数字行",
                subtitle = "在字母键上方常驻 1–0 数字排",
                checked = settings.numberRow,
            ) {
                settings.numberRow = it
                preview.refresh()
            }
        }
        val handRow =
            row().apply {
                listOf(
                    Triple(OneHandSetting.OFF, "全宽", 0),
                    Triple(OneHandSetting.LEFT, "左手", 1),
                    Triple(OneHandSetting.RIGHT, "右手", 2),
                ).forEachIndexed { idx, (mode, label, _) ->
                    addView(
                        ctx.visualChoiceCard(
                            label = label,
                            selected = settings.oneHand == mode,
                            preview = LayoutSkeletonThumbView(ctx, nineKey = settings.nineKey, oneHand = mode),
                            previewHeightDp = 42,
                        ) {
                            if (settings.oneHand != mode) {
                                settings.oneHand = mode
                                preview.refresh()
                                rebuildControls()
                            }
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx > 0) marginStart = dp(8)
                        },
                    )
                }
            }
        card.addBlock(
            labeledBlock("单手模式", "缩小键盘并贴边，单手拇指更易够到全键", handRow),
            topMargin = WanwenTheme.S2,
        )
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
            subtitle = "横屏时键盘分置左右两侧，便于双手握持输入",
            checked = settings.landscapeSplitKeyboard,
        ) { settings.landscapeSplitKeyboard = it }
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildColorTab() {
        val presetCard = SquircleCard(ctx, paddingDp = WanwenTheme.S3)
        val presetScroll =
            HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
            }
        val presetRow =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        ThemeSkinPreset.entries.forEachIndexed { idx, preset ->
            val selected =
                settings.themeMode == preset.mode &&
                    settings.surfaceStyle == preset.surfaceStyle &&
                    settings.accentPreset == preset.accentPreset &&
                    settings.keyCapStyle == preset.capStyle
            val chip = buildSkinCard(preset, selected)
            val lp =
                LinearLayout.LayoutParams(
                    dp(96),
                    dp(92),
                ).apply {
                    if (idx > 0) marginStart = dp(10)
                }
            presetRow.addView(chip, lp)
        }
        presetScroll.addView(presetRow)
        presetCard.addView(presetScroll, fullWidth(0))
        column.addView(presetCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

        val themeCard = HyperCardGroup(ctx)
        // 正交归一化：兼容历史 OLED / DYNAMIC 存储值，拆分为「明暗模式 × 深色基底 × 浅色质感 × 强调色(含动态取色)」
        val effMode =
            when (settings.themeMode) {
                ImeThemeMode.LIGHT -> ImeThemeMode.LIGHT
                ImeThemeMode.DARK, ImeThemeMode.OLED -> ImeThemeMode.DARK
                ImeThemeMode.AUTO, ImeThemeMode.DYNAMIC -> ImeThemeMode.AUTO
            }
        val effDarkStyle =
            if (settings.themeMode == ImeThemeMode.OLED) {
                com.osfans.trime.wanwen.ImeDarkStyle.OLED
            } else if (settings.themeMode == ImeThemeMode.DARK) {
                com.osfans.trime.wanwen.ImeDarkStyle.DARK
            } else {
                settings.darkStyle
            }
        val useDynamicAccent = ImeThemeEngine.isDynamicAccent(settings.themeMode, settings.accentPreset)

        fun applyAndRefresh() {
            if (WanwenTheme.apply(ctx)) {
                (host.activity as? com.osfans.trime.wanwen.MainActivity)?.recreateForTheme()
                return
            }
            preview.refresh()
            rebuildControls()
        }

        val modeOptions = listOf(ImeThemeMode.LIGHT, ImeThemeMode.AUTO, ImeThemeMode.DARK)
        val modeLabels = listOf("浅色", "跟随系统", "深色")
        val modeSeg = Segmented(ctx)
        modeSeg.setItems(modeLabels, modeOptions.indexOf(effMode).coerceAtLeast(0)) { idx ->
            val target = modeOptions[idx]
            if (effMode != target) {
                if (settings.themeMode == ImeThemeMode.DYNAMIC) {
                    settings.accentPreset = AccentPreset.DYNAMIC
                }
                settings.themeMode =
                    when (target) {
                        ImeThemeMode.LIGHT -> ImeThemeMode.LIGHT
                        ImeThemeMode.AUTO -> ImeThemeMode.AUTO
                        else ->
                            if (settings.darkStyle == com.osfans.trime.wanwen.ImeDarkStyle.OLED) {
                                ImeThemeMode.OLED
                            } else {
                                ImeThemeMode.DARK
                            }
                    }
                applyAndRefresh()
            }
        }
        val modeSub =
            when (effMode) {
                ImeThemeMode.AUTO -> "随系统浅色 / 深色模式自动切换"
                ImeThemeMode.DARK -> "固定使用深色界面（键盘与 App 同步）"
                else -> "固定使用浅色界面（键盘与 App 同步）"
            }
        themeCard.addBlock(
            labeledBlock("主题基底", modeSub, modeSeg),
            topMargin = WanwenTheme.S2,
        )

        if (effMode == ImeThemeMode.AUTO || effMode == ImeThemeMode.DARK) {
            val darkOptions = com.osfans.trime.wanwen.ImeDarkStyle.entries
            val darkSeg = Segmented(ctx)
            darkSeg.setItems(darkOptions.map { it.label }, darkOptions.indexOf(effDarkStyle).coerceAtLeast(0)) { idx ->
                val next = darkOptions[idx]
                if (effDarkStyle != next || settings.darkStyle != next) {
                    settings.darkStyle = next
                    if (effMode == ImeThemeMode.DARK) {
                        settings.themeMode =
                            if (next == com.osfans.trime.wanwen.ImeDarkStyle.OLED) {
                                ImeThemeMode.OLED
                            } else {
                                ImeThemeMode.DARK
                            }
                    } else if (settings.themeMode == ImeThemeMode.DYNAMIC) {
                        settings.accentPreset = AccentPreset.DYNAMIC
                        settings.themeMode = ImeThemeMode.AUTO
                    }
                    applyAndRefresh()
                }
            }
            themeCard.addBlock(
                labeledBlock("深色基底", "深色态下可选柔和深灰或纯黑 OLED（更省电）", darkSeg),
                topMargin = WanwenTheme.S2,
            )
        }

        if (effMode == ImeThemeMode.LIGHT || effMode == ImeThemeMode.AUTO) {
            val surfaces = ImeSurfaceStyle.entries
            val surfaceSeg = Segmented(ctx)
            surfaceSeg.setItems(surfaces.map { it.label }, surfaces.indexOf(settings.surfaceStyle).coerceAtLeast(0)) { idx ->
                val next = surfaces[idx]
                if (settings.surfaceStyle != next) {
                    settings.surfaceStyle = next
                    preview.refresh()
                    rebuildControls()
                }
            }
            themeCard.addBlock(
                labeledBlock("浅色质感", "仅浅色态生效，可与动态取色叠加使用", surfaceSeg),
                topMargin = WanwenTheme.S2,
            )
        }

        val accentRow =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        val dynamicChip =
            TextView(ctx).apply {
                text = "动态取色"
                WanwenTheme.applyText(
                    this,
                    WanwenTheme.caption,
                    if (useDynamicAccent) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                )
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, dp(10), 0)
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(999).toFloat()
                        setColor(if (useDynamicAccent) WanwenTheme.accentSoft else WanwenTheme.sunken)
                        if (useDynamicAccent) setStroke(dp(1.5f).coerceAtLeast(1), WanwenTheme.accent)
                    }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (settings.themeMode == ImeThemeMode.DYNAMIC) {
                        settings.themeMode = ImeThemeMode.AUTO
                    }
                    settings.accentPreset = AccentPreset.DYNAMIC
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                        host.toast("当前系统低于 Android 12，将回退为薄荷翠")
                    }
                    applyAndRefresh()
                }
            }
        accentRow.addView(
            dynamicChip,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply {
                marginEnd = dp(10)
            },
        )
        AccentPreset.selectable.forEachIndexed { idx, preset ->
            val selected = !useDynamicAccent && settings.accentPreset == preset
            val dot = buildAccentDot(preset.argb, selected, preset.label) {
                if (settings.themeMode == ImeThemeMode.DYNAMIC) {
                    settings.themeMode = ImeThemeMode.AUTO
                }
                settings.accentPreset = preset
                applyAndRefresh()
            }
            accentRow.addView(
                dot,
                LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    if (idx > 0) marginStart = dp(8)
                },
            )
        }
        val customSelected = !useDynamicAccent && settings.accentPreset == AccentPreset.CUSTOM
        val customHexChip =
            TextView(ctx).apply {
                text = if (customSelected) String.format("#%06X", settings.customAccentArgb and 0xFFFFFF) else "调色盘"
                WanwenTheme.applyText(this, WanwenTheme.caption, if (customSelected) WanwenTheme.accentText else WanwenTheme.inkSecondary)
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, dp(10), 0)
                background =
                    GradientDrawable().apply {
                        cornerRadius = dp(999).toFloat()
                        setColor(if (customSelected) WanwenTheme.accentSoft else WanwenTheme.sunken)
                        if (customSelected) setStroke(dp(1.5f).coerceAtLeast(1), settings.customAccentArgb)
                    }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    ColorPickerDialog.show(ctx, settings.customAccentArgb) { picked ->
                        if (settings.themeMode == ImeThemeMode.DYNAMIC) {
                            settings.themeMode = ImeThemeMode.AUTO
                        }
                        settings.customAccentArgb = picked
                        settings.accentPreset = AccentPreset.CUSTOM
                        applyAndRefresh()
                    }
                }
            }
        accentRow.addView(
            customHexChip,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply {
                marginStart = dp(10)
            },
        )
        val accentScroll =
            HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                addView(accentRow)
            }
        val accentHexLabel =
            when {
                useDynamicAccent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    "当前 动态取色（随系统壁纸，键盘与 App 同步）"
                useDynamicAccent ->
                    "Android 12+ 支持动态取色，当前回退薄荷翠"
                settings.accentPreset == AccentPreset.CUSTOM ->
                    "当前自定义 ${String.format("#%06X", settings.customAccentArgb and 0xFFFFFF)}（键盘与 App 同步）"
                else ->
                    "当前 ${settings.accentPreset.label}（键盘与 App 同步）"
            }
        themeCard.addBlock(
            labeledBlock("强调色", accentHexLabel, accentScroll),
            topMargin = WanwenTheme.S2,
        )
        column.addView(themeCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

        buildWallpaperCard()
    }

    private fun buildWallpaperCard() {
        val wpExists = WallpaperStorage.exists(ctx)
        val wpActive = settings.wallpaperEnabled && wpExists
        val wpCard = HyperCardGroup(ctx)
        wpCard.addActionRow(
            title = "自定义键盘壁纸",
            subtitle = if (wpActive) "已启用壁纸，点击更换图片" else "从相册选择图片作为键盘背景，仅保存在本机",
            actionLabel = if (wpActive) "更换" else "选择",
            primaryAction = !wpActive,
            onClick = { pickWallpaperFromGallery() },
        )
        if (wpActive) {
            val wpStrip =
                WallpaperPreviewStrip(ctx).apply {
                    roundOutline(12f)
                    reload(settings.wallpaperBlurDp, settings.wallpaperDimPercent, settings.wallpaperCropAlign)
                }
            wpCard.addBlock(wpStrip, topMargin = WanwenTheme.S1)
            val contrastBlock = wpCard.addStatusBlock("")
            fun updateContrastHint() {
                val effLuma =
                    ImeWallpaperLogic.computeEffectiveLuminance(
                        settings.wallpaperLuma,
                        settings.wallpaperDimPercent,
                    )
                val inkLabel = if (ImeWallpaperLogic.shouldUseLightInk(effLuma)) "浅色文字" else "深色文字"
                val strokeLabel =
                    if (ImeWallpaperLogic.needsTextStroke(effLuma, settings.wallpaperKeyAlpha)) {
                        "，并增强文字清晰度"
                    } else {
                        ""
                    }
                contrastBlock.setStatus("已自动匹配${inkLabel}${strokeLabel}")
            }
            wpCard.addRow(
                SliderRow(
                    ctx,
                    "背景模糊",
                    ImeWallpaperLogic.BLUR_MIN_DP,
                    ImeWallpaperLogic.BLUR_MAX_DP,
                    ImeWallpaperLogic.BLUR_STEP_DP,
                    "dp",
                ) { v -> "${v.roundToInt()} dp" }.apply {
                    value = settings.wallpaperBlurDp
                    onChange { v ->
                        settings.wallpaperBlurDp = v
                        wpStrip.reload(v, settings.wallpaperDimPercent, settings.wallpaperCropAlign)
                        preview.refresh()
                    }
                },
            )
            wpCard.addRow(
                SliderRow(
                    ctx,
                    "明暗遮罩",
                    ImeWallpaperLogic.DIM_MIN_PERCENT.toFloat(),
                    ImeWallpaperLogic.DIM_MAX_PERCENT.toFloat(),
                    ImeWallpaperLogic.DIM_STEP_PERCENT.toFloat(),
                    "%",
                ) { v ->
                    val pct = v.roundToInt()
                    when {
                        pct > 0 -> "压暗 ${pct}%"
                        pct < 0 -> "提亮 ${-pct}%"
                        else -> "原图"
                    }
                }.apply {
                    value = settings.wallpaperDimPercent.toFloat()
                    onChange { v ->
                        settings.wallpaperDimPercent = v.roundToInt()
                        wpStrip.updateDim(settings.wallpaperDimPercent)
                        updateContrastHint()
                        preview.refresh()
                    }
                },
            )
            wpCard.addRow(
                SliderRow(
                    ctx,
                    "键帽不透明度",
                    ImeWallpaperLogic.KEY_ALPHA_MIN.toFloat(),
                    ImeWallpaperLogic.KEY_ALPHA_MAX.toFloat(),
                    ImeWallpaperLogic.KEY_ALPHA_STEP.toFloat(),
                    "%",
                ) { v -> "${v.roundToInt()}%" }.apply {
                    value = settings.wallpaperKeyAlpha.toFloat()
                    onChange { v ->
                        settings.wallpaperKeyAlpha = v.roundToInt()
                        updateContrastHint()
                        preview.refresh()
                    }
                },
            )
            val alignValues = listOf(1, 0, 2)
            wpCard.addSegmentedBlock(
                title = "取景位置",
                items = listOf("靠上", "居中", "靠下"),
                selected = alignValues.indexOf(settings.wallpaperCropAlign).coerceAtLeast(1),
            ) { idx ->
                val next = alignValues[idx]
                if (settings.wallpaperCropAlign != next) {
                    settings.wallpaperCropAlign = next
                    settings.wallpaperVersion = System.currentTimeMillis()
                    wpStrip.updateAlign(next)
                    preview.refresh()
                }
            }
            updateContrastHint()
            wpCard.addActionRow(
                title = "清除壁纸",
                subtitle = "移除已选壁纸并恢复主题背景",
                actionLabel = "清除",
                destructiveAction = true,
            ) {
                WanwenDialog.show(
                    ctx,
                    "清除键盘壁纸",
                    "清除后将移除已选壁纸并恢复主题背景。",
                    confirm = "清除",
                    destructive = true,
                ) {
                    WallpaperStorage.clear(ctx)
                    settings.wallpaperEnabled = false
                    settings.wallpaperVersion = System.currentTimeMillis()
                    preview.refresh()
                    rebuildControls()
                    host.toast("已清除壁纸")
                }
            }
        }
        column.addView(wpCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun pickWallpaperFromGallery() {
        val ref = WeakReference(this)
        val appCtx = ctx.applicationContext
        host.pickFile("image/*") { uri ->
            host.toast("正在处理壁纸…")
            Thread({
                val res = WallpaperStorage.importFromUri(appCtx, uri)
                val s = ref.get() ?: return@Thread
                s.host.activity.runOnUiThread {
                    if (s.host.activity.isDestroyed || s.host.activity.isFinishing) return@runOnUiThread
                    res.fold(
                        onSuccess = { luma ->
                            s.settings.wallpaperLuma = luma
                            s.settings.wallpaperEnabled = true
                            s.settings.wallpaperVersion = System.currentTimeMillis()
                            s.preview.refresh()
                            s.rebuildControls()
                            s.host.toast("壁纸已应用")
                        },
                        onFailure = { err ->
                            s.host.toast("壁纸导入失败：${err.message ?: "请换一张图片"}")
                        },
                    )
                }
            }, "wanwen-wallpaper-import").apply { isDaemon = true }.start()
        }
    }

    private fun buildTypographyTab() {
        val styleCard = HyperCardGroup(ctx)
        val capStyles =
            listOf(
                KeyCapStyle.STANDARD to "标准圆角",
                KeyCapStyle.BORDERLESS to "极简无框",
                KeyCapStyle.EMBOSSED to "微立体",
            )
        val capRow =
            row().apply {
                capStyles.forEachIndexed { idx, (style, label) ->
                    addView(
                        ctx.visualChoiceCard(
                            label = label,
                            selected = settings.keyCapStyle == style,
                            preview = KeyCapSpecThumbView(ctx, style),
                            previewHeightDp = 50,
                        ) {
                            if (settings.keyCapStyle != style) {
                                settings.keyCapStyle = style
                                preview.refresh()
                                rebuildControls()
                            }
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx > 0) marginStart = dp(8)
                        },
                    )
                }
            }
        styleCard.addBlock(
            labeledBlock("键帽风格", null, capRow),
            topMargin = WanwenTheme.S2,
        )
        styleCard.addRow(
            SliderRow(
                ctx,
                "按键字号",
                WanwenSpec.KEY_FONT_SCALE_MIN,
                WanwenSpec.KEY_FONT_SCALE_MAX,
                WanwenSpec.KEY_FONT_SCALE_STEP,
                "%",
            ) { v -> "${(v * 100f).roundToInt()}%" }.apply {
                value = settings.keyFontScale
                onChange { v ->
                    settings.keyFontScale = v
                    preview.refresh()
                }
            },
        )
        styleCard.addRow(
            SliderRow(
                ctx,
                "候选字号",
                WanwenSpec.CANDIDATE_FONT_SCALE_MIN,
                WanwenSpec.CANDIDATE_FONT_SCALE_MAX,
                WanwenSpec.CANDIDATE_FONT_SCALE_STEP,
                "%",
            ) { v -> "${(v * 100f).roundToInt()}%" }.apply {
                value = settings.candidateFontScale
                onChange { v ->
                    settings.candidateFontScale = v
                    preview.refresh()
                }
            },
        )
        val weights = KeyFontWeight.entries
        val weightSeg = Segmented(ctx)
        weightSeg.setItems(weights.map { it.label }, weights.indexOf(settings.keyFontWeight).coerceAtLeast(0)) { idx ->
            val next = weights[idx]
            if (settings.keyFontWeight != next) {
                settings.keyFontWeight = next
                preview.refresh()
            }
        }
        styleCard.addBlock(
            labeledBlock("按键字重", null, weightSeg),
            topMargin = WanwenTheme.S2,
        )
        styleCard.addSwitchRow(
            title = "字母大小写跟随 Shift",
            subtitle = "关闭后英文态键帽保持大写显示",
            checked = settings.letterCaseFollowShift,
        ) {
            settings.letterCaseFollowShift = it
            preview.refresh()
        }
        styleCard.addSwitchRow(
            title = "显示键面角标",
            subtitle = "隐藏后仍保留上滑输入符号手势",
            checked = settings.showKeyCornerHints,
        ) {
            settings.showKeyCornerHints = it
            preview.refresh()
        }
        styleCard.addSwitchRow(
            title = "双拼键面助记",
            subtitle = "使用小鹤 / 自然码时在角标显示韵母与声母",
            checked = settings.shuangpinKeyHints,
        ) {
            settings.shuangpinKeyHints = it
            preview.refresh()
        }
        column.addView(styleCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildSizeTab() {
        val geoCard = HyperCardGroup(ctx)
        addGeoSlider(
            geoCard,
            "键盘高度",
            WanwenSpec.KEYBOARD_HEIGHT_MIN_DP.toFloat(),
            WanwenSpec.KEYBOARD_HEIGHT_MAX_DP.toFloat(),
            WanwenSpec.KEYBOARD_HEIGHT_STEP_DP.toFloat(),
            { settings.keyboardHeightDp.toFloat() },
            { settings.keyboardHeightDp = it.roundToInt() },
        )
        addGeoSlider(
            geoCard,
            "底部区域",
            WanwenSpec.BOTTOM_AREA_MIN_DP.toFloat(),
            WanwenSpec.BOTTOM_AREA_MAX_DP.toFloat(),
            WanwenSpec.BOTTOM_AREA_STEP_DP.toFloat(),
            { settings.bottomAreaDp.toFloat() },
            { settings.bottomAreaDp = it.roundToInt() },
        )
        addGeoSlider(
            geoCard,
            "左右留白",
            WanwenSpec.KEYBOARD_SIDE_PADDING_MIN_DP,
            WanwenSpec.KEYBOARD_SIDE_PADDING_MAX_DP,
            WanwenSpec.KEYBOARD_SIDE_PADDING_STEP_DP,
            { settings.sidePaddingDp },
            { settings.sidePaddingDp = it },
        )
        addGeoSlider(
            geoCard,
            "键距",
            WanwenSpec.KEY_GAP_H_MIN_DP,
            WanwenSpec.KEY_GAP_H_MAX_DP,
            WanwenSpec.KEY_GAP_H_STEP_DP,
            { settings.keyGapDp },
            { settings.keyGapDp = it },
        )
        addGeoSlider(
            geoCard,
            "键帽圆角",
            WanwenSpec.KEY_RADIUS_MIN_DP,
            WanwenSpec.KEY_RADIUS_MAX_DP,
            WanwenSpec.KEY_RADIUS_STEP_DP,
            { settings.keyRadiusDp },
            { settings.keyRadiusDp = it },
        )
        guardHintBlock = geoCard.addStatusBlock("")
        updateGuardReadout()

        geoCard.addActionRow(
            title = "恢复外观默认",
            subtitle = "重置皮肤、配色、壁纸、字体与尺寸间距",
            actionLabel = "恢复",
            destructiveAction = true,
        ) {
            WanwenDialog.show(
                ctx,
                "恢复外观默认",
                "将重置皮肤、配色、壁纸、字体、键帽风格与尺寸与间距，不影响触感、词库与同步。",
                confirm = "恢复",
                destructive = true,
            ) {
                WallpaperStorage.clear(ctx)
                settings.resetAppearanceDefaults()
                preview.refresh()
                rebuildControls()
                host.toast("已恢复外观默认")
            }
        }
        column.addView(geoCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun buildSkinCard(
        preset: ThemeSkinPreset,
        selected: Boolean,
    ): FrameLayout {
        val p =
            ImeThemeEngine.resolve(
                mode = preset.mode,
                surfaceStyle = preset.surfaceStyle,
                accentPreset = preset.accentPreset,
                customAccentArgb = preset.accentPreset.argb,
                systemNight = false,
            )
        val content =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(5), dp(5), dp(5), dp(4))
                addView(
                    SkinThumbView(ctx, p, preset.capStyle),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58)),
                )
                addView(
                    ctx.text(
                        preset.label,
                        WanwenTheme.caption,
                        if (selected) WanwenTheme.accentText else WanwenTheme.ink,
                    ).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)),
                )
            }
        return FrameLayout(ctx).apply {
            background =
                GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (selected) WanwenTheme.accentSoft else WanwenTheme.card)
                    setStroke(
                        if (selected) dp(2f).coerceAtLeast(2) else dp(1f).coerceAtLeast(1),
                        if (selected) preset.accentPreset.argb else WanwenTheme.lineStrong,
                    )
                }
            addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (selected) {
                val badge =
                    FrameLayout(ctx).apply {
                        background =
                            GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(preset.accentPreset.argb)
                            }
                        addView(
                            iconView(ctx, WanwenIcon.CHECK, 12, ImeThemeEngine.safeOnAccent(preset.accentPreset.argb)),
                            FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER),
                        )
                    }
                addView(
                    badge,
                    FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(4)
                        marginEnd = dp(4)
                    },
                )
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                settings.themeMode = preset.mode
                if (preset.mode == ImeThemeMode.OLED) {
                    settings.darkStyle = com.osfans.trime.wanwen.ImeDarkStyle.OLED
                }
                settings.surfaceStyle = preset.surfaceStyle
                settings.accentPreset = preset.accentPreset
                settings.keyCapStyle = preset.capStyle
                host.toast("已应用「${preset.label}」")
                if (WanwenTheme.apply(ctx)) {
                    (host.activity as? com.osfans.trime.wanwen.MainActivity)?.recreateForTheme()
                    return@setOnClickListener
                }
                preview.refresh()
                rebuildControls()
            }
        }
    }

    private fun buildAccentDot(
        argb: Int,
        selected: Boolean,
        label: String,
        onClick: () -> Unit,
    ): FrameLayout =
        FrameLayout(ctx).apply {
            contentDescription = label
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(argb)
                    if (selected) setStroke(dp(2.5f).coerceAtLeast(2), WanwenTheme.ink)
                }
            if (selected) {
                val checkColor = ImeThemeEngine.safeOnAccent(argb)
                addView(
                    iconView(ctx, WanwenIcon.CHECK, 16, checkColor),
                    FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER),
                )
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun labeledBlock(
        title: String,
        subtitle: String?,
        content: View,
    ): LinearLayout =
        ctx.column().apply {
            addView(ctx.text(title, WanwenTheme.rowTitle, WanwenTheme.ink))
            if (!subtitle.isNullOrBlank()) {
                addView(
                    ctx.text(subtitle, WanwenTheme.caption, WanwenTheme.inkSecondary),
                    fullWidth(dp(2)),
                )
            }
            addView(content, fullWidth(ctx.dp(WanwenTheme.S2)))
        }

    private fun addGeoSlider(
        card: HyperCardGroup,
        title: String,
        min: Float,
        max: Float,
        step: Float,
        read: () -> Float,
        write: (Float) -> Unit,
    ) {
        val slider =
            SliderRow(ctx, title, min, max, step, "dp") { v ->
                if (step >= 1f) "${v.roundToInt()} dp" else "${"%.1f".format(v)} dp"
            }
        slider.value = read()
        slider.onChange { v ->
            write(v)
            updateGuardReadout()
            preview.refresh()
        }
        card.addRow(slider)
    }

    private fun updateGuardReadout() {
        val block = guardHintBlock ?: return
        val oneHand = settings.oneHand != OneHandSetting.OFF
        val refWidthDp = if (oneHand) 390f * 0.84f else 390f
        val safe =
            KeyLayout.clampGeometryForMinKeyWidth(
                layoutWidthDp = refWidthDp,
                sideDp = settings.sidePaddingDp,
                gapHDp = settings.keyGapDp,
            )
        if (safe.clamped) {
            block.setStatus("已自动微调留白与键距，避免按键过窄难按")
        } else {
            block.setStatus("")
        }
    }
}

/** 皮肤画廊迷你键盘缩略图：直观展示底板、候选胶囊、3 排键帽、强调回车与 STANDARD/EMBOSSED/BORDERLESS 风格差异 */
private class SkinThumbView(
    context: Context,
    private val palette: ImePalette,
    private val capStyle: KeyCapStyle,
) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.keyboardCanvas }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.keyCap }
    private val funcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.functionCap }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.accent }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.accentSoft }
    private val textHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.inkTertiary }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.keyShadow }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.dp(0.8f).coerceAtLeast(1).toFloat()
            color = palette.keyOutline
        }
    private val rect = RectF()
    private val outerRadius = context.dp(9f).toFloat()
    private val keyRadius = context.dp(3f).toFloat()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 键盘底板
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, outerRadius, outerRadius, bgPaint)

        val pad = dp(5f).toFloat()
        val innerW = w - pad * 2f

        // 顶部迷你候选条（高亮首候选胶囊 + 淡次候选）
        val barTop = pad
        val barH = dp(7f).toFloat()
        rect.set(pad, barTop, pad + innerW * 0.30f, barTop + barH)
        canvas.drawRoundRect(rect, barH / 2f, barH / 2f, pillPaint)
        rect.set(pad + innerW * 0.35f, barTop + dp(1.5f), pad + innerW * 0.56f, barTop + barH - dp(1.5f))
        canvas.drawRoundRect(rect, dp(2f).toFloat(), dp(2f).toFloat(), textHintPaint)
        rect.set(pad + innerW * 0.61f, barTop + dp(1.5f), pad + innerW * 0.78f, barTop + barH - dp(1.5f))
        canvas.drawRoundRect(rect, dp(2f).toFloat(), dp(2f).toFloat(), textHintPaint)

        // 3 排迷你键帽
        val keysTop = barTop + barH + dp(4f)
        val gap = dp(2.2f).toFloat()
        val rows = 3
        val rowH = ((h - keysTop - pad - gap * (rows - 1)) / rows).coerceAtLeast(1f)

        fun drawMiniKey(left: Float, top: Float, width: Float, paint: Paint, forceVisible: Boolean = false) {
            if (capStyle == KeyCapStyle.BORDERLESS) {
                if (forceVisible) {
                    rect.set(left, top, left + width, top + rowH)
                    canvas.drawRoundRect(rect, keyRadius, keyRadius, paint)
                } else {
                    // 无边框态用极短横杠示意键位字符，与标准/微立体拉开明显辨识度
                    val lw = (width * 0.48f).coerceAtLeast(dp(2f).toFloat())
                    val lh = dp(1.5f).toFloat()
                    rect.set(left + (width - lw) / 2f, top + (rowH - lh) / 2f, left + (width + lw) / 2f, top + (rowH + lh) / 2f)
                    canvas.drawRoundRect(rect, lh / 2f, lh / 2f, textHintPaint)
                }
                return
            }
            rect.set(left, top + dp(0.8f), left + width, top + rowH + dp(0.8f))
            canvas.drawRoundRect(rect, keyRadius, keyRadius, shadowPaint)
            rect.set(left, top, left + width, top + rowH)
            canvas.drawRoundRect(rect, keyRadius, keyRadius, paint)
            if (capStyle == KeyCapStyle.EMBOSSED) {
                canvas.drawRoundRect(rect, keyRadius, keyRadius, strokePaint)
            }
        }

        // 第 1 排：7 枚字母键
        val cols1 = 7
        val kw1 = (innerW - gap * (cols1 - 1)) / cols1
        for (c in 0 until cols1) {
            drawMiniKey(pad + c * (kw1 + gap), keysTop, kw1, keyPaint)
        }

        // 第 2 排：左功能 + 4 字母 + 右功能
        val y2 = keysTop + rowH + gap
        val fw = kw1 * 1.35f
        val midW = (innerW - fw * 2f - gap * 5f) / 4f
        var x = pad
        drawMiniKey(x, y2, fw, funcPaint)
        x += fw + gap
        for (c in 0 until 4) {
            drawMiniKey(x, y2, midW, keyPaint)
            x += midW + gap
        }
        drawMiniKey(x, y2, fw, funcPaint)

        // 第 3 排：左功能 + 空格 + 右强调色回车
        val y3 = y2 + rowH + gap
        val enterW = kw1 * 1.7f
        val leftW = kw1 * 1.3f
        val spaceW = innerW - enterW - leftW - gap * 2f
        drawMiniKey(pad, y3, leftW, funcPaint)
        drawMiniKey(pad + leftW + gap, y3, spaceW, keyPaint)
        drawMiniKey(pad + leftW + gap + spaceW + gap, y3, enterW, accentPaint, forceVisible = true)
    }
}

/** 26 键 / 9 键 / 单手模式 极简几何骨架缩略图（9 键严格对齐真实 5 列比例） */
private class LayoutSkeletonThumbView(
    context: Context,
    private val nineKey: Boolean,
    private val oneHand: OneHandSetting,
) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.keyboardCanvas }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.card }
    private val funcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.functionCap }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.accent }
    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x337A7E87 }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = dp(8f).toFloat()
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, bgPaint)

        val pad = dp(5f).toFloat()
        val innerH = (h - pad * 2f).coerceAtLeast(1f)
        val rawInnerW = (w - pad * 2f).coerceAtLeast(1f)
        // 按真机键盘常见宽高比（1.85:1）等比居中，避免宽卡把 26 键/9 键横向拉扁
        val plateW = minOf(rawInnerW, innerH * 1.85f)
        val plateLeft = (w - plateW) / 2f
        val kbLeft: Float
        val kbW: Float
        when (oneHand) {
            OneHandSetting.LEFT -> {
                kbLeft = plateLeft
                kbW = plateW * 0.72f
                rect.set(kbLeft + kbW + dp(4f), pad + dp(4f), plateLeft + plateW, h - pad - dp(4f))
                canvas.drawRoundRect(rect, dp(4f).toFloat(), dp(4f).toFloat(), gutterPaint)
            }
            OneHandSetting.RIGHT -> {
                kbW = plateW * 0.72f
                kbLeft = plateLeft + plateW - kbW
                rect.set(plateLeft, pad + dp(4f), kbLeft - dp(4f), h - pad - dp(4f))
                canvas.drawRoundRect(rect, dp(4f).toFloat(), dp(4f).toFloat(), gutterPaint)
            }
            else -> {
                kbLeft = plateLeft
                kbW = plateW
            }
        }
        val gap = dp(2.2f).toFloat()
        if (nineKey) {
            val rows = 4
            val rowH = ((h - pad * 2f - gap * (rows - 1)) / rows).coerceAtLeast(1f)
            val weights = floatArrayOf(0.17f, 0.215f, 0.215f, 0.215f, 0.185f)
            val usable = (kbW - gap * 4f).coerceAtLeast(1f)
            val colW = FloatArray(5) { weights[it] * usable }
            val colX = FloatArray(5)
            var x = kbLeft
            for (i in 0 until 5) {
                colX[i] = x
                x += colW[i] + gap
            }
            val kr = dp(2.4f).toFloat()
            // 左列 3 排高竖条
            rect.set(colX[0], pad, colX[0] + colW[0], pad + rowH * 3f + gap * 2f)
            canvas.drawRoundRect(rect, kr, kr, funcPaint)
            // 中间 3×3 九宫格
            for (row in 0..2) {
                val y = pad + row * (rowH + gap)
                for (col in 1..3) {
                    rect.set(colX[col], y, colX[col] + colW[col], y + rowH)
                    canvas.drawRoundRect(rect, kr, kr, keyPaint)
                }
            }
            // 右列：退格 / 重输 / 跨两排回车
            rect.set(colX[4], pad, colX[4] + colW[4], pad + rowH)
            canvas.drawRoundRect(rect, kr, kr, funcPaint)
            rect.set(colX[4], pad + rowH + gap, colX[4] + colW[4], pad + rowH * 2f + gap)
            canvas.drawRoundRect(rect, kr, kr, funcPaint)
            rect.set(colX[4], pad + (rowH + gap) * 2f, colX[4] + colW[4], pad + rowH * 4f + gap * 3f)
            canvas.drawRoundRect(rect, kr, kr, accentPaint)
            // 底排 4 键严格对齐 col 0..3
            val by = pad + (rowH + gap) * 3f
            for (col in 0..3) {
                rect.set(colX[col], by, colX[col] + colW[col], by + rowH)
                canvas.drawRoundRect(rect, kr, kr, if (col == 2) keyPaint else funcPaint)
            }
        } else {
            val rows = 3
            val rowH = ((h - pad * 2f - gap * (rows - 1)) / rows).coerceAtLeast(1f)
            val counts = if (kbW < dp(76f)) intArrayOf(7, 6, 5) else intArrayOf(10, 9, 7)
            counts.forEachIndexed { rowIdx, count ->
                val y = pad + rowIdx * (rowH + gap)
                val rowRatio = if (rowIdx == 0) 1f else if (rowIdx == 1) 0.90f else 0.78f
                val rw = kbW * rowRatio
                val rx = kbLeft + (kbW - rw) / 2f
                val kw = (rw - gap * (count - 1)) / count
                for (i in 0 until count) {
                    val x = rx + i * (kw + gap)
                    rect.set(x, y, x + kw, y + rowH)
                    val isEnter = rowIdx == 2 && i == count - 1
                    canvas.drawRoundRect(rect, dp(2f).toFloat(), dp(2f).toFloat(), if (isEnter) accentPaint else keyPaint)
                }
            }
        }
    }
}

/** 单键「A」放大特写缩略图，直观对比标准圆角 / 极简无框 / 微立体 */
private class KeyCapSpecThumbView(
    context: Context,
    private val capStyle: KeyCapStyle,
) : View(context) {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.keyboardCanvas }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26101828 }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = WanwenTheme.card }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1.2f).coerceAtLeast(1).toFloat()
            color = 0x33141518
        }
    private val labelPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WanwenTheme.ink
            textAlign = Paint.Align.CENTER
            typeface = WanwenTheme.typeface(context, 600)
        }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, dp(8f).toFloat(), dp(8f).toFloat(), bgPaint)

        val kw = minOf(w * 0.56f, dp(36f).toFloat())
        val kh = minOf(h * 0.72f, dp(34f).toFloat())
        val left = (w - kw) / 2f
        val top = (h - kh) / 2f
        val kr = dp(7f).toFloat()
        when (capStyle) {
            KeyCapStyle.STANDARD -> {
                rect.set(left, top + dp(1.5f), left + kw, top + kh + dp(1.5f))
                canvas.drawRoundRect(rect, kr, kr, shadowPaint)
                rect.set(left, top, left + kw, top + kh)
                canvas.drawRoundRect(rect, kr, kr, capPaint)
            }
            KeyCapStyle.EMBOSSED -> {
                rect.set(left, top + dp(2.8f), left + kw, top + kh + dp(2.8f))
                canvas.drawRoundRect(rect, kr, kr, shadowPaint)
                rect.set(left, top - dp(0.6f), left + kw, top + kh - dp(0.6f))
                canvas.drawRoundRect(rect, kr, kr, capPaint)
                canvas.drawRoundRect(rect, kr, kr, strokePaint)
            }
            KeyCapStyle.BORDERLESS -> Unit
        }
        labelPaint.textSize = WanwenTheme.sp(context, 18f)
        val fm = labelPaint.fontMetrics
        canvas.drawText("A", w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, labelPaint)
    }
}

/** 真实壁纸缩略预览条（异步加载位图 + 实时响应模糊/明暗遮罩/取景对齐） */
private class WallpaperPreviewStrip(
    context: Context,
) : View(context) {
    private var bitmap: android.graphics.Bitmap? = null
    private var dimPercent: Int = 0
    private var cropAlign: Int = 0
    private var lastBlurStep: Int = -1
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val srcRect = android.graphics.Rect()
    private val dstRect = RectF()

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), dp(76))
    }

    fun reload(blurDp: Float, dimPct: Int, align: Int) {
        dimPercent = dimPct
        cropAlign = align
        val step = blurDp.roundToInt()
        if (step == lastBlurStep && bitmap != null) {
            invalidate()
            return
        }
        lastBlurStep = step
        val appCtx = context.applicationContext
        val ref = WeakReference(this)
        Thread({
            val bmp = WallpaperStorage.loadBitmap(appCtx, blurDp)
            val v = ref.get() ?: return@Thread
            v.post {
                v.bitmap = bmp
                v.invalidate()
            }
        }, "wanwen-wp-strip").apply { isDaemon = true }.start()
    }

    fun updateDim(dimPct: Int) {
        dimPercent = dimPct
        invalidate()
    }

    fun updateAlign(align: Int) {
        cropAlign = align
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            val viewRatio = w / h
            val bmpRatio = bmp.width.toFloat() / bmp.height.toFloat()
            if (bmpRatio > viewRatio) {
                val sw = (bmp.height * viewRatio).roundToInt().coerceIn(1, bmp.width)
                val sx = (bmp.width - sw) / 2
                srcRect.set(sx, 0, sx + sw, bmp.height)
            } else {
                val sh = (bmp.width / viewRatio).roundToInt().coerceIn(1, bmp.height)
                val sy =
                    when (cropAlign) {
                        1 -> 0
                        2 -> bmp.height - sh
                        else -> (bmp.height - sh) / 2
                    }
                srcRect.set(0, sy, bmp.width, sy + sh)
            }
            dstRect.set(0f, 0f, w, h)
            canvas.drawBitmap(bmp, srcRect, dstRect, bmpPaint)
        } else {
            overlayPaint.color = WanwenTheme.sunken
            rect.set(0f, 0f, w, h)
            canvas.drawRect(rect, overlayPaint)
        }
        if (dimPercent != 0) {
            val alpha = ((kotlin.math.abs(dimPercent) / 100f) * 200f).roundToInt().coerceIn(0, 200)
            overlayPaint.color = if (dimPercent > 0) (alpha shl 24) else ((alpha shl 24) or 0x00FFFFFF)
            canvas.drawRect(0f, 0f, w, h, overlayPaint)
        }
    }
}
