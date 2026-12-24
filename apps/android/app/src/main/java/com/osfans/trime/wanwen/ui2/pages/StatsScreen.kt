/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.pages

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.osfans.trime.wanwen.stats.LocalStats
import com.osfans.trime.wanwen.ui2.*

/** 输入统计：双色进度主卡 + 7 日柱状图 + 活跃时段面积图 + 输入构成与 2×2 指标格 */
class StatsScreen(
    host: AppHost,
) : WanwenScreen(host, "stats", isRoot = false, title = "输入统计") {
    private val stats = LocalStats(ctx)

    override fun build() = rebuild()

    override fun onShown() = rebuild()

    private fun rebuild() {
        column.removeAllViews()
        val today = stats.today()
        val days = stats.recent(7)
        val summary = stats.summarize(7)

        // 1. 顶部纯翠绿大圆角主卡（无渐变、无虚构进度条）
        val hero = SquircleCard(ctx)
        hero.background = shape(ctx, WanwenTheme.accent, WanwenTheme.R_CARD)
        val activeDays = days.count { it.typedChars > 0 }
        val avg7 = if (activeDays > 0) days.sumOf { it.typedChars } / activeDays else 0
        hero.addView(
            ctx.text("今日输入", WanwenTheme.labelStrong, 0xF0FFFFFF.toInt()).apply {
                setShadowLayer(dp(2f).toFloat(), 0f, dp(1f).toFloat(), 0x1A000000)
            },
            fullWidth(0),
        )
        val big =
            row().apply {
                addView(
                    ctx.text(WanwenFormat.number(today.typedChars), WanwenTheme.WanwenNumbers, 0xFFFFFFFF.toInt()).apply {
                        tabular()
                        setShadowLayer(dp(3f).toFloat(), 0f, dp(1f).toFloat(), 0x1E000000)
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { gravity = Gravity.BOTTOM },
                )
                addView(
                    ctx.text("字", WanwenTheme.labelStrong, 0xE6FFFFFF.toInt()).apply {
                        setShadowLayer(dp(2f).toFloat(), 0f, dp(1f).toFloat(), 0x1A000000)
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        gravity = Gravity.BOTTOM
                        marginStart = dp(5)
                        topMargin = dp(6)
                    },
                )
            }
        hero.addView(big, fullWidth(dp(6)))
        hero.addView(
            ctx.text(
                "活跃 ${WanwenFormat.duration(today.activeMs.toLong())}，" +
                    (if (today.avgCpm > 0) "${today.avgCpm} 键/分" else "暂无速度") +
                    (if (avg7 > 0) " · 近 7 日均 ${WanwenFormat.number(avg7)} 字" else ""),
                WanwenTheme.caption,
                0xE6FFFFFF.toInt(),
            ).apply {
                setShadowLayer(dp(2f).toFloat(), 0f, dp(1f).toFloat(), 0x1A000000)
            },
            fullWidth(dp(4)),
        )
        column.addView(hero, fullWidth(0))

        // 2. 7 日输入趋势
        val weekCard = SquircleCard(ctx)
        val weekValue =
            ctx.text("", WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() }
        weekCard.addView(
            row().apply {
                addView(
                    ctx.text("近 7 日趋势", WanwenTheme.section, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(weekValue)
            },
            fullWidth(0),
        )
        val weekChart = ProWeeklyBars(ctx)
        weekChart.setData(days.map { it.typedChars }, days.map { it.date.substring(5).replace('-', '/') })
        fun bindWeek(index: Int) {
            val day = days.getOrNull(index) ?: return
            weekValue.text = "${day.date.substring(5).replace('-', '/')}，${WanwenFormat.number(day.typedChars)} 字"
        }
        weekChart.onSelect = { bindWeek(it) }
        weekValue.text = "今日，${WanwenFormat.number(today.typedChars)} 字"
        weekCard.addView(weekChart, fullWidth(dp(8)))
        column.addView(weekCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

        // 3. 活跃时段渐变面积折线图
        val areaCard = SquircleCard(ctx)
        areaCard.addView(
            row().apply {
                addView(
                    ctx.text("活跃时段", WanwenTheme.section, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(
                    ctx.text(
                        if (summary.peakHour >= 0) "高峰 %02d:00".format(summary.peakHour) else "暂无记录",
                        WanwenTheme.label,
                        WanwenTheme.accentText,
                    ).apply { tabular() },
                )
            },
            fullWidth(0),
        )
        val area = ProSpeedArea(ctx)
        area.setData(summary.hourlyTotals, (0..23).map { "%02d".format(it) })
        areaCard.addView(area, fullWidth(dp(6)))
        column.addView(areaCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))

        // 4. 输入构成 + 2×2 指标格
        val compCard = SquircleCard(ctx)
        val totalInput = summary.chineseChars + summary.englishChars + summary.symbolChars + summary.voiceChars
        compCard.addView(
            row().apply {
                addView(
                    ctx.text("输入构成", WanwenTheme.section, WanwenTheme.ink),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                    },
                )
                addView(
                    ctx.text(WanwenFormat.number(totalInput.toInt()), WanwenTheme.section, WanwenTheme.ink).apply {
                        tabular()
                    },
                )
            },
            fullWidth(0),
        )
        val bar =
            CompositionBar(ctx).apply {
                setData(
                    listOf(
                        summary.chineseChars.toInt(),
                        summary.englishChars.toInt(),
                        summary.symbolChars.toInt(),
                        summary.voiceChars.toInt(),
                    ),
                )
            }
        compCard.addView(bar, fullWidth(dp(12)))
        val legend =
            row().apply {
                listOf(
                    Triple("中文", WanwenTheme.jellyGreen, summary.chineseChars),
                    Triple("英文", WanwenTheme.jellyBlue, summary.englishChars),
                    Triple("符号", WanwenTheme.jellyAmber, summary.symbolChars),
                    Triple("语音", WanwenTheme.jellyViolet, summary.voiceChars),
                ).forEach { (label, color, value) ->
                    addView(
                        row().apply {
                            addView(
                                View(ctx).apply { background = shape(ctx, color, WanwenTheme.R_PILL) },
                                LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    marginEnd = dp(5)
                                },
                            )
                            addView(ctx.text("$label ${WanwenFormat.number(value.toInt())}", WanwenTheme.caption, WanwenTheme.inkSecondary))
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            gravity = Gravity.CENTER_VERTICAL
                        },
                    )
                }
            }
        compCard.addView(legend, fullWidth(dp(12)))
        compCard.addView(
            View(ctx).apply { setBackgroundColor(WanwenTheme.line) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(14) },
        )
        val metrics =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    row().apply {
                        addView(
                            statCell(
                                "首候选率",
                                if (summary.firstCandidateRate >= 0) "${summary.firstCandidateRate}%" else "—",
                                WanwenIcon.CHECK_CIRCLE,
                                WanwenTheme.jellyGreen,
                            ),
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(12)
                            },
                        )
                        addView(
                            statCell(
                                "平均键速",
                                if (summary.avgCpm > 0) "${summary.avgCpm} 键/分" else "—",
                                WanwenIcon.TREND,
                                WanwenTheme.jellyBlue,
                            ),
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                            },
                        )
                    },
                    fullWidth(dp(14)),
                )
                addView(
                    row().apply {
                        addView(
                            statCell(
                                "边缘救回",
                                "${stats.touchRescuesToday()} 次",
                                WanwenIcon.SPARKLES,
                                WanwenTheme.jellyAmber,
                            ),
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                marginEnd = dp(12)
                            },
                        )
                        addView(
                            statCell(
                                "活跃时长",
                                WanwenFormat.duration(summary.activeMs),
                                WanwenIcon.CLOCK,
                                WanwenTheme.jellyViolet,
                            ),
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                gravity = Gravity.CENTER_VERTICAL
                            },
                        )
                    },
                    fullWidth(dp(12)),
                )
            }
        compCard.addView(metrics, fullWidth(0))
        column.addView(compCard, fullWidth(ctx.dp(WanwenTheme.GAP_CARD)))
    }

    private fun statCell(
        label: String,
        value: String,
        icon: WanwenIcon,
        color: Int,
    ): LinearLayout =
        row().apply {
            minimumHeight = dp(52)
            addView(
                ctx.jellyBadge( icon, color, 32, 18),
                LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    marginEnd = dp(10)
                },
            )
            addView(
                ctx.column().apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ctx.text(label, WanwenTheme.caption, WanwenTheme.inkSecondary))
                    addView(
                        ctx.text(value, WanwenTheme.labelStrong, WanwenTheme.ink).apply { tabular() },
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = dp(2) },
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
        }
}
