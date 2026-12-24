/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import com.osfans.trime.wanwen.ui2.*

import android.Manifest
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.osfans.trime.wanwen.net.AsrClient
import com.osfans.trime.wanwen.net.AsrConfig
import com.osfans.trime.wanwen.net.LlmClient
import com.osfans.trime.wanwen.net.LlmConfig
import com.osfans.trime.wanwen.net.TranslateLanguage
import com.osfans.trime.wanwen.plugins.PluginRegistry
import com.osfans.trime.wanwen.plugins.PluginStore

/**
 * 统一「AI 服务」单页：通用接口 + 语音识别 + 重写与翻译（3 分区）。
 *
 * 新路由 `keyboard/ai`；旧路由 `keyboard/voice` 直达同一页。
 * API 密钥只走 SecretPrefs（Keystore AES-GCM）加密偏好存储，不写 config.json、不进日志。
 */
class AiServiceScreen(
    host: AppHost,
    route: String = "keyboard/ai",
) : WanwenScreen(host, route, isRoot = false, title = "AI 服务") {
    private data class ProbeState(
        val running: Boolean = false,
        val ok: Boolean? = null,
        val headline: String = "",
        val detail: String = "",
    )

    private val settings = host.settings
    private val statusBox = ctx.column().apply { clipChildren = false; clipToPadding = false }
    private val commonBox = ctx.column().apply { clipChildren = false; clipToPadding = false }
    private val asrBox = ctx.column().apply { clipChildren = false; clipToPadding = false }
    private val llmBox = ctx.column().apply { clipChildren = false; clipToPadding = false }

    private var commonProbe = ProbeState()
    private var asrProbe = ProbeState()
    private var llmProbe = ProbeState()

    override fun build() {
        column.addView(statusBox, fullWidth(0))
        column.addView(ctx.sectionHeader("通用接口"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(commonBox, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("语音识别"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(asrBox, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("重写与翻译"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(llmBox, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        rebuildStatusCard()
        rebuildCommon()
        rebuildAsr()
        rebuildLlm()
    }

    private fun rebuildStatusCard() {
        statusBox.removeAllViews()
        val asrCfg = AsrConfig(settings.asrEffectiveBaseUrl, settings.asrEffectiveApiKey, settings.asrModel)
        val llmCfg = LlmConfig(settings.asrBaseUrl, settings.asrApiKey, settings.llmModel)
        val asrReady = settings.asrOnline && asrCfg.ready && hasMic()
        val llmReady = settings.llmEnabled && llmCfg.ready
        val statusRow =
            ctx.bentoPairRow(
                left =
                    SquircleCard(ctx, paddingDp = 15).apply {
                        addView(
                            row().apply {
                                addView(
                                    ctx.text("在线语音", WanwenTheme.rowTitle, WanwenTheme.ink),
                                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                                )
                                addView(
                                    ctx.text(
                                        if (asrReady) "已就绪" else "待配置",
                                        WanwenTheme.caption,
                                        if (asrReady) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                                    ).apply { maxLines = 1 },
                                )
                            },
                            fullWidth(0),
                        )
                        addView(
                            ctx.text(
                                if (asrReady) "长按空格或麦克风输入" else "配置接口并开启语音识别",
                                WanwenTheme.caption,
                                WanwenTheme.inkSecondary,
                            ).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                            fullWidth(dp(6)),
                        )
                    },
                right =
                    SquircleCard(ctx, paddingDp = 15).apply {
                        addView(
                            row().apply {
                                addView(
                                    ctx.text("重写与翻译", WanwenTheme.rowTitle, WanwenTheme.ink),
                                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                                )
                                addView(
                                    ctx.text(
                                        if (llmReady) "已就绪" else "待配置",
                                        WanwenTheme.caption,
                                        if (llmReady) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                                    ).apply { maxLines = 1 },
                                )
                            },
                            fullWidth(0),
                        )
                        addView(
                            ctx.text(
                                if (llmReady) "键盘 AI 面板润色翻译" else "配置接口与对话模型名",
                                WanwenTheme.caption,
                                WanwenTheme.inkSecondary,
                            ).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                            fullWidth(dp(6)),
                        )
                    },
            )
        statusBox.addView(statusRow, fullWidth(0))
    }

    private fun rebuildCommon() {
        commonBox.removeAllViews()
        val fields = HyperCardGroup(ctx)
        fields.addEditRow(
            title = "服务地址",
            value = settings.asrBaseUrl.ifBlank { "未配置" },
        ) {
            textInputSheet(ctx, "服务地址", settings.asrBaseUrl) { value ->
                settings.asrBaseUrl = value.trim()
                autoEnableAsr()
                commonProbe = ProbeState()
                rebuild()
            }
        }
        fields.addEditRow(
            title = "API 密钥",
            value = if (settings.asrApiKey.isBlank()) "未配置" else "已加密保存",
        ) {
            textInputSheet(ctx, "API 密钥", settings.asrApiKey, password = true) { value ->
                settings.asrApiKey = value.trim()
                commonProbe = ProbeState()
                rebuild()
            }
        }
        addInlineProbeRow(
            group = fields,
            title = "测试连接",
            idleSubtitle = "检测通用接口连通性与响应速度",
            state = commonProbe,
            onClick = { testCommon() },
        )
        commonBox.addView(fields, fullWidth(0))
    }

    private fun rebuildAsr() {
        asrBox.removeAllViews()
        val fields = HyperCardGroup(ctx)
        fields.addSwitchRow(
            title = "在线语音识别",
            subtitle = "按住空格或顶栏麦克风语音输入",
            checked = settings.asrOnline,
        ) { on ->
            settings.asrOnline = on
            rebuild()
        }
        fields.addEditRow(
            title = "语音模型",
            value = settings.asrModel.ifBlank { "未配置" },
        ) {
            textInputSheet(ctx, "语音模型名", settings.asrModel) { value ->
                settings.asrModel = value.trim()
                autoEnableAsr()
                asrProbe = ProbeState()
                rebuild()
            }
        }
        fields.addSwitchRow(
            title = "独立语音接口",
            subtitle = "语音与对话使用不同服务商时开启",
            checked = settings.asrUseIndependent,
        ) { on ->
            settings.asrUseIndependent = on
            asrProbe = ProbeState()
            rebuild()
        }
        if (settings.asrUseIndependent) {
            fields.addEditRow(
                title = "独立语音地址",
                value = settings.asrIndependentBaseUrl.ifBlank { "未配置" },
            ) {
                textInputSheet(ctx, "独立语音地址", settings.asrIndependentBaseUrl) { value ->
                    settings.asrIndependentBaseUrl = value.trim()
                    asrProbe = ProbeState()
                    rebuild()
                }
            }
            fields.addEditRow(
                title = "独立语音密钥",
                value = if (settings.asrIndependentApiKey.isBlank()) "未配置" else "已加密保存",
            ) {
                textInputSheet(ctx, "独立语音密钥", settings.asrIndependentApiKey, password = true) { value ->
                    settings.asrIndependentApiKey = value.trim()
                    asrProbe = ProbeState()
                    rebuild()
                }
            }
        }
        val micGranted = hasMic()
        fields.addAlignedRow(
            title = "麦克风权限",
            subtitle = if (micGranted) "可用于语音输入" else "点击前往系统授权",
            trailing =
                ctx.text(
                    if (micGranted) "已授权" else "未授权",
                    WanwenTheme.label,
                    if (micGranted) WanwenTheme.accentText else WanwenTheme.inkSecondary,
                ),
            onClick = { requestMic() },
        )
        addInlineProbeRow(
            group = fields,
            title = "测试语音接口",
            idleSubtitle = "检测语音接口连通性与响应速度",
            state = asrProbe,
            onClick = { testAsrConnection() },
        )
        asrBox.addView(fields, fullWidth(0))

        val plugins = HyperCardGroup(ctx)
        plugins.addNavRow(
            title = "语音插件",
            subtitle = "外部离线或第三方语音引擎",
            status = countOfPlugins(),
            onClick = { host.navigate("keyboard/voice/plugins") },
        )
        asrBox.addView(plugins, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun rebuildLlm() {
        llmBox.removeAllViews()
        val fields = HyperCardGroup(ctx)
        fields.addSwitchRow(
            title = "AI 重写与翻译",
            subtitle = "智能润色、改写与多语言翻译",
            checked = settings.llmEnabled,
        ) { on ->
            settings.llmEnabled = on
            rebuild()
        }
        fields.addEditRow(
            title = "对话模型",
            value = settings.llmModel.ifBlank { "未配置" },
        ) {
            textInputSheet(ctx, "对话模型名", settings.llmModel) { value ->
                settings.llmModel = value.trim()
                llmProbe = ProbeState()
                rebuild()
            }
        }
        fields.addEditRow(
            title = "默认目标语言",
            subtitle = "可在键盘 AI 面板中临时切换",
            value = TranslateLanguage.byId(settings.aiTargetLang).label,
            onClick = { openLanguageSheet() },
        )
        addInlineProbeRow(
            group = fields,
            title = "测试对话接口",
            idleSubtitle = "检测对话模型连通性与响应速度",
            state = llmProbe,
            onClick = { testLlmConnection() },
        )
        llmBox.addView(fields, fullWidth(0))
    }

    private fun addInlineProbeRow(
        group: HyperCardGroup,
        title: String,
        idleSubtitle: String,
        state: ProbeState,
        onClick: () -> Unit,
    ) {
        val subtitle =
            when {
                state.running -> "正在检测连接…"
                state.ok == true -> state.headline
                state.ok == false -> "${state.headline}：${state.detail}"
                else -> idleSubtitle
            }
        group.addActionRow(
            title = title,
            subtitle = subtitle,
            actionLabel =
                when {
                    state.running -> "检测中"
                    state.ok != null -> "重测"
                    else -> "测试"
                },
            primaryAction = false,
            enabled = !state.running,
            onClick = onClick,
        )
    }

    private fun openLanguageSheet() {
        val entries = TranslateLanguage.entries
        val currentIdx = entries.indexOf(TranslateLanguage.byId(settings.aiTargetLang)).coerceAtLeast(0)
        showOptionSheet(
            context = ctx,
            title = "默认目标语言",
            options = entries.map { it.label },
            selectedIndex = currentIdx,
        ) { idx ->
            settings.aiTargetLang = entries[idx].id
            rebuild()
        }
    }

    private fun testAllConfigured() {
        var triggered = false
        if (settings.asrModel.isNotBlank() && settings.asrEffectiveBaseUrl.isNotBlank()) {
            testAsrConnection()
            triggered = true
        }
        if (settings.llmModel.isNotBlank() && settings.asrBaseUrl.isNotBlank()) {
            testLlmConnection()
            triggered = true
        }
        if (!triggered) testCommon()
    }

    private fun testCommon() {
        if (!settings.onlineFeaturesEnabled) {
            host.toast("当前处于纯离线模式，请先前往「我的 → 在线与更新」开启")
            return
        }
        if (commonProbe.running) return
        val base = settings.asrBaseUrl
        if (LlmClient.endpoint(base).isEmpty()) {
            commonProbe = ProbeState(ok = false, headline = "未填写服务地址", detail = "请先填写服务地址后再测试")
            rebuild()
            return
        }
        if (settings.llmModel.isNotBlank()) {
            val cfg = LlmConfig(base, settings.asrApiKey, settings.llmModel)
            val ep = LlmClient.endpoint(cfg.baseUrl)
            commonProbe = ProbeState(running = true)
            rebuild()
            val screenRef = java.lang.ref.WeakReference(this)
            Thread({
                val res = LlmClient.testConnection(cfg)
                screenRef.get()?.updateProbe(res, ep, "对话接口") { commonProbe = it }
            }, "wanwen-probe-llm-common").apply { isDaemon = true }.start()
        } else if (settings.asrModel.isNotBlank()) {
            val cfg = AsrConfig(base, settings.asrApiKey, settings.asrModel)
            val ep = AsrClient.endpoint(cfg.baseUrl)
            commonProbe = ProbeState(running = true)
            rebuild()
            val screenRef = java.lang.ref.WeakReference(this)
            Thread({
                val res = AsrClient.testConnection(cfg)
                screenRef.get()?.updateProbe(res, ep, "语音接口") { commonProbe = it }
            }, "wanwen-probe-asr-common").apply { isDaemon = true }.start()
        } else {
            commonProbe = ProbeState(ok = false, headline = "缺少模型名", detail = "请先在下方填写语音模型名或对话模型名")
            rebuild()
        }
    }

    private fun testAsrConnection() {
        if (!settings.onlineFeaturesEnabled) {
            host.toast("当前处于纯离线模式，请先前往「我的 → 在线与更新」开启")
            return
        }
        if (asrProbe.running) return
        val cfg = AsrConfig(settings.asrEffectiveBaseUrl, settings.asrEffectiveApiKey, settings.asrModel)
        if (!cfg.ready) {
            asrProbe = ProbeState(ok = false, headline = "配置未完成", detail = "请先填写服务地址与语音模型名")
            rebuild()
            return
        }
        val ep = AsrClient.endpoint(cfg.baseUrl)
        asrProbe = ProbeState(running = true)
        rebuild()
        val screenRef = java.lang.ref.WeakReference(this)
        Thread({
            val res = AsrClient.testConnection(cfg)
            screenRef.get()?.updateProbe(res, ep, "语音接口") { asrProbe = it }
        }, "wanwen-probe-asr").apply { isDaemon = true }.start()
    }

    private fun testLlmConnection() {
        if (!settings.onlineFeaturesEnabled) {
            host.toast("当前处于纯离线模式，请先前往「我的 → 在线与更新」开启")
            return
        }
        if (llmProbe.running) return
        val cfg = LlmConfig(settings.asrBaseUrl, settings.asrApiKey, settings.llmModel)
        if (!cfg.ready) {
            llmProbe = ProbeState(ok = false, headline = "配置未完成", detail = "请先填写通用服务地址与对话模型名")
            rebuild()
            return
        }
        val ep = LlmClient.endpoint(cfg.baseUrl)
        llmProbe = ProbeState(running = true)
        rebuild()
        val screenRef = java.lang.ref.WeakReference(this)
        Thread({
            val res = LlmClient.testConnection(cfg)
            screenRef.get()?.updateProbe(res, ep, "对话接口") { llmProbe = it }
        }, "wanwen-probe-llm").apply { isDaemon = true }.start()
    }

    private fun updateProbe(
        res: Result<Long>,
        endpoint: String,
        what: String,
        assign: (ProbeState) -> Unit,
    ) {
        val next =
            if (res.isSuccess) {
                ProbeState(
                    running = false,
                    ok = true,
                    headline = "$what 连接正常（${res.getOrDefault(0L)} ms）",
                    detail = endpoint,
                )
            } else {
                val rawMsg = res.exceptionOrNull()?.message.orEmpty()
                val msg = friendlyProbeError(rawMsg)
                ProbeState(
                    running = false,
                    ok = false,
                    headline = "$what 连接失败",
                    detail = msg,
                )
            }
        host.activity.runOnUiThread {
            if (host.activity.isDestroyed || host.activity.isFinishing) return@runOnUiThread
            assign(next)
            rebuild()
        }
    }

    private fun autoEnableAsr() {
        if (settings.asrBaseUrl.isNotBlank() && settings.asrModel.isNotBlank()) settings.asrOnline = true
    }

    private fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun requestMic() {
        if (hasMic()) {
            host.toast("麦克风已授权")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val askedBefore = ctx.getSharedPreferences("wanwen_ui_flags", Context.MODE_PRIVATE).getBoolean("asked_mic", false)
            if (askedBefore && !host.activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                runCatching {
                    val intent =
                        android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:${ctx.packageName}"),
                        )
                    host.activity.startActivity(intent)
                }.onFailure { host.toast("请到系统设置里授权麦克风") }
                return
            }
            ctx.getSharedPreferences("wanwen_ui_flags", Context.MODE_PRIVATE).edit().putBoolean("asked_mic", true).apply()
            host.activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4201)
        } else {
            host.toast("请到系统设置里授权麦克风")
        }
    }

    private fun friendlyProbeError(raw: String): String {
        val lower = raw.lowercase()
        return when {
            "401" in lower || "unauthorized" in lower -> "密钥无效或已过期"
            "403" in lower || "forbidden" in lower -> "无权限访问该接口"
            "404" in lower || "not found" in lower -> "服务地址或模型不存在"
            "429" in lower -> "请求过于频繁，请稍后重试"
            "timeout" in lower || "timed out" in lower -> "连接超时，请检查网络"
            "ssl" in lower || "cert" in lower || "trust" in lower -> "安全证书校验失败"
            "unknownhost" in lower || "unable to resolve" in lower -> "无法解析服务地址"
            "connect" in lower || "refused" in lower -> "无法连接到服务器"
            else -> "请检查网络、地址或密钥后重试"
        }
    }

    private fun countOfPlugins(): String {
        val entries = PluginRegistry(ctx).asrEntries()
        return if (entries.isEmpty()) "未安装" else "${entries.size} 个"
    }
}

/** 语音插件：只列出真实装上的 ASR 插件并启停（清单是唯一真相源）。 */
class VoicePluginsScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/voice/plugins", isRoot = false, title = "语音插件") {
    private val store = PluginStore(ctx)
    private val registry = PluginRegistry(ctx)
    private val contentBox = ctx.column()

    override fun build() {
        column.addView(contentBox, fullWidth(0))
        rebuild()
    }

    override fun onShown() = rebuild()

    private fun rebuild() {
        contentBox.removeAllViews()
        registry.invalidate()
        val entries = registry.asrEntries()
        val card = HyperCardGroup(ctx)
        if (entries.isEmpty()) {
            card.addEmptyRow(WanwenIcon.PUZZLE, "未安装语音插件")
            contentBox.addView(card, fullWidth(0))
            return
        }
        entries.forEach { entry ->
            card.addSwitchRow(
                title = entry.name,
                checked = entry.enabled,
            ) { on ->
                store.setEnabled(entry.id, on)
                registry.invalidate()
            }
        }
        contentBox.addView(card, fullWidth(0))
    }
}

/** 文本编辑 sheet：自动聚焦拉键盘 + 回车保存 + 可选空值校验 */
fun textInputSheet(
    ctx: Context,
    title: String,
    current: String,
    password: Boolean = false,
    allowEmpty: Boolean = true,
    onSave: (String) -> Unit,
) {
    val field =
        WanwenTextField(ctx).apply {
            setText(current)
            setSelection(text.length)
            if (password) asPassword()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
    var sheet: Dialog? = null
    fun tryCommit() {
        val value = field.text.toString()
        if (!allowEmpty && value.isBlank()) {
            (ctx as? android.app.Activity)?.let { WanwenToast.show(it, "请输入内容") }
            return
        }
        onSave(value)
        sheet?.dismiss()
    }
    field.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
            tryCommit()
            true
        } else {
            false
        }
    }
    sheet =
        WanwenSheet.show(ctx, title) {
            addView(field, fullWidth(0))
            addView(
                wanwenButton(ctx, "保存", WanwenButtonStyle.PRIMARY) { tryCommit() },
                fullWidth(ctx.dp(WanwenTheme.S4)),
            )
        }
    field.post {
        field.requestFocus()
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }
}
