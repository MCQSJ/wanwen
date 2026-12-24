/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.inline

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.util.TypedValue
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.LinearLayout
import android.widget.Space
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.osfans.trime.R
import com.osfans.trime.wanwen.WanwenSpec
import timber.log.Timber

/**
 * Android 11+ 的**内联自动填充**（inline autofill）。
 *
 * 密码管理器（Bitwarden / 1Password / 系统钥匙串…）作为系统 Autofill 服务时，
 * 它把凭据建议做成一个**远程视图**交给我们，我们只负责摆进候选条那 52dp 槽里。
 *
 * 三条边界，别越：
 * 1. **看不到内容** —— 视图是跨进程渲染的，里面是账号名还是密码我们读不到，也不去读；
 * 2. **点击不由我们处理** —— `InlineContentView` 自己把点击转给自动填充服务
 *    （AOSP `InlineSuggestion#inflate` 的注释：宿主**可以**额外挂监听，挂了就归宿主接管，
 *    所以这里一个监听都不挂），填哪个框、填什么全由系统决定；
 * 3. **不伪造** —— 响应为空就收起，不拿自己的预测冒充凭据建议。
 *
 * 为什么这个类整体在 API 30 上：`InlineSuggestionsRequest` / `InlinePresentationSpec` /
 * `InlineSuggestion` 都是 30 才有的类型。服务只用 `Any` 持有 controller，真正的类型
 * 只在本类里出现，低版本连加载都走不到。
 *
 * 尺寸口径：槽位 52dp（[WanwenSpec.SLOT_BAR_HEIGHT_DP]），单条建议 88–220dp 宽，
 * 最多 2 条——与候选栏同一行高，**不改输入法总高**。
 */
