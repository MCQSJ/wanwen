/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.osfans.trime.wanwen.ui2.*

/**
 * 首次引导页（HyperOS 系统级克制布局）：
 * - 干净纯色画布 + 左对齐品牌大标题，零光晕零营销胶囊；
 * - 聚焦式启用清单卡（支持 onWindowFocusChanged 实时刷新）；
 * - 常用键盘布局（26 键 / 九键）双格快选；
 * - 就绪后平滑露出「试打一句」体验框 + 底部直达主按钮。
 */
class OnboardingActivity : Activity() {
    private lateinit var settings: WanwenSettings

    private lateinit var stepOne: StepRefs
    private lateinit var stepTwo: StepRefs
    private lateinit var stepThree: StepRefs
    private lateinit var qwertyTile: LayoutTileRefs
    private lateinit var nineKeyTile: LayoutTileRefs
    private lateinit var tryCard: SquircleCard
    private lateinit var tryInput: EditText
    private lateinit var primaryButton: TextView
    private lateinit var content: LinearLayout
    private lateinit var skipButton: TextView
    private lateinit var bottomDock: FrameLayout

    private data class StepRefs(
        val number: Int,
        val row: LinearLayout,
        val circle: FrameLayout,
        val title: TextView,
        val subtitle: TextView,
        val badge: TextView,
    )

