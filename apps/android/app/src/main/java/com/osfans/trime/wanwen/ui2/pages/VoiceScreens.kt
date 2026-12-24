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
        val title =
            when {
                asrReady && llmReady -> "AI 服务已就绪"
                asrReady || llmReady -> "AI 服务已部分就绪"
                else -> "AI 服务待配置"
            }
        val sub =
            when {
                asrReady && llmReady -> "在线语音与文本重写均已可用"
                asrReady -> "在线语音已可用"
                llmReady -> "重写与翻译已可用"
                else -> "配置统一接口，支持语音识别与文本重写"
            }
        val card = HyperCardGroup(ctx)
        card.addAlignedRow(
            title = title,
            subtitle = sub,
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = if (asrReady || llmReady) WanwenTheme.jellyGreen else WanwenTheme.jellyBlue,
        )
        statusBox.addView(card, fullWidth(0))
    }

    private fun rebuildCommon() {
        commonBox.removeAllViews()
        val fields = HyperCardGroup(ctx)
        fields.addAlignedRow(
            title = "服务地址",
            subtitle = settings.asrBaseUrl.ifBlank { "点击填写 OpenAI 兼容接口地址" },
            badgeIcon = WanwenIcon.GLOBE,
            badgeColor = WanwenTheme.jellyBlue,
        ) {
            textInputSheet(ctx, "服务地址（Base URL）", settings.asrBaseUrl) { value ->
                settings.asrBaseUrl = value.trim()
                autoEnableAsr()
                commonProbe = ProbeState()
                rebuild()
            }
        }
        fields.addAlignedRow(
            title = "API 密钥",
            subtitle = if (settings.asrApiKey.isBlank()) "未配置" else "已加密保存",
            badgeIcon = WanwenIcon.SHIELD,
            badgeColor = WanwenTheme.jellyViolet,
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
            idleColor = WanwenTheme.jellyGreen,
            onClick = { testCommon() },
        )
        commonBox.addView(fields, fullWidth(0))
    }

    private fun rebuildAsr() {
        asrBox.removeAllViews()
        val fields = HyperCardGroup(ctx)
        val onlineSw = WanwenSwitch(ctx).apply { isChecked = settings.asrOnline }
        onlineSw.onCheckedChange = { on ->
            settings.asrOnline = on
            rebuild()
        }
        fields.addAlignedRow(
            title = "在线语音识别",
            subtitle = "按住空格或顶栏麦克风语音输入",
            badgeIcon = WanwenIcon.MIC,
            badgeColor = WanwenTheme.jellyGreen,
            trailing = onlineSw,
        )
        fields.addAlignedRow(
            title = "语音模型",
            subtitle = settings.asrModel.ifBlank { "未配置" },
            badgeIcon = WanwenIcon.TYPE,
            badgeColor = WanwenTheme.jellyBlue,
        ) {
            textInputSheet(ctx, "语音模型名", settings.asrModel) { value ->
                settings.asrModel = value.trim()
                autoEnableAsr()
                asrProbe = ProbeState()
                rebuild()
            }
        }
        val indepSw = WanwenSwitch(ctx).apply { isChecked = settings.asrUseIndependent }
        indepSw.onCheckedChange = { on ->
            settings.asrUseIndependent = on
            asrProbe = ProbeState()
            rebuild()
        }
        fields.addAlignedRow(
            title = "独立语音接口",
            subtitle = "语音与对话使用不同服务商时开启",
            badgeIcon = WanwenIcon.SLIDERS,
            badgeColor = WanwenTheme.jellySlate,
            trailing = indepSw,
        )
        if (settings.asrUseIndependent) {
            fields.addAlignedRow(
                title = "独立语音地址",
                subtitle = settings.asrIndependentBaseUrl.ifBlank { "未配置" },
                badgeIcon = WanwenIcon.GLOBE,
                badgeColor = WanwenTheme.jellyBlue,
            ) {
                textInputSheet(ctx, "独立语音地址", settings.asrIndependentBaseUrl) { value ->
                    settings.asrIndependentBaseUrl = value.trim()
                    asrProbe = ProbeState()
                    rebuild()
                }
            }
            fields.addAlignedRow(
                title = "独立语音密钥",
                subtitle = if (settings.asrIndependentApiKey.isBlank()) "未配置" else "已加密保存",
                badgeIcon = WanwenIcon.SHIELD,
                badgeColor = WanwenTheme.jellyViolet,
            ) {
                textInputSheet(ctx, "独立语音密钥", settings.asrIndependentApiKey, password = true) { value ->
                    settings.asrIndependentApiKey = value.trim()
                    asrProbe = ProbeState()
                    rebuild()
                }
            }
        }
        fields.addAlignedRow(
            title = "麦克风权限",
            subtitle = if (hasMic()) "已授权" else "未授权，点击前往开启",
            badgeIcon = if (hasMic()) WanwenIcon.CHECK_CIRCLE else WanwenIcon.MIC_OFF,
            badgeColor = if (hasMic()) WanwenTheme.jellyGreen else WanwenTheme.jellyAmber,
            onClick = { requestMic() },
        )
        addInlineProbeRow(
            group = fields,
            title = "测试语音接口",
            idleSubtitle = "检测语音接口连通性与响应速度",
            state = asrProbe,
            idleColor = WanwenTheme.jellyBlue,
            onClick = { testAsrConnection() },
        )
        asrBox.addView(fields, fullWidth(0))

        val plugins = HyperCardGroup(ctx)
        plugins.addAlignedRow(
            title = "语音插件",
            subtitle = "外部离线或第三方语音引擎",
            badgeIcon = WanwenIcon.PUZZLE,
            badgeColor = WanwenTheme.jellySlate,
            trailing = ctx.text(countOfPlugins(), WanwenTheme.label, WanwenTheme.inkSecondary),
            onClick = { host.navigate("keyboard/voice/plugins") },
        )
        asrBox.addView(plugins, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun rebuildLlm() {
        llmBox.removeAllViews()
        val fields = HyperCardGroup(ctx)
        val llmSw = WanwenSwitch(ctx).apply { isChecked = settings.llmEnabled }
        llmSw.onCheckedChange = { on ->
            settings.llmEnabled = on
            rebuild()
        }
        fields.addAlignedRow(
            title = "AI 重写与翻译",
            subtitle = "智能润色、改写与多语言翻译",
            badgeIcon = WanwenIcon.SPARKLES,
            badgeColor = WanwenTheme.jellyViolet,
            trailing = llmSw,
        )
        fields.addAlignedRow(
            title = "对话模型",
            subtitle = settings.llmModel.ifBlank { "未配置" },
            badgeIcon = WanwenIcon.TYPE,
            badgeColor = WanwenTheme.jellyBlue,
        ) {
            textInputSheet(ctx, "对话模型名", settings.llmModel) { value ->
                settings.llmModel = value.trim()
                llmProbe = ProbeState()
                rebuild()
            }
        }
        fields.addAlignedRow(
            title = "默认目标语言",
            subtitle = TranslateLanguage.byId(settings.aiTargetLang).label,
            badgeIcon = WanwenIcon.GLOBE,
            badgeColor = WanwenTheme.jellyGreen,
            onClick = { openLanguageSheet() },
        )
        addInlineProbeRow(
            group = fields,
            title = "测试对话接口",
            idleSubtitle = "检测对话模型连通性与响应速度",
            state = llmProbe,
            idleColor = WanwenTheme.jellyViolet,
            onClick = { testLlmConnection() },
        )
        llmBox.addView(fields, fullWidth(0))
    }

    private fun addInlineProbeRow(
        group: HyperCardGroup,
        title: String,
        idleSubtitle: String,
        state: ProbeState,
        idleColor: Int,
        onClick: () -> Unit,
    ) {
        val subtitle =
            when {
                state.running -> "正在检测连接…"
                state.ok == true -> state.headline
                state.ok == false -> "${state.headline}：${state.detail}"
                else -> idleSubtitle
            }
        val icon =
            when {
                state.running -> WanwenIcon.REFRESH
                state.ok == true -> WanwenIcon.CHECK_CIRCLE
                state.ok == false -> WanwenIcon.ALERT
                else -> WanwenIcon.REFRESH
            }
        val color =
            when {
                state.running -> idleColor
                state.ok == true -> WanwenTheme.jellyGreen
                state.ok == false -> WanwenTheme.jellyCoral
                else -> idleColor
            }
        val actionText =
            ctx.text(
                when {
                    state.running -> "检测中…"
                    state.ok != null -> "重测"
                    else -> "测试"
                },
                WanwenTheme.label,
                if (state.running) WanwenTheme.inkTertiary else WanwenTheme.accentText,
            )
        group.addAlignedRow(
            title = title,
            subtitle = subtitle,
            badgeIcon = icon,
            badgeColor = color,
            trailing = actionText,
            onClick = onClick,
        )
    }

    private fun openLanguageSheet() {
        val current = TranslateLanguage.byId(settings.aiTargetLang)
        var sheet: Dialog? = null
        sheet =
            WanwenSheet.show(ctx, "默认目标语言") {
                addView(
                    ctx.text(
                        "翻译模式默认使用的目标语言，可在 AI 浮层里临时切换。",
                        WanwenTheme.caption,
                        WanwenTheme.inkSecondary,
                    ),
                    fullWidth(0),
                )
                TranslateLanguage.entries.forEach { lang ->
                    val isCurrent = lang == current
                    addView(
                        wanwenButton(
                            ctx,
                            if (isCurrent) "${lang.label}（当前）" else lang.label,
                            if (isCurrent) WanwenButtonStyle.PRIMARY else WanwenButtonStyle.SECONDARY,
                        ) {
                            if (isCurrent) return@wanwenButton
                            sheet?.dismiss()
                            settings.aiTargetLang = lang.id
                            rebuild()
                        },
                        fullWidth(ctx.dp(WanwenTheme.S5)),
                    )
                }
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
        if (commonProbe.running) return
        val base = settings.asrBaseUrl
        if (LlmClient.endpoint(base).isEmpty()) {
            commonProbe = ProbeState(ok = false, headline = "未填写服务地址", detail = "请先填写 Base URL 后再测试")
            rebuild()
            return
        }
        if (settings.llmModel.isNotBlank()) {
            val cfg = LlmConfig(base, settings.asrApiKey, settings.llmModel)
            val ep = LlmClient.endpoint(cfg.baseUrl)
            commonProbe = ProbeState(running = true)
            rebuild()
            Thread {
                val res = LlmClient.testConnection(cfg)
                updateProbe(res, ep, "对话接口") { commonProbe = it }
            }.start()
        } else if (settings.asrModel.isNotBlank()) {
            val cfg = AsrConfig(base, settings.asrApiKey, settings.asrModel)
            val ep = AsrClient.endpoint(cfg.baseUrl)
            commonProbe = ProbeState(running = true)
            rebuild()
            Thread {
                val res = AsrClient.testConnection(cfg)
                updateProbe(res, ep, "语音接口") { commonProbe = it }
            }.start()
        } else {
            commonProbe = ProbeState(ok = false, headline = "缺少模型名", detail = "请先在下方填写语音模型名或对话模型名")
            rebuild()
        }
    }

    private fun testAsrConnection() {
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
        Thread {
            val res = AsrClient.testConnection(cfg)
            updateProbe(res, ep, "语音接口") { asrProbe = it }
        }.start()
    }

    private fun testLlmConnection() {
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
        Thread {
            val res = LlmClient.testConnection(cfg)
            updateProbe(res, ep, "对话接口") { llmProbe = it }
        }.start()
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
                val msg = res.exceptionOrNull()?.message ?: "网络不通或证书校验失败"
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
        if (entries.isEmpty()) {
            contentBox.addView(EmptyState(ctx, WanwenIcon.PUZZLE, "未安装语音插件"), fullWidth(0))
            return
        }
        val card = SettingsGroup(ctx)
        entries.forEach { entry ->
            card.switchRow(entry.name, entry.enabled) { on ->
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
            (ctx as? android.app.Activity)?.let { WanwenToast.show(it, "内容为空") }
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
