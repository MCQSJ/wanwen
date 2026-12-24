/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.osfans.trime.wanwen.ui2.WanwenTheme

/**
 * 剪贴板 / 常用语满幅面板：与菜单 / 编辑 / 符号 / 表情统一视觉语言。
 *
 * - 画布统一 `COLOR_KEYBOARD_CANVAS (#ECEBE6)`，52dp 标题栏：左上白圆返回钮 +
 *   中间「最近 / 常用语」分段胶囊 + 右侧上下文动作（清空 / +存剪贴板）+ 右上白圆收起键盘钮；
 * - 列表为 16dp 圆角纯白卡片（按压态 `ImeTheme.sunken`），支持最多 2 行清晰预览；
 * - 长按剪贴板条目可「存为常用语 / 删除」，长按常用语条目可删除（红色危险确认钮）；
 * - 严守敏感剪贴板防线：先查 `primaryClipDescription` 的 `EXTRA_IS_SENSITIVE`，敏感内容绝不调 `primaryClip`。
 */
class PanelView(
    context: Context,
    private val settings: WanwenSettings,
    private val onInsert: (text: String, collapse: Boolean) -> Unit,
    private val onDismiss: () -> Unit,
    @Suppress("UNUSED_PARAMETER")
    private val clipboardOnly: Boolean = true,
    /** 当前输入框是不是密码 / 敏感框：是就一次都不读系统剪贴板 */
    private val isSensitiveInput: () -> Boolean = { false },
) : FrameLayout(context) {
    /** H1：服务层下发的触感档位（标题栏收起钮跟它同步） */
    var hapticMode: HapticMode = HapticMode.MEDIUM
        set(value) {
            if (field == value) return
            field = value
            hideButton?.hapticMode = value
        }

    private var hideButton: PanelIconButton? = null

    /** 右上「收起键盘」回调 */
    var onHide: (() -> Unit)? = null

    /** 兼容服务层搜索态回调签名 */
    var onSearchModeChange: ((Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val appContext = context.applicationContext
    private val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private val clipHistory = ClipboardHistory()
    private var historyLoaded = false

    private val focusRunnable = Runnable { requestFocus() }

    private val settingsListener: () -> Unit = { onHistorySettingChanged() }
    private var lastHistoryEnabled = false

    /** 0 = 最近（剪贴板），1 = 常用语 */
    private var clipTab = 0

    private lateinit var recentTabBtn: TextView
    private lateinit var phraseTabBtn: TextView
    private lateinit var actionPill: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var bodyScroll: ScrollView
    private var bottomInsetPx = 0

    private var confirmScrim: FrameLayout? = null
    private var confirmTitle: TextView? = null
    private var confirmPreview: TextView? = null
    private var confirmSecondary: TextView? = null
    private var confirmPrimary: TextView? = null
    private var onConfirmPrimary: (() -> Unit)? = null
    private var onConfirmSecondary: (() -> Unit)? = null

    private fun dp(value: Float): Int = (value * density).toInt()

    private fun dp(value: Int): Int = (value * density).toInt()

    init {
        setBackgroundColor(WanwenSpec.COLOR_KEYBOARD_CANVAS)
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true

        val column =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
        column.addView(
            buildHeader(),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PanelSpec.HEADER)),
        )

        listContainer =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(PanelSpec.SIDE), dp(4f), dp(PanelSpec.SIDE), dp(12f))
            }
        bodyScroll =
            ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
                addView(
                    listContainer,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
        column.addView(bodyScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        buildConfirmLayer()
        loadPersistedHistory()
        applyTabVisuals()
        rebuildBody()
    }

    // ---- 对外 API ----

    /** A1：滚动区吃底部安全区，列表可滚进手势条下方而不被腰斩 */
    fun setBottomInset(px: Int) {
        if (bottomInsetPx == px) return
        bottomInsetPx = px
        bodyScroll.setPadding(0, 0, 0, px)
    }

    /** 打开指定页签：0 = 最近，1 = 常用语 */
    fun openClipTab(index: Int) {
        hideConfirm()
        clipTab = index.coerceIn(0, 1)
        applyTabVisuals()
        rebuildBody()
    }

    /** 面板打开时调用：加载持久化历史、读一次最新剪贴板并重排列表 */
    fun refresh() {
        hideConfirm()
        loadPersistedHistory()
        applyTabVisuals()
        rebuildBody()
        removeCallbacks(focusRunnable)
        post(focusRunnable)
    }

    fun exitSearchMode() {
        hideConfirm()
    }

    // ---- 生命周期与监听 ----

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastHistoryEnabled = settings.clipboardHistoryEnabled
        loadPersistedHistory()
        settings.addListener(settingsListener)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(focusRunnable)
        settings.removeListener(settingsListener)
        hideConfirm()
        super.onDetachedFromWindow()
    }

    /**
     * 服务层统一读取剪贴板后分发给面板写历史（仅历史开启且非敏感时调用）。
     * 面板不再注册自己的 OnPrimaryClipChangedListener，避免单次复制触发两次读取。
     */
    fun recordClipboardText(text: String?) {
        if (isSensitiveInput()) return
        if (!settings.clipboardHistoryEnabled) return
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return
        if (!historyLoaded) loadPersistedHistory()
        if (clipHistory.add(value)) {
            persistHistory()
            if (visibility == View.VISIBLE && clipTab == 0) rebuildBody()
        }
    }

    private fun onHistorySettingChanged() {
        val enabled = settings.clipboardHistoryEnabled
        if (enabled == lastHistoryEnabled) return
        lastHistoryEnabled = enabled
        historyLoaded = false
        if (enabled) {
            loadPersistedHistory()
        } else {
            clipHistory.clear()
            persistHistory()
        }
        if (visibility == View.VISIBLE) rebuildBody()
    }

    private fun loadPersistedHistory() {
        if (settings.clipboardHistoryEnabled) {
            if (!historyLoaded) {
                clipHistory.load(settings.clipboardHistory)
                historyLoaded = true
            }
        } else {
            historyLoaded = true
            clipHistory.clear()
            persistHistory()
        }
    }

    private fun persistHistory() {
        settings.clipboardHistory = if (settings.clipboardHistoryEnabled) clipHistory.snapshot() else emptyList()
    }

    // ---- 顶栏（与 ImePanelScaffold 统一高度、边距、圆钮）----

    private fun buildHeader(): View {
        val bar = FrameLayout(context)
        val hit = dp(WanwenSpec.PANEL_BACK_HIT_DP)
        val edgeOffset = dp(PanelSpec.SIDE - (WanwenSpec.PANEL_BACK_HIT_DP - WanwenSpec.PANEL_BACK_SIZE_DP) / 2f)

        val back =
            PanelIconButton(context).apply {
                glyph = Glyph.CHEVRON_LEFT
                iconDp = WanwenSpec.PANEL_BACK_ICON_DP
                contentDescription = "返回"
                onTap = {
                    hideConfirm()
                    onDismiss()
                }
            }
        bar.addView(
            back,
            LayoutParams(hit, hit, Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = edgeOffset
            },
        )

        // 中左分段胶囊：最近 / 常用语（消除旧版上下两层重复标题+绿线）
        val seg =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background =
                    GradientDrawable().apply {
                        setColor(ImeTheme.sunken)
                        cornerRadius = dp(18f).toFloat()
                    }
                setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            }
        recentTabBtn = segButton("最近") { openClipTab(0) }
        phraseTabBtn = segButton("常用语") { openClipTab(1) }
        seg.addView(recentTabBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)))
        seg.addView(phraseTabBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30f)))
        bar.addView(
            seg,
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(36f), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = edgeOffset + hit + dp(2f)
            },
        )

        // 右侧上下文快捷按钮（最近页 = 清空，常用语页 = +存剪贴板）
        actionPill =
            TextView(context).apply {
                WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.accentText)
                gravity = Gravity.CENTER
                setPadding(dp(10f), 0, dp(10f), 0)
                background = pillDrawable(ImeTheme.accentSoft, ImeTheme.sunken, dp(15f).toFloat())
                isClickable = true
                isFocusable = false
                setOnClickListener {
                    HapticEngine.perform(context, this, settings.hapticMode, HapticRole.TICK)
                    onHeaderAction()
                }
            }
        bar.addView(
            actionPill,
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(30f), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = edgeOffset + hit + dp(4f)
            },
        )

        val hide =
            PanelIconButton(context).apply {
                glyph = Glyph.KEYBOARD_HIDE
                iconDp = WanwenSpec.TOP_ICON_DP
                contentDescription = "收起键盘"
                hapticMode = settings.hapticMode
                onTap = {
                    hideConfirm()
                    onHide?.invoke()
                }
            }
        hideButton = hide
        bar.addView(
            hide,
            LayoutParams(hit, hit, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = edgeOffset
            },
        )
        return bar
    }

    private fun segButton(
        label: String,
        onClick: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = label
            WanwenTheme.applyText(this, WanwenTheme.label, ImeTheme.inkSecondary)
            gravity = Gravity.CENTER
            setPadding(dp(12f), 0, dp(12f), 0)
            isClickable = true
            isFocusable = false
            setOnClickListener {
                HapticEngine.perform(context, this, settings.hapticMode, HapticRole.TICK)
                onClick()
            }
        }

    private fun applyTabVisuals() {
        val recentOn = clipTab == 0
        styleSegButton(recentTabBtn, recentOn)
        styleSegButton(phraseTabBtn, !recentOn)
    }

    private fun styleSegButton(
        btn: TextView,
        active: Boolean,
    ) {
        btn.setTextColor(if (active) ImeTheme.accentText else ImeTheme.inkSecondary)
        btn.typeface = WanwenTheme.typeface(context, if (active) 600 else 500)
        btn.background =
            if (active) {
                GradientDrawable().apply {
                    setColor(ImeTheme.card)
                    cornerRadius = dp(15f).toFloat()
                }
            } else {
                null
            }
    }

    private fun onHeaderAction() {
        if (clipTab == 0) {
            if (clipHistory.size == 0) return
            showConfirm(
                title = "清空剪贴板历史",
                preview = "将清除已记录的 ${clipHistory.size} 条剪贴板内容。",
                primaryLabel = "清空",
                primaryDanger = true,
                onPrimary = {
                    clipHistory.clear()
                    persistHistory()
                    rebuildBody()
                },
            )
        } else {
            val clipText = readClipboardText() ?: return
            if (settings.addPhrase(clipText)) {
                rebuildBody()
            }
        }
    }

    // ---- 列表内容（圆角白卡 + 2 行预览）----

    private fun rebuildBody() {
        listContainer.removeAllViews()
        val items = if (clipTab == 0) clipHistory.snapshot() else settings.phrases

        // 更新顶栏右侧快捷按钮状态
        if (clipTab == 0) {
            actionPill.text = "清空"
            actionPill.visibility = if (items.isNotEmpty() && settings.clipboardHistoryEnabled) View.VISIBLE else View.GONE
        } else {
            val hasClip = !isSensitiveInput() && readClipboardText() != null
            actionPill.text = "+ 存剪贴板"
            actionPill.visibility = if (hasClip) View.VISIBLE else View.GONE
        }

        if (items.isEmpty()) {
            listContainer.addView(
                buildEmptyState(),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160f)),
            )
            return
        }

        items.forEachIndexed { idx, text ->
            listContainer.addView(
                itemCard(text),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = dp(8f)
                },
            )
        }
    }

    private fun itemCard(text: String): View {
        val display = text.replace(Regex("\\s+"), " ").trim()
        val card =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillDrawable(ImeTheme.card, ImeTheme.sunken, dp(PanelSpec.CELL_R).toFloat())
                setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                minimumHeight = dp(48f)
                isClickable = true
                isFocusable = false
                setOnClickListener {
                    HapticEngine.perform(context, this, settings.hapticMode, HapticRole.TICK)
                    onInsert(text, true)
                }
                setOnLongClickListener {
                    HapticEngine.perform(context, this, settings.hapticMode, HapticRole.TICK, longPress = true)
                    if (clipTab == 0) {
                        showConfirm(
                            title = "管理剪贴板条目",
                            preview = display,
                            primaryLabel = "删除",
                            primaryDanger = true,
                            secondaryLabel = "存为常用语",
                            onSecondary = {
                                settings.addPhrase(text)
                                rebuildBody()
                            },
                            onPrimary = {
                                removeHistoryItem(text)
                                rebuildBody()
                            },
                        )
                    } else {
                        showConfirm(
                            title = "删除常用语",
                            preview = display,
                            primaryLabel = "删除",
                            primaryDanger = true,
                            onPrimary = {
                                settings.removePhrase(text)
                                rebuildBody()
                            },
                        )
                    }
                    true
                }
            }
        val tv =
            TextView(context).apply {
                this.text = display
                WanwenTheme.applyText(this, WanwenTheme.body, ImeTheme.ink)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
        card.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return card
    }

    private fun removeHistoryItem(text: String) {
        val remain = clipHistory.snapshot().filterNot { it == text }
        clipHistory.clear()
        clipHistory.load(remain)
        persistHistory()
    }

    private fun buildEmptyState(): View {
        val box =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(20f), dp(20f), dp(20f), dp(20f))
            }
        val title = if (clipTab == 0) "剪贴板为空" else "还没有常用语"
        val hint =
            if (clipTab == 0) {
                if (settings.clipboardHistoryEnabled) "复制文字后会显示在这里，点一下即可粘贴" else "开启剪贴板历史后，最多在本机保留 20 条"
            } else {
                "复制常用地址、邮箱或回复语后，点右上「+ 存剪贴板」收藏"
            }
        box.addView(
            TextView(context).apply {
                text = title
                WanwenTheme.applyText(this, WanwenTheme.labelStrong, ImeTheme.ink)
                gravity = Gravity.CENTER
            },
        )
        box.addView(
            TextView(context).apply {
                text = hint
                WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.inkSecondary)
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
            },
        )
        return box
    }

    // ---- 操作确认弹层（红色危险操作 + 点遮罩取消）----

    private fun buildConfirmLayer() {
        val scrim =
            FrameLayout(context).apply {
                setBackgroundColor(0x66000000)
                visibility = View.GONE
                isClickable = true
                setOnClickListener { hideConfirm() }
            }
        val dialog =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background =
                    GradientDrawable().apply {
                        setColor(ImeTheme.card)
                        cornerRadius = dp(20f).toFloat()
                    }
                setPadding(dp(18f), dp(16f), dp(18f), dp(14f))
                isClickable = true
            }
        val title =
            TextView(context).apply {
                WanwenTheme.applyText(this, WanwenTheme.section, ImeTheme.ink)
            }.also { confirmTitle = it }
        val preview =
            TextView(context).apply {
                WanwenTheme.applyText(this, WanwenTheme.caption, ImeTheme.inkSecondary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }.also { confirmPreview = it }

        val actions =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
        val cancelBtn =
            dialogButton("取消", ImeTheme.inkSecondary) {
                hideConfirm()
            }
        val secondaryBtn =
            dialogButton("", ImeTheme.accentText) {
                val cb = onConfirmSecondary
                hideConfirm()
                cb?.invoke()
            }.apply { visibility = View.GONE }.also { confirmSecondary = it }
        val primaryBtn =
            dialogButton("删除", ImeTheme.danger) {
                val cb = onConfirmPrimary
                hideConfirm()
                cb?.invoke()
            }.also { confirmPrimary = it }

        actions.addView(cancelBtn)
        actions.addView(secondaryBtn)
        actions.addView(primaryBtn)

        dialog.addView(title)
        dialog.addView(
            preview,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
            },
        )
        dialog.addView(
            actions,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12f)
            },
        )
        scrim.addView(
            dialog,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                leftMargin = dp(20f)
                rightMargin = dp(20f)
            },
        )
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        confirmScrim = scrim
    }

    private fun dialogButton(
        label: String,
        color: Int,
        onClick: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = label
            WanwenTheme.applyText(this, WanwenTheme.labelStrong, color)
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = pillDrawable(Color.TRANSPARENT, ImeTheme.sunken, dp(10f).toFloat())
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun showConfirm(
        title: String,
        preview: String,
        primaryLabel: String,
        primaryDanger: Boolean,
        secondaryLabel: String? = null,
        onSecondary: (() -> Unit)? = null,
        onPrimary: () -> Unit,
    ) {
        confirmTitle?.text = title
        confirmPreview?.text = preview
        confirmPrimary?.apply {
            text = primaryLabel
            setTextColor(if (primaryDanger) ImeTheme.danger else ImeTheme.accentText)
        }
        onConfirmPrimary = onPrimary
        if (secondaryLabel != null && onSecondary != null) {
            confirmSecondary?.apply {
                text = secondaryLabel
                visibility = View.VISIBLE
            }
            onConfirmSecondary = onSecondary
        } else {
            confirmSecondary?.visibility = View.GONE
            onConfirmSecondary = null
        }
        confirmScrim?.visibility = View.VISIBLE
    }

    private fun hideConfirm() {
        confirmScrim?.visibility = View.GONE
        onConfirmPrimary = null
        onConfirmSecondary = null
    }

    // ---- 剪贴板读取（严守敏感不读）----

    private fun readClipboardEntry(): ClipEntry? {
        if (isSensitiveInput()) return null
        if (isSensitiveClip()) return ClipEntry("", true)
        val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return null
        val clipSensitive =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        if (clipSensitive) return ClipEntry("", true)
        if (clip.itemCount <= 0) return null
        val text =
            runCatching { clip.getItemAt(0).coerceToText(context)?.toString() }
                .getOrNull()
                ?.trim()
        if (text.isNullOrEmpty()) return null
        return ClipEntry(text, false)
    }

    private fun isSensitiveClip(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val description = runCatching { clipboard.primaryClipDescription }.getOrNull() ?: return false
        return description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
    }

    private fun readClipboardText(): String? = readClipboardEntry()?.takeIf { !it.sensitive }?.text

    private data class ClipEntry(
        val text: String,
        val sensitive: Boolean,
    )

    private fun pillDrawable(
        normal: Int,
        pressed: Int,
        radius: Float,
    ): StateListDrawable =
        StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_pressed),
                GradientDrawable().apply {
                    setColor(pressed)
                    cornerRadius = radius
                },
            )
            addState(
                intArrayOf(),
                GradientDrawable().apply {
                    setColor(normal)
                    cornerRadius = radius
                },
            )
        }
}
