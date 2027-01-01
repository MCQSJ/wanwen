/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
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
 * 键盘内 AI 重写 / 翻译浮层（满幅卡片面板）：
 *
 * - 顶栏玻璃分段条「重写 | 翻译」；
 * - 第二排单行风格 / 语言胶囊；
 * - 主卡片：紧凑「原文」凹底预览条 → 流式结果滚动区（空态提供「粘贴剪贴板」，等待首字显示「正在生成…」）→ 柔和状态胶囊；
 * - 底栏（56dp 高，仅避让系统手势条 `insetBottom`，不叠加键盘 `bottomAreaDp`）：
 *   - 按钮统一 42dp 高 / 14dp 圆角，居中留 7dp 上下呼吸间距，彻底杜绝裁切；
 *   - 有结果时并排保留 `[撤销/复制] + [重试] + [替换上屏]`，重试按钮不再丢失。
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
    var onCopy: (() -> Unit)? = null
    var onPasteSource: (() -> Unit)? = null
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
            background = shape(context, ImeTheme.card, 18f, 0.75f, ImeTheme.lineStrong)
            roundOutline(18f)
            elevation = dp(WanwenTheme.ELEV_CARD).toFloat()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = WanwenTheme.shadowAmbient
                outlineSpotShadowColor = WanwenTheme.shadowSpot
            }
            clipChildren = false
        }
    private val sourceBadge =
        TextView(context).apply {
            text = "原文"
            WanwenTheme.applyText(this, WanwenTheme.micro, ImeTheme.inkSecondary)
            setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            background = shape(context, ImeTheme.sunken, 6f)
            includeFontPadding = false
        }
    private val sourceTextView =
        TextView(context).apply {
            WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.inkSecondary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.18f)
            includeFontPadding = false
        }
    private val sourceRow =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, 0, 0, dp(8f))
            addView(
                sourceBadge,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8f)
                    topMargin = dp(1f)
                },
            )
            addView(
                sourceTextView,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
    private val sourceDivider =
        View(context).apply {
            setBackgroundColor(ImeTheme.line)
        }
    private val hintView =
        TextView(context).apply {
            WanwenTheme.applyText(this, WanwenTheme.body, ImeTheme.inkTertiary)
            gravity = Gravity.CENTER
            text = "选中或输入文字后即可重写 / 翻译"
            includeFontPadding = false
        }
    private val pasteChip =
        panelGlassButton(context, "粘贴剪贴板") { onPasteSource?.invoke() }.apply {
            setPadding(dp(14f), 0, dp(14f), 0)
            WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.ink)
            visibility = View.GONE
        }
    private val emptyStateBox =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(
                hintView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            addView(
                pasteChip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32f)).apply {
                    topMargin = dp(10f)
                },
            )
        }
    private val resultView =
        TextView(context).apply {
            WanwenTheme.applyText(this, WanwenTheme.body, ImeTheme.ink)
            setLineSpacing(0f, 1.32f)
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
            setPadding(dp(8f), 0, dp(2f), 0)
            includeFontPadding = false
            visibility = View.GONE
        }
    private val statusRow =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = shape(context, ImeTheme.sunken, 10f)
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
        panelPrimaryButton(context, "开始重写") { handlePrimary() }.apply {
            maxLines = 1
        }
    private val footerRetry =
        panelGlassButton(context, "重试") { onGenerate?.invoke() }.apply {
            maxLines = 1
        }
    private val footerAux =
        panelGlassButton(context, "复制") {
            if (undoAvailable) onUndo?.invoke() else onCopy?.invoke()
        }.apply {
            maxLines = 1
        }

    init {
        setHeaderCenter(segmented)
        setFooterHeightDp(FOOTER_HEIGHT_DP)
        chipStrip.onSelect = { index ->
            applyChipSelection(index)
            renderChips()
            onConfigChanged?.invoke()
        }

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.setPadding(dp(12f), dp(2f), dp(12f), dp(6f))
        content.addView(
            chipStrip,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32f)).apply {
                bottomMargin = dp(8f)
            },
        )

        val cardInner = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        cardInner.setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        cardInner.addView(
            sourceRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        cardInner.addView(
            sourceDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f).coerceAtLeast(1)).apply {
                bottomMargin = dp(8f)
            },
        )
        val resultBox = FrameLayout(context)
        resultBox.addView(
            resultScroll,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        resultBox.addView(
            emptyStateBox,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        cardInner.addView(
            resultBox,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        cardInner.addView(
            statusRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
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
        renderHint()
        renderFooter(force = true)
    }

    fun appendDelta(delta: String) {
        if (delta.isEmpty()) return
        resultText += delta
        renderResult()
        resultScroll.post { resultScroll.fullScroll(View.FOCUS_DOWN) }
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
        renderHint()
        renderStatus()
        renderFooter(force = true)
    }

    fun setStopped() {
        generating = false
        statusMessage = if (resultText.isBlank()) "已停止生成" else ""
        statusError = false
        statusNeedsConfig = false
        renderHint()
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

    private fun languageLabels(): List<String> = languageChoices().map { it.shortLabel }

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
        val show = source.isNotEmpty()
        sourceTextView.text = source
        sourceRow.visibility = if (show) View.VISIBLE else View.GONE
        sourceDivider.visibility = if (show) View.VISIBLE else View.GONE
    }

    override fun onHapticModeChanged(mode: HapticMode) {
        segmented.hapticMode = mode
    }

    override fun refreshTheme() {
        super.refreshTheme()
        card.background = shape(context, ImeTheme.card, 18f, 0.75f, ImeTheme.lineStrong)
        sourceBadge.background = shape(context, ImeTheme.sunken, 6f)
        sourceBadge.setTextColor(ImeTheme.inkSecondary)
        sourceTextView.setTextColor(ImeTheme.inkSecondary)
        sourceDivider.setBackgroundColor(ImeTheme.line)
        hintView.setTextColor(ImeTheme.inkTertiary)
        configButton.setTextColor(ImeTheme.accentText)
        refreshPanelGlassButtonTheme(pasteChip)
        segmented.invalidate()
        chipStrip.invalidate()
        refreshPanelPrimaryButtonTheme(footerPrimary)
        refreshPanelGlassButtonTheme(footerRetry)
        refreshPanelGlassButtonTheme(footerAux)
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
        emptyStateBox.visibility = if (blank) View.VISIBLE else View.GONE
        if (!blank) return
        val hasSource = sourceText.isNotBlank()
        hintView.text =
            when {
                generating -> "正在生成…"
                !hasSource -> "先选中或输入要处理的文字"
                else -> "点击下方按钮开始生成"
            }
        pasteChip.visibility = if (!generating && !hasSource && onPasteSource != null) View.VISIBLE else View.GONE
    }

    private fun renderStatus() {
        val visible = statusMessage.isNotBlank()
        statusRow.visibility = if (visible) View.VISIBLE else View.GONE
        statusView.text = statusMessage
        statusView.setTextColor(if (statusError) ImeTheme.danger else ImeTheme.inkSecondary)
        statusRow.background = shape(context, if (statusError) ImeTheme.dangerSoft else ImeTheme.sunken, 10f)
        configButton.visibility = if (visible && statusNeedsConfig && !generating) View.VISIBLE else View.GONE
    }

    private fun renderFooter(force: Boolean = false) {
        val hasResult = resultText.isNotBlank()
        val primaryLabel =
            when {
                generating -> "停止生成"
                hasResult -> "替换上屏"
                mode == Mode.REWRITE -> "开始重写"
                else -> "开始翻译"
            }
        val showActions = !generating && hasResult
        val auxLabel = if (undoAvailable) "撤销" else "复制"
        val key = "$generating|$hasResult|$undoAvailable|$primaryLabel|$auxLabel|${sourceText.isNotBlank()}"
        if (!force && key == footerKey) return
        footerKey = key
        footerBar.removeAllViews()
        val btnH = dp(FOOTER_BUTTON_HEIGHT_DP)
        if (showActions) {
            footerAux.text = auxLabel
            footerAux.setOnClickListener {
                if (undoAvailable) onUndo?.invoke() else onCopy?.invoke()
            }
            footerBar.addView(
                footerAux,
                LinearLayout.LayoutParams(0, btnH, 0.9f),
            )
            footerRetry.text = "重试"
            footerBar.addView(
                footerRetry,
                LinearLayout.LayoutParams(0, btnH, 0.9f).apply {
                    marginStart = dp(8f)
                },
            )
        }
        footerPrimary.text = primaryLabel
        footerPrimary.isEnabled = generating || hasResult || sourceText.isNotBlank()
        footerPrimary.alpha = 1f
        footerBar.addView(
            footerPrimary,
            LinearLayout.LayoutParams(
                if (showActions) 0 else ViewGroup.LayoutParams.MATCH_PARENT,
                btnH,
                if (showActions) 1.4f else 0f,
            ).apply {
                if (showActions) marginStart = dp(8f)
            },
        )
    }

    companion object {
        private const val FOOTER_HEIGHT_DP = 56f
        private const val FOOTER_BUTTON_HEIGHT_DP = 42f
    }
}
