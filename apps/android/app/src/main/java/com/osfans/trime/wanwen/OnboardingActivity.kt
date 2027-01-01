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
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import com.osfans.trime.R
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.wanwen.config.AppUpdateManager
import com.osfans.trime.wanwen.config.DictUpdateScheduler
import com.osfans.trime.wanwen.net.GitHubMirror
import com.osfans.trime.wanwen.net.GitHubMirrorMode
import com.osfans.trime.wanwen.predict.NeuralHardwarePolicy
import com.osfans.trime.wanwen.predict.NeuralSelfCheck
import com.osfans.trime.wanwen.ui2.*
import com.osfans.trime.wanwen.ui2.model.HapticBuckets

/**
 * 首次引导页（5 步向导）：
 * 1. 启用万文输入法（实时响应系统设置返回与 InputMethodPicker 关闭）
 * 2. 选择顺手的布局与触感手感（点击即触发真实触感反馈）
 * 3. 在线服务与下载线路（可选，默认纯离线；含一键镜像测速）
 * 4. 准备词库与模型（等待方案配置、内置候选模型与词库索引全部编译就绪）
 * 5. 试打一句 & 开始使用
 */
class OnboardingActivity : Activity() {
    private lateinit var settings: WanwenSettings
    private var currentStep = 0
    private val totalSteps = 5

    private val prepHandler = Handler(Looper.getMainLooper())
    private var prepStartedAt = 0L
    @Volatile
    private var assetsPrepared = false
    @Volatile
    private var modelPrepared = false
    private lateinit var prepConfigState: TextView
    private lateinit var prepModelState: TextView
    private lateinit var prepCompileState: TextView
    private lateinit var prepProgressWrap: FrameLayout
    private lateinit var prepHint: TextView
    private var neuralProbeCard: HyperCardGroup? = null
    private var neuralProbeBadge: TextView? = null
    private var neuralProbeSub: TextView? = null
    private var neuralProbeSwitch: WanwenSwitch? = null
    @Volatile
    private var neuralProbeDone = false
    private val neuralProbeStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private var neuralProbeReport: NeuralHardwarePolicy.HardwareReport? = null
    private var notifPermBadge: TextView? = null
    private var notifPermCard: HyperCardGroup? = null
    private val prepPoll =
        object : Runnable {
            override fun run() {
                if (isDestroyed || isFinishing) return
                refreshPrepareUi()
                if (!isPreparationComplete()) {
                    prepHandler.postDelayed(this, 400L)
                }
            }
        }

    private lateinit var stepDots: List<View>
    private lateinit var pages: List<LinearLayout>
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private lateinit var backCircle: FrameLayout
    private lateinit var skipButton: TextView
    private lateinit var primaryButton: TextView
    private val pageInterpolator = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private lateinit var stepOne: StepRefs
    private lateinit var stepTwo: StepRefs
    private lateinit var stepThree: StepRefs
    private lateinit var qwertyTile: LayoutTileRefs
    private lateinit var nineKeyTile: LayoutTileRefs
    private lateinit var tryStatusCard: SquircleCard
    private lateinit var tryStatusTitle: TextView
    private lateinit var tryStatusSub: TextView
    private lateinit var tryInput: EditText

    private var probeRunning = false
    private var probeOk: Boolean? = null
    private var probeLabel: String = "检测当前线路响应速度"
    private lateinit var probeActionPill: TextView
    private lateinit var probeSubView: TextView
    private lateinit var onlineCardAutoSwitch: WanwenSwitch
    private lateinit var onlineCardOnlineSwitch: WanwenSwitch
    private lateinit var mirrorSeg: Segmented
    private lateinit var mirrorActionRow: LinearLayout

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

        scroll =
            ScrollView(this).apply {
                isFillViewport = true
                clipToPadding = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
        content =
            column().apply {
                setPadding(dp(WanwenTheme.PAD_PAGE), dp(64), dp(WanwenTheme.PAD_PAGE), dp(112))
            }
        scroll.addView(
            content,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        root.addView(
            scroll,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        // 顶部栏：左 42dp 圆形玻璃返回钮（第 1 页占位隐藏）+ 正中伸缩胶囊进度条 + 右「跳过」
        val dotsRow =
            row().apply {
                gravity = Gravity.CENTER_VERTICAL
            }
        stepDots =
            (0 until totalSteps).map { idx ->
                View(this).apply {
                    background = shape(this@OnboardingActivity, WanwenTheme.lineStrong, 999f)
                    val lp =
                        LinearLayout.LayoutParams(dp(if (idx == 0) 24 else 7), dp(5)).apply {
                            if (idx > 0) marginStart = dp(6)
                        }
                    dotsRow.addView(this, lp)
                }
            }
        val topBar =
            FrameLayout(this).apply {
                backCircle =
                    hyperCircleButton(WanwenIcon.ARROW_LEFT, "上一步") {
                        handleBack()
                    }.apply {
                        visibility = View.INVISIBLE
                    }
                addView(
                    backCircle,
                    FrameLayout.LayoutParams(dp(WanwenTheme.D_TOPBAR_BUTTON), dp(WanwenTheme.D_TOPBAR_BUTTON), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                        marginStart = dp(16)
                    },
                )
                addView(
                    dotsRow,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
                )
                skipButton =
                    textButton(this@OnboardingActivity, "跳过", WanwenTheme.inkSecondary) { finishOnboarding() }.apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(12), 0, dp(12), 0)
                    }
                addView(skipButton, FrameLayout.LayoutParams(dp(64), dp(44), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = dp(8)
                })
            }
        root.addView(
            topBar,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(WanwenTheme.H_TOPBAR), Gravity.TOP),
        )

