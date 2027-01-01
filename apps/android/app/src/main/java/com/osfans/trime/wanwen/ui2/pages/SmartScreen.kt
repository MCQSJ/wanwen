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
 * 智能输入：按功能域分为「拼写与纠错 · 联想与排序 · 英文输入 · 输出增强 · 参数」五组，
 * 每项核心能力统一配备微缩预览卡，从属子开关收拢在同一张卡内，键盘「智能 / 纯字母」胶囊负责当前生效切换。
 */
class SmartScreen(
    host: AppHost,
) : WanwenScreen(host, "keyboard/smart", isRoot = false, title = "智能输入") {
    private val statusCard = HyperCardGroup(ctx)
    private val statusBlock = statusCard.addStatusBlock("")
    private val spellingCards = ctx.column()
    private val predictCards = ctx.column()
    private val englishCards = ctx.column()
    private val outputCards = ctx.column()
    private val params = HyperCardGroup(ctx)
    private val settings = host.settings

    @Volatile
    private var busy = false

    private fun showStatus(text: String) {
        statusBlock.setStatus(text)
        statusCard.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    override fun build() {
        column.addView(ctx.sectionHeader("拼写与纠错"), fullWidth(0))
        column.addView(spellingCards, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("联想与排序"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(predictCards, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("英文输入"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(englishCards, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
        column.addView(ctx.sectionHeader("输出增强"), fullWidth(ctx.dp(WanwenTheme.GAP_GROUP)))
        column.addView(outputCards, fullWidth(ctx.dp(WanwenTheme.GAP_TITLE)))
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
        spellingCards.removeAllViews()
        predictCards.removeAllViews()
        englishCards.removeAllViews()
        outputCards.removeAllViews()
        params.removeAllViews()
        val session = RimeDaemon.getFirstSessionOrNull()
        val cfg = ConfigEngine.current(ctx)

        // 1. 拼写与纠错
        val fuzzyOn = RimeCompat.isOn(session, RimeCompat.FUZZY)
        spellingCards.addView(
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
        spellingCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "智能拼写纠错",
                type = MiniDiagramType.CORRECTION,
                checked = corrOn,
                enabled = !busy,
                subSwitches =
                    listOf(
                        MiniSubSwitch(
                            title = "落点联合纠错",
                            subtitle = if (corrOn) "结合按键位置纠正误触拼写" else "需先开启智能拼写纠错",
                            checked = corrOn && settings.jointCorrection,
                            enabled = !busy && corrOn,
                        ) { on ->
                            settings.jointCorrection = on
                            rebuild()
                        },
                    ),
            ) { on -> writeSwitch(RimeCompat.CORRECTION, on) },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )

        // 2. 联想与排序
        val predOn = RimeCompat.isOn(session, RimeCompat.PREDICTION)
        predictCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "联想预测",
                type = MiniDiagramType.PREDICTION,
                checked = predOn,
                enabled = !busy,
                subSwitches =
                    listOf(
                        MiniSubSwitch(
                            title = "退格优先关闭联想",
                            subtitle = if (predOn) "显示联想词时，按退格先收起联想" else "需先开启联想预测",
                            checked = predOn && settings.backspaceDismissPrediction,
                            enabled = !busy && predOn,
                        ) { on ->
                            settings.backspaceDismissPrediction = on
                            rebuild()
                        },
                    ),
            ) { on -> writeSwitch(RimeCompat.PREDICTION, on) },
            fullWidth(0),
        )

        // 3. 英文输入（App 为功能配置；键盘「智能 / 纯字母」轻胶囊仅切换是否生效）
        englishCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "中英混输",
                type = MiniDiagramType.MIXED_INPUT,
                checked = cfg.mixedInput,
                enabled = !busy,
            ) { on ->
                settings.mixedInput = on
                writeMixed(on)
            },
            fullWidth(0),
        )
        val enSuggestOn = settings.englishSuggest
        englishCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "英文联想补全",
                subtitle = "键盘顶栏「Aa / ab」可随时切换是否生效",
                type = MiniDiagramType.ENGLISH_SUGGEST,
                checked = enSuggestOn,
                enabled = !busy,
                subSwitches =
                    listOf(
                        MiniSubSwitch(
                            title = "选词自动空格",
                            subtitle = if (enSuggestOn) "点选英文候选后末尾补空格" else "需先开启英文联想补全",
                            checked = enSuggestOn && settings.englishAutoSpace,
                            enabled = !busy && enSuggestOn,
                        ) { on ->
                            settings.englishAutoSpace = on
                            rebuild()
                        },
                    ),
            ) { on ->
                settings.englishSuggest = on
                rebuild()
            },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )
        englishCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "英文句首大写",
                type = MiniDiagramType.ENGLISH_AUTO_CAP,
                checked = settings.englishAutoCap,
                enabled = !busy,
            ) { on ->
                settings.englishAutoCap = on
                rebuild()
            },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )
        englishCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "双空格句号",
                type = MiniDiagramType.DOUBLE_SPACE,
                checked = settings.doubleSpacePeriod,
                enabled = !busy,
            ) { on ->
                settings.doubleSpacePeriod = on
                rebuild()
            },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )

        // 4. 输出增强
        val tradOn = cfg.isInsertOn(InsertRegistry.TRANSCRIPTION_CC)
        outputCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "简繁转换",
                type = MiniDiagramType.TRADITIONAL,
                checked = tradOn,
                enabled = !busy,
            ) { on -> writeInsert(InsertRegistry.TRANSCRIPTION_CC, on) },
            fullWidth(0),
        )
        val emojiOn = cfg.isInsertOn(InsertRegistry.EMOJI_SUGGESTION)
        outputCards.addView(
            ctx.miniDiagramSwitchCard(
                title = "候选表情",
                type = MiniDiagramType.EMOJI_SUGGEST,
                checked = emojiOn,
                enabled = !busy,
            ) { on -> writeInsert(InsertRegistry.EMOJI_SUGGESTION, on) },
            fullWidth(ctx.dp(WanwenTheme.GAP_CARD)),
        )

        // 5. 参数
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
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setFuzzyGroups(groups, appCtx)
            if (written.isFailure) {
                runUi {
                    showStatus("保存失败，请重试")
                    rebuild()
                }
                return@Thread
            }
            runUi {
                com.osfans.trime.wanwen.config.UiDeployHelper.scheduleUpdateDeploy(host.activity)
                showStatus("已保存，后台应用中…")
                rebuild()
            }
        }.start()
    }

    private fun resetAllParams() {
        showStatus("正在恢复默认参数…")
        val appCtx = ctx.applicationContext
        Thread {
            ParamRegistry.ALL.forEach { spec -> ConfigEngine.resetParam(spec.key, appCtx) }
            runUi {
                com.osfans.trime.wanwen.config.UiDeployHelper.scheduleUpdateDeploy(host.activity)
                showStatus("已恢复默认，后台应用中…")
                rebuild()
            }
        }.start()
    }

    private fun writeMixed(on: Boolean) {
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setMixedInput(on, appCtx)
            if (written.isFailure) {
                runUi {
                    showStatus("保存失败，请重试")
                    rebuild()
                }
                return@Thread
            }
            runUi {
                com.osfans.trime.wanwen.config.UiDeployHelper.scheduleUpdateDeploy(host.activity)
                showStatus("已保存，后台应用中…")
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
        showStatus("正在保存…")
        Thread {
            val session = RimeDaemon.getFirstSessionOrNull()
            val needsDeploy =
                runCatching { RimeCompat.set(session, key, on) }.getOrElse {
                    runUi {
                        showStatus("保存失败，请重试")
                        rebuild()
                    }
                    return@Thread
                }
            if (needsDeploy) {
                runUi {
                    com.osfans.trime.wanwen.config.UiDeployHelper.scheduleUpdateDeploy(host.activity)
                    showStatus("已保存，后台应用中…")
                    rebuild()
                }
            } else {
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
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setInsert(id, on, appCtx)
            if (written.isFailure) {
                runUi {
                    showStatus("保存失败，请重试")
                    rebuild()
                }
                return@Thread
            }
            runUi {
                com.osfans.trime.wanwen.config.UiDeployHelper.scheduleUpdateDeploy(host.activity)
                showStatus("已保存，后台应用中…")
                rebuild()
            }
        }.start()
    }

    private fun writeParam(
        key: String,
        value: Int,
    ) {
        showStatus("正在保存…")
        val appCtx = ctx.applicationContext
        Thread {
            val written = ConfigEngine.setParam(key, value.toString(), appCtx)
            if (written.isFailure) {
                runUi {
                    showStatus("保存失败，请重试")
                    rebuild()
                }
                return@Thread
            }
            runUi {
                com.osfans.trime.wanwen.config.UiDeployHelper.scheduleUpdateDeploy(host.activity)
                showStatus("已保存，后台应用中…")
                rebuild()
            }
        }.start()
    }
}