@RequiresApi(Build.VERSION_CODES.R)
class InlineAutofillApi30 private constructor(
    private val context: Context,
    private val host: LinearLayout,
    private val onVisibility: (Boolean) -> Unit,
) {
    /** 正在 inflate 的条数：`inflate` 的回调可能晚一两帧才到，靠它区分「真的空」与「还没到」 */
    private var pending = 0

    /** 代次：`clear` 或下一条响应一进来，上一条响应的回调就作废（同 SlotBar 的换槽口径） */
    private var generation = 0

    private val density: Float get() = context.resources.displayMetrics.density

    /** 一条建议的高度：就是候选槽的高度，不多不少 */
    private val heightPx: Int get() = dp(INLINE_HEIGHT_DP)

    private fun dp(value: Float): Int = (value * density).toInt()

    fun handle(response: InlineSuggestionsResponse) {
        val suggestions = response.inlineSuggestions.take(MAX_SUGGESTIONS)
        Timber.d("inline response: n=%d", suggestions.size)
        val gen = ++generation
        host.removeAllViews()
        pending = 0
        if (suggestions.isEmpty()) {
            // 这一框没有凭据建议：把槽还回候选/工具栏
            onVisibility(false)
            return
        }
        var shown = 0
        for (suggestion in suggestions) {
            pending++
            val started =
                runCatching {
                    suggestion.inflate(
                        context,
                        Size(ViewGroup.LayoutParams.WRAP_CONTENT, heightPx),
                        context.mainExecutor,
                    ) { view ->
                        if (gen != generation) return@inflate
                        pending = (pending - 1).coerceAtLeast(0)
                        if (view == null) {
                            Timber.d("inline: inflate returned null")
                            if (pending == 0 && shown == 0) onVisibility(false)
                            return@inflate
                        }
                        // 两条 chip 之间留 8dp：**不能改 view 自己的 LayoutParams**
                        // （框架已经把真实尺寸设好），用独立 spacer 占位，视图本身不动。
                        if (host.childCount > 0) {
                            host.addView(
                                Space(context),
                                LinearLayout.LayoutParams(dp(GAP_END_DP), ViewGroup.LayoutParams.MATCH_PARENT),
                            )
                        }
                        // 不覆写布局参数：框架在 inflate 回调里已经把 ViewGroup.LayoutParams
                        // 设成远端视图的真实尺寸。上一次就是在这里强行改成 WRAP_CONTENT，
                        // Bitwarden 的 chip 被量成 0 宽 -> 整条看起来空白。
                        host.addView(view)
                        shown++
                        view.post {
                            Timber.d("inline view: %dx%d", view.width, view.height)
                        }
                        // 第一条真的进了视图树才切槽：切早了会闪一下空白
                        onVisibility(true)
                    }
                }.isSuccess
            if (!started) pending = (pending - 1).coerceAtLeast(0)
        }
        if (pending == 0 && shown == 0) {
            // 全部同步失败（对端进程没了之类）：安静收起，不崩、不留空槽
            Timber.d("inline: all inflations failed, %d suggestion(s)", suggestions.size)
            onVisibility(false)
        }
    }

    fun clear() {
        generation++
        pending = 0
        host.removeAllViews()
        onVisibility(false)
    }

    companion object {
        /** 最多 12 条（外层是 HorizontalScrollView 可横滑）：覆盖同站多账号 + 通行密钥 +「打开 Bitwarden」 */
        const val MAX_SUGGESTIONS = 12

        /** 单条建议的宽度区间（dp）：窄的可以是纯图标 chip，宽的不超过屏宽 2/3 */
        const val MIN_WIDTH_DP = 32f
        const val MAX_WIDTH_DP = 220f

        /** 单条建议的高度：slot 是 52dp，chip 留上下各 2dp，和 FUTO 的 48dp 同口径 */
        const val INLINE_HEIGHT_DP = 48f

        /** 条与条之间留 8dp，与候选栏的间距同口径 */
        const val GAP_END_DP = 8f

        /**
         * 建 controller。返回 `Any` 是给服务用的——服务字段上不出现 API 30 的类型，
         * 低版本连这个类都不会加载。
         */
        fun create(
            context: Context,
            host: LinearLayout,
            onVisibility: (Boolean) -> Unit,
        ): Any = InlineAutofillApi30(context, host, onVisibility)

        /**
         * 造请求。**不需要 controller**：尺寸只跟屏幕密度有关，而
         * `onCreateInlineSuggestionsRequest` 可能在 `onCreateInputView` 之前就来
         * （那时还没有视图可挂），照样要能回一个合法请求。
         */
        fun request(
            context: Context,
            uiExtras: Bundle,
        ): InlineSuggestionsRequest {
            val density = context.resources.displayMetrics.density
            fun dp(value: Float): Int = (value * density).toInt()
            val height = dp(INLINE_HEIGHT_DP)
            val maxWidth = (context.resources.displayMetrics.widthPixels * 2 / 3).coerceAtLeast(dp(MIN_WIDTH_DP))
            val spec = presentationSpec(context, dp(MIN_WIDTH_DP), maxWidth, height)
            // FUTO 的社区实现给每条建议都配一份 spec；AOSP 虽允许复用最后一份，
            // 但部分自动填充服务（包括 Bitwarden 的某些版本）按「spec 数量」决定 chip 尺寸，
            // 这里按条数给足，避免只给一条时被当成「未知尺寸」。
            Timber.d("inline request: max=%d spec=%dx%d..%dx%d", MAX_SUGGESTIONS, dp(MIN_WIDTH_DP), height, maxWidth, height)
            return InlineSuggestionsRequest.Builder(List(MAX_SUGGESTIONS) { spec })
                .setMaxSuggestionCount(MAX_SUGGESTIONS)
                .setExtras(uiExtras)
                .build()
        }

        /** 把响应铺进 host；controller 还没建好（视图没起来）就什么都不做 */
        fun handle(
            controller: Any?,
            response: InlineSuggestionsResponse,
        ) {
            val live = controller as? InlineAutofillApi30
            if (live == null) {
                Timber.d("inline: response before input view ready, ignored")
                return
            }
            live.handle(response)
        }

        fun clear(controller: Any?) {
            (controller as? InlineAutofillApi30)?.clear()
        }

        /**
         * 建议的尺寸与样式。
         *
         * 样式**必须给**：AOSP `InlinePresentationSpec#getStyle` 的注释是
         * 「The style must be set for the suggestion to render properly」
         * （sources/android-36 .../InlinePresentationSpec.java:136-138）；自动填充服务
         * （Bitwarden 等）也靠它协商内联 UI 版本。拿不到 androidx 的样式时退化成裸 spec，
         * 至少不抛异常——渲染不出来是对方的事，我们不能因此崩掉键盘。
         */
        private fun presentationSpec(
            context: Context,
            minWidth: Int,
            maxWidth: Int,
            height: Int,
        ): InlinePresentationSpec {
            val builder = InlinePresentationSpec.Builder(Size(minWidth, height), Size(maxWidth, height))
            runCatching { builder.setStyle(styleBundle(context)) }
                .onFailure { Timber.d("inline: no style bundle (%s), bare spec", it.message) }
            return builder.build()
        }

        /**
         * 自动填充服务只画内容，**chip 的背景 / 文字色 / 内边距由 IME 的 style 提供**。
         *
         * 之前只给一个空 style，Bitwarden 的 view 能 inflate 但没有任何可见背景和文字色，
         * 表现就是「槽位变成了空白」。这里按 FUTO 的实现补齐：
         * chip 背景用 `ww_inline_chip`（10dp 圆角，tint 成键帽色），标题/副标题给字号和颜色，
         * 单图标 chip 也走同一张底。
         */
        private fun styleBundle(context: Context): Bundle {
            val density = context.resources.displayMetrics.density
            fun dp(value: Float): Int = (value * density).toInt()
            val chip = Icon.createWithResource(context, R.drawable.ww_inline_chip)
                .setTint(WanwenSpec.COLOR_KEY_CAP)
            val style = InlineSuggestionUi.newStyleBuilder()
                .setSingleIconChipStyle(
                    ViewStyle.Builder()
                        .setBackground(chip)
                        .setPadding(0, 0, 0, 0)
                        .build(),
                )
                .setChipStyle(
                    ViewStyle.Builder()
                        .setBackground(chip)
                        .setPadding(dp(8f), 0, dp(8f), 0)
                        .build(),
                )
                .setStartIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, 0, 0).build())
                .setTitleStyle(
                    TextViewStyle.Builder()
                        .setLayoutMargin(dp(4f), 0, dp(4f), 0)
                        .setTextColor(WanwenSpec.COLOR_KEY_TEXT)
                        .setTextSize(14f)
                        .build(),
                )
                .setSubtitleStyle(
                    TextViewStyle.Builder()
                        .setLayoutMargin(dp(4f), 0, dp(4f), 0)
                        .setTextColor(WanwenSpec.COLOR_CANDIDATE_PLACEHOLDER)
                        .setTextSize(12f)
                        .build(),
                )
                .setEndIconStyle(ImageViewStyle.Builder().setLayoutMargin(0, 0, 0, 0).build())
                .build()
            return UiVersions.newStylesBuilder().addStyle(style).build()
        }
    }
}