        // 构建 5 个独立向导页（容器使用 FrameLayout 支持双向滑移交叉动画）
        val page1 = buildStepOnePage()
        val page2 = buildStepTwoPage()
        val page3 = buildStepThreePage()
        val page4 = buildStepPreparePage()
        val page5 = buildStepFourPage()
        pages = listOf(page1, page2, page3, page4, page5)
        val stage = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        pages.forEach {
            stage.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        content.addView(stage, fullWidth(0))

        // 底部唯一舒展通栏主按钮（点击自带 0.97 微按压缩放）
        val bottomDock =
            FrameLayout(this).apply {
                clipChildren = false
                setPadding(dp(20), dp(8), dp(20), dp(22))
                primaryButton =
                    TextView(this@OnboardingActivity).apply {
                        WanwenTheme.applyText(this, WanwenTheme.rowTitle, WanwenTheme.onInk)
                        gravity = Gravity.CENTER
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { onPrimaryPressed() }
                        setOnTouchListener { v, event ->
                            when (event.actionMasked) {
                                android.view.MotionEvent.ACTION_DOWN ->
                                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80L).start()
                                android.view.MotionEvent.ACTION_UP,
                                android.view.MotionEvent.ACTION_CANCEL,
                                ->
                                    v.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                            }
                            false
                        }
                    }
                addView(
                    primaryButton,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), Gravity.BOTTOM),
                )
            }
        root.addView(
            bottomDock,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM),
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
                dp(60) + bars.top,
                dp(WanwenTheme.PAD_PAGE) + bars.right,
                dp(104) + bottomSpace,
            )
            (topBar.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                lp.topMargin = bars.top
                topBar.layoutParams = lp
            }
            bottomDock.setPadding(
                dp(20) + bars.left,
                dp(8),
                dp(20) + bars.right,
                dp(20) + bottomSpace,
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { handleBack() }
        }

        refreshLayoutTiles()
        syncOnlineControls()
        goToStep(0, animate = false)
        startBackgroundPreparation()
    }

    private fun buildStepOnePage(): LinearLayout =
        column().apply {
            val appIcon =
                android.widget.ImageView(this@OnboardingActivity).apply {
                    setImageResource(R.mipmap.ic_app_icon)
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    roundOutline(14f)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
            val brandHeader =
                column().apply {
                    setPadding(dp(4), 0, dp(4), 0)
                    addView(appIcon, LinearLayout.LayoutParams(dp(52), dp(52)))
                    addView(
                        text("万文输入法", WanwenTheme.display, WanwenTheme.ink),
                        fullWidth(dp(16)),
                    )
                    addView(
                        text("启用并设为默认即可开始打字", WanwenTheme.body, WanwenTheme.inkSecondary),
                        fullWidth(dp(4)),
                    )
                }
            addView(brandHeader, fullWidth(dp(12)))

            addView(sectionHeader("开启步骤"), fullWidth(dp(24)))
            val stepCard = SquircleCard(this@OnboardingActivity, paddingDp = 16)
            stepOne = buildStepRow(1, "启用万文输入法", "在系统列表中打开「万文输入法」") { openEnable() }
            stepCard.addView(stepOne.row, fullWidth(0))
            stepCard.addView(
                View(this@OnboardingActivity).apply { setBackgroundColor(WanwenTheme.line) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(6)
                },
            )
            stepTwo = buildStepRow(2, "设为默认输入法", "在输入法列表中选择「万文输入法」") { openSwitch() }
            stepCard.addView(stepTwo.row, fullWidth(0))
            stepCard.addView(
                View(this@OnboardingActivity).apply { setBackgroundColor(WanwenTheme.line) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(6)
                },
            )
            stepThree =
                buildStepRow(3, "关闭省电优化（推荐）", "减少后台被系统冻结，保持切换与同步流畅") {
                    BatteryOptimizationHelper.openBatteryOptimization(this@OnboardingActivity)
                }
            stepCard.addView(stepThree.row, fullWidth(0))
            addView(stepCard, fullWidth(dp(WanwenTheme.GAP_TITLE)))
        }

    private fun buildStepTwoPage(): LinearLayout =
        column().apply {
            val header =
                column().apply {
                    setPadding(dp(4), 0, dp(4), 0)
                    addView(
                        text("布局与手感", WanwenTheme.display, WanwenTheme.ink),
                        fullWidth(0),
                    )
                    addView(
                        text("选一个最顺手的按键布局与触感强度", WanwenTheme.body, WanwenTheme.inkSecondary),
                        fullWidth(dp(6)),
                    )
                }
            addView(header, fullWidth(dp(18)))

            val layoutCard = SquircleCard(this@OnboardingActivity, paddingDp = 16)
            layoutCard.addView(
                text("常用键盘布局", WanwenTheme.labelStrong, WanwenTheme.inkTitle),
                fullWidth(0),
            )
            val tilesRow =
                LinearLayout(this@OnboardingActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
            qwertyTile = buildLayoutTile("26 键全拼", isNineKey = false)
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
            addView(layoutCard, fullWidth(dp(24)))

            val hapticCard = HyperCardGroup(this@OnboardingActivity)
            val hapticSeg = Segmented(this@OnboardingActivity)
            hapticSeg.setItems(HapticBuckets.labels, HapticBuckets.bucket(settings.hapticMode)) { idx ->
                val mode = HapticBuckets.mode(idx)
                settings.hapticMode = mode
                HapticEngine.perform(this@OnboardingActivity, hapticSeg, mode)
            }
            hapticCard.addBlock(
                column().apply {
                    addView(text("触感反馈", WanwenTheme.rowTitle, WanwenTheme.ink))
                    addView(text("点击切换档位可立即体验振动手感", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(dp(2)))
                    addView(hapticSeg, fullWidth(dp(10)))
                },
                topMargin = WanwenTheme.S2,
            )
            addView(hapticCard, fullWidth(dp(WanwenTheme.GAP_CARD)))
        }

    private fun buildStepThreePage(): LinearLayout =
        column().apply {
            val header =
                column().apply {
                    setPadding(dp(4), 0, dp(4), 0)
                    addView(
                        text("在线服务", WanwenTheme.display, WanwenTheme.ink),
                        fullWidth(0),
                    )
                    addView(
                        text("核心打字完全离线，按需开启联网更新与 AI 辅助", WanwenTheme.body, WanwenTheme.inkSecondary),
                        fullWidth(dp(6)),
                    )
                }
            addView(header, fullWidth(dp(18)))

            val switchCard = HyperCardGroup(this@OnboardingActivity)
            onlineCardOnlineSwitch =
                switchCard.addSwitchRow(
                    title = "开启在线功能",
                    subtitle = "默认关闭，不产生后台联网请求",
                    checked = settings.onlineFeaturesEnabled,
                ) { on ->
                    settings.onlineFeaturesEnabled = on
                    if (!on) {
                        settings.autoCheckUpdate = false
                        probeOk = null
                        probeLabel = "检测当前线路响应速度"
                    }
                    DictUpdateScheduler.syncSchedule(this@OnboardingActivity)
                    syncOnlineControls()
                }
            onlineCardAutoSwitch =
                switchCard.addSwitchRow(
                    title = "Wi-Fi 自动检查更新",
                    subtitle = "每日静默检查更新并同步词库",
                    checked = settings.onlineFeaturesEnabled && settings.autoCheckUpdate,
                    enabled = settings.onlineFeaturesEnabled,
                ) { on ->
                    if (settings.onlineFeaturesEnabled) {
                        settings.autoCheckUpdate = on
                        DictUpdateScheduler.syncSchedule(this@OnboardingActivity)
                    }
                    syncOnlineControls()
                }
            addView(switchCard, fullWidth(dp(24)))

            val mirrorCard = HyperCardGroup(this@OnboardingActivity)
            mirrorSeg = Segmented(this@OnboardingActivity)
            val mirrorOptions =
                listOf(
                    GitHubMirrorMode.DIRECT,
                    GitHubMirrorMode.GH_PROXY,
                    GitHubMirrorMode.GH_FAST,
                )
            mirrorSeg.setItems(
                listOf("直连", "镜像 1", "镜像 2"),
                mirrorOptions.indexOf(settings.githubMirrorMode).coerceAtLeast(0),
            ) { idx ->
                settings.githubMirrorMode = mirrorOptions[idx]
                probeOk = null
                probeLabel = "检测当前线路响应速度"
                syncOnlineControls()
            }
            mirrorCard.addBlock(
                column().apply {
                    addView(text("下载线路", WanwenTheme.rowTitle, WanwenTheme.ink))
                    addView(text("若直连较慢，可切换加速节点并测速", WanwenTheme.caption, WanwenTheme.inkSecondary), fullWidth(dp(2)))
                    addView(mirrorSeg, fullWidth(dp(10)))
                },
                topMargin = WanwenTheme.S2,
            )
            probeSubView = text(probeLabel, WanwenTheme.caption, WanwenTheme.inkSecondary)
            probeActionPill = ActionPillView(this@OnboardingActivity, "测速", primary = false)
            mirrorActionRow =
                mirrorCard.addAlignedRow(
                    title = "线路测速",
                    subtitle = probeLabel,
                    trailing = probeActionPill,
                    subtitleSink = { probeSubView = it },
                ) {
                    if (settings.onlineFeaturesEnabled && !probeRunning) probeMirror()
                }
            addView(mirrorCard, fullWidth(dp(WanwenTheme.GAP_CARD)))
        }

    private fun buildStepPreparePage(): LinearLayout =
        column().apply {
            val header =
                column().apply {
                    setPadding(dp(4), 0, dp(4), 0)
                    addView(
                        text("准备词库与模型", WanwenTheme.display, WanwenTheme.ink),
                        fullWidth(0),
                    )
                    addView(
                        text("首次使用需编译词库与内置候选模型，完成后即可顺畅试打", WanwenTheme.body, WanwenTheme.inkSecondary),
                        fullWidth(dp(6)),
                    )
                }
            addView(header, fullWidth(dp(18)))

            val prepCard = SquircleCard(this@OnboardingActivity, paddingDp = 18)
            prepConfigState = text("准备中", WanwenTheme.label, WanwenTheme.inkSecondary)
            prepModelState = text("准备中", WanwenTheme.label, WanwenTheme.inkSecondary)
            prepCompileState = text("等待开始", WanwenTheme.label, WanwenTheme.inkSecondary).apply { tabular() }

            prepCard.addView(buildPrepStatusRow("方案与基础配置", prepConfigState), fullWidth(0))
            prepCard.addView(
                View(this@OnboardingActivity).apply { setBackgroundColor(WanwenTheme.line) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(10)
                },
            )
            prepCard.addView(buildPrepStatusRow("内置统计语言模型", prepModelState), fullWidth(0))
            prepCard.addView(
                View(this@OnboardingActivity).apply { setBackgroundColor(WanwenTheme.line) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(10)
                },
            )
            prepCard.addView(buildPrepStatusRow("词库与模型索引", prepCompileState), fullWidth(0))

            prepProgressWrap = FrameLayout(this@OnboardingActivity)
            prepCard.addView(
                prepProgressWrap,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply {
                    topMargin = dp(16)
                },
            )
            prepHint =
                text("首次编译通常需要 1–2 分钟，期间可保持当前页面打开", WanwenTheme.caption, WanwenTheme.inkSecondary)
            prepCard.addView(prepHint, fullWidth(dp(10)))
            addView(prepCard, fullWidth(dp(24)))

            // 自动硬件探测与神经协同开关（低性能/32位设备自动建议关闭）
            val nSwitch =
                WanwenSwitch(this@OnboardingActivity).apply {
                    isChecked = settings.neuralRerank
                    onCheckedChange = { on ->
                        settings.neuralRerank = on
                    }
                }
            val nSub = text("编译完成后自动检测硬件加速能力…", WanwenTheme.caption, WanwenTheme.inkSecondary)
            val nBadge =
                text("待检测", WanwenTheme.caption, WanwenTheme.inkSecondary).apply {
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    background = shape(this@OnboardingActivity, WanwenTheme.sunken, 999f)
                }
            neuralProbeSwitch = nSwitch
            neuralProbeSub = nSub
            neuralProbeBadge = nBadge
            val nContent =
                row().apply {
                    addView(
                        column().apply {
                            addView(
                                row().apply {
                                    addView(
                                        text("神经语义模型", WanwenTheme.rowTitle, WanwenTheme.ink),
                                        LinearLayout.LayoutParams(
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                            ViewGroup.LayoutParams.WRAP_CONTENT,
                                        ).apply { marginEnd = dp(8) },
                                    )
                                    addView(nBadge)
                                },
                                fullWidth(0),
                            )
                            addView(nSub, fullWidth(dp(4)))
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            marginEnd = dp(10)
                        },
                    )
                    addView(
                        nSwitch,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { gravity = Gravity.CENTER_VERTICAL },
                    )
                }
            val nCard =
                HyperCardGroup(this@OnboardingActivity).apply {
                    addBlock(nContent, topMargin = WanwenTheme.S2)
                }
            neuralProbeCard = nCard
            addView(nCard, fullWidth(dp(WanwenTheme.GAP_CARD)))

            // 可选通知权限入口：Android 13+ 允许用户按需一键开启，绝不阻塞引导流程
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val badge = text("去开启", WanwenTheme.label, WanwenTheme.ink)
                badge.setPadding(dp(12), dp(6), dp(12), dp(6))
                badge.background = shape(this@OnboardingActivity, WanwenTheme.sunken, 999f)
                notifPermBadge = badge
                val card =
                    HyperCardGroup(this@OnboardingActivity).apply {
                        addAlignedRow(
                            title = "通知权限（可选）",
                            subtitle = "在后台编译词库与更新时显示进度提示",
                            trailing = badge,
                        ) { requestOptionalNotificationPermission() }
                    }
                notifPermCard = card
                addView(card, fullWidth(dp(WanwenTheme.GAP_CARD)))
            }
        }

    private fun requestOptionalNotificationPermission() {
        val granted = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
        if (granted) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val prefs = getSharedPreferences("wanwen_perm_flags", MODE_PRIVATE)
            val askedBefore = prefs.getBoolean("notif_requested", false)
            if (!askedBefore || shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)) {
                prefs.edit().putBoolean("notif_requested", true).apply()
                WanwenWarmupService.ensureNotificationPermission(this)
                return
            }
        }
        val intent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = android.net.Uri.parse("package:$packageName")
                }
            }
        runCatching { startActivity(intent) }
            .onFailure { BatteryOptimizationHelper.openAppDetails(this) }
    }

    private fun buildPrepStatusRow(
        label: String,
        statusView: TextView,
    ): LinearLayout =
        row().apply {
            minimumHeight = dp(32)
            addView(
                text(label, WanwenTheme.rowTitle, WanwenTheme.ink),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
            addView(
                statusView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { gravity = Gravity.CENTER_VERTICAL },
            )
        }

    private fun isPreparationComplete(): Boolean =
        assetsPrepared && !RimeDaemon.deploying.value && WanwenWarmupService.hasCompiledDict()

    private fun startBackgroundPreparation() {
        prepStartedAt = SystemClock.elapsedRealtime()
        prepHandler.removeCallbacks(prepPoll)
        prepHandler.post(prepPoll)
        val appCtx = applicationContext
        val ref = java.lang.ref.WeakReference(this)
        Thread({
            val res = MainActivity.prepareBundledAssetsSync(appCtx)
            assetsPrepared = true
            modelPrepared = res.modelReady
            val compiled = WanwenWarmupService.hasCompiledDict()
            val act = ref.get() ?: return@Thread
            act.runOnUiThread {
                if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                if (!compiled) {
                    WanwenWarmupService.start(act)
                } else if (res.configChanged) {
                    WanwenWarmupService.startForUpdate(act)
                }
                act.refreshPrepareUi()
            }
        }, "wanwen-onboarding-prepare").apply { isDaemon = true }.start()
    }

    /** 延后到词库编译完成后再测速，避免满载抢核把正常手机误判为「建议关闭」 */
    private fun maybeStartNeuralProbe() {
        if (!neuralProbeStarted.compareAndSet(false, true)) return
        neuralProbeBadge?.text = "检测中"
        neuralProbeSub?.text = "正在检测硬件加速能力…"
        val appCtx = applicationContext
        val ref = java.lang.ref.WeakReference(this)
        Thread({
            val hw = NeuralSelfCheck.probeHardware(appCtx)
            val act = ref.get() ?: return@Thread
            act.runOnUiThread {
                if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                act.neuralProbeDone = true
                act.neuralProbeReport = hw
                if (!act.settings.hasExplicitNeuralRerankSetting()) {
                    act.settings.neuralRerank = hw.recommendation.defaultEnabled
                }
                act.refreshNeuralProbeUi()
            }
        }, "wanwen-onboarding-neural-probe").apply { isDaemon = true }.start()
    }

    private fun refreshNeuralProbeUi() {
        val hw = neuralProbeReport ?: return
        val badge = neuralProbeBadge ?: return
        val sub = neuralProbeSub ?: return
        val sw = neuralProbeSwitch ?: return
        val rec = hw.recommendation
        badge.text = rec.badge
        val good = rec == NeuralHardwarePolicy.Recommendation.RECOMMEND_ON
        val warn = rec == NeuralHardwarePolicy.Recommendation.RECOMMEND_OFF
        badge.setTextColor(
            when {
                good -> WanwenTheme.accentText
                warn -> WanwenTheme.dangerText
                else -> WanwenTheme.inkSecondary
            },
        )
        badge.background =
            shape(
                this,
                when {
                    good -> WanwenTheme.accentSoft
                    warn -> WanwenTheme.sunken
                    else -> WanwenTheme.sunken
                },
                999f,
            )
        val msText = if (hw.latencyMs > 0) " · ${hw.latencyMs} ms" else ""
        sub.text = "${hw.accelLabel}$msText · ${rec.detail}"
        sw.isChecked = settings.neuralRerank
    }

    private fun refreshPrepareUi() {
        if (!::prepConfigState.isInitialized) return
        val compiled = WanwenWarmupService.hasCompiledDict()
        val deploying = RimeDaemon.deploying.value
        val done = assetsPrepared && !deploying && compiled
        val elapsedSec = ((SystemClock.elapsedRealtime() - prepStartedAt) / 1000L).coerceAtLeast(0L)

        prepConfigState.text = if (assetsPrepared) "已就绪" else "准备中"
        prepConfigState.setTextColor(if (assetsPrepared) WanwenTheme.accentText else WanwenTheme.inkSecondary)

        prepModelState.text =
            when {
                !assetsPrepared -> "准备中"
                modelPrepared -> "已启用"
                else -> "待就绪"
            }
        prepModelState.setTextColor(if (assetsPrepared && modelPrepared) WanwenTheme.accentText else WanwenTheme.inkSecondary)

        prepCompileState.text =
            when {
                done -> "已就绪"
                assetsPrepared -> "编译中 · ${elapsedSec}s"
                else -> "等待配置"
            }
        prepCompileState.setTextColor(if (done) WanwenTheme.accentText else WanwenTheme.inkSecondary)
        notifPermBadge?.let { badge ->
            val notifGranted = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
            badge.text = if (notifGranted) "已开启" else "去开启"
            badge.setTextColor(if (notifGranted) WanwenTheme.accentText else WanwenTheme.ink)
            badge.background = shape(this, if (notifGranted) WanwenTheme.accentSoft else WanwenTheme.sunken, 999f)
        }

        val ratio =
            when {
                done -> 1f
                assetsPrepared -> (0.38f + (elapsedSec / 90f).coerceAtMost(0.54f))
                else -> 0.16f
            }
        prepProgressWrap.removeAllViews()
        prepProgressWrap.addView(
            SimpleCapsuleProgress(
                this,
                ratio = ratio,
                fillColor = if (done) WanwenTheme.accent else WanwenTheme.ink,
            ),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        prepHint.text =
            when {
                done -> "词库与统计语言模型已编译完成，可以开始试打体验"
                assetsPrepared -> "首次编译通常需要 1–2 分钟，完成后下方按钮会自动解锁"
                else -> "正在准备方案配置与内置统计语言模型…"
            }
        if (done) {
            maybeStartNeuralProbe()
        }
        if (currentStep == 3) {
            updatePrimaryButtonState()
        }
    }

    private fun updatePrimaryButtonState() {
        val enabled = isEnabled()
        val isDefault = isDefault()
        val prepDone = isPreparationComplete()
        when {
            currentStep == 0 && !enabled -> {
                primaryButton.text = "去启用万文"
                primaryButton.background = pressable(this, WanwenTheme.ink, WanwenTheme.pressedInk, WanwenTheme.R_CONTROL)
                primaryButton.isEnabled = true
                primaryButton.alpha = 1f
            }
            currentStep == 0 && !isDefault -> {
                primaryButton.text = "设为默认输入法"
                primaryButton.background = pressable(this, WanwenTheme.ink, WanwenTheme.pressedInk, WanwenTheme.R_CONTROL)
                primaryButton.isEnabled = true
                primaryButton.alpha = 1f
            }
            currentStep == 3 && !prepDone -> {
                primaryButton.text = "正在准备词库与模型…"
                primaryButton.background = shape(this, WanwenTheme.ink, WanwenTheme.R_CONTROL)
                primaryButton.isEnabled = false
                primaryButton.alpha = 0.45f
            }
            currentStep == 3 -> {
                primaryButton.text = "下一步，去试打"
                primaryButton.background = pressable(this, WanwenTheme.ink, WanwenTheme.pressedInk, WanwenTheme.R_CONTROL)
                primaryButton.isEnabled = true
                primaryButton.alpha = 1f
            }
            currentStep < totalSteps - 1 -> {
                primaryButton.text = "下一步"
                primaryButton.background = pressable(this, WanwenTheme.ink, WanwenTheme.pressedInk, WanwenTheme.R_CONTROL)
                primaryButton.isEnabled = true
                primaryButton.alpha = 1f
            }
            else -> {
                primaryButton.text = "开始使用"
                primaryButton.background = pressable(this, WanwenTheme.accent, WanwenTheme.accentPressed, WanwenTheme.R_CONTROL)
                primaryButton.isEnabled = true
                primaryButton.alpha = 1f
            }
        }
        primaryButton.setTextColor(WanwenTheme.onInk)
    }

    private fun buildStepFourPage(): LinearLayout =
        column().apply {
            val header =
                column().apply {
                    setPadding(dp(4), 0, dp(4), 0)
                    addView(
                        text("准备就绪", WanwenTheme.display, WanwenTheme.ink),
                        fullWidth(0),
                    )
                    addView(
                        text("试着打一句话，随时可以进入设置调整", WanwenTheme.body, WanwenTheme.inkSecondary),
                        fullWidth(dp(6)),
                    )
                }
            addView(header, fullWidth(dp(18)))

            tryStatusTitle = text("已就绪", WanwenTheme.rowTitle, WanwenTheme.ink)
            tryStatusSub = text("点击下方输入框即可弹出万文键盘", WanwenTheme.caption, WanwenTheme.inkSecondary)
            tryStatusCard =
                SquircleCard(this@OnboardingActivity, paddingDp = 16).apply {
                    addView(tryStatusTitle, fullWidth(0))
                    addView(tryStatusSub, fullWidth(dp(2)))
                }
            addView(tryStatusCard, fullWidth(dp(24)))

            val tryCard = SquircleCard(this@OnboardingActivity, paddingDp = 16)
            tryCard.addView(text("试打一句", WanwenTheme.labelStrong, WanwenTheme.ink), fullWidth(0))
            tryInput =
                EditText(this@OnboardingActivity).apply {
                    hint = "在这里试试打字…"
                    setHintTextColor(WanwenTheme.inkSunken)
                    WanwenTheme.applyText(this, WanwenTheme.body, WanwenTheme.ink)
                    background = shape(this@OnboardingActivity, WanwenTheme.sunken, 14f)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    isSingleLine = true
                    inputType = InputType.TYPE_CLASS_TEXT
                    imeOptions = EditorInfo.IME_ACTION_DONE
                }
            tryCard.addView(tryInput, fullWidth(dp(10)))
            addView(tryCard, fullWidth(dp(WanwenTheme.GAP_CARD)))
        }

    private fun syncOnlineControls() {
        val enabled = settings.onlineFeaturesEnabled
        onlineCardOnlineSwitch.isChecked = enabled
        onlineCardAutoSwitch.isChecked = enabled && settings.autoCheckUpdate
        onlineCardAutoSwitch.isEnabledControl = enabled
        mirrorSeg.alpha = if (enabled) 1f else 0.45f
        mirrorSeg.isEnabled = enabled
        mirrorActionRow.alpha = if (enabled) 1f else 0.45f
        mirrorActionRow.isClickable = enabled && !probeRunning
        probeSubView.text = probeLabel
        probeSubView.setTextColor(
            when (probeOk) {
                true -> WanwenTheme.accentText
                false -> WanwenTheme.dangerText
                null -> WanwenTheme.inkSecondary
            },
        )
        probeActionPill.text =
            when {
                probeRunning -> "测速中"
                probeOk != null -> "重测"
                else -> "测速"
            }
    }

    private fun probeMirror() {
        val target = GitHubMirror.probeTarget(settings.githubMirrorMode, settings.githubMirrorCustomUrl)
        probeRunning = true
        probeOk = null
        probeLabel = "正在检测响应速度…"
        syncOnlineControls()
        val ref = java.lang.ref.WeakReference(this)
        Thread({
            val res = AppUpdateManager.probeLatencyMs(target)
            val act = ref.get() ?: return@Thread
            act.runOnUiThread {
                if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                act.probeRunning = false
                res.fold(
                    onSuccess = { ms ->
                        act.probeOk = true
                        act.probeLabel = "连接正常 · ${ms} ms"
                    },
                    onFailure = {
                        act.probeOk = false
                        act.probeLabel = "连接失败，建议切换其他节点重试"
                    },
                )
                act.syncOnlineControls()
            }
        }, "wanwen-onboarding-probe").apply { isDaemon = true }.start()
    }

    private fun goToStep(step: Int, animate: Boolean = true) {
        val clamped = step.coerceIn(0, totalSteps - 1)
        val prev = currentStep
        val forward = clamped >= prev
        currentStep = clamped
        val slideOutPx = dp(if (forward) -32 else 32).toFloat()
        val slideInPx = dp(if (forward) 36 else -36).toFloat()

        pages.forEachIndexed { idx, page ->
            page.animate().cancel()
            for (c in 0 until page.childCount) page.getChildAt(c).animate().cancel()
            when {
                idx == clamped -> {
                    page.visibility = View.VISIBLE
                    if (animate && idx != prev) {
                        page.alpha = 0f
                        page.translationX = slideInPx
                        page.animate()
                            .alpha(1f)
                            .translationX(0f)
                            .setDuration(280L)
                            .setInterpolator(pageInterpolator)
                            .start()
                        // 子元素轻量交错落位（最多前 3 层），自然有生命感且不拖沓
                        val staggerCount = minOf(page.childCount, 4)
                        for (c in 0 until staggerCount) {
                            val child = page.getChildAt(c)
                            child.translationX = dp(if (forward) 18 else -18).toFloat() * (0.4f + c * 0.25f)
                            child.animate()
                                .translationX(0f)
                                .setStartDelay(c * 32L)
                                .setDuration(280L)
                                .setInterpolator(pageInterpolator)
                                .start()
                        }
                    } else {
                        page.alpha = 1f
                        page.translationX = 0f
                        for (c in 0 until page.childCount) page.getChildAt(c).translationX = 0f
                    }
                }
                animate && idx == prev -> {
                    page.animate()
                        .alpha(0f)
                        .translationX(slideOutPx)
                        .setDuration(180L)
                        .setInterpolator(pageInterpolator)
                        .withEndAction {
                            if (currentStep != idx) {
                                page.visibility = View.GONE
                                page.alpha = 1f
                                page.translationX = 0f
                            }
                        }
                        .start()
                }
                else -> {
                    page.visibility = View.GONE
                    page.alpha = 1f
                    page.translationX = 0f
                }
            }
        }

        // 顶部胶囊进度条平滑伸缩动画
        stepDots.forEachIndexed { idx, dot ->
            val active = idx == clamped
            val targetW = dp(if (active) 24 else 7)
            val targetColor =
                when {
                    active -> WanwenTheme.ink
                    idx < clamped -> WanwenTheme.accent
                    else -> WanwenTheme.lineStrong
                }
            dot.background = shape(this, targetColor, 999f)
            val lp = dot.layoutParams as? LinearLayout.LayoutParams
            if (lp != null) {
                if (animate && lp.width != targetW) {
                    val startW = lp.width
                    android.animation.ValueAnimator.ofInt(startW, targetW).apply {
                        duration = 240L
                        interpolator = pageInterpolator
                        addUpdateListener { anim ->
                            lp.width = anim.animatedValue as Int
                            dot.layoutParams = lp
                        }
                        start()
                    }
                } else {
                    lp.width = targetW
                    dot.layoutParams = lp
                }
            }
        }

        // 左上角玻璃返回按钮平滑显隐
        backCircle.animate().cancel()
        if (clamped == 0) {
            if (animate && backCircle.visibility == View.VISIBLE) {
                backCircle.animate()
                    .alpha(0f)
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .setDuration(150L)
                    .withEndAction {
                        if (currentStep == 0) backCircle.visibility = View.INVISIBLE
                    }
                    .start()
            } else {
                backCircle.visibility = View.INVISIBLE
                backCircle.alpha = 0f
            }
        } else {
            if (backCircle.visibility != View.VISIBLE) {
                backCircle.visibility = View.VISIBLE
                backCircle.alpha = 0f
                backCircle.scaleX = 0.88f
                backCircle.scaleY = 0.88f
            }
            backCircle.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .setInterpolator(pageInterpolator)
                .start()
        }

        skipButton.visibility = if (clamped == totalSteps - 1) View.INVISIBLE else View.VISIBLE
        scroll.scrollTo(0, 0)
        refresh()
    }

    private fun handleBack() {
        if (currentStep > 0) {
            goToStep(currentStep - 1)
        } else {
            finishOnboarding()
        }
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

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == WanwenWarmupService.REQ_NOTIFICATIONS) {
            refreshPrepareUi()
        }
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
        tryStatusCard.background = shape(this, WanwenTheme.card, WanwenTheme.R_CARD)
        if (ready) {
            tryStatusTitle.text = "输入法已就绪"
            tryStatusTitle.setTextColor(WanwenTheme.ink)
            tryStatusSub.text = "点击下方输入框即可弹出万文键盘"
        } else {
            tryStatusTitle.text = "尚未完成启用"
            tryStatusTitle.setTextColor(WanwenTheme.ink)
            tryStatusSub.text = "可随时点击左上角返回开启，或先进入应用稍后设置"
        }

        updatePrimaryButtonState()
        refreshPrepareUi()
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
                // 克制已完成态：极浅灰底细勾 + 低调灰阶文字，零廉价实心绿圆与浅绿胶囊
                ref.row.alpha = 1f
                ref.circle.background = shape(this, WanwenTheme.sunken, 14f)
                ref.circle.addView(
                    iconView(this, WanwenIcon.CHECK, 14, WanwenTheme.accentText),
                    FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER),
                )
                ref.title.setTextColor(WanwenTheme.inkSecondary)
                ref.subtitle.visibility = View.GONE
                ref.badge.text = doneLabel
                ref.badge.setTextColor(WanwenTheme.inkSecondary)
                ref.badge.background = null
            }
            active -> {
                ref.row.alpha = 1f
                ref.circle.background = shape(this, WanwenTheme.ink, 14f)
                ref.circle.addView(
                    text(ref.number.toString(), WanwenTheme.labelStrong, WanwenTheme.onInk).apply {
                        gravity = Gravity.CENTER
                    },
                    FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER),
                )
                ref.title.setTextColor(WanwenTheme.ink)
                ref.subtitle.visibility = View.VISIBLE
                ref.badge.text = activeLabel
                ref.badge.setTextColor(WanwenTheme.onInk)
                ref.badge.background = shape(this, WanwenTheme.ink, 10f)
            }
            else -> {
                ref.row.alpha = 0.55f
                ref.circle.background = shape(this, WanwenTheme.sunken, 14f)
                ref.circle.addView(
                    text(ref.number.toString(), WanwenTheme.labelStrong, WanwenTheme.inkSunken).apply {
                        gravity = Gravity.CENTER
                    },
                    FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER),
                )
                ref.title.setTextColor(WanwenTheme.ink)
                ref.subtitle.visibility = View.GONE
                ref.badge.text = waitingLabel
                ref.badge.setTextColor(WanwenTheme.inkSunken)
                ref.badge.background = null
            }
        }
    }

    private fun onPrimaryPressed() {
        when {
            currentStep == 0 && !isEnabled() -> openEnable()
            currentStep == 0 && !isDefault() -> openSwitch()
            currentStep == 3 && !isPreparationComplete() -> return
            currentStep < totalSteps - 1 -> goToStep(currentStep + 1)
            else -> finishOnboarding()
        }
    }

    override fun onDestroy() {
        prepHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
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
        handleBack()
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
        // 按真机键盘常见宽高比（1.85:1）水平居中绘制，防止宽卡把键帽横向拉扁
        val plateW = minOf(w, h * 1.85f)
        val ox = (w - plateW) / 2f

        if (!isNineKey) {
            val rowH = (h - gap * 2f) / 3f
            drawGridRow(canvas, ox, ox + plateW, 0f, rowH, 7, gap, keyColor)
            drawGridRow(canvas, ox + f(5f), ox + plateW - f(5f), rowH + gap, rowH, 6, gap, keyColor)
            val r3 = (rowH + gap) * 2f
            val sideW = plateW * 0.22f
            fill.color = keyColor
            rect.set(ox, r3, ox + sideW, r3 + rowH)
            canvas.drawRoundRect(rect, f(4f), f(4f), fill)
            rect.set(ox + sideW + gap, r3, ox + plateW - sideW - gap, r3 + rowH)
            canvas.drawRoundRect(rect, f(4f), f(4f), fill)
            fill.color = accentKey
            rect.set(ox + plateW - sideW, r3, ox + plateW, r3 + rowH)
            canvas.drawRoundRect(rect, f(4f), f(4f), fill)
        } else {
            val gap9 = f(2.6f)
            val rowH = (h - gap9 * 3f) / 4f
            val weights = floatArrayOf(0.17f, 0.215f, 0.215f, 0.215f, 0.185f)
            val usable = (plateW - gap9 * 4f).coerceAtLeast(1f)
            val colW = FloatArray(5) { weights[it] * usable }
            val colX = FloatArray(5)
            var x = ox
            for (i in 0 until 5) {
                colX[i] = x
                x += colW[i] + gap9
            }
            val funcColor = if (selectedState) 0xFFD6EAE0.toInt() else 0xFFE6E8EC.toInt()
            val kr = f(3.5f)
            // 左列 3 排高竖条
            fill.color = funcColor
            rect.set(colX[0], 0f, colX[0] + colW[0], rowH * 3f + gap9 * 2f)
            canvas.drawRoundRect(rect, kr, kr, fill)
            // 中间 3×3 九宫格
            fill.color = keyColor
            for (r in 0..2) {
                val y = r * (rowH + gap9)
                for (c in 1..3) {
                    rect.set(colX[c], y, colX[c] + colW[c], y + rowH)
                    canvas.drawRoundRect(rect, kr, kr, fill)
                }
            }
            // 右列：退格 / 重输 / 跨两排回车
            fill.color = funcColor
            rect.set(colX[4], 0f, colX[4] + colW[4], rowH)
            canvas.drawRoundRect(rect, kr, kr, fill)
            rect.set(colX[4], rowH + gap9, colX[4] + colW[4], rowH * 2f + gap9)
            canvas.drawRoundRect(rect, kr, kr, fill)
            fill.color = accentKey
            rect.set(colX[4], (rowH + gap9) * 2f, colX[4] + colW[4], rowH * 4f + gap9 * 3f)
            canvas.drawRoundRect(rect, kr, kr, fill)
            // 底排 4 键严格对齐 col 0..3
            val by = (rowH + gap9) * 3f
            for (c in 0..3) {
                fill.color = if (c == 2) keyColor else funcColor
                rect.set(colX[c], by, colX[c] + colW[c], by + rowH)
                canvas.drawRoundRect(rect, kr, kr, fill)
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
