/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.osfans.trime.wanwen.net.RewriteStyle
import com.osfans.trime.wanwen.net.TranslateLanguage
import com.osfans.trime.wanwen.ui2.WanwenTheme
import com.osfans.trime.wanwen.ui2.roundOutline
import com.osfans.trime.wanwen.ui2.shape
import com.osfans.trime.wanwen.ui2.textButton

/**
 * 键盘内 AI 重写 / 翻译浮层（满幅面板）。
 *
 * - 顶栏玻璃分段条「重写 | 翻译」替代静态标题；
 * - 风格 / 语言胶囊单行等距；
 * - 单张放大圆角白卡承载结果与唯一一行状态（不重复报错），空态居中一句提示；
 * - 底栏动态 1–2 颗按钮：开始 → 停止生成 → 重试/撤销 + 替换上屏。
 */
class AiAssistPanel(
    context: Context,
) : ImePanelScaffold(context, "") {
    enum class Mode(
        val label: String,
    ) {
        REWRITE("重写"),
        TRANSLATE("翻译"),
    }

    var onConfigChanged: (() -> Unit)? = null
    var onGenerate: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onReplace: (() -> Unit)? = null
    var onUndo: (() -> Unit)? = null
    var onOpenSettings: (() -> Unit)? = null

    var mode: Mode = Mode.REWRITE
        private set
    var style: RewriteStyle = RewriteStyle.POLISH
        private set
    var language: TranslateLanguage = TranslateLanguage.ENGLISH
        private set

    private var sourceText: String = ""
    private var resultText: String = ""
    private var statusMessage: String = ""
    private var statusError: Boolean = false
    private var statusNeedsConfig: Boolean = false
    private var generating: Boolean = false
    private var undoAvailable: Boolean = false
    private var zhChoice: TranslateLanguage = TranslateLanguage.SIMPLIFIED_CHINESE
    private var footerKey: String = ""

    private val segmented =
        GlassSegmentedControl(context, listOf(Mode.REWRITE.label, Mode.TRANSLATE.label), 0).apply {
            onSelect = { index ->
                val next = Mode.entries.getOrElse(index) { Mode.REWRITE }
                if (next != mode) {
                    mode = next
                    renderAll()
                    onConfigChanged?.invoke()
                }
            }
        }
    private val chipStrip = GlassChipStrip(context, styleLabels(), 0)

    private val card =
        FrameLayout(context).apply {
            background = shape(context, ImeTheme.card, WanwenTheme.R_CARD)
            roundOutline(WanwenTheme.R_CARD)
            elevation = dp(WanwenTheme.ELEV_CARD).toFloat()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = WanwenTheme.shadowAmbient
                outlineSpotShadowColor = WanwenTheme.shadowSpot
            }
            clipChildren = false
        }
    private val sourceView =
        TextView(context).apply {
            WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.inkSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
    private val hintView =
        TextView(context).apply {
            WanwenTheme.applyText(this, WanwenTheme.body, ImeTheme.inkTertiary)
            gravity = Gravity.CENTER
            text = "选中或输入文字后即可重写 / 翻译"
            includeFontPadding = false
        }
    private val resultView =
        TextView(context).apply {
            WanwenTheme.applyText(this, WanwenTheme.body, ImeTheme.ink)
            setLineSpacing(0f, 1.25f)
            includeFontPadding = false
            setTextIsSelectable(true)
        }
    private val resultScroll =
        ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            overScrollMode = OVER_SCROLL_NEVER
            addView(
                resultView,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
    private val statusView =
        TextView(context).apply {
            WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.inkSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
    private val configButton =
        textButton(context, "去配置", ImeTheme.accentText) { onOpenSettings?.invoke() }.apply {
            setPadding(dp(6f), 0, dp(2f), 0)
            includeFontPadding = false
            visibility = View.GONE
        }
    private val statusRow =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                statusView,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                configButton,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
    private val footerBar =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
    private val footerPrimary =
        panelPrimaryButton(context, "开始重写") { handlePrimary() }
    private val footerSecondary =
        panelGlassButton(context, "重试") { onGenerate?.invoke() }

    init {
        setHeaderCenter(segmented)
        chipStrip.onSelect = { index ->
            applyChipSelection(index)
            renderChips()
            onConfigChanged?.invoke()
        }

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.setPadding(dp(12f), dp(4f), dp(12f), dp(8f))
        content.addView(
            chipStrip,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34f)).apply {
                bottomMargin = dp(8f)
            },
        )

        // 白卡内部：原文单行预览 → 结果滚动区（空态提示叠在中间）→ 唯一一行状态
        val cardInner = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        cardInner.setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        cardInner.addView(
            sourceView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6f)
            },
        )
        val resultBox = FrameLayout(context)
        resultBox.addView(
            resultScroll,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        resultBox.addView(
            hintView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        cardInner.addView(
            resultBox,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        cardInner.addView(
            statusRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4f)
            },
        )
        card.addView(
            cardInner,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        content.addView(
            card,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        body.addView(
            content,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        setFooter(footerBar)
        renderAll()
    }

    fun prepare(
        source: String,
        defaultLanguage: TranslateLanguage,
    ) {
        sourceText = source
        mode = Mode.REWRITE
        style = RewriteStyle.POLISH
        zhChoice =
            if (defaultLanguage == TranslateLanguage.TRADITIONAL_CHINESE) {
                TranslateLanguage.TRADITIONAL_CHINESE
            } else {
                TranslateLanguage.SIMPLIFIED_CHINESE
            }
        language =
            when (defaultLanguage) {
                TranslateLanguage.SIMPLIFIED_CHINESE, TranslateLanguage.TRADITIONAL_CHINESE -> zhChoice
                else -> defaultLanguage
            }
        resultText = ""
        statusMessage = ""
        statusError = false
        statusNeedsConfig = false
        generating = false
        undoAvailable = false
        footerKey = ""
        renderAll()
    }

    fun setSource(source: String) {
        sourceText = source
        renderSource()
        renderHint()
        renderFooter(force = true)
    }

    fun setGenerating(on: Boolean) {
        generating = on
        if (on) {
            resultText = ""
            statusMessage = ""
            statusError = false
            statusNeedsConfig = false
            renderResult()
            renderStatus()
        }
        renderFooter(force = true)
    }

    fun appendDelta(delta: String) {
        if (delta.isEmpty()) return
        resultText += delta
        renderResult()
    }

    fun setResult(text: String) {
        resultText = text
        generating = false
        if (text.isBlank()) {
            statusMessage = "模型没有返回内容"
            statusError = true
            statusNeedsConfig = false
        } else {
            statusMessage = ""
            statusError = false
            statusNeedsConfig = false
        }
        renderResult()
        renderStatus()
        renderFooter(force = true)
    }

    fun setError(
        message: String,
        needsConfig: Boolean = false,
    ) {
        generating = false
        statusMessage = message
        statusError = true
        statusNeedsConfig = needsConfig
        renderStatus()
        renderFooter(force = true)
    }

    fun setStopped() {
        generating = false
        statusMessage = if (resultText.isBlank()) "已停止" else ""
        statusError = false
        statusNeedsConfig = false
        renderStatus()
        renderFooter(force = true)
    }

    fun setUndoAvailable(on: Boolean) {
        undoAvailable = on
        renderFooter(force = true)
    }

    fun setInfo(message: String) {
        statusMessage = message
        statusError = false
        statusNeedsConfig = false
        renderStatus()
    }

    private fun handlePrimary() {
        when {
            generating -> onStop?.invoke()
            resultText.isNotBlank() -> onReplace?.invoke()
            else -> onGenerate?.invoke()
        }
    }

    private fun styleLabels(): List<String> = RewriteStyle.entries.map { it.label }

    private fun languageLabels(): List<String> =
        listOf(
            TranslateLanguage.ENGLISH,
            TranslateLanguage.JAPANESE,
            zhChoice,
            TranslateLanguage.KOREAN,
        ).map { it.shortLabel }

    private fun languageChoices(): List<TranslateLanguage> =
        listOf(
            TranslateLanguage.ENGLISH,
            TranslateLanguage.JAPANESE,
            zhChoice,
            TranslateLanguage.KOREAN,
        )

    private fun applyChipSelection(index: Int) {
        if (mode == Mode.REWRITE) {
            style = RewriteStyle.entries.getOrElse(index) { RewriteStyle.POLISH }
        } else {
            language = languageChoices().getOrElse(index) { TranslateLanguage.ENGLISH }
        }
    }

    private fun renderAll() {
        segmented.selected = mode.ordinal
        renderChips()
        renderSource()
        renderResult()
        renderStatus()
        renderFooter(force = true)
    }

    private fun renderChips() {
        val labels = if (mode == Mode.REWRITE) styleLabels() else languageLabels()
        val selected =
            if (mode == Mode.REWRITE) {
                RewriteStyle.entries.indexOf(style)
            } else {
                languageChoices().indexOf(language).coerceAtLeast(0)
            }
        chipStrip.replaceOptions(labels, selected)
    }

    private fun renderSource() {
        val source = sourceText.trim()
        sourceView.text = "原文：$source"
        sourceView.visibility = if (source.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun onHapticModeChanged(mode: HapticMode) {
        segmented.hapticMode = mode
    }

    override fun refreshTheme() {
        super.refreshTheme()
        card.background = shape(context, ImeTheme.card, WanwenTheme.R_CARD)
        sourceView.setTextColor(ImeTheme.inkSecondary)
        hintView.setTextColor(ImeTheme.inkTertiary)
        configButton.setTextColor(ImeTheme.accentText)
        segmented.invalidate()
        chipStrip.invalidate()
        refreshPanelPrimaryButtonTheme(footerPrimary)
        refreshPanelGlassButtonTheme(footerSecondary)
        renderResult()
        renderStatus()
    }

    private fun renderResult() {
        val blank = resultText.isBlank()
        resultView.text = resultText
        resultView.setTextColor(if (blank) ImeTheme.inkTertiary else ImeTheme.ink)
        resultScroll.visibility = if (blank) View.INVISIBLE else View.VISIBLE
        renderHint()
    }

    private fun renderHint() {
        val blank = resultText.isBlank()
        hintView.visibility = if (blank) View.VISIBLE else View.GONE
        if (blank) {
            hintView.text =
                if (sourceText.isBlank()) {
                    "选中或输入文字后即可重写 / 翻译"
                } else {
                    "点下方按钮生成结果"
                }
        }
    }

    private fun renderStatus() {
        val visible = statusMessage.isNotBlank()
        statusRow.visibility = if (visible) View.VISIBLE else View.GONE
        statusView.text = statusMessage
        statusView.setTextColor(if (statusError) ImeTheme.danger else ImeTheme.inkSecondary)
        configButton.visibility = if (visible && statusNeedsConfig && !generating) View.VISIBLE else View.GONE
    }

    private fun renderFooter(force: Boolean = false) {
        val primaryLabel =
            when {
                generating -> "停止生成"
                resultText.isNotBlank() -> "替换上屏"
                mode == Mode.REWRITE -> "开始重写"
                else -> "开始翻译"
            }
        val showSecondary = !generating && resultText.isNotBlank()
        val secondaryLabel = if (undoAvailable) "撤销" else "重试"
        val key = "$generating|${resultText.isNotBlank()}|$undoAvailable|$primaryLabel|$secondaryLabel|${sourceText.isNotBlank()}"
        if (!force && key == footerKey) return
        footerKey = key
        footerBar.removeAllViews()
        if (showSecondary) {
            footerSecondary.text = secondaryLabel
            footerSecondary.setOnClickListener {
                if (undoAvailable) onUndo?.invoke() else onGenerate?.invoke()
            }
            footerBar.addView(
                footerSecondary,
                LinearLayout.LayoutParams(0, dp(WanwenTheme.H_CONTROL.toFloat()), 1f),
            )
        }
        footerPrimary.text = primaryLabel
        val enabled = generating || resultText.isNotBlank() || sourceText.isNotBlank()
        footerPrimary.isEnabled = enabled
        footerPrimary.alpha = 1f
        footerBar.addView(
            footerPrimary,
            LinearLayout.LayoutParams(
                if (showSecondary) 0 else ViewGroup.LayoutParams.MATCH_PARENT,
                dp(WanwenTheme.H_CONTROL.toFloat()),
                if (showSecondary) 1.6f else 0f,
            ).apply {
                if (showSecondary) marginStart = dp(8f)
            },
        )
    }
}