    private data class LayoutTileRefs(
        val container: LinearLayout,
        val preview: MiniLayoutThumbView,
        val label: TextView,
        val checkDot: FrameLayout,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = WanwenSettings(this)
        WanwenAppUi.makeEdgeToEdge(this)

        val root = FrameLayout(this).apply { setBackgroundColor(WanwenTheme.canvas) }

        val scroll =
            ScrollView(this).apply {
                isFillViewport = true
                clipToPadding = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
        content =
            column().apply {
                setPadding(dp(WanwenTheme.PAD_PAGE), dp(16), dp(WanwenTheme.PAD_PAGE), dp(112))
            }
        scroll.addView(
            content,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        root.addView(
            scroll,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        // 右上角跳过
        skipButton =
            textButton(this, "跳过", WanwenTheme.inkSecondary) { finishOnboarding() }.apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                layoutParams = FrameLayout.LayoutParams(dp(64), dp(44), Gravity.END or Gravity.TOP).apply {
                    topMargin = dp(6)
                    marginEnd = dp(8)
                }
            }
        root.addView(skipButton)

        // 1. 顶部左对齐品牌头（HyperOS 系统设置页同源克制排版）
        val brandHeader =
            column().apply {
                setPadding(dp(4), 0, dp(4), 0)
                addView(
                    jellyBadge(WanwenIcon.KEYBOARD, WanwenTheme.jellyGreen, sizeDp = 44, iconDp = 24),
                    LinearLayout.LayoutParams(dp(44), dp(44)),
                )
                addView(
                    text("万文输入法", WanwenTheme.display, WanwenTheme.ink),
                    fullWidth(dp(14)),
                )
                addView(
                    text("启用并设为默认即可开始打字", WanwenTheme.body, WanwenTheme.inkSecondary),
                    fullWidth(dp(4)),
                )
            }
        content.addView(brandHeader, fullWidth(dp(40)))

        // 2. 聚焦式启用清单卡（第 3 步为推荐项，不阻塞完成）
        content.addView(sectionHeader("开启步骤"), fullWidth(dp(24)))
        val stepCard = SquircleCard(this, paddingDp = 16)
        stepOne = buildStepRow(1, "启用万文输入法", "在系统列表中打开「万文输入法」") { openEnable() }
        stepCard.addView(stepOne.row, fullWidth(0))
        stepCard.addView(
            View(this).apply { setBackgroundColor(WanwenTheme.line) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            },
        )
        stepTwo = buildStepRow(2, "设为默认输入法", "在输入法列表中选择「万文输入法」") { openSwitch() }
        stepCard.addView(stepTwo.row, fullWidth(0))
        stepCard.addView(
            View(this).apply { setBackgroundColor(WanwenTheme.line) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            },
        )
        stepThree =
            buildStepRow(3, "关闭省电优化（推荐）", "减少后台被系统冻结，保持切换与同步流畅") {
                BatteryOptimizationHelper.openAppDetails(this)
            }
        stepCard.addView(stepThree.row, fullWidth(0))
        content.addView(stepCard, fullWidth(dp(WanwenTheme.GAP_TITLE)))

        // 3. 常用键盘布局快选卡（26 键 / 九键）
        val layoutCard = SquircleCard(this, paddingDp = 16)
        val layoutHeader =
            row().apply {
                addView(
                    text("常用键盘布局", WanwenTheme.labelStrong, WanwenTheme.inkTitle),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    text("随时可在设置中切换", WanwenTheme.caption, WanwenTheme.inkSecondary),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
        layoutCard.addView(layoutHeader, fullWidth(0))

        val tilesRow =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
        qwertyTile = buildLayoutTile("全键 26 键", isNineKey = false)
        nineKeyTile = buildLayoutTile("九键拼音", isNineKey = true)
        tilesRow.addView(
            qwertyTile.container,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) },
        )
        tilesRow.addView(
            nineKeyTile.container,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        layoutCard.addView(tilesRow, fullWidth(dp(12)))
        content.addView(layoutCard, fullWidth(dp(WanwenTheme.GAP_CARD)))

        // 4. 就绪后出现的「试打一句」体验卡
        tryCard = SquircleCard(this, paddingDp = 16).apply { visibility = View.GONE }
        val tryHeader =
            row().apply {
                addView(
                    text("试打一句", WanwenTheme.labelStrong, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    text("已就绪", WanwenTheme.caption, WanwenTheme.accentText),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
        tryCard.addView(tryHeader, fullWidth(0))

        tryInput =
            EditText(this).apply {
                hint = "在这里试试打字"
                setHintTextColor(WanwenTheme.inkSunken)
                WanwenTheme.applyText(this, WanwenTheme.body, WanwenTheme.ink)
                background = shape(this@OnboardingActivity, WanwenTheme.sunken, 14f)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT
                imeOptions = EditorInfo.IME_ACTION_DONE
            }
        tryCard.addView(tryInput, fullWidth(dp(10)))
        content.addView(tryCard, fullWidth(dp(WanwenTheme.GAP_CARD)))

        // 5. 底部「一键通关」动态主按钮
        bottomDock = FrameLayout(this).apply { clipChildren = false }
        primaryButton =
            TextView(this).apply {
                WanwenTheme.applyText(this, WanwenTheme.rowTitle, WanwenTheme.onInk)
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener { onPrimaryPressed() }
            }
        bottomDock.addView(
            primaryButton,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), Gravity.BOTTOM).apply {
                setMargins(dp(20), 0, dp(20), dp(22))
            },
        )
        root.addView(
            bottomDock,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottomSpace = maxOf(bars.bottom, ime.bottom)
            content.setPadding(
                dp(WanwenTheme.PAD_PAGE) + bars.left,
                dp(16) + bars.top,
                dp(WanwenTheme.PAD_PAGE) + bars.right,
                dp(104) + bottomSpace,
            )
            (skipButton.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.topMargin = dp(6) + bars.top
                lp.marginEnd = dp(8) + bars.right
                skipButton.layoutParams = lp
            }
            (primaryButton.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.bottomMargin = dp(20) + bottomSpace
                lp.marginStart = dp(20) + bars.left
                lp.marginEnd = dp(20) + bars.right
                primaryButton.layoutParams = lp
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { finishOnboarding() }
        }

        refreshLayoutTiles()
    }



    private fun buildStepRow(
        number: Int,
        titleText: String,
        subtitleText: String,
        onClick: () -> Unit,
    ): StepRefs {
        val circle = FrameLayout(this)
        val titleView = text(titleText, WanwenTheme.rowTitle, WanwenTheme.ink)
        val subtitleView = text(subtitleText, WanwenTheme.caption, WanwenTheme.inkSecondary)
        val textCol =
            column().apply {
                addView(titleView, fullWidth(0))
                addView(subtitleView, fullWidth(dp(2)))
            }
        val badge =
            TextView(this).apply {
                WanwenTheme.applyText(this, WanwenTheme.caption, WanwenTheme.accentText)
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginStart = dp(10)
                }
            }
        val row =
            row().apply {
                minimumHeight = dp(66)
                setPadding(dp(2), dp(6), dp(2), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
                addView(
                    circle,
                    LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = dp(12)
                    },
                )
                addView(
                    textCol,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(badge)
            }
        return StepRefs(number, row, circle, titleView, subtitleView, badge)
    }

    private fun buildLayoutTile(
        labelText: String,
        isNineKey: Boolean,
    ): LayoutTileRefs {
        val preview = MiniLayoutThumbView(this, isNineKey)
        val label = text(labelText, WanwenTheme.labelStrong, WanwenTheme.ink)
        val checkDot = FrameLayout(this)
        val headerRow =
            row().apply {
                addView(
                    label,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(checkDot, LinearLayout.LayoutParams(dp(18), dp(18)))
            }
        val container =
            column().apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (settings.nineKey != isNineKey) {
                        settings.nineKey = isNineKey
                        refreshLayoutTiles()
                    }
                }
                addView(preview, fixedHeight(this@OnboardingActivity, 44, topMargin = 0))
                addView(headerRow, fullWidth(dp(10)))
            }
        return LayoutTileRefs(container, preview, label, checkDot)
    }

    private fun refreshLayoutTiles() {
        val nine = settings.nineKey
        styleLayoutTile(qwertyTile, selected = !nine)
        styleLayoutTile(nineKeyTile, selected = nine)
    }

    private fun styleLayoutTile(
        tile: LayoutTileRefs,
        selected: Boolean,
    ) {
        tile.container.background =
            if (selected) {
                shape(this, WanwenTheme.accentSoft, 16f, 1.5f, WanwenTheme.accent)
            } else {
                shape(this, WanwenTheme.sunken, 16f)
            }
        tile.label.setTextColor(if (selected) WanwenTheme.accentText else WanwenTheme.ink)
        tile.preview.setSelectedState(selected)
        tile.checkDot.removeAllViews()
        if (selected) {
            tile.checkDot.background = shape(this, WanwenTheme.accent, 9f)
            tile.checkDot.addView(
                iconView(this, WanwenIcon.CHECK, 11, WanwenTheme.onInk),
                FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER),
            )
        } else {
            tile.checkDot.background = shape(this, WanwenTheme.transparent, 9f, 1.2f, WanwenTheme.inkTertiary)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 系统输入法选择器是 Dialog，关闭后只回调 onWindowFocusChanged 而非 onResume
        if (hasFocus) refresh()
    }

    private fun refresh() {
        val enabled = isEnabled()
        val isDefault = isDefault()
        val batteryFree = BatteryOptimizationHelper.isIgnoring(this)

        styleStep(
            ref = stepOne,
            done = enabled,
            active = !enabled,
            doneLabel = "已启用",
            activeLabel = "去启用",
            waitingLabel = "去启用",
        )
        styleStep(
            ref = stepTwo,
            done = isDefault,
            active = enabled && !isDefault,
            doneLabel = "已默认",
            activeLabel = "去切换",
            waitingLabel = "待开启",
        )
        styleStep(
            ref = stepThree,
            done = batteryFree,
            active = enabled && isDefault && !batteryFree,
            doneLabel = "已放行",
            activeLabel = "去关闭",
            waitingLabel = "推荐",
        )

        val ready = enabled && isDefault
        tryCard.visibility = if (ready) View.VISIBLE else View.GONE

        when {
            !enabled -> {
                primaryButton.text = "启用万文输入法"
                primaryButton.background = pressable(this, WanwenTheme.ink, WanwenTheme.pressedInk, WanwenTheme.R_CONTROL)
            }
            !isDefault -> {
                primaryButton.text = "设为默认输入法"
                primaryButton.background = pressable(this, WanwenTheme.ink, WanwenTheme.pressedInk, WanwenTheme.R_CONTROL)
            }
            else -> {
                primaryButton.text = "开始使用"
                primaryButton.background = pressable(this, WanwenTheme.accent, WanwenTheme.accentPressed, WanwenTheme.R_CONTROL)
            }
        }
        primaryButton.setTextColor(WanwenTheme.onInk)
    }

    private fun styleStep(
        ref: StepRefs,
        done: Boolean,
        active: Boolean,
        doneLabel: String,
        activeLabel: String,
        waitingLabel: String,
    ) {
        ref.circle.removeAllViews()
        when {
            done -> {
                ref.row.alpha = 1f
                ref.circle.background = shape(this, WanwenTheme.accent, 14f)
                ref.circle.addView(
                    iconView(this, WanwenIcon.CHECK, 15, WanwenTheme.onInk),
                    FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER),
                )
                ref.subtitle.visibility = View.GONE
                ref.badge.text = doneLabel
                ref.badge.setTextColor(WanwenTheme.accentText)
                ref.badge.background = shape(this, WanwenTheme.accentSoft, 10f)
            }
            active -> {
                ref.row.alpha = 1f
                ref.circle.background = shape(this, WanwenTheme.accentSoft, 14f)
                ref.circle.addView(
                    text(ref.number.toString(), WanwenTheme.labelStrong, WanwenTheme.accentText).apply {
                        gravity = Gravity.CENTER
                    },
                    FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER),
                )
                ref.subtitle.visibility = View.VISIBLE
                ref.badge.text = activeLabel
                ref.badge.setTextColor(WanwenTheme.onInk)
                ref.badge.background = shape(this, WanwenTheme.accent, 10f)
            }
            else -> {
                ref.row.alpha = 0.50f
                ref.circle.background = shape(this, WanwenTheme.sunken, 14f)
                ref.circle.addView(
                    text(ref.number.toString(), WanwenTheme.labelStrong, WanwenTheme.inkSunken).apply {
                        gravity = Gravity.CENTER
                    },
                    FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER),
                )
                ref.subtitle.visibility = View.GONE
                ref.badge.text = waitingLabel
                ref.badge.setTextColor(WanwenTheme.inkSunken)
                ref.badge.background = shape(this, WanwenTheme.sunken, 10f)
            }
        }
    }

    private fun onPrimaryPressed() {
        when {
            !isEnabled() -> openEnable()
            !isDefault() -> openSwitch()
            else -> finishOnboarding()
        }
    }

    private fun openEnable() {
        if (!isEnabled()) {
            runCatching { startActivity(WanwenAppUi.imeSettingsIntent()) }
            return
        }
        if (!isDefault()) openSwitch()
    }

    private fun openSwitch() {
        if (!isEnabled()) {
            openEnable()
            return
        }
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (imm != null) {
            runCatching { imm.showInputMethodPicker() }
        } else {
            runCatching { startActivity(WanwenAppUi.imeSettingsIntent()) }
        }
    }

    private fun isEnabled(): Boolean {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
        return runCatching {
            imm.enabledInputMethodList.any {
                it.packageName == packageName && it.serviceName == WanwenImeService::class.java.name
            }
        }.getOrDefault(false)
    }

    private fun isDefault(): Boolean {
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
        return current == "$packageName/${WanwenImeService::class.java.name}"
    }

    private fun finishOnboarding() {
        settings.onboardingDone = true
        val intent =
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        startActivity(intent)
        finish()
    }

    @Deprecated("Legacy path for API < 33")
    override fun onBackPressed() {
        finishOnboarding()
    }
}


/** 26 键 / 九键 迷你线框缩略图 */
private class MiniLayoutThumbView(
    context: Context,
    private val isNineKey: Boolean,
) : View(context) {
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private var selectedState: Boolean = false

    fun setSelectedState(selected: Boolean) {
        if (selectedState != selected) {
            selectedState = selected
            invalidate()
        }
    }

    private fun f(v: Float) = v * d

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val keyColor = if (selectedState) WanwenTheme.card else 0xFFFFFFFF.toInt()
        val accentKey = if (selectedState) WanwenTheme.accent else WanwenTheme.inkTertiary
        val gap = f(3.5f)

        if (!isNineKey) {
            val rowH = (h - gap * 2f) / 3f
            drawGridRow(canvas, 0f, w, 0f, rowH, 7, gap, keyColor)
            drawGridRow(canvas, f(5f), w - f(5f), rowH + gap, rowH, 6, gap, keyColor)
            val r3 = (rowH + gap) * 2f
            val sideW = w * 0.22f
            fill.color = keyColor
            rect.set(0f, r3, sideW, r3 + rowH)
            canvas.drawRoundRect(rect, f(4f), f(4f), fill)
            rect.set(sideW + gap, r3, w - sideW - gap, r3 + rowH)
            canvas.drawRoundRect(rect, f(4f), f(4f), fill)
            fill.color = accentKey
            rect.set(w - sideW, r3, w, r3 + rowH)
            canvas.drawRoundRect(rect, f(4f), f(4f), fill)
        } else {
            val rowH = (h - gap * 2f) / 3f
            val cols = 4
            val cellW = (w - gap * (cols - 1)) / cols
            for (r in 0 until 3) {
                val y = r * (rowH + gap)
                for (c in 0 until cols) {
                    val x = c * (cellW + gap)
                    fill.color = if (r == 2 && c == 3) accentKey else keyColor
                    rect.set(x, y, x + cellW, y + rowH)
                    canvas.drawRoundRect(rect, f(4.5f), f(4.5f), fill)
                }
            }
        }
    }

    private fun drawGridRow(
        canvas: Canvas,
        left: Float,
        right: Float,
        top: Float,
        height: Float,
        count: Int,
        gap: Float,
        color: Int,
    ) {
        val kw = (right - left - gap * (count - 1)) / count
        fill.color = color
        for (i in 0 until count) {
            val x = left + i * (kw + gap)
            rect.set(x, top, x + kw, top + height)
            canvas.drawRoundRect(rect, f(3.5f), f(3.5f), fill)
        }
    }
}
