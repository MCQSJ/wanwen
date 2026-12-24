/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.view.View
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.DeployRunner
import com.osfans.trime.wanwen.config.InsertRegistry
import com.osfans.trime.wanwen.config.ParamRegistry
import com.osfans.trime.wanwen.rime.RimeCompat
import com.osfans.trime.wanwen.ui2.*

/**
 * 智能纠错与预测：纠错双开关 + 模糊音 + 联想 + 中英混输 + 双空格句号 + 参数。
 */
class SmartScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/smart", isRoot = false, title = "智能输入") {
    private val statusCard = HyperCardGroup(ctx)
    private val statusBlock = statusCard.addStatusBlock("")
    private val visualCards = ctx.column()
    private val card = HyperCardGroup(ctx)
    private val params = HyperCardGroup(ctx)
    private val settings = host.settings

    @Volatile
    private var busy = false

    private fun showStatus(text: String) {
        statusBlock.setStatus(text)
        statusCard.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun build() {
        column.addView(visualCards, fullWidth(0))
        column.addView(ctx.sectionHeader("更多智能选项"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(card, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("参数"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(params, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        statusCard.visibility = View.GONE
        column.addView(statusCard, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        rebuild()
    }

    override fun onShown() {
        if (!busy) {
            showStatus("")
            rebuild()
        }
    }

    private fun rebuild() {
        visualCards.removeAllViews()
        card.removeAllViews()
        params.removeAllViews()
        val session = RimeDaemon.getFirstSessionOrNull()
        val cfg = ConfigEngine.current(ctx)

        // 顶部 4 项微信风灰白微缩示意图卡（零彩色杂乱徽章，一眼看懂效果）
        val fuzzyOn = RimeCompat.isOn(session, RimeCompat.FUZZY)
        visualCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "模糊拼音",
                type = MiniDiagramType.FUZZY,
                checked = fuzzyOn,
                enabled = !busy,
                actionLabel = if (fuzzyOn) "设置" else null,
                onAction = { if (!busy) openFuzzyGroupsSheet(cfg.fuzzyGroups) },
            ) { on -> writeSwitch(RimeCompat.FUZZY, on) },
            fullWidth(0),
        )
        val corrOn = RimeCompat.isOn(session, RimeCompat.CORRECTION)
        visualCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "智能拼写纠错",
                type = MiniDiagramType.CORRECTION,
                checked = corrOn,
                enabled = !busy,
            ) { on -> writeSwitch(RimeCompat.CORRECTION, on) },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )
        visualCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "中英混输",
                type = MiniDiagramType.MIXED_INPUT,
                checked = cfg.mixedInput,
                enabled = !busy,
            ) { on ->
                settings.mixedInput = on
                writeMixed(on)
            },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )
        visualCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "英文双击空格输入句号",
                type = MiniDiagramType.DOUBLE_SPACE,
                checked = settings.doubleSpacePeriod,
                enabled = !busy,
            ) { on ->
                settings.doubleSpacePeriod = on
                rebuild()
            },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )

        // 其余二级开关：按功能分组并诚实呈现父子从属关系（关闭总开关时从属项置灰禁用）
        switchRow(
            title = "落点联合纠错",
            subtitle = if (corrOn) "结合按键位置智能纠正误触拼写" else "需先开启上方的智能拼写纠错",
            checked = corrOn && settings.jointCorrection,
            enabled = !busy && corrOn,
        ) { on ->
            settings.jointCorrection = on
            rebuild()
        }
        switchRow("上下文候选优化", "根据前文语境与常用习惯优化候选排序", settings.contextRerank) { on ->
            settings.contextRerank = on
            rebuild()
        }
        val predOn = RimeCompat.isOn(session, RimeCompat.PREDICTION)
        switchRow("联想预测", "上屏后自动推荐后续词组", predOn) { on ->
            writeSwitch(RimeCompat.PREDICTION, on)
        }
        switchRow(
            title = "退格优先关闭联想",
            subtitle = if (predOn) "显示联想词时，按退格先收起联想" else "需先开启联想预测",
            checked = predOn && settings.backspaceDismissPrediction,
            enabled = !busy && predOn,
        ) { on ->
            settings.backspaceDismissPrediction = on
            rebuild()
        }
        switchRow("英文句首自动大写", "句首或句末标点后自动切换大写", settings.englishAutoCap) { on ->
            settings.englishAutoCap = on
            rebuild()
        }
        val tradOn = cfg.isInsertOn(InsertRegistry.TRANSCRIPTION_CC)
        switchRow("简繁转换", "将中文候选输出切换为繁体", tradOn) { on ->
            writeInsert(InsertRegistry.TRANSCRIPTION_CC, on)
        }
        val emojiOn = cfg.isInsertOn(InsertRegistry.EMOJI_SUGGESTION)
        switchRow("候选表情", "输入词语时在候选栏联想对应表情", emojiOn) { on ->
            writeInsert(InsertRegistry.EMOJI_SUGGESTION, on)
        }

        ParamRegistry.ALL.forEach { spec ->
            val current = cfg.params[spec.key]?.toIntOrNull() ?: spec.defaultValue.toInt()
            val stepper = Stepper(ctx, spec.min, spec.max)
            stepper.value = current
            stepper.alpha = if (busy) 0.4f else 1f
            stepper.onChange { value -> writeParam(spec.key, value) }
            params.addAlignedRow(
                title = spec.title,
                trailing = stepper,
            )
        }
        params.addActionRow(
            title = "恢复参数默认",
            subtitle = "候选数量、码长上限与拼音提示",
            actionLabel = "恢复",
            destructiveAction = true,
            enabled = !busy,
        ) {
            if (!busy) {
                WanwenDialog.show(
                    ctx,
                    "恢复参数默认",
                    "将候选数量、码长上限与拼音提示恢复为默认值。",
                    confirm = "恢复",
                    destructive = true,
                ) { resetAllParams() }
            }
        }
    }

    private fun switchRow(
        title: String,
        subtitle: String?,
        checked: Boolean,
        enabled: Boolean = !busy,
        onChange: (Boolean) -> Unit,
    ) {
        card.addSwitchRow(
            title = title,
            subtitle = subtitle,
            checked = checked,
            enabled = enabled,
            onChange = onChange,
        )
    }

    private fun openFuzzyGroupsSheet(current: Set<String>) {
        val draft = LinkedHashSet(current)
        var sheet: android.app.Dialog? = null
        sheet =
            WanwenSheet.show(ctx, "模糊音分组") {
                val groupCard = HyperCardGroup(ctx)
                ConfigEngine.FuzzyGroup.entries.forEach { group ->
                    val sw = WanwenSwitch(ctx).apply { isChecked = group.id in draft }
                    sw.onCheckedChange = { on -> if (on) draft.add(group.id) else draft.remove(group.id) }
                    groupCard.addAlignedRow(
                        title = group.title,
                        trailing = sw,
                    )
                }
                addView(groupCard, fullWidth(0))
                addView(
                    wanwenButton(ctx, "保存并生效", WanwenButtonStyle.PRIMARY) {
                        if (draft.isEmpty()) {
                            host.toast("请至少保留一组模糊音")
                            return@wanwenButton
                        }
                        sheet?.dismiss()
                        writeFuzzyGroups(draft)
                    },
                    fullWidth(ctx.dp(WanwenTheme.S4)),
                )
            }
    }

    private fun writeFuzzyGroups(groups: Set<String>) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setFuzzyGroups(groups, appCtx)
            if (written.isFailure) {
                busy = false
                runUi {
                    showStatus("保存失败，请重试")
                    rebuild()
                }
                return@Thread
            }
            runUi { showStatus("正在应用…") }
            val result = DeployRunner.deploy(appCtx)
            busy = false
            runUi {
                showStatus(if (result.isSuccess) "已生效" else "应用失败，请重试")
                rebuild()
            }
        }.start()
    }

    private fun resetAllParams() {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在恢复默认参数…")
        val appCtx = ctx.applicationContext
        Thread {
            ParamRegistry.ALL.forEach { spec -> ConfigEngine.resetParam(spec.key, appCtx) }
            runUi { showStatus("正在应用…") }
            val result = DeployRunner.deploy(appCtx)
            busy = false
            runUi {
                showStatus(if (result.isSuccess) "已恢复默认并生效" else "应用失败，请重试")
                rebuild()
            }
        }.start()
    }

    private fun writeMixed(on: Boolean) {
        if (busy) return
        busy = true
        rebuild()
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setMixedInput(on, appCtx)
            if (written.isFailure) {
                busy = false
                runUi {
                    showStatus("保存失败，请重试")
                    rebuild()
                }
                return@Thread
            }
            runUi { showStatus("正在应用…") }
            val result = DeployRunner.deploy(appCtx)
            busy = false
            runUi {
                showStatus(if (result.isSuccess) "已生效" else "应用失败，请重试")
                rebuild()
            }
        }.start()
    }

    private fun runUi(block: () -> Unit) {
        host.activity.runOnUiThread {
            if (!host.activity.isDestroyed && !host.activity.isFinishing) block()
        }
    }

    private fun writeSwitch(
        key: String,
        on: Boolean,
    ) {
        if (busy) {
            rebuild()
            return
        }
        busy = true
        rebuild()
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val session = RimeDaemon.getFirstSessionOrNull()
            val needsDeploy =
                runCatching { RimeCompat.set(session, key, on) }.getOrElse {
                    busy = false
                    runUi {
                        showStatus("保存失败，请重试")
                        rebuild()
                    }
                    return@Thread
                }
            if (needsDeploy) {
                runUi { showStatus("正在应用…") }
                val result = DeployRunner.deploy(appCtx)
                busy = false
                runUi {
                    showStatus(if (result.isSuccess) "已生效" else "应用失败，请重试")
                    rebuild()
                }
            } else {
                busy = false
                runUi {
                    showStatus("已保存")
                    rebuild()
                }
            }
        }.start()
    }

    private fun writeInsert(
        id: String,
        on: Boolean,
    ) {
        if (busy) {
            rebuild()
            return
        }
        busy = true
        rebuild()
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setInsert(id, on, appCtx)
            if (written.isFailure) {
                busy = false
                runUi {
                    showStatus("保存失败，请重试")
                    rebuild()
                }
                return@Thread
            }
            runUi { showStatus("正在应用…") }
            val result = DeployRunner.deploy(appCtx)
            busy = false
            runUi {
                showStatus(if (result.isSuccess) "已生效" else "应用失败，请重试")
                rebuild()
            }
        }.start()
    }

    private fun writeParam(
        key: String,
        value: Int,
    ) {
        if (busy) {
            rebuild()
            return
        }
        busy = true
        rebuild()
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setParam(key, value.toString(), appCtx)
            if (written.isFailure) {
                busy = false
                runUi {
                    showStatus("保存失败，请重试")
                    rebuild()
                }
                return@Thread
            }
            runUi { showStatus("正在应用…") }
            val result = DeployRunner.deploy(appCtx)
            busy = false
            runUi {
                showStatus(if (result.isSuccess) "已生效" else "应用失败，请重试")
                rebuild()
            }
        }.start()
    }
}
