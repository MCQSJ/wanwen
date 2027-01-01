/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.view.InputDevice
import android.view.MotionEvent
import android.view.MotionEvent.PointerCoords
import android.view.MotionEvent.PointerProperties
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.osfans.trime.BuildConfig
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.core.KeyModifiers
import com.osfans.trime.core.KeyValue
import com.osfans.trime.core.Rime
import com.osfans.trime.core.RimeKeyMapping
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.wanwen.audio.ChunkedTranscriber
import com.osfans.trime.wanwen.audio.PcmRecorder
import com.osfans.trime.wanwen.audio.PcmStartResult
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.DeployGate
import com.osfans.trime.wanwen.config.DeployRecovery
import com.osfans.trime.wanwen.config.InsertRegistry
import com.osfans.trime.wanwen.config.PinyinScheme
import com.osfans.trime.wanwen.inline.InlineAutofillApi30
import com.osfans.trime.wanwen.net.AsrClient
import com.osfans.trime.wanwen.net.AsrErrorText
import com.osfans.trime.wanwen.net.AsrConfig
import com.osfans.trime.wanwen.net.LlmCall
import com.osfans.trime.wanwen.net.LlmCancelledException
import com.osfans.trime.wanwen.net.LlmClient
import com.osfans.trime.wanwen.net.LlmConfig
import com.osfans.trime.wanwen.net.LlmErrorText
import com.osfans.trime.wanwen.net.LlmPrompt
import com.osfans.trime.wanwen.net.RewriteStyle
import com.osfans.trime.wanwen.net.TranslateLanguage
import com.osfans.trime.wanwen.ui2.WanwenAppUi
import com.osfans.trime.wanwen.plugins.StaleModelCleanup
import com.osfans.trime.wanwen.plugins.PluginRegistry
import com.osfans.trime.wanwen.predict.BuiltinWordNextSource
import com.osfans.trime.wanwen.predict.BuiltinWordPairNextSource
import com.osfans.trime.wanwen.predict.CandidateReranker
import com.osfans.trime.wanwen.predict.EmojiCandidatePolicy
import com.osfans.trime.wanwen.predict.NeuralHardwarePolicy
import com.osfans.trime.wanwen.predict.NeuralRerankPolicy
import com.osfans.trime.wanwen.predict.TypoFallbackEngine
import com.osfans.trime.wanwen.predict.WanwenCharLm
import com.osfans.trime.wanwen.predict.CharNextPredictionSource
import com.osfans.trime.wanwen.predict.CharNextSource
import com.osfans.trime.wanwen.predict.ChineseWord
import com.osfans.trime.wanwen.predict.CommitUndoGuard
import com.osfans.trime.wanwen.predict.LearnedNextPredictionSource
import com.osfans.trime.wanwen.predict.LearnedSymbolPredictionSource
import com.osfans.trime.wanwen.predict.LearnedTrigramPredictionSource
import com.osfans.trime.wanwen.predict.EnglishBiasCalculator
import com.osfans.trime.wanwen.predict.EnglishSuggester
import com.osfans.trime.wanwen.predict.EnglishSpacePeriodGuard
import com.osfans.trime.wanwen.predict.EnglishTypingAssist
import com.osfans.trime.wanwen.predict.GraphemeSelection
import com.osfans.trime.wanwen.predict.LocalBigramStore
import com.osfans.trime.wanwen.predict.PinyinBiasCalculator
import com.osfans.trime.wanwen.predict.PredictionChain
import com.osfans.trime.wanwen.predict.PredictionContext
import com.osfans.trime.wanwen.predict.QuickUtilityKind
import com.osfans.trime.wanwen.predict.QuickUtilityResult
import com.osfans.trime.wanwen.predict.QuickUtilitySource
import com.osfans.trime.wanwen.predict.EmailDomainPredictionSource
import com.osfans.trime.wanwen.predict.RuleSymbolPredictionSource
import com.osfans.trime.wanwen.predict.SmartPredictionEngine
import com.osfans.trime.wanwen.predict.SymbolRules
import com.osfans.trime.wanwen.predict.LearnableWord
import com.osfans.trime.wanwen.predict.T9LockedInput
import com.osfans.trime.wanwen.predict.T9Pinyin
import com.osfans.trime.wanwen.predict.T9PreeditFormatter
import com.osfans.trime.wanwen.predict.T9RailLock
import com.osfans.trime.wanwen.predict.T9SessionState
import com.osfans.trime.wanwen.sync.ClipboardSyncClient
import com.osfans.trime.wanwen.sync.SyncScheduler
import com.osfans.trime.wanwen.predict.WordBigramPredictionSource
import com.osfans.trime.wanwen.predict.WordPrefixPredictionSource
import com.osfans.trime.wanwen.rime.RimeCompat
import com.osfans.trime.wanwen.stats.LocalStats
import com.osfans.trime.wanwen.touch.BackspaceSwipePhase
import com.osfans.trime.wanwen.touch.CursorSlideEditor
import com.osfans.trime.wanwen.touch.CursorSlideMover
import com.osfans.trime.wanwen.touch.CursorTextSnapshot
import com.osfans.trime.wanwen.touch.OneHandMode
import com.osfans.trime.wanwen.touch.PointerTracker
import com.osfans.trime.wanwen.touch.RolloverDetector
import com.osfans.trime.wanwen.touch.SpatialCredibility
import com.osfans.trime.wanwen.touch.SpatialHintMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.ArrayDeque
import java.text.BreakIterator
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** 键盘区当前顶着什么：键盘 / 符号 / 表情 / 剪贴板 / 常用语 */
private enum class PanelKind {
    NONE,
    SYMBOL,
    EMOJI,
    CLIPBOARD,
    PHRASE,
}

/** 层栈里的层 id（同一 id 在栈里只出现一次） */
private const val LAYER_CANDIDATES = "candidates"
private const val LAYER_MENU = "menu"
private const val LAYER_EDIT = "edit"
private const val LAYER_AI = "ai-assist"
private const val LAYER_KEYBOARD = "keyboard-select"
private const val LAYER_PANEL = "panel"
private const val LAYER_NUMBERS = "numbers"
private const val LAYER_VOICE = "voice"

/** 调试用：Settings.Global 的「展开层最多几条」；0 = 不限制（与 wanwen_debug_dump 同一套开关） */
private const val EXPAND_LIMIT_KEY = "wanwen_expand_limit"

/**
 * 候选栏的一行：要么是**本机学到的**预测词（[engineIndex] = -1，点了直接上屏、不经过引擎），
 * 要么是引擎候选（[engineIndex] = 它在引擎那一页里的序号）。
 */
private data class DisplayRow(
    val text: String,
    val engineIndex: Int,
    val comment: String = "",
    /** 流式追加段：engineIndex 是全局序号，上屏用 selectCandidate(global = true) */
    val global: Boolean = false,
    /** 快捷工具行（rq 日期 / sj 时间 / 四则运算）：非空时点击走快捷上屏 */
    val quickKind: QuickUtilityKind? = null,
    /** 四则运算：光标前需要整体替换掉的算式长度（含末尾 `=`） */
    val quickExpressionLength: Int = 0,
)

/** 快捷工具行在 DisplayRow 里的占位序号（区别于本地联想 -1 与引擎页内序号） */
private const val QUICK_UTILITY_INDEX = -2
private const val T9_RAW_DIGITS_INDEX = -3
private const val NEURAL_ALT_INDEX = -4
private const val NEURAL_PRED_INDEX = -5

/**
 * 候选栏里最多放几条联想。
 *
 * 旧值是 3（沿用旧 `PredictionEngine.MAX_RESULTS`），v2 合并器先放到 4，但候选槽固定常驻、
 * 候选条本身可横滑，4 条并不是结构上限——主人问「为什么固定只有 4 个」问的就是这里。
 * 现在与引擎的总上限共用同一个常量（[SmartPredictionEngine.MAX_RESULTS]），
 * 两处不会再各写一个数字漂移。
 */
internal const val LOCAL_PREDICT_LIMIT = SmartPredictionEngine.MAX_RESULTS

/**
 * 万文输入法 v1 的输入法服务：自绘候选栏 + 自绘键盘，只借用 librime 引擎。
 *
 * 与引擎的分工：按键先进 RIME（`processKey`），引擎消化的结果通过
 * `messageFlow` 回来——`CommitText` 上屏、`Composition` 写进**编辑框的组合文本**
 * （`setComposingText`，拼音直接显示在输入框里并带下划线）、`PagedCandidates` 刷候选栏；
 * 引擎不处理的键（`KeyMessage`）才转发给编辑框。
 *
 * 英文态（R-03）：按键不经过引擎，直接 `commitText` 小写字母，候选栏只留左侧胶囊。
 *
 * 上档（⇧）：中文态点一下 = 临时英文（英文词打完或按空格 / 标点 / 回车 / 再点 ⇧ 回中文）；
 * 英文态单击 = 单次大写、双击 ≤400ms = 锁定大写、锁定后再点 = 解除。大写只作用在
 * 直接 `commitText` 的字母上（中文态拼音不受影响）。
 */
class WanwenImeService : InputMethodService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * 引擎专用**串行后台线程**。
     *
     * librime 一次按键的 JNI 是 35–78ms（实测），原来跑在 `Dispatchers.Main` 上：
     * 打字比引擎快、或组合变长时任务在主线程排队，实测单键从 745ms 涨到 7.5s——
     * 这就是「开始顺、打一会儿就卡」的机制。搬到单线程后，UI 线程只管绘制与触摸，
     * 引擎结果经 `messageFlow` 回到 Main 再更新视图（收集端在 Main 上，安全）。
     */
    private val engineThread = Dispatchers.Default.limitedParallelism(1)

    /** P2.1 / P4.2：长串队列积压时合并中间帧 UI 刷新（最后一声必须 emit，绝不丢字） */
    private val keyEmitCoalescer = KeyEmitCoalescer()

    /** P4.1：引擎按键可排空队列（连续字母 / 九键数字 / 退格合并为一批，末批只构图一次） */
    private val keyBatchQueue =
        KeyBatchQueue(
            onComposeCancel = { Rime.nativeRequestCancelCompose() },
            onComposeReset = { Rime.nativeResetCancelCompose() },
        )
    private val keyBatchSignal = Channel<Unit>(Channel.CONFLATED)

    /** debug 专用：AVD 上由 adb 广播驱动真实 KeyboardView 触摸（仅 BuildConfig.DEBUG 注册） */
    private var debugInputReceiver: BroadcastReceiver? = null

    /** T9 派生方案与当前引擎方案（切九键 / 回 26 键必须切 schema） */
    /** 初始为空：首次 sync 必须向引擎真正查询/选中，不能假设引擎当前就是 rime_mint */
    @Volatile
    private var activeRimeSchema = ""

    @Volatile
    private var pendingSchemaId: String? = null

    private lateinit var rime: RimeSession
    private lateinit var settings: WanwenSettings

    /** 本机统计：每按一个字母键、每上屏一个词都记一笔（不联网、不上报） */
    private lateinit var localStats: LocalStats

    /**
     * 本机学习：上屏「A」之后又上屏「B」，就记一条 `A → B`。
     *
     * 两种 next 都记在这一张表里：词（[LocalBigramSource]）与符号（[LocalSymbolSource]，
     * 例如 `你好 → ！`）。开关与显示共用「联想」那一项，关 = 不显示也不记。
     */
    private lateinit var localBigram: LocalBigramStore

    /**
     * 联想的唯一入口（v2）：符号 / 学习 / 单字 / 词库搭配混合排序，类型与来源都有配额，
     * 不再按注册顺序一来源刷屏。静态资产表在后台 IO 线程加载完成后原子切换为完整引擎，
     * 避免阻塞 `onCreate()` 主线程。
     */
    @Volatile
    private lateinit var predictionEngine: SmartPredictionEngine

    /**
     * 联想链：**已经上屏的词**（最多 3 个）与它的作废时机。
     *
     * 单独抽成 `PredictionChain` 是因为退格也要动它：删掉已上屏的字 / 组合被删空，
     * 候选栏就不许再挂着上一个词的联想（T-213：退格后候选残留）。
     */
    private val predictionChain = PredictionChain()
    /** alpha79.3/79.4：统一上下文候选重排 + 前文感知双轨纠错 + 误学降权与词-拼音持久化 */
    private val candidateReranker = CandidateReranker()
    private val typoFallback = TypoFallbackEngine()
    private lateinit var wordPinyinFile: File
    private var hasGrammarModelCached: Boolean = false
    private val neuralExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "wanwen-lm-worker").apply { isDaemon = true }
        }
    private val neuralEvalSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private var neuralDebounceRunnable: Runnable? = null

    @Volatile
    private var neuralPromotedGram: String? = null

    @Volatile
    private var neuralPromotedAlt: String? = null

    @Volatile
    private var neuralPromotedRaw: String = ""

    @Volatile
    private var neuralPromotedPrefix: String = ""
    private var neuralPromotedTier: NeuralRerankPolicy.NeuralTier = NeuralRerankPolicy.NeuralTier.HIGH

    @Volatile
    private var neuralTailGram: String? = null

    @Volatile
    private var neuralTailRaw: String = ""

    @Volatile
    private var neuralTailOrder: List<String> = emptyList()

    @Volatile
    private var neuralPredBaseFirst: String? = null

    @Volatile
    private var neuralPredPromoted: String? = null

    @Volatile
    private var neuralPredTailOrder: List<String> = emptyList()

    @Volatile
    private var neuralFreePreds: List<String> = emptyList()

    @Volatile
    private var neuralPredPuncts: List<NeuralRerankPolicy.NeuralPunct> = emptyList()

    @Volatile
    private var freePredictLexicon: Set<String> = emptySet()

    @Volatile
    private var neuralPredPrefix: String = ""

    @Volatile
    private var neuralPredPendingKey: String = ""

    private var neuralPredApplying: Boolean = false

    /** 统一光标前文真相源：唯一隐私门控与清洗，供 V3 与 .gram 共同消费 */
    @Volatile
    private var currentContextPrefix: String = ""

    @Volatile
    private var lastSyncedRimePrefix: String? = null

    @Volatile
    private var pendingRimePrefix: String? = null

    /** 刚上屏多字词的一键退格整词撤回守门 */
    private val commitUndoGuard = CommitUndoGuard()

    // ---- 剪贴板提示（阶段二已抽出至 [ClipboardHintCoordinator]）----
    private val clipboardCoordinator: ClipboardHintCoordinator by lazy {
        ClipboardHintCoordinator(
            context = this,
            settings = settings,
            uiHandler = uiHandler,
            scope = scope,
            host =
                object : ClipboardHintCoordinator.Host {
                    override fun isInputViewLive(): Boolean = inputViewLive

                    override fun isSensitiveInput(): Boolean = inputProfile.sensitive

                    override fun currentInputConnection(): InputConnection? = currentInputConnection

                    override fun isSlotBusyForClipboard(): Boolean = slotBusyForClipboard()

                    override fun isFullOverlayOpen(): Boolean = this@WanwenImeService.isFullOverlayOpen()

                    override fun suggestionStrip(): SuggestionStrip? = suggestionStrip

                    override fun slotBar(): SlotBar? = slotBar

                    override fun recordPanelClipboardText(text: String) {
                        panelView?.recordClipboardText(text)
                    }

                    override fun getDeleteSwipeUndoText(): String? = deleteSwipeUndoText

                    override fun clearDeleteSwipeUndoText() {
                        deleteSwipeUndoText = null
                    }

                    override fun clearLocalPredictions() {
                        localPredictions = emptyList()
                    }

                    override fun commitText(
                        text: String,
                        trackStats: Boolean,
                    ) = this@WanwenImeService.commitText(text, trackStats = trackStats)

                    override fun updateSlot() = this@WanwenImeService.updateSlot()

                    override fun applyHostSizes() {
                        rootView?.let { applySizes(it) }
                    }
                },
        )
    }

    /** 剪贴板条 / 撤销条；住在 SlotBar 的第三层 */
    private var suggestionStrip: SuggestionStrip? = null

    /** 本机预测现在该给哪几条（组合中 / 联想关 / 没有 prev 时为空） */
    @Volatile
    private var localPredictions: List<String> = emptyList()

    @Volatile
    private var localLearnedPredictions: Set<String> = emptySet()

    @Volatile
    private var localLearnedSymbols: Set<String> = emptySet()

    /** 轻量高频工具：rq 日期 / sj 时间 / 四则算式结果（纯 Kotlin，不进引擎排序） */
    private val quickUtilitySource = QuickUtilitySource()
    private var quickUtility: QuickUtilityResult? = null

    /** 当前这一帧邮箱 / 网址后缀候选对应的剩余上屏片段（展示全文 → 补全动作） */
    private var localEmailActions: Map<String, EmailDomainPredictionSource.Suggestion> = emptyMap()

    private val emailDomainPrefs by lazy { getSharedPreferences("wanwen_email_domains", Context.MODE_PRIVATE) }

    private val emailDomainSource by lazy {
        EmailDomainPredictionSource(
            frequencyOf = { key -> emailDomainPrefs.getInt(key, 0) },
            onPicked = { key ->
                emailDomainPrefs.edit().putInt(key, emailDomainPrefs.getInt(key, 0) + 1).apply()
            },
        )
    }

    /** 候选栏这一帧的行（本地在前、引擎在后，已按文本去重） */
    private var displayRows: List<DisplayRow> = emptyList()

    /** 展开层的行（跨段累积，用来把弹层序号换算成「本地 / 引擎全局序号」） */
    private var expandRows: List<DisplayRow> = emptyList()

    /** 展开层引擎原始读取游标：按去重前的原始 `list.size` 推进，避免全去重空段重复拉同一页 */
    private var expandEngineCursor = 0

    /** 展开层会话代次：首段/刷新时递增，防止收起或重开后旧的异步回包污染新 `expandRows` */
    private var expandGeneration = 0L

    /** 空间亚军 Native 写操作队列：统一在 `engineThread` 串行 drain，消除主线程与异步构图的竞态 */
    private val spatialHintOps = java.util.concurrent.ConcurrentLinkedQueue<() -> Unit>()

    /** 九键锁音节重喂期间跳过因 clearComposition 触发的异步清空resetT9State */
    @Volatile
    private var t9RefeedSuppressReset = false

    /**
     * 刚刚点本地预测直接上屏：引擎那份候选仍属于**上一个**词，在它重新给出候选之前
     * 不能再显示（否则会出现「上屏了人民，候选还在给中国的下一词」）。
     */
    private var engineCandidatesStale = false

    private var candidateBar: CandidateBar? = null
    private var expandedCandidatePanel: ExpandedCandidatePanel? = null
    private var keyboardView: KeyboardView? = null
    private var bubbleView: KeyBubbleView? = null
    private var rootView: FrameLayout? = null
    private var deployBanner: DeployBannerView? = null
    private var panelView: PanelView? = null
    private var slotBar: SlotBar? = null
    private var topBar: TopBar? = null
    private var wallpaperBackdrop: WallpaperBackdropView? = null
    private var topHairline: View? = null

    /** 悬浮键盘窗口协调器（阶段二从本服务抽出，独占浮窗实例、偏好与横屏自动策略） */
    private val floatingCoordinator: FloatingWindowCoordinator by lazy {
        FloatingWindowCoordinator(
            context = this,
            settings = settings,
            host =
                object : FloatingWindowCoordinator.Host {
                    override fun isPortrait(): Boolean = this@WanwenImeService.isPortrait()

                    override fun hasLiveConnection(): Boolean = inputViewLive && currentInputConnection != null

                    override fun baseLayout(): KeyLayout? = keyboardView?.layout

                    override fun floatingLettersLayout(): KeyLayout = lettersLayout(forFloating = true)

                    override fun dockedLettersLayout(): KeyLayout = lettersLayout(forFloating = false)

                    override fun setDockedLayout(layout: KeyLayout) = setLayout(layout)

                    override fun isAsciiMode(): Boolean = asciiMode

                    override fun isShiftArmed(): Boolean = shiftState != ShiftState.OFF

                    override fun isShiftLocked(): Boolean = shiftState == ShiftState.LOCKED

                    override fun enterIsAction(): Boolean = enterIsAction

                    override fun enterLabel(): String = enterLabel

                    override fun currentShuangpinHints(): Map<Char, String> = this@WanwenImeService.currentShuangpinHints()

                    override fun closeHostOverlaysBeforeFloating() {
                        closePanel()
                        closeAiPanel()
                        commandMenu?.close()
                        closeKeyboardSelect()
                        closeTextEdit()
                        dismissCandidates()
                        bubbleView?.hide()
                    }

                    override fun syncSlotOverlayState() = this@WanwenImeService.syncSlotOverlayState()

                    override fun applyHostSizes() {
                        rootView?.let { applySizes(it) }
                    }

                    override fun requestShowSelf() {
                        this@WanwenImeService.requestShowSelf(0)
                    }

                    override fun hideHostKeyboard() = hideKeyboard()

                    override fun onFloatingExpandRequest(
                        offset: Int,
                        count: Int,
                    ) {
                        requestExpandedCandidates(offset, count)
                        layers.push(layer(LAYER_CANDIDATES) { dismissCandidates() })
                    }

                    override fun onFloatingExpandDismissed() {
                        layers.remove(LAYER_CANDIDATES)
                    }

                    override fun onDispatchKey(key: Key) = dispatchKey(key)

                    override fun onSelectCandidateOnPage(index: Int) = selectCandidateOnPage(index)

                    override fun onSelectCandidateGlobal(globalIndex: Int) = selectCandidateGlobal(globalIndex)

                    override fun onChangePage(backward: Boolean) = changePage(backward)

                    override fun onCursorSlide(delta: Int): Boolean = moveCursorBySpaceSlide(delta)

                    override fun onT9RailPick(item: String) = this@WanwenImeService.onT9RailPick(item)

                    override fun onLoadMoreCandidates(): Boolean = loadMoreCandidates()

                    override fun onDeleteSwipe(
                        phase: BackspaceSwipePhase,
                        steps: Int,
                        cancelled: Boolean,
                    ) = handleDeleteSwipe(phase, steps, cancelled)

                    override fun onCandidateLongPressAction(
                        index: Int,
                        action: CandidateAction,
                        global: Boolean,
                    ) = handleCandidateLongPressAction(index, action, global)

                    override fun onEnglishModeToggle() = toggleEnglishRawMode()

                    override fun syncEnglishModePill() = this@WanwenImeService.syncEnglishModePill()

                    override fun refreshT9RailIfNeeded(layout: KeyLayout) {
                        if (layout === KeyLayout.t9) refreshT9Rail()
                    }

                    override fun toast(message: String) = this@WanwenImeService.toast(message)

                    override fun openAppRoute(route: String) = this@WanwenImeService.openAppRoute(route)
                },
        )
    }

    private val floatingWindow: FloatingKeyboardWindow? get() = floatingCoordinator.window

    /**
     * 这一段输入是不是**活的**（输入法窗口露着、输入会话没结束）。
     *
     * 只看 `currentInputConnection != null` 不够：离开应用之后系统不会立刻把连接置空，
     * 浮窗还以为能打字——随手点两下就改掉了后台那个输入框的草稿。窗口收起 / 会话结束都置 false。
     */
    private var inputViewLive = false

    // ---- 内联自动填充（Android 11+）----
    // 系统的凭据建议是**远程视图**：我们只负责摆位置，读不到内容、也不接管点击。
    // controller 用 `Any` 存，字段上不出现 API 30 的类型（低版本连那个类都不加载）。
    private var inlineScroll: HorizontalScrollView? = null
    private var inlineHost: LinearLayout? = null
    private var inlineController: Any? = null

    /**
     * 响应可能比输入视图更早到（系统在导航/换框时会先推一次）。
     * 这时 controller 还没建，不能丢——先存着，`onCreateInputView` 建好 host 后立刻补上。
     */
    private var pendingInlineResponse: Any? = null
    private var inlineCloseView: TextView? = null
    private var commandMenu: CommandMenuView? = null
    private var keyboardSelect: KeyboardSelectPanel? = null
    private var textEditPanel: TextEditPanel? = null
    private var symbolPanel: SymbolPanel? = null
    private var emojiPanel: EmojiPanel? = null

    /** 当前输入框的回车是动作型（发送 / 前往 / 搜索 / 下一项 / 完成）还是换行 */
    private var enterIsAction = false

    /** 动作型回车上要写的两个字 */
    private var enterLabel = ""

    /** 动作型回车要执行的 EditorInfo 动作（发送 / 搜索 / 前往 / 下一项 / 完成） */
    private var enterActionId = EditorInfo.IME_ACTION_NONE

    /** 键盘区当前顶着谁（面板与键盘互斥，总高不变） */
    private var panelKind = PanelKind.NONE

    /**
     * 层栈：**唯一**的「现在盖着哪几层」真相源（候选展开 / 菜单 / 编辑 / 键盘选择 / 面板 /
     * 数字层 / 语音）。返回键只弹栈顶，不再靠 panelKind + 各 View visibility 各记一套。
     */
    private val layers = LayerStack()

    /** 这一次 BACK 已经被用来关掉栈顶那一层：UP 必须一起吞掉，不能再让默认实现收键盘 */
    private var backConsumedForLayer = false

    /**
     * **不**在返回键之后把键盘要回来。
     *
     * 层栈空了以后，BACK 就是「收键盘」——这是层栈的最后一层（IA §5）。
     * 早先那套「关面板后 600ms 内把输入视图重新 show 一次」的兜底已经删除：
     * 实测那条路径会让窗口重新 show 出来却收不到触摸（看得见、点不动），
     * 宁可让 App 按标准行为收起键盘，也不留一个假键盘。
     */

    /** 语音插件注册表：没有可用插件时工具栏不出现语音图标（不摆灰键） */
    private val pluginRegistry by lazy { PluginRegistry(this) }

    // ---- 在线语音识别 ----

    /** 这一轮录音；只在「按住说话」期间存在，收工即置空 */
    private var voiceRecorder: PcmRecorder? = null

    /** V3：起录失败的真实原因；用户随后抬手时保留它，不被笼统「录音没准备好」覆盖 */
    private var voiceStartError: String? = null

    /** 正在等接口回话：这期间再按语音只提示，不开第二路，免得两段落音叠着传 */
    private var voiceBusy = false

    /** 正在进行的语音识别协程：切框 / 服务销毁时可取消 */
    private var voiceJob: Job? = null

    /** 后台起录协程：finish/cancel 要等它落地，避免 start 与 stop 竞态 */
    private var voiceStartJob: Job? = null

    /** AI 助手面板 / 在途请求 / 原文与一步撤销快照 */
    private var aiPanel: AiAssistPanel? = null
    private var aiCall: LlmCall? = null
    private var aiJob: Job? = null
    private var aiSourceText: String = ""
    private var aiSourceSnapshot: String = ""
    private var aiSourceHadSelection: Boolean = false
    private var aiResultText: String = ""
    private var aiUndoSource: String? = null
    private var aiUndoResult: String? = null

    /** 文字编辑面板扩选模式的锚点与活动端（-1 = 未初始化） */
    private var selectionAnchor = -1
    private var selectionFocus = -1

    /**
     * 当前输入会话的代次。录音开始时记下，识别结果回来时对不上就丢弃——
     * 否则用户在等识别时切到另一个输入框，晚到的文字会落进**新**输入框。
     */
    private var inputSession = 0
    private var voiceSession = 0

    /** 主线程投递：识别在后台线程回话，上屏必须回主线程（Service 本身没有 `runOnUiThread`） */
    private val uiHandler = Handler(Looper.getMainLooper())

    /** 面板搜索框是否激活：激活时窗口加高，让结果与字母键同时看得见 */
    private var panelSearchMode = false


    /** 本次部署是否失败 / 提示条是否已被关掉（关掉后本条 session 不再弹） */
    private var deployFailed = false
    private var bannerDismissed = false

    /** 候选栏里现在是不是那条「正在准备词库…」 */
    private var deployProgressShown = false

    private var candidates: List<CandidateProto> = emptyList()
    private var candidateStreamBase = 0
    private var candidateStreamGeneration = 0
    private var candidateLoadMoreInFlight = false
    private var highlighted = 0
    private var hasPrevPage = false
    private var hasNextPage = false

    /** 引擎当前的组合串（拼音串） */
    private var composingText = ""

    /** 拼音偏置（实验）：组合串变化时算一次，结果缓存在计算器里 */
    private val pinyinBias = PinyinBiasCalculator(frequencyWeighted = true)

    /** 最近一次推到键盘的偏置缓存键（含模式 / 前缀 / 九键）：没变化就不重算、不重设 */
    private var touchBiasKey: String? = null

    /** 英文 Bigram / Trigram 偏置 + 当前英文词前缀（空格 / 标点 / 回车 / 换框清空） */
    private val englishBias = EnglishBiasCalculator()
    private val englishWord = StringBuilder()
    /** 纯英文即时上屏的当前英文缓冲词（进入候选补全；与偏置用的尾部缓冲分开） */
    private val englishComposing = StringBuilder()
    private val spacePeriodGuard = EnglishSpacePeriodGuard()
    private var spaceGuardBypassClear = false
    /** 点选英文候选词自动补空格后的待贴合状态（紧接输入标点时自动删前置空格） */
    private var englishAutoSpacePending = false
    /** 微信式意图自适应：进入英文默认纯字母态（false）；点选英文候选后激活英文词辅助态（true） */
    private var englishWordModeActive = false
    private var lastEnglishWord: String? = null

    /** 双拇指快打交叠（Rollover）错序检测器 */
    private val rolloverDetector = RolloverDetector()

    /** 退格左滑快删会话状态（由键盘手势经回调驱动） */
    private var deleteSwipeActive = false
    private var deleteSwipeComposing = false
    private var deleteSwipeT9 = false
    private var deleteSwipeAnchorLeft = 0
    private var deleteSwipeAnchorRight = 0
    private var deleteSwipeOrigStart = 0
    private var deleteSwipeOrigEnd = 0
    private var deleteSwipeBefore = ""
    /** 左滑退格松手删掉多字后，挂在顶部胶囊上的一键恢复文本 */
    private var deleteSwipeUndoText: String? = null
    private var deleteSwipeSelected = 0

    /**
     * 组合串（拼音）**是否写进编辑框**。
     *
     * 固定为 false：拼音只在输入法自己的候选行左侧显示，编辑框保持干净——
     * 微信输入法就是这个行为（主人的原话：「打字不要先把英文传到编辑框，而是显示在输入法里面」）。
     * 以前 `setComposingText(preedit)` 会把 `nihao` 连同下划线塞进输入框，
     * 上屏时才被替换掉，看起来像「先打了一串英文再变中文」。
     *
     * 保留这个开关与 [composingShown] 的原因是：万一某些编辑器需要组合区
     * （终端 / 老式 WebView），改一行就能切回去。
     */
    private var inlineComposing = false

    /** 当前是否已经把组合串写进了编辑框（用来决定何时 finish） */
    private var composingShown = false

    /** 英文态 */
    private var asciiMode = false

    /** 九键（T9）输入与多音节锁定单一真相源状态机；只在 9 键布局生效 */
    private val t9State = T9SessionState()

    /** 九键部分上屏后（如 `米426`）仅作用于未确认尾部数字的临时音节锁，避免 clearComposition 抹掉已确认前缀 */
    private var t9TailLock: String? = null

    /** alpha75 26 键中文落点亚军：位置 → 字母（与 native 侧音节图同步） */
    private val spatialHints = SpatialHintMap()

    /** 26 键中文已输入（未上屏）字母数，兼作落点亚军的位置序号 */
    private var spatialInputLen: Int = 0
    private val t9RailPunctuation = listOf("，", "。", "？", "！", "、", "：", "；", "…")

    /**
     * 当前输入框的键位与隐私档位。
     *
     * 输入连接变化时在 [onStartInput] / [onStartInputView] 里重算——后者手里那份
     * `EditorInfo` 才是「用户正要打字的这个输入框」的权威来源，所以以后者为准。
     */
    private var inputProfile = InputProfile.normal()

    /** 中文态点 ⇧ 进的那次临时英文：按词结束，结束即回中文 */
    private var asciiOneShot = false

    /** 上档状态 */
    private var shiftState = ShiftState.OFF

    /** 当前 ONCE 是否由句首自动大写自动置位（手动点按或消耗后归 false，便于移光标/撤回句号时精准熄灭） */
    private var shiftAutoArmed = false

    /** 上一次点 ⇧ 的时刻，用来判双击 */
    private var lastShiftTapMs = 0L

    /** 系统手势区高度，设置改动时重算总高要用 */
    private var insetBottom = 0

    /** 左右安全区（挖孔 / 曲面屏）：键盘左右留白取「设置值」与它的较大者 */
    private var insetLeft = 0
    private var insetRight = 0


    @Volatile
    private var prefsApplyPending = false

    /** 设置改动回调：同帧多键写入合并为一次刷新，同一实例注册 / 注销避免泄漏 */
    private val prefsListener: () -> Unit = {
        if (!prefsApplyPending) {
            prefsApplyPending = true
            uiHandler.post {
                prefsApplyPending = false
                applyPreferences()
                if (settings.neuralRerank) {
                    WanwenCharLm.ensureLoadedAsync(applicationContext)
                } else {
                    WanwenCharLm.release()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // 带模型时代的 .gram / grammar patch 会留在用户目录里，覆盖安装不会删；
        // 留着就是每次按键都去 400MB trie 上查（实测单键 2.4–7.5 秒）。先清掉再起引擎。
        StaleModelCleanup.runOnce(this)
        settings = WanwenSettings(this)
        ImeTheme.apply(this, settings)
        settings.addListener(prefsListener)
        EnglishSuggester.ensureLoaded(applicationContext)
        if (settings.neuralRerank) WanwenCharLm.ensureLoadedAsync(applicationContext)
        localStats = LocalStats(this)
        localBigram = LocalBigramStore(File(filesDir, LocalBigramStore.FILE_NAME))
        activeBigram = localBigram
        activeService = this
        wordPinyinFile = File(filesDir, "wanwen_word_pinyin.tsv")
        scope.launch(Dispatchers.IO) {
            runCatching { localBigram.preload() }
            runCatching {
                if (wordPinyinFile.isFile) {
                    candidateReranker.decodeWordPinyins(wordPinyinFile.readText(Charsets.UTF_8))
                }
            }
            runCatching {
                val n = assets.open(TypoFallbackEngine.ASSET_PATH).use { typoFallback.loadFromStream(it) }
                Timber.d("typo fallback index loaded: %d words", n)
            }
        }
        // 先用轻量来源就绪（不阻塞 onCreate 主线程），静态大表在后台 IO 线程加载后原子切换
        predictionEngine =
            SmartPredictionEngine(
                sources =
                    listOf(
                        LearnedSymbolPredictionSource(localBigram),
                        RuleSymbolPredictionSource(),
                        LearnedTrigramPredictionSource(localBigram),
                        LearnedNextPredictionSource(localBigram),
                    ),
                isSuppressed = localBigram::isDemoted,
            )
        reloadStaticPredictionTables()
        clipboardCoordinator.initFromSettings()
        // 兼容层要在起引擎之前 init：applySaved 要按已保存的开关补 custom.yaml
        RimeCompat.init(this)
        rime = RimeDaemon.createSession(javaClass.name)
        SyncScheduler.schedulePeriodic(this)
        com.osfans.trime.wanwen.config.DictUpdateScheduler.syncSchedule(this)
        recoverStaleDeploy()
        scope.launch {
            rime.run { messageFlow }.collect { onRimeMessage(it) }
        }
        // P4.1：单消费者按批吃键（队列里连续同类型键只构图一次）
        scope.launch(engineThread) {
            for (ignored in keyBatchSignal) {
                while (true) {
                    val batch = keyBatchQueue.pollBatch() ?: break
                    handleKeyBatch(batch)
                }
            }
        }
        scope.launch(engineThread) {
            rime.runOnReady {
                setCandidatePagingMode(true)
            }
        }
        // 开关落回引擎：模糊音 / 纠错写的是配置，重启后 option 也得跟已保存的状态一致
        scope.launch(engineThread) {
            rime.runOnReady { RimeCompat.applySaved(this@WanwenImeService.rime) }
        }
        // 部署进度与「谁触发的」无关：预热服务先跑起来、键盘后弹出来的那次也要看得见
        scope.launch {
            RimeDaemon.deploying.collect { onDeployProgress(it) }
        }
        Timber.d("WanwenImeService created")
        // 设置页 → 悬浮键盘的唯一通道（同进程直连；服务死了设置页会显示「未运行」）
        FloatingKeyboardBridge.attach(this)
        if (BuildConfig.DEBUG) registerInputDebugReceiver()
    }

    override fun onDestroy() {
        settings.removeListener(prefsListener)
        // 浮窗属于本服务的输入链路，服务没了它就是一块点不动的画：先摘掉
        floatingCoordinator.destroy()
        FloatingKeyboardBridge.detach(this)
        debugInputReceiver?.let { runCatching { unregisterReceiver(it) } }
        debugInputReceiver = null
        // 语音录音器与在途识别先收：麦克风是系统独占资源，服务都销毁了还开着就是泄漏
        cancelVoiceCapture()
        stopClipboardWatch()
        uiHandler.removeCallbacksAndMessages(null)
        // 最后一次落盘并停掉后台线程：词对是攒着写的，这里不收口就丢最近这一小段
        if (activeService === this) activeService = null
        if (::localBigram.isInitialized) {
            localBigram.close()
            if (activeBigram === localBigram) activeBigram = null
        }
        scope.cancel()
        neuralExecutor.shutdownNow()
        WanwenCharLm.release()
        candidateBar = null
        expandedCandidatePanel = null
        keyboardView = null
        bubbleView = null
        rootView = null
        deployBanner = null
        panelView = null
        slotBar = null
        topBar = null
        wallpaperBackdrop = null
        topHairline = null
        suggestionStrip = null
        inlineScroll = null
        inlineHost = null
        inlineController = null
        pendingInlineResponse = null
        commandMenu = null
        keyboardSelect = null
        textEditPanel = null
        aiPanel = null
        symbolPanel = null
        emojiPanel = null
        RimeDaemon.destroySession(javaClass.name)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        ) {
            WanwenCharLm.release()
        }
    }

    @Deprecated("Deprecated in Android API 34; kept for older devices")
    override fun onLowMemory() {
        super.onLowMemory()
        WanwenCharLm.release()
    }

    // ---- 界面 ----

    override fun onCreateInputView(): View {
        val banner = DeployBannerView(this, onRetry = ::retryDeploy, onClose = ::dismissDeployBanner)
        banner.visibility = View.GONE
        val bar =
            CandidateBar(
                context = this,
                onSelect = ::selectCandidateOnPage,
                onPage = ::changePage,
            ).apply {
                // 展开层按「全局 offset + 条数」分段取候选（滚到底追加），选也按全局序号选
                onExpandRequest = { offset, count ->
                    requestExpandedCandidates(offset, count)
                    layers.push(layer(LAYER_CANDIDATES) { dismissCandidates() })
                }
                onExpandDismissed = { layers.remove(LAYER_CANDIDATES) }
                onSelectGlobal = ::selectCandidateGlobal
                onLongPressAction = ::handleCandidateLongPressAction
                onLoadMore = ::loadMoreCandidates
                onEnglishModeToggle = ::toggleEnglishRawMode
            }
        val bubble = KeyBubbleView(this)
        val keyboard =
            KeyboardView(
                context = this,
                hapticMode = settings.hapticMode,
                onKey = ::dispatchKey,
                onBubble = { rect, label -> showBubble(rect, label) },
                onVoiceStart = ::startVoiceCapture,
                onVoiceEnd = ::finishVoiceCapture,
            ).apply {
                onT9RailPick = ::onT9RailPick
                geometry = geometryForCurrentOrientation()
                bubbleEnabled = settings.bubbleEnabled
                deformEnabled = settings.deformEnabled
                touchEnhance = settings.touchEnhance
                misTouchGuardEnabled = settings.touchGuard
                onRescueHit = { localStats.onTouchRescue() }
                onBubbleStyled = { rect, label, accent -> showBubble(rect, label, accent) }
                onCursorSlide = ::moveCursorBySpaceSlide
                onDeleteSwipe = ::handleDeleteSwipe
                oneHandMode = oneHandMode()
                onOneHandSwitch = {
                    settings.oneHand =
                        if (settings.oneHand == OneHandSetting.LEFT) OneHandSetting.RIGHT else OneHandSetting.LEFT
                    applyPreferences()
                }
                onOneHandReset = {
                    settings.oneHand = OneHandSetting.OFF
                    applyPreferences()
                }
            }
        // 剪辑板 / 常用语共用一块面板（只有剪贴板一个页签，工具栏各给一个入口）
        val panel =
            PanelView(
                context = this,
                settings = settings,
                onInsert = ::insertFromPanel,
                onDismiss = ::hideAfterTap,
                clipboardOnly = true,
                // 密码框里一次都不读系统剪贴板（面板里的「最近」也不该出现密码）
                isSensitiveInput = { inputProfile.sensitive },
            ).apply {
                visibility = View.GONE
                onHide = { hideKeyboard() }
                onSearchModeChange = { on ->
                    panelSearchMode = on
                    // 搜索不输入中文，候选没用：槽里换回工具栏（不是把控件 GONE 掉，
                    // 槽位高度恒定，改的只是槽里放谁）
                    updateSlot(animate = false)
                }
            }
        // 符号 / 表情面板铺满 stage（会盖住顶部槽位），所以左上返回、退格与「收起键盘」
        // 由它们自己的标题栏给——全输入法每个界面只有一个返回落点。
        val symbols =
            SymbolPanel(this) { insertFromPanel(it, false) }.apply {
                visibility = View.GONE
                onBack = { closePanel() }
                onHide = { hideKeyboard() }
                onBackspace = { deleteOneGrapheme() }
            }
        val emoji =
            EmojiPanel(this) { insertFromPanel(it, false) }.apply {
                visibility = View.GONE
                onBack = { closePanel() }
                onHide = { hideKeyboard() }
                onBackspace = { deleteOneGrapheme() }
            }

        // 顶栏：右侧五个核心动作（键盘选择 · 编辑 · 表情 · 语音 · 收起）；菜单收进左侧品牌入口
        val top =
            TopBar(this).apply {
                voiceEnabled = hasVoicePlugin()
                // 插件注册可能晚于 InputView 创建：再补一次，避免明明有 ASR 却一直画灰
                post { voiceEnabled = hasVoicePlugin() }
                onAction = ::onTopAction
                onMenu = { openCommandMenu() }
                onQuickSymbol = { commitSymbol(it) }
                // 面板打开时左上出现返回钮（与面板标题栏的返回同一落点）
                onBack = { closePanel() }
                onEnglishModeToggle = ::toggleEnglishRawMode
            }
        val menu =
            CommandMenuView(this).apply {
                onCommand = ::onMenuCommand
                onDismiss = {
                    layers.remove(LAYER_MENU)
                    syncSlotOverlayState()
                }
                // 满幅面板盖住顶栏槽：面板里也要能直接收起键盘（与符号 / 表情同一落点）
                onHide = { hideKeyboard() }
            }
        // 键盘选择：满幅 4 列网格，只列真实可用项
        val select =
            KeyboardSelectPanel(this, kbdSelectHost).apply {
                onBack = { closeKeyboardSelect() }
                onHide = { hideKeyboard() }
            }
        // 文字编辑面板：与键盘/面板同一层，打开时盖住键区
        val editor =
            TextEditPanel(this).apply {
                onAction = ::onEditAction
                // 面板自己的返回钮也必须**移层**：只 GONE 会把 LAYER_EDIT 留在栈顶，
                // 下一次物理返回就被一个空层吃掉（T-213：编辑面板返回后要点两次）。
                onBack = { closeTextEdit() }
                onHide = { hideKeyboard() }
                visibility = View.GONE
            }

        val aiAssist =
            AiAssistPanel(this).apply {
                onConfigChanged = { requestAiGeneration() }
                onGenerate = { requestAiGeneration() }
                onStop = { stopAiGeneration() }
                onReplace = { replaceAiResult() }
                onCopy = { copyAiResult() }
                onPasteSource = { pasteClipboardIntoAi() }
                onUndo = { undoAiResult() }
                onOpenSettings = { openAiSettings() }
                onBack = { closeAiPanel() }
                onHide = { hideKeyboard() }
                visibility = View.GONE
            }

        // 候选原地展开层：与键盘本体同住 keys 帧容器，展开时只盖住键区，不遮挡上方聊天/编辑区
        val expandedPanel =
            ExpandedCandidatePanel(this).apply {
                hapticMode = settings.hapticMode
                onBackspace = { dispatchKey(Key(label = "", kind = KeyKind.FUNCTION, action = KeyAction.Backspace)) }
                onClear = {
                    if (t9State.isNotEmpty) clearT9Input() else clearCompositionForDelete()
                    dismissCandidates()
                }
                onCollapse = { dismissCandidates() }
            }
        bar.inlineExpandHost = expandedPanel

        // 键盘区（键盘本体 + 候选原地展开层）：大面板仍是盖在它和槽位之上的整块面，见下面的 stage
        val keys = FrameLayout(this).apply {
            addView(
                keyboard,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(
                expandedPanel,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        // 系统的凭据建议落在这条横滑容器里：只占槽底 52dp，组合时上方的拼音行照旧空着。
        // 里面的子视图由系统跨进程渲染，我们只管摆放：不设点击监听（设了就把系统的
        // 自动填充动作顶掉）、不读内容、不改它的背景。
        val inlineHost =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
        val inlineScroll =
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                // 外容器负责「不贴屏幕」：左右各 12dp，内容可滚进 padding，不被裁。
                // chip 自己的 8dp 只是内容内边距，不能当槽位外边距。
                setPadding(dp(WanwenSpec.INLINE_SIDE_PADDING_DP), 0, dp(WanwenSpec.INLINE_SIDE_PADDING_DP), 0)
                clipToPadding = false
                addView(
                    inlineHost,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        val inlineClose =
            TextView(this).apply {
                text = "×"
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(ImeTheme.inkSecondary)
                contentDescription = "关闭输入建议"
                setOnClickListener { clearInlineSuggestions() }
            }.also { inlineCloseView = it }
        val inlineContainer =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    inlineScroll,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
                )
                addView(
                    inlineClose,
                    LinearLayout.LayoutParams(dp(36f), ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }

        // 剪贴板 / 撤销条：住在同一个槽里的第三层，优先级在内联凭据之后。
        // 它只画一行，不参与候选栏的滑动/翻页，避免「在候选上滑」和「点粘贴」混在一起。
        val suggestion =
            SuggestionStrip(this).apply {
                onPaste = ::onClipboardPaste
                onDismiss = ::onClipboardDismiss
                onUndo = ::onClipboardUndo
            }

        // 工具栏 / 候选栏 / 剪贴板条 / 系统凭据建议住进**同一条 58dp 固定槽**：
        // 无候选时露工具栏、有候选时露候选（SlotPolicy 定优先级），键盘顶边永远在同一个 y 上。
        // 槽位高度固定、不隐藏、组合不加高——切数字层 / 符号表情 / 面板都不再跳高。
        val slot =
            SlotBar(this).apply {
                bind(bar, inlineContainer, suggestion, top)
            }


        // stage = 「槽位 + 键区」这块整面，外加盖在它上面的所有层（面板 / 菜单 / 编辑 / 键盘选择）。
        // 面板要用**满幅**：从槽位上沿一直铺到键盘底（IA §1.1），所以它盖住槽位，
        // 而不是只占键区那 235dp——只占键区时两排 84dp 的格子会被切掉半行。
        // 面板自己的标题栏负责左上返回（符号 / 表情 / 剪贴板 / 编辑同一落点）。
        val stage =
            FrameLayout(this).apply {
                clipChildren = false
                addView(
                    LinearLayout(this@WanwenImeService).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(
                            slot,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                dp(WanwenSpec.SLOT_BAR_HEIGHT_DP),
                            ),
                        )
                        addView(
                            keys,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                0,
                                1f,
                            ),
                        )
                    },
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                for (layerView in listOf(symbols, emoji, panel, menu, editor, aiAssist, select)) {
                    addView(
                        layerView,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }
            }

        val column =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                addView(
                    banner,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(WanwenSpec.DEPLOY_BANNER_HEIGHT_DP),
                    ).apply {
                        marginStart = dp(WanwenSpec.DEPLOY_BANNER_MARGIN_H_DP)
                        marginEnd = dp(WanwenSpec.DEPLOY_BANNER_MARGIN_H_DP)
                        topMargin = dp(WanwenSpec.DEPLOY_BANNER_MARGIN_TOP_DP)
                    },
                )
                // 工具栏不再单独占一行：它住在 stage 顶部的固定槽里（SlotBar 的第四层），
                // 与候选 / 剪贴板互斥——两条常驻会把键盘顶高 52dp，切层时还会来回跳。
                addView(
                    stage,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    ),
                )
            }

        // 气泡是键盘的同级浮层：键帽顶边距键盘顶只有 6dp，气泡要浮到候选栏上去
        val backdrop = WallpaperBackdropView(this).apply { visibility = View.GONE }
        val hairline =
            View(this).apply {
                setBackgroundColor(ImeTheme.line)
                visibility = if (ImeTheme.hasWallpaper) View.GONE else View.VISIBLE
            }
        topHairline = hairline
        val root =
            FrameLayout(this).apply {
                clipChildren = false
                // 停靠态顶部平直边（0dp 圆角）+ 顶部 0.5dp 极细分割线，根治弹窗/深色蒙层下露出黑角；
                // 悬浮键盘为独立窗口，仍保留完整四角圆角。
                background =
                    GradientDrawable().apply {
                        setColor(ImeTheme.keyboardCanvas)
                    }
                addView(
                    backdrop,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                addView(
                    column,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                addView(
                    hairline,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        maxOf(1, dp(0.5f)),
                        Gravity.TOP,
                    ),
                )
                addView(
                    bubble,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            // 底部取 systemBars，左右取 systemBars **并上** displayCutout（挖孔在横屏时
            // 往往只出现在 displayCutout 里，只读 systemBars 会漏）
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val newBottom = maxOf(bars.bottom, cut.bottom)
            val newLeft = maxOf(bars.left, cut.left)
            val newRight = maxOf(bars.right, cut.right)
            val changed = newBottom != insetBottom || newLeft != insetLeft || newRight != insetRight
            insetBottom = newBottom
            insetLeft = newLeft
            insetRight = newRight
            if (changed) {
                // 安全区变了（旋屏 / 折叠 / 分屏）：键距与总高都要按新值重算
                keyboardView?.geometry = geometryForCurrentOrientation()
                Timber.d("insets: bottom=$insetBottom left=$insetLeft right=$insetRight")
            }
            applySizes(view)
            insets
        }
        ViewCompat.requestApplyInsets(root)

        candidateBar = bar
        expandedCandidatePanel = expandedPanel
        slotBar = slot
        // 新的一次输入视图：上一份视图记的槽内容作废，第一帧读数必须重新打
        lastSlotContent = null
        suggestionStrip = suggestion
        keyboardView = keyboard
        // A1：语音浮层直接挂到 root 顶层（column 之上、bubble 之下），自然铺满槽位+键区+底部安全区
        keyboard.voiceHost = root
        bubbleView = bubble
        panelView = panel
        topBar = top
        commandMenu = menu
        keyboardSelect = select
        textEditPanel = editor
        aiPanel = aiAssist
        symbolPanel = symbols
        emojiPanel = emoji
        rootView = root
        wallpaperBackdrop = backdrop
        deployBanner = banner
        this.inlineScroll = inlineScroll
        applyHapticModes()
        applyAppearanceToViews()
        syncEnglishModePill()
        this.inlineHost = inlineHost
        // 内联自动填充的 controller 必须等视图建好才建（它要往 host 里加远程视图）。
        // `onCreateInlineSuggestionsRequest` 可能比这里更早来，那次照样返回合法请求，
        // 只是响应到了还没地方摆 —— 见 InlineAutofillApi30.handle 的空 controller 分支。
        inlineController =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                InlineAutofillApi30.create(this, inlineHost) { show ->
                    Timber.d("inline visibility: %s", show)
                    slot.showInline(show)
                    // 内联凭据条也占一格高度：根窗口必须跟着增减，否则它会压在键区上
                    updateSlot()
                    rootView?.let { applySizes(it) }
                }
            } else {
                null
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val buffered = pendingInlineResponse
            if (buffered is InlineSuggestionsResponse) {
                Timber.d("inline: replay buffered response")
                InlineAutofillApi30.handle(inlineController, buffered)
                pendingInlineResponse = null
            }
        }

        applyDeployState()
        // 键盘有可能是「部署正在进行中」才被唤起的：StateFlow 的首帧在候选栏还不存在时就发过了，
        // 这里按当前值补一次，否则用户看到的还是一句「输入拼音」
        deployProgressShown = RimeDaemon.deploying.value
        bar.setDeploying(deployProgressShown)
        syncCandidatesToUi()
        applyShiftVisual()
        panelKind = PanelKind.NONE
        updateSlot(animate = false)
        updateEnterAction(currentInputEditorInfo)
        Timber.d(
            "onCreateInputView, landscape=${!isPortrait()} h=${settings.keyboardHeightDp}dp " +
                "bottom=${settings.bottomAreaDp}dp enterAction=$enterIsAction",
        )
        return root
    }

    /** 造一层：id + 收起动作（层栈只认这两个） */
    private fun layer(
        id: String,
        close: () -> Unit,
    ): ImeLayer =
        object : ImeLayer {
            override val id: String = id

            override fun close() = close()
        }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    // ---- 尺寸（竖屏按设置，横屏按屏高比例压缩）----

    private fun isPortrait(): Boolean =
        resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE

    /**
     * 屏幕可用高度（px）。
     *
     * 不用 `getRealMetrics` 的 2400/1080 之类写死值，也不信缓存：优先当前窗口度量，
     * 拿不到再退回资源配置里的 displayMetrics（它随旋转变）。
     */
    private fun screenHeightPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
                return wm.currentWindowMetrics.bounds.height()
            }
        }
        @Suppress("DEPRECATION")
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return if (metrics.heightPixels > 0) metrics.heightPixels else resources.displayMetrics.heightPixels
    }

    /** 横屏键区高度：min(4 行键 + 顶距 + 3 行距 + 底部呼吸位, 屏高 × 42%) */
    private fun landscapeKeyAreaPx(): Int {
        val nominal =
            dp(
                4 * WanwenSpec.KEY_HEIGHT_DP +
                    WanwenSpec.KEYBOARD_TOP_PADDING_DP +
                    3 * WanwenSpec.LANDSCAPE_GAP_H_DP +
                    WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP,
            )
        return ImeMetrics.landscapeKeyArea(nominal, screenHeightPx(), WanwenSpec.LANDSCAPE_MAX_KEY_AREA_RATIO)
    }

    /** 横屏的键距与左右边距按主人给的数走，与设置页值无关（横屏要更大的留白） */
    /**
     * 左右安全区换算成 dp（挖孔 / 曲面屏）。
     *
     * 键盘左右留白 = **max(设置值, 安全区)**，不是两者相加——
     * 相加会让有挖孔的机器比普通机器多出一截空白，键区无端变窄。
     */
    private fun safeSideDp(): Float =
        ImeMetrics.sideDp(0f, maxOf(insetLeft, insetRight), resources.displayMetrics.density)

    private fun deployBuildDir(): java.io.File =
        java.io.File(java.io.File(ConfigEngine.baseDir(this), "rime"), "build")

    private fun recoverStaleDeploy() {
        if (DeployRecovery.recoverIfStale(deployBuildDir())) {
            Timber.w("deploy marker stale: cleaned partial build and redeploying")
            scope.launch(engineThread) { rime.runOnReady { deploy() } }
        }
    }

    private fun lettersLayout(forFloating: Boolean = false): KeyLayout {
        val split = !forFloating && !isPortrait() && settings.landscapeSplitKeyboard
        return when {
            inputProfile.sensitive && !inputProfile.numeric ->
                if (split) KeyLayout.passwordLettersSplit else KeyLayout.passwordLetters
            inputProfile.email && asciiMode && !split ->
                if (settings.numberRow) KeyLayout.lettersEmailNumberRow else KeyLayout.lettersEmail
            inputProfile.url && asciiMode && !split ->
                if (settings.numberRow) KeyLayout.lettersUrlNumberRow else KeyLayout.lettersUrl
            settings.numberRow ->
                if (split) KeyLayout.lettersNumberRowSplit else KeyLayout.lettersNumberRow
            else ->
                if (split) KeyLayout.lettersSplit else KeyLayout.letters
        }
    }

    private fun oneHandMode(): OneHandMode =
        when (settings.oneHand) {
            OneHandSetting.LEFT -> OneHandMode.LEFT
            OneHandSetting.RIGHT -> OneHandMode.RIGHT
            else -> OneHandMode.OFF
        }

    private fun geometryForCurrentOrientation(): KbdGeometry {
        val safe = safeSideDp()
        val hand = if (isPortrait()) oneHandMode() else OneHandMode.OFF
        val fraction = if (hand.isActive) com.osfans.trime.wanwen.touch.OneHandGeometry.CONTENT_FRACTION else 1f
        val sideInt = if (hand == OneHandMode.RIGHT) 1 else 0
        return if (isPortrait()) {
            val g = settings.geometry
            g.copy(
                sideDp = ImeMetrics.sideDp(g.sideDp, maxOf(insetLeft, insetRight), resources.displayMetrics.density),
                contentFraction = fraction,
                contentSide = sideInt,
            )
        } else {
            KbdGeometry(
                // 横屏根布局已通过 root padding 消化左右挖孔/通知栏安全区，边距与顶栏 TOP_SIDE_INSET_DP 严格对齐
                sideDp = WanwenSpec.TOP_SIDE_INSET_DP,
                gapHDp = WanwenSpec.LANDSCAPE_GAP_H_DP,
                gapVDp = WanwenSpec.LANDSCAPE_GAP_H_DP,
                radiusDp = settings.keyRadiusDp,
                contentFraction = fraction,
                contentSide = sideInt,
            )
        }
    }

    /**
     * 按当前朝向把总高 / 底部留白写到根布局上；系统 inset 叠在底部留白之上。
     *
     * **三块各占各的高度，谁也不压谁**（主人 2026-10-27 明确要求）：
     * ```
     * 总高 = 键区 + 槽位（空闲 52 / 组合 72）+ 底部留白 + 系统 inset
     * ```
     * - 键区高度只由设置值决定（`keyboardHeightDp` 里已含 52 槽位与 13 底部留白），
     *   组合时拼音行多出来的 20dp、以及设置页加大的底部留白，**一律长总高**，
     *   不再从键区里扣——扣了就会把 4 行键压扁、字挤在一起。
     * - 键区有下限 [WanwenSpec.KEY_HEIGHT_MIN_DP]，再挤就顶住不动。
     * - 横屏：槽位照留，键区压到 [landscapeKeyAreaPx]（= 屏高 42% 封顶）。
     */
    private fun applySizes(
        view: View,
        rowCountOverride: Int? = null,
    ) {
        // 底部安全区：竖屏按设置值；**横屏也必须留**（以前横屏写 0，底排键直接压在手势条上，
        // 主人报的「底部被裁」有一半是这个）。系统 inset 再叠在它之上。
        val bottomArea =
            if (isPortrait()) {
                dp(settings.bottomAreaDp.toFloat())
            } else {
                dp(maxOf(settings.bottomAreaDp.toFloat(), WanwenSpec.BOTTOM_AREA_LANDSCAPE_MIN_DP))
            }
        val keyArea = if (isPortrait()) portraitKeyAreaPx(rowCountOverride) else landscapeKeyAreaPx()
        // 顶部固定槽 58dp 固定计入总高：切字母 / 数字、候选有无都不改窗口高度，
        // 槽位本身也不隐藏——数字层同样是这条槽，只是里面换成工具栏。
        val slot = dp(WanwenSpec.SLOT_BAR_HEIGHT_DP)
        // 面板 / 菜单**不铺满整屏**（主人：「为什么符号和表情会全屏？」）：它们只铺满键盘这块
        // （含顶部槽位），不越过键盘顶端；面板自己的标题栏给返回与「收起」。
        //
        // 悬浮键盘开着时另算：输入法窗口只留 1px。它一个像素都不显示，作用只有一条——
        // 让系统继续把输入连接绑在这个服务上（没有它，浮窗里的键无处上屏）。键面在 overlay 里。
        val height =
            if (floatingActive) {
                FloatingKeyboardSpec.IDLE_WINDOW_HEIGHT_PX
            } else {
                ImeMetrics.windowHeight(keyArea, slot, bottomArea, insetBottom)
            }
        val params = view.layoutParams
        if (params == null) {
            view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
        } else if (params.height != height) {
            params.height = height
            view.layoutParams = params
        }
        // A1：root 永不为底部设 padding（否则 clipToPadding 会把所有子层裁在
        // height-bottom 露出死灰截断条）；bottom 统一分发给键盘 / 语音 / 全部面板，
        // 由各层内部用安全的 padding 或内容区留白消化。
        val layout = ImeBottomInsetPlan.dispatch(floatingActive, bottomArea, insetBottom)
        // 横屏非小窗时把左右挖孔/系统安全区转为键盘底色容器的左右留白，既用键盘底色填满挖孔区又保护键面不遮挡
        val padLeft = if (floatingActive || isPortrait()) 0 else insetLeft
        val padRight = if (floatingActive || isPortrait()) 0 else insetRight
        if (view.paddingLeft != padLeft || view.paddingRight != padRight || view.paddingBottom != layout.rootPaddingBottom) {
            view.setPadding(padLeft, 0, padRight, layout.rootPaddingBottom)
        }
        keyboardView?.setBottomInset(layout.keyboard)
        keyboardView?.setVoiceBottomInset(layout.voice)
        expandedCandidatePanel?.setBottomInset(layout.expandedCandidate)
        // alpha77：浏览类与卡片操作面板（含 AI 助手）只留 insetBottom，编辑/菜单/键盘选择保留 bottomArea
        symbolPanel?.setBottomInset(layout.symbol)
        emojiPanel?.setBottomInset(layout.emoji)
        textEditPanel?.setBottomInset(layout.textEdit)
        aiPanel?.setBottomInset(layout.aiAssist)
        commandMenu?.setBottomInset(layout.commandMenu)
        keyboardSelect?.setBottomInset(layout.keyboardSelect)
        panelView?.setBottomInset(layout.collection)
    }

    /** 适配键盘窗口小白条沉浸透明与横屏挖孔屏延展（由键盘自身底色填满挖孔边） */
    private fun configureImeWindow() {
        val w = window?.window ?: return
        runCatching {
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false)
            @Suppress("DEPRECATION")
            w.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                w.isNavigationBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val lp = w.attributes
                val mode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                if (lp.layoutInDisplayCutoutMode != mode) {
                    lp.layoutInDisplayCutoutMode = mode
                    w.attributes = lp
                }
            }
            syncSystemBarsTheme()
        }
    }

    /** 同步系统导航栏图标明暗（深色/OLED 背景必须使用浅色手势条/三键，避免隐身） */
    private fun syncSystemBarsTheme() {
        val w = window?.window ?: return
        runCatching {
            androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightNavigationBars =
                !ImeTheme.isDark
        }
    }

    /**
     * 竖屏键区高度（与朝向、组合状态无关，只跟设置值有关）。
     *
     * 设置值 `keyboardHeightDp` 的口径是「默认底部留白下的整块高度」= 52 槽位 + 键区 + 13 留白，
     * 所以键区 = 设置值 − 52 − [WanwenSpec.BOTTOM_AREA_DEFAULT_DP]；下限由 4 行 ×
     * [WanwenSpec.KEY_HEIGHT_MIN_DP] + 顶距 + 3 条垂直键距 顶住。
     */
    private fun portraitKeyAreaPx(rowCountOverride: Int? = null): Int {
        // 键高是主 token（微信实测 49dp）：键区 = 4 行 × 键高 + 3 条键距 + 顶距 + 末行下方的呼吸位
        // （呼吸位给键帽投影，见 WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP）。
        val keyHeight = dp(settings.keyboardHeightDp.toFloat())
        val rows =
            rowCountOverride?.takeIf { it in 4..5 }
                ?: keyboardView?.layout?.rowCount?.takeIf { it in 4..5 }
                ?: if ((settings.numberRow && !settings.nineKey) || (inputProfile.sensitive && !inputProfile.numeric)) {
                    5
                } else {
                    4
                }
        val nominal =
            (rows * keyHeight).toInt() +
                dp(WanwenSpec.KEYBOARD_TOP_PADDING_DP) +
                ((rows - 1) * dp(WanwenSpec.KEY_GAP_V_DP)).toInt() +
                dp(WanwenSpec.KEYBOARD_BOTTOM_ROOM_DP)
        return ImeMetrics.portraitKeyArea(nominal, screenHeightPx(), WanwenSpec.PORTRAIT_MAX_KEY_AREA_RATIO)
    }

    /** 内容顶边（相对窗口）：从上往下第一个可见的那一行——候选栏，或它上面的部署提示条 */
    private fun contentTopOffset(): Int {
        val root = rootView ?: return 0
        val column = root.getChildAt(0) as? ViewGroup ?: return 0
        for (index in 0 until column.childCount) {
            val child = column.getChildAt(index)
            if (child.visibility == View.VISIBLE && child.height > 0) return child.top
        }
        return 0
    }

    /**
     * 一行可核对的读数（全部 dp）：根高 / 内容槽 / 键盘 / 面板 / 顶栏。
     *
     * 验收要的是数字，不是「看起来对」——日志里直接出读数，截图只是佐证。
     */
    private fun logGeometry(what: String) {
        val root = rootView ?: return
        val density = resources.displayMetrics.density
        fun dpText(px: Int) = String.format(Locale.US, "%.1f", px / density)
        val column = root.getChildAt(0) as? ViewGroup ?: return
        val content = column.getChildAt(column.childCount - 1)
        val slot = slotBar
        val slotTop = slot?.top ?: 0
        val keysTop = content.top
        val which = slot?.currentContent?.name?.lowercase() ?: "none"
        Timber.d(
            "geom[$what] root=${dpText(root.height)}dp " +
                "slot=${dpText(slot?.height ?: 0)}dp slotTop=${dpText(slotTop)}dp " +
                "keysTop=${dpText(keysTop)}dp keys=${dpText(content.height)}dp " +
                "keyboard=${dpText(keyboardView?.height ?: 0)}dp panel=${dpText(panelView?.height ?: 0)}dp " +
                "symbols=${dpText(symbolPanel?.height ?: 0)}dp emoji=${dpText(emojiPanel?.height ?: 0)}dp " +
                "slotShows=$which banner=${dpText(deployBanner?.takeIf { it.visibility == View.VISIBLE }?.height ?: 0)}dp",
        )
    }

    /** H1：把当前 settings.hapticMode 下发给所有会触发触感的组件（关闭震动时全局真静音） */
    private fun applyHapticModes() {
        val mode = settings.hapticMode
        keyboardView?.hapticMode = mode
        topBar?.hapticMode = mode
        candidateBar?.hapticMode = mode
        expandedCandidatePanel?.hapticMode = mode
        commandMenu?.hapticMode = mode
        keyboardSelect?.hapticMode = mode
        textEditPanel?.hapticMode = mode
        aiPanel?.hapticMode = mode
        symbolPanel?.hapticMode = mode
        emojiPanel?.hapticMode = mode
        panelView?.hapticMode = mode
        deployBanner?.hapticMode = mode
    }

    private fun currentShuangpinHints(): Map<Char, String> {
        if (!settings.shuangpinKeyHints) return emptyMap()
        val scheme = runCatching { ConfigEngine.current(this).pinyinScheme }.getOrDefault(PinyinScheme.FULL)
        return ShuangpinHints.hintsFor(scheme)
    }

    /** 把动态主题与全部外观参数统一下发给主键盘视图与悬浮窗 */
    private fun applyAppearanceToViews(systemNightOverride: Boolean? = null) {
        ImeTheme.apply(this, settings, systemNightOverride)
        syncSystemBarsTheme()
        val hints = currentShuangpinHints()
        val isTraditional =
            runCatching { ConfigEngine.current(applicationContext).isInsertOn(InsertRegistry.TRANSCRIPTION_CC) }
                .getOrDefault(false)
        (rootView?.background as? GradientDrawable)?.setColor(ImeTheme.keyboardCanvas)
        topHairline?.apply {
            setBackgroundColor(ImeTheme.line)
            visibility = if (ImeTheme.hasWallpaper) View.GONE else View.VISIBLE
        }
        wallpaperBackdrop?.refresh(settings)
        slotBar?.refreshTheme()
        topBar?.apply {
            actions = settings.topBarActions
            traditionalActive = isTraditional
            refreshTheme()
        }
        candidateBar?.candidateFontScale = settings.candidateFontScale
        candidateBar?.refreshTheme()
        expandedCandidatePanel?.candidateFontScale = settings.candidateFontScale
        expandedCandidatePanel?.refreshTheme()
        suggestionStrip?.invalidate()
        inlineCloseView?.setTextColor(ImeTheme.inkSecondary)
        symbolPanel?.refreshTheme()
        emojiPanel?.refreshTheme()
        panelView?.refreshTheme()
        commandMenu?.refreshTheme()
        keyboardSelect?.refreshTheme()
        textEditPanel?.refreshTheme()
        aiPanel?.refreshTheme()
        keyboardView?.let { kb ->
            kb.traditionalMode = isTraditional
            kb.keyFontScale = settings.keyFontScale
            kb.keyFontWeight = settings.keyFontWeight
            kb.keyCapStyle = settings.keyCapStyle
            kb.letterCaseFollowShift = settings.letterCaseFollowShift
            kb.showKeyCornerHints = settings.showKeyCornerHints
            kb.shuangpinHints = hints
            kb.refreshTheme()
        }
        floatingWindow?.applySettings(hints, traditionalMode = isTraditional)
    }

    /** 设置页改动即时下发：键盘正开着就当场重排，没开就等下次弹出时用新值 */
    private fun applyPreferences() {
        // H1：先统一下发触感档位，顶栏 / 候选 / 各面板与键盘共用同一档
        applyHapticModes()
        // 动态主题与外观参数（含浮窗）即使主视图未建也立即同步
        applyAppearanceToViews()
        // 「联想」可能刚被改：候选栏要按新状态重画（本地预测随之出现 / 消失）
        syncCandidatesToUi()
        // 动态偏置的开关可能刚被拨动：场景与偏置表按当前输入框重推一遍
        syncTouchBias()
        val keyboard = keyboardView ?: return
        val geometry = geometryForCurrentOrientation()
        keyboard.hapticMode = settings.hapticMode
        keyboard.bubbleEnabled = settings.bubbleEnabled && !inputProfile.sensitive
        keyboard.deformEnabled = settings.deformEnabled
        // 触控增强关掉要马上回到键帽矩形：命中区不等下一次弹出
        keyboard.touchEnhance = settings.touchEnhance
        keyboard.misTouchGuardEnabled = settings.touchGuard
        keyboard.keySoundEnabled = settings.keySoundEnabled
        keyboard.oneHandMode = if (isPortrait()) oneHandMode() else OneHandMode.OFF
        if (!inputProfile.numeric && keyboard.layout.id != "numbers") {
            val desired = if (asciiMode || !settings.nineKey) lettersLayout() else KeyLayout.t9
            if (keyboard.layout !== desired) {
                setLayout(desired)
            }
        }
        keyboard.geometry = geometry
        rootView?.let { applySizes(it) }
        Timber.d(
            "settings applied: h=${settings.keyboardHeightDp} bottom=${settings.bottomAreaDp} " +
                "side=${geometry.sideDp} gap=${geometry.gapHDp} radius=${geometry.radiusDp} " +
                "bubble=${settings.bubbleEnabled} deform=${settings.deformEnabled} haptic=${settings.hapticMode.name}",
        )
    }

    /**
     * 按键气泡：键盘控件报上来的是它自己坐标系里的键矩形，这里换算到浮层坐标系。
     * 两个控件都在同一个根布局里，用窗口坐标差做换算，不猜高度。
     */
    private fun showBubble(
        rect: RectF?,
        label: String,
        accent: Boolean = false,
    ) {
        val overlay = bubbleView ?: return
        val keyboard = keyboardView ?: return
        if (rect == null) {
            overlay.hide()
            return
        }
        val keyboardPos = IntArray(2)
        val overlayPos = IntArray(2)
        keyboard.getLocationInWindow(keyboardPos)
        overlay.getLocationInWindow(overlayPos)
        val dx = (keyboardPos[0] - overlayPos[0]).toFloat()
        val dy = (keyboardPos[1] - overlayPos[1]).toFloat()
        overlay.show(RectF(rect.left + dx, rect.top + dy, rect.right + dx, rect.bottom + dy), label, accent)
    }

    /** 把 InputConnection 适配成纯 Kotlin 的 [CursorSlideEditor]：承载 Android 侧调用，决策全在 [CursorSlideMover] */
    private inner class InputConnectionSlideEditor(
        private val ic: InputConnection,
    ) : CursorSlideEditor {
        override fun extractedText(): CursorTextSnapshot? {
            val et = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull() ?: return null
            val text = et.text ?: return null
            return CursorTextSnapshot(text, et.selectionStart, et.selectionEnd)
        }

        override fun textBeforeCursor(count: Int): CharSequence? =
            runCatching { ic.getTextBeforeCursor(count, 0) }.getOrNull()

        override fun textAfterCursor(count: Int): CharSequence? =
            runCatching { ic.getTextAfterCursor(count, 0) }.getOrNull()

        override fun setSelection(
            start: Int,
            end: Int,
        ) {
            runCatching { ic.setSelection(start, end) }
        }

        override fun sendDpad(direction: Int) {
            val code = if (direction < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
    }

    /**
     * 空格左右滑移光标：优先用 ExtractedText 硬夹紧选区，边界不触发系统焦点搜索；
     * 无 ExtractedText 才在方向确有字符时兜底发 DPAD。返回是否真正移动（供键面 TICK 反馈）。
     */
    private fun moveCursorBySpaceSlide(delta: Int): Boolean {
        if (delta == 0 || !settings.spaceSlideCursor) return false
        val ic = currentInputConnection ?: return false
        if (asciiMode) {
            finishEnglishComposing()
            englishWord.setLength(0)
            spacePeriodGuard.clear()
        }
        val moved = CursorSlideMover.move(InputConnectionSlideEditor(ic), delta)
        if (moved) {
            // 光标已移到句中：顶栏旧词联想立刻作废，避免点它把不相关词打到光标位置
            localPredictions = emptyList()
            updateSlot()
        }
        return moved
    }

    override fun onEvaluateInputViewShown(): Boolean = true

    /**
     * 全屏模式：竖屏、横屏都**不进**。
     *
     * 横屏的问题不是「要不要全屏」而是「键盘太高」——全屏会把输入框顶出屏幕，
     * 所以横屏改成压缩键区高度（见 [applySizes] / [landscapeKeyAreaPx]），
     * 候选栏与工具栏照留。
     */
    override fun onEvaluateFullscreenMode(): Boolean = false

    /**
     * 内容区从候选栏顶边开始算（有部署提示条时从提示条顶边算）——
     * 浮窗 / 分屏下窗口高度由系统给，这里只如实上报内容顶边，不再写死任何屏高。
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val top = contentTopOffset()
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
    }

    // ---- 内联自动填充（Android 11+）----
    //
    // 与 Bitwarden / 1Password 这类密码管理器的关系只有一条标准协议：
    // 系统问要什么样的建议 → 我们把远程视图摆进槽里 → 点击由系统转给自动填充服务。
    // **万文看不到、也不去读密码**；不走任何一家厂商的私有 SDK。

    /**
     * 系统问「这次要什么样的凭据建议」。**与视图无关**：只回尺寸、条数与样式。
     *
     * 这个方法可能比 [onCreateInputView] 更早被调用（那时还没有视图可挂），
     * 所以它不依赖 controller，照样返回一个合法请求。
     */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? =
        InlineAutofillApi30.request(this, uiExtras)

    /**
     * 系统的凭据建议到了：只摆位置，把槽让给它。
     *
     * 返回 true = 我们处理了。内容一律不碰（远程视图，读了也是空的）。
     */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineController == null) {
            // 视图还没建：先存着，等 onCreateInputView 把 host 建好再摆。
            // 不存就会「系统明明给了凭据，候选槽却一直空白」。
            pendingInlineResponse = response
            Timber.d("inline: response buffered, controller not ready")
            return true
        }
        InlineAutofillApi30.handle(inlineController, response)
        return true
    }

    /**
     * 清掉当前框的凭据建议并把槽还回去。
     *
     * 换框 / 收键盘必须清：远程视图还挂着的话，点它会往**新**输入框里填东西；
     * 而系统不保证一定再来一条响应（同一个输入框可能一直没有建议）。
     */
    private fun clearInlineSuggestions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            InlineAutofillApi30.clear(inlineController)
        }
        pendingInlineResponse = null
        slotBar?.showInline(false)
        updateSlot()
        rootView?.let { applySizes(it) }
    }

    /** 旋屏与深浅色变化：直传 `newConfig.uiMode` 夜间态避开部分 ROM 回调延迟 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val newNight =
            (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        applyAppearanceToViews(systemNightOverride = newNight)
        keyboardView?.geometry = geometryForCurrentOrientation()
        // 浮窗是独立窗口：旋屏 / 分屏后按新屏幕重算尺寸并把位置夹回来
        floatingWindow?.onConfigurationChanged()
        syncSlotOverlayState()
        // 横 → 竖：收掉自动开的浮窗；竖 → 横：自动弹（用户关过 setting=false 就不弹）
        applyLandscapeFloatingPolicy()
        if (keyboardView?.layout?.id == KeyLayout.letters.id) {
            val desired = lettersLayout()
            if (keyboardView?.layout !== desired) setLayout(desired)
        }
        rootView?.let { applySizes(it) }
        Timber.d("onConfigurationChanged orientation=${newConfig.orientation} floatingByAuto=${floatingCoordinator.isByAuto}")
    }

    /**
     * 物理返回键：面板开着就先关面板，不退出输入法。
     *
     * 只吃 DOWN 不够——`InputMethodService.onKeyUp` 对 BACK 的默认实现会 `hideWindow()`，
     * 于是「关面板 + 关键盘」一起发生（实测）。DOWN 里记一笔，UP 一起吞掉。
     */
    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent?,
    ): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK) {
            // 用户开始打字：剪贴板 / 撤销条立刻让位，不打断输入
            hideClipboardSuggestion()
        }
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // 逐层退：栈顶是哪一层就关哪一层（候选展开 → 菜单/编辑/键盘选择/面板 → 数字层 → 语音）
            // 语音是「按住说话」的瞬时层：返回 = 取消这一轮，不参与常规退栈
            val voice = keyboardView?.isVoiceActive == true
            val top = layers.top()?.id
            Timber.d("back: top=$top depth=${layers.depth} voice=$voice panel=${panelKind.name}")
            if (voice) {
                keyboardView?.cancelVoice()
                backConsumedForLayer = true
                return true
            }
            if (layers.popAndClose()) {
                backConsumedForLayer = true
                return true
            }
            backConsumedForLayer = false
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(
        keyCode: Int,
        event: KeyEvent?,
    ): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && backConsumedForLayer) {
            backConsumedForLayer = false
            Timber.d("back up consumed (panel already closed)")
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    // ---- 输入生命周期 ----

    override fun onStartInput(
        attribute: EditorInfo,
        restarting: Boolean,
    ) {
        super.onStartInput(attribute, restarting)
        // 新输入框：浮窗从「先点输入框」恢复到可打字
        refreshFloatingConnection()
        finishEnglishComposing()
        englishWord.setLength(0)
        englishWordModeActive = false
        shiftState = ShiftState.OFF
        shiftAutoArmed = false
        spacePeriodGuard.clear()
        // 先按这一份推一版：键盘还没露出来时的统计 / 学习 / 日志已经该按新档位走
        inputProfile = InputProfile.of(attribute.inputType, attribute.imeOptions)
        val inputClass = attribute.inputType and InputType.TYPE_MASK_CLASS
        val isNullType = inputClass == InputType.TYPE_NULL
        // 组合串不写进编辑框（见 inlineComposing 的说明）；这里保持 false，不再按输入类型打开
        inlineComposing = false
        composingShown = false
        candidateBar?.setPreedit(null)
        updateEnterAction(attribute)
        val rimePrefix = NeuralRerankPolicy.toRimePreceding(refreshContextSnapshot(syncToRime = false))
        lastSyncedRimePrefix = rimePrefix
        pendingRimePrefix = null
        scope.launch(engineThread) {
            rime.runOnReady {
                setNullInputType(isNullType)
                syncPrecedingText(rimePrefix)
            }
        }
    }

    /**
     * 键盘重新弹出（同一个输入框里收起再唤出只走这里，不走 onStartInputView）。
     *
     * 主人报的「点了编辑、收起键盘再打开还停在编辑页」就是少了这个钩子——
     * 覆盖层状态必须在每次露出时归零，回到键盘页。
     */
    override fun onWindowShown() {
        super.onWindowShown()
        isKeyboardVisible = true
        val systemNightNow =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        if (systemNightNow != ImeTheme.lastSystemNight) {
            applyAppearanceToViews(systemNightOverride = systemNightNow)
        }
        configureImeWindow()
        // 输入法窗口重新露出 = 这一段输入是活的：浮窗恢复可打字（之前可能停在「先点输入框」）
        inputViewLive = true
        refreshFloatingConnection()
        // 每次露出都回到干净键盘页（层栈一起清空）
        closeAiPanel()
        layers.clear()
        commandMenu?.close()
        closeKeyboardSelect()
        textEditPanel?.close()
        closePanel()
        keyboardView?.visibility = View.VISIBLE
        keyboardView?.geometry = geometryForCurrentOrientation()
        if (!inputProfile.numeric && keyboardView?.layout?.id == "numbers") {
            setLayout(defaultAlphaLayout())
        } else if (keyboardView?.layout?.id == KeyLayout.letters.id) {
            val desired = lettersLayout(forFloating = false)
            if (keyboardView?.layout !== desired) setLayout(desired)
        }
        syncSlotOverlayState()
        syncEnglishModePill()
        applyLandscapeFloatingPolicy()
        syncCandidatesToUi()
        if (asciiMode && !asciiOneShot && englishComposing.isEmpty()) {
            syncEnglishAutoCap()
        }
        // 从通知栏点「复制验证码」或切屏回前台时焦点回归：补查一次剪贴板变化
        if (!inputProfile.sensitive) {
            uiHandler.postDelayed({ clipboardCoordinator.readOnce(repeat = true) }, 220L)
        }
    }

    /**
     * 输入法窗口收起（离开应用 / 点了别处）：浮窗必须立刻退回「先点输入框」。
     *
     * 不这么做的话，人已经在桌面上了，浮窗还连着**后台那个**输入框——
     * 随手点两下就会改掉上一个应用里的草稿，而用户根本没在看着它。
     */
    override fun onWindowHidden() {
        super.onWindowHidden()
        isKeyboardVisible = false
        markCurrentClipboardSeen()
        clearClipboardSuggestion()
        finishEnglishComposing()
        inputViewLive = false
        hideFloatingForSessionEnd()
        refreshFloatingConnection()
        val appCtx = applicationContext
        if (pendingIdleDictDeploy || com.osfans.trime.core.data.DataManager.hasPendingDictDeploy()) {
            if (idleDeployInFlight.compareAndSet(false, true)) {
                pendingIdleDictDeploy = false
                Thread({
                    try {
                        // 成功时 Rime.deploy() 内部会清除磁盘标记；失败则保留标记供下次收起或启动重试
                        runCatching { com.osfans.trime.wanwen.config.DeployRunner.deploy(appCtx) }
                    } finally {
                        idleDeployInFlight.set(false)
                    }
                }, "wanwen-idle-dict-deploy").apply { isDaemon = true }.start()
            }
        }
        // 键盘收起后若距上次检查已满 24h 且在 Wi-Fi 下，静默补跑一次轻量检查（不打断打字）
        com.osfans.trime.wanwen.config.DictUpdateScheduler.triggerForegroundCheckIfDue(applicationContext)
        Timber.d("window hidden: floating hidden and connection dropped")
    }

    override fun onStartInputView(
        info: EditorInfo,
        restarting: Boolean,
    ) {
        super.onStartInputView(info, restarting)
        inputViewLive = true
        refreshFloatingConnection()
        // 新的一次输入会话：上一次录音/识别的晚到结果不许落到这个框里
        inputSession++
        finishEnglishComposing()
        // 键盘真要露出来了，这一份 EditorInfo 最准：键位 / 中英态 / 隐私档位都按它重算
        inputProfile = InputProfile.of(info.inputType, info.imeOptions)
        englishWord.setLength(0)
        englishWordModeActive = false
        spacePeriodGuard.clear()
        englishAutoSpacePending = false
        // 换输入框：上一个框的凭据建议不能留着（远程视图还挂着，点它会填到新框里）
        clearInlineSuggestions()
        // 词对链从头开始，同时刷新当前是否挂载 .gram 语法模型
        predictionChain.clear()
        hasGrammarModelCached = runCatching { !ConfigEngine.current(this).grammar.isNullOrBlank() }.getOrDefault(false)
        commitUndoGuard.clear()
        // 换了输入框就先回到键盘，避免上次留在面板页或覆盖层
        layers.clear()
        closePanel()
        closeAiPanel()
        closeKeyboardSelect()
        closeTextEdit()
        dismissCandidates()
        scope.launch(engineThread) { rime.runOnReady { setCandidatePagingMode(true) } }
        // 中英态由 applyInputProfile(restarting) 统一裁决：
        // 同框 restartInput（删空最后一个字母后宿主重启输入等）保留英文态；
        // 真正换到新输入框时临时英文回中文、持久英文按新框档位重算。
        shiftState = ShiftState.OFF
        shiftAutoArmed = false
        applyShiftVisual()
        // 设置页改完回到输入框：这里重算高度与触感，等于「重开键盘生效」
        keyboardView?.hapticMode = settings.hapticMode
        keyboardView?.geometry = geometryForCurrentOrientation()
        keyboardView?.bubbleEnabled = settings.bubbleEnabled
        keyboardView?.deformEnabled = settings.deformEnabled
        keyboardView?.touchEnhance = settings.touchEnhance
        keyboardView?.misTouchGuardEnabled = settings.touchGuard
        applyAppearanceToViews()
        commandMenu?.close()
        updateEnterAction(info)
        // 键位与中英态归位（数字框给数字键、密码框给英文直出）
        applyInputProfile(restarting)
        syncSlotOverlayState()
        if (asciiMode && !asciiOneShot && englishComposing.isEmpty()) {
            syncEnglishAutoCap()
        }
        // 换输入框 = 场景可能全变了（中文 / 数字 / 密码 / 网址）：偏置按新档位重推
        syncTouchBias()
        rootView?.let { applySizes(it) }
        // 横屏自动弹悬浮键盘（竖屏把自动开的那一个收回去）；无权限时静默回退普通键盘
        applyLandscapeFloatingPolicy()
        seedPredictionFromEditor()
        engineCandidatesStale = false
        syncCandidatesToUi()
        // 放在 syncCandidatesToUi 之后：刚复制的验证码/新文本优先展示，不被空闲联想盖住
        startClipboardWatch()
        // 「按返回关面板 / 关展开层」会连带收一次键盘，组合串在 onFinishInputView 里被保下来了：
        // 这里把它接回去，用户看不到「拼音白打了」
        restoreCompositionIfAlive()
        recoverStaleDeploy()
        pullClipboardFromSync()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (asciiMode && !asciiOneShot && englishComposing.isEmpty() && newSelStart == newSelEnd) {
            syncEnglishAutoCap()
        }
        if (composingText.isEmpty() && echoBuffer.isEmpty() && newSelStart == newSelEnd) {
            val prevPrefix = currentContextPrefix
            val newPrefix = refreshContextSnapshot(syncToRime = true)
            if (newPrefix != prevPrefix) {
                clearNeuralPredState()
                if (!asciiMode && !isT9Active() && localEmailActions.isEmpty()) {
                    maybeScheduleNeuralPredictionRerank(localPredictions)
                }
            }
        }
    }

    /**
     * 回车随 imeOptions 变色：动作型绿底白字（发送 / 前往 / 搜索 / 下一项 / 完成），
     * 普通换行白底深色 ↵。
     *
     * `IME_FLAG_NO_ENTER_ACTION` 一票否决——多行输入框（记事本、聊天框正文）
     * 即使带着 DONE 也只能换行，不能把用户的话发出去。输入连接变化时刷新。
     */
    private fun updateEnterAction(info: EditorInfo?) {
        val options = info?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val noEnterAction = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        val isAction =
            !noEnterAction &&
                action != EditorInfo.IME_ACTION_NONE &&
                action != EditorInfo.IME_ACTION_UNSPECIFIED
        enterIsAction = isAction
        enterActionId = if (isAction) action else EditorInfo.IME_ACTION_NONE
        enterLabel =
            when (action) {
                EditorInfo.IME_ACTION_SEND -> "发送"
                EditorInfo.IME_ACTION_SEARCH -> "搜索"
                EditorInfo.IME_ACTION_GO -> "前往"
                EditorInfo.IME_ACTION_NEXT -> "下一项"
                EditorInfo.IME_ACTION_DONE -> "完成"
                else -> if (isAction) "完成" else ""
            }
        keyboardView?.enterIsAction = isAction
        keyboardView?.enterLabel = enterLabel
        floatingWindow?.setEnterKey(isAction, enterLabel)
        Timber.d("enter action: isAction=$isAction label='$enterLabel' imeOptions=0x${options.toString(16)}")
    }

    /**
     * 输入会话结束（点了输入框外面 / 换应用）：连接没了，浮窗要立刻退回「先点输入框」，
     * 不能再显示成可打字。窗口本身留着——用户下次点输入框就能接着用。
     */
    override fun onFinishInput() {
        super.onFinishInput()
        inputViewLive = false
        hideFloatingForSessionEnd()
        refreshFloatingConnection()
        Timber.d("finishInput: floating hidden and connection dropped")
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        Timber.d("finishInputView")
        inputViewLive = false
        hideFloatingForSessionEnd()
        refreshFloatingConnection()
        // 收键盘 = 这次会话结束：晚到的识别结果不能再往任何输入框里写
        inputSession++
        finishEnglishComposing()
        englishWord.setLength(0)
        englishWordModeActive = false
        shiftState = ShiftState.OFF
        shiftAutoArmed = false
        spacePeriodGuard.clear()
        cancelDeleteSwipe(restoreSelection = false)
        // 收键盘就把凭据建议 / 剪贴板监听清掉：都不该比这一次输入活得更久
        clearInlineSuggestions()
        stopClipboardWatch()
        persistWordPinyinsIfDirty()
        SyncScheduler.maybeEnqueueOnKeyboardHide(this)
        clearClipboardSuggestion()
        // 同理，录音也不该比这一次输入活得更久：浮层随窗口一起没了，这段就没打算发，
        // 直接丢弃（这里不 commitText——收键盘时的识别结果没有地方可上屏）
        cancelVoiceCapture()
        closeAiPanel()
        // 返回键关层之后不做「把键盘要回来」：层栈空了就该收键盘（见 restoreAfterBack 的说明）
        super.onFinishInputView(finishingInput)
        closePanel()
        if (composingShown) {
            currentInputConnection?.finishComposingText()
            composingShown = false
        }
        englishComposing.setLength(0)
        discardPendingKeys()
        scope.launch(engineThread) { rime.runOnReady { clearComposition() } }
        composingText = ""
        echoBuffer.setLength(0)
        resetSpatialHints()
        candidates = emptyList()
        candidateStreamGeneration++
        candidateLoadMoreInFlight = false
        hasPrevPage = false
        hasNextPage = false
        // 收键盘：偏置不跨会话留着（下次弹出按新组合串重算）
        syncTouchBias("")
        // 一次输入结束：词对链到此为止（下次露出键盘不带上一次的「下一词」）
        predictionChain.clear()
        commitUndoGuard.clear()
        localPredictions = emptyList()
        localEmailActions = emptyMap()
        engineCandidatesStale = false
        candidateBar?.setPreedit(null)
        floatingWindow?.setPreedit(null)
        syncCandidatesToUi()
    }

    /** 键盘重新露出来时，若引擎里组合还活着，就把行内组合与左侧预编辑一起接回去 */
    private fun restoreCompositionIfAlive() {
        val preedit = composingText
        if (preedit.isEmpty()) return
        scope.launch {
            val alive = withContext(engineThread) { rime.runOnReady { compositionCached.length } }
            if (alive > 0) {
                applyComposing(preedit)
                Timber.d("composition restored: len=${preedit.length}")
            }
        }
    }

    // ---- 按键 ----

    /** 只有真正把内容打进去的键才算打字键；功能键不计速度。 */
    private fun countsAsTypingKey(action: KeyAction): Boolean =
        action is KeyAction.ToRime ||
            action is KeyAction.Symbol ||
            action == KeyAction.Space ||
            action == KeyAction.Backspace

    private fun dispatchKey(key: Key) {
        // 打字 = 剪贴板提示立刻让位并标为已处理（避免下次重开键盘复活）
        clipboardCoordinator.markCurrentSeenAndHide()
        // T-154 分段计时起点：这个键从「进派发」到「候选栏画出来」的总时长从这里算
        val keyInAt = SystemClock.uptimeMillis()
        // 速度 / 准确率按**打字键**算（不是汉字数）：字母 / 数字 / 符号 / 空格 / 退格。
        // 切层、开面板、表情、语音、回车这些不是「打进去的字」，不计——
        // 否则点几次面板就能把键/分刷得很高，指标会变成假的。
        if (inputProfile.stats && countsAsTypingKey(key.action)) {
            localStats.onKeyPress(backspace = key.action is KeyAction.Backspace)
        }
        if (key.action !is KeyAction.Backspace) {
            commitUndoGuard.clear()
        }
        if (key.action !is KeyAction.Space && key.action != KeyAction.Backspace) {
            spacePeriodGuard.clear()
        }
        when (val action = key.action) {
            is KeyAction.ToRime -> {
                if (asciiMode) {
                    commitAsciiLetter(action.value)
                } else {
                    // alpha79.3：在已有正文中间直接起打拼音时，自动读取光标前文补种上下文
                    if (echoBuffer.isEmpty() && composingText.isEmpty() && predictionChain.last == null) {
                        seedPredictionFromEditor()
                    }
                    // alpha75 + 方案 A + 连续落点权重：26 键中文仅向引擎注入真实物理落点亚军（edgeAlt）及其连续置信度罚分，
                    // 不再用无简拼意识的 PinyinTransitionCorrector 伪造空间边，以免把 wdsj/bhys 等合法简拼改写成 sh/bu。
                    if (correctionOn() && settings.jointCorrection && !isT9Active() && action.value in 'a'.code..'z'.code) {
                        val pos = spatialInputLen
                        spatialInputLen++
                        val cred =
                            if (key.spatialAlt in 0..25) {
                                SpatialCredibility.credibilityForGap(
                                    gap = key.spatialAltGap,
                                    maxGap = key.spatialGapMax,
                                    bonus = key.spatialCredBonus,
                                )
                            } else {
                                null
                            }
                        if (key.tapDownMs > 0L) {
                            val ch = action.value.toChar()
                            val rightHand = ch in "yuiophjklnm"
                            val pair =
                                rolloverDetector.onLetter(
                                    pos = pos,
                                    ch = ch,
                                    downTimeMs = key.tapDownMs,
                                    upTimeMs = key.tapUpMs,
                                    rightHand = rightHand,
                                    prevStillDown = key.rolloverOverlap,
                                )
                            if (pair != null && BuildConfig.DEBUG) {
                                Timber.d(
                                    "rollover-pair pos=%d<->%d %c%c overlap=%dms delta=%dms crossHand=%s",
                                    pair.posA,
                                    pair.posB,
                                    pair.chA,
                                    pair.chB,
                                    pair.overlapMs,
                                    pair.deltaDownMs,
                                    pair.crossHand,
                                )
                            }
                        }
                        if (BuildConfig.DEBUG) {
                            Timber.d(
                                "spatial-hint pos=%d ch=%c alt=%d gap=%.3f maxGap=%.3f bonus=%.2f cred=%s corr=%s joint=%s",
                                pos,
                                action.value.toChar(),
                                key.spatialAlt,
                                key.spatialAltGap,
                                key.spatialGapMax,
                                key.spatialCredBonus,
                                cred?.toString() ?: "null",
                                correctionOn(),
                                settings.jointCorrection,
                            )
                        }
                        if (cred != null) {
                            val alt = key.spatialAlt
                            spatialHints.put(pos, alt)
                            spatialHintOps.add { runCatching { Rime.nativeSetSpatialHint(pos, 'a'.code + alt, cred) } }
                        } else if (spatialHints.remove(pos) != null) {
                            spatialHintOps.add { runCatching { Rime.nativeClearSpatialHint(pos) } }
                        }
                    }
                    // 先回显（0ms 可见），再交给引擎（结果回来会覆盖成权威 preedit）
                    echoLetter(action.value)
                    processRimeKey(action.value, keyInAt)
                }
            }

            is KeyAction.T9Digit -> {
                handleT9Digit(action.digit, keyInAt)
            }

            KeyAction.T9Separator -> handleT9Separator(keyInAt)

            KeyAction.T9Clear -> clearT9Input()

            KeyAction.T9Rail -> Unit

            is KeyAction.Symbol -> {
                if (asciiMode && action.ascii == "'" && englishAssistAllowed()) {
                    appendEnglishComposingChar('\'')
                    return
                }
                finishEnglishComposing()
                handleSymbol(action)
                endOneShotAscii()
            }

            KeyAction.Backspace -> {
                if (keyboardView?.layout?.id == "numbers") {
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                    return
                }
                // 退格不改中英态：AsciiModePolicy.afterBackspace 恒等，空输入连按退格 /
                // 删空当前英文词再退格都必须留在当前英文态，绝不能被踢回中文。
                if (asciiMode && englishComposing.isNotEmpty()) {
                    handleEnglishBackspace()
                    return
                }
                // 落点校准：清掉上一键样本，接下来 2 次上屏不学（手指多半在纠错）
                keyboardView?.onBackspacePressed()
                floatingWindow?.onBackspacePressed()
                if (isT9Active() && t9State.isNotEmpty) {
                    handleT9Backspace()
                    return
                }
                // T3.2 英文双击空格句号：紧接一次退格撤回成单个空格
                if (asciiMode) {
                    val ic = currentInputConnection
                    val before2 = runCatching { ic?.getTextBeforeCursor(2, 0)?.toString() }.getOrNull().orEmpty()
                    if (spacePeriodGuard.canUndo(before2) && ic != null) {
                        spacePeriodGuard.consumeUndo()
                        spacePeriodGuard.clear()
                        ic.deleteSurroundingText(2, 0)
                        spaceGuardBypassClear = true
                        try {
                            ic.commitText(" ", 1)
                        } finally {
                            spaceGuardBypassClear = false
                        }
                        englishWord.setLength(0)
                        syncTouchBias("")
                        keyboardView?.post { syncEnglishAutoCap() }
                        return
                    }
                    spacePeriodGuard.clear()
                }
                val inComposition = !asciiMode && (composingText.isNotEmpty() || echoBuffer.isNotEmpty())
                // 刚误选多字词上屏（2.5s 内、无组合且光标未移走）：一次退格整词撤回并恢复上一词上下文
                if (!asciiMode && !inComposition) {
                    val ic = currentInputConnection
                    val before = runCatching { ic?.getTextBeforeCursor(32, 0)?.toString() }.getOrNull()
                    val undoWord = commitUndoGuard.consumeIfValid(SystemClock.uptimeMillis(), before)
                    if (undoWord != null && ic != null) {
                        ic.deleteSurroundingText(undoWord.length, 0)
                        predictionChain.popLast()
                        syncCandidatesToUi()
                        return
                    }
                } else {
                    commitUndoGuard.clear()
                }
                // 退格要连**联想链**一起退：删掉的是已上屏的字，候选栏就不许再挂着
                // 「上一个词」的联想（T-213：退格后候选残留）。还在组合里的话，
                // 引擎回包是异步的——先记一笔，等组合排空（applyComposing）再清。
                // 退格优先关闭联想（可选开关）：候选栏挂着联想词时先关联想、不删输入框里的字
                if (!asciiMode &&
                    !inComposition &&
                    settings.backspaceDismissPrediction &&
                    (localPredictions.isNotEmpty() || neuralFreePreds.isNotEmpty() || neuralPredPuncts.isNotEmpty()) &&
                    localEmailActions.isEmpty() &&
                    predictionChain.last != null
                ) {
                    predictionChain.clear()
                    clearPredictionsAfterBackspace()
                    return
                }
                if (!asciiMode) echoBackspace()
                if (predictionChain.onBackspace(hasComposition = inComposition)) {
                    clearPredictionsAfterBackspace()
                }
                if (asciiMode) {
                    englishAutoSpacePending = false
                    removeEnglishLetter()
                    sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                    syncTouchBias("")
                    keyboardView?.post { syncEnglishAutoCap() }
                } else {
                    if (!isT9Active() && spatialInputLen > 0) {
                        spatialInputLen--
                        rolloverDetector.onBackspace(spatialInputLen)
                        if (spatialHints.remove(spatialInputLen) != null) {
                            val clearPos = spatialInputLen
                            spatialHintOps.add { runCatching { Rime.nativeClearSpatialHint(clearPos) } }
                        }
                    }
                    processRimeKey(RimeKeyMapping.RimeKey_BackSpace, keyInAt)
                }
                // 临时英文删错字母 / 删空也不回中文（AsciiModePolicy.afterBackspace）；
                // 仅空格 / 标点 / 回车（endOneShotAscii）或再点 ⇧ 才结束临时英文
            }

            KeyAction.Space -> {
                if (keyboardView?.layout?.id == "numbers") {
                    commitText(" ")
                    return
                }
                if (asciiMode) {
                    englishAutoSpacePending = false
                    finishEnglishComposing()
                    val ic = currentInputConnection
                    val before = runCatching { ic?.getTextBeforeCursor(4, 0)?.toString() }.getOrNull().orEmpty()
                    val eligible =
                        !inputProfile.sensitive &&
                            !inputProfile.numeric &&
                            !inputProfile.email &&
                            !inputProfile.url
                    val replace =
                        if (EnglishTypingAssist.isWordAssistActive(englishWordModeActive, settings.doubleSpacePeriod)) {
                            spacePeriodGuard.onSpace(SystemClock.uptimeMillis(), before, eligible)
                        } else {
                            spacePeriodGuard.clear()
                            false
                        }
                    spaceGuardBypassClear = true
                    try {
                        if (replace && ic != null) {
                            ic.deleteSurroundingText(1, 0)
                            commitText(". ")
                        } else {
                            commitText(" ")
                        }
                    } finally {
                        spaceGuardBypassClear = false
                    }
                } else {
                    val topRow = displayRows.firstOrNull()
                    // 仅在队列已排空（displayRows 确对应当前最新组合）时才按重排后的 engineIndex 选词，防止快打错位
                    if (pendingKeyCount.get() == 0 &&
                        (composingText.isNotEmpty() || echoBuffer.isNotEmpty()) &&
                        topRow != null &&
                        (topRow.engineIndex > 0 || topRow.engineIndex == NEURAL_ALT_INDEX)
                    ) {
                        selectCandidateOnPage(0)
                    } else {
                        processRimeKey(RimeKeyMapping.RimeKey_space, keyInAt)
                    }
                }
                endOneShotAscii()
                syncEnglishAutoCap()
            }

            // 语音入口：空格长按（KeyboardView 先拦截）、工具栏/菜单麦克风；空格短按只出空格
            KeyAction.Voice -> onVoice()

            KeyAction.Enter -> {
                finishEnglishComposing()
                englishWord.setLength(0)
                englishWordModeActive = false
                spacePeriodGuard.clear()
                englishAutoSpacePending = false
                sendReturn()
                endOneShotAscii()
                keyboardView?.post { syncEnglishAutoCap() }
            }

            KeyAction.SwitchLayer -> switchLayer()

            // 123 / ←：切数字键盘 ↔ 回字母层（同一高度，总高不跳）
            KeyAction.OpenNumbers -> {
                val target =
                    when {
                        inputProfile.numeric && inputProfile.sensitive && settings.passwordShuffleDigits ->
                            KeyLayout.shuffledNumbers(allowBackToLetters = false)
                        inputProfile.numeric && inputProfile.phone -> KeyLayout.phoneNumbers
                        inputProfile.numeric && inputProfile.datetime -> KeyLayout.datetimeNumbers
                        inputProfile.numeric -> KeyLayout.numbersLayout(allowBackToLetters = false)
                        else -> KeyLayout.numbers
                    }
                setLayout(target)
            }

            KeyAction.OpenLetters -> {
                if (inputProfile.numeric) return
                val target =
                    when {
                        inputProfile.sensitive && !inputProfile.numeric -> lettersLayout()
                        asciiMode || !settings.nineKey -> lettersLayout()
                        else -> KeyLayout.t9
                    }
                setLayout(target)
            }

            // 底排「😊」：直接开表情面板
            KeyAction.OpenEmoji -> togglePanel(PanelKind.EMOJI)

            KeyAction.OpenPanel -> togglePanel(PanelKind.SYMBOL)

            KeyAction.ToggleAscii -> toggleAscii()

            KeyAction.Shift -> handleShift()
        }
    }

    private fun isT9Active(): Boolean =
        keyboardView?.layout === KeyLayout.t9 || floatingWindow?.layout === KeyLayout.t9

    private fun hasT9ConfirmedPrefix(): Boolean = isT9Active() && composingText.any { it.code > 0x7F }

    private fun activeT9Locks(): List<String> =
        if (hasT9ConfirmedPrefix()) listOfNotNull(t9TailLock) else t9State.lockedSyllables

    private fun resetT9State() {
        if (t9RefeedSuppressReset) return
        t9TailLock = null
        t9State.reset()
        refreshT9Rail()
    }

    /** 在 `engineThread` 串行执行所有待处理的空间亚军 Native 更新 */
    private fun drainSpatialHintOps() {
        while (true) {
            val op = spatialHintOps.poll() ?: break
            op()
        }
    }

    /** 清空 26 键落点亚军表与 Rollover 队列（清串 / 上屏 / 引擎组合排空时调用） */
    private fun resetSpatialHints() {
        spatialInputLen = 0
        spatialHints.clear()
        rolloverDetector.reset()
        spatialHintOps.clear()
        spatialHintOps.add { runCatching { Rime.nativeClearSpatialHints() } }
        scope.launch(engineThread) { drainSpatialHintOps() }
    }

    /** 把当前数字段的可选音节（全部锁定后保持显示末段候选供改选；部分确认时取尾部数字；空闲时显示标点）送到左列合并槽 */
    private fun refreshT9Rail(topCandidateComment: String? = null) {
        if (hasT9ConfirmedPrefix()) {
            val idx = composingText.indexOfFirst { it in '2'..'9' }
            val tailDigits =
                if (idx >= 0) {
                    composingText.substring(idx).filter { it in '2'..'9' || it == '\'' }.trimEnd('\'')
                } else {
                    ""
                }
            val items = if (tailDigits.isEmpty()) t9RailPunctuation else T9Pinyin.syllablesFor(tailDigits).ifEmpty { listOf("…") }
            val alignedByTop =
                if (tailDigits.isNotEmpty() && t9TailLock == null) {
                    T9RailLock.commentSyllables(topCandidateComment).firstOrNull()?.takeIf { it in items }
                } else {
                    null
                }
            val orderedItems =
                if (alignedByTop != null && items.firstOrNull() != alignedByTop) {
                    listOf(alignedByTop) + items.filter { it != alignedByTop }
                } else {
                    items
                }
            val selected =
                t9TailLock?.takeIf { it in items }
                    ?: alignedByTop
                    ?: if (tailDigits.isNotEmpty()) T9Pinyin.decode(tailDigits)?.let { d -> items.firstOrNull { d.startsWith(it) } } else null
            keyboardView?.setT9Rail(orderedItems, selected)
            floatingWindow?.setT9Rail(orderedItems, selected)
            return
        }
        val (items, selected) = t9State.railItems(t9RailPunctuation, topCandidateComment)
        keyboardView?.setT9Rail(items, selected)
        floatingWindow?.setT9Rail(items, selected)
    }

    /**
     * T9 原生多路径解码：数字 2–9 直接送进 RIME 的 `wanwen_t9` 派生方案，
     * 由 `speller/algebra`（xlit 字母→数字）在引擎侧展开所有可能音节，
     * 再由万象词级模型打分；不再用 [T9Pinyin.decode] 硬锁成一条拼音路径。
     */
    private fun handleT9Digit(
        digit: Int,
        keyInAt: Long = SystemClock.uptimeMillis(),
    ) {
        if (asciiMode || digit !in 2..9) return
        val keyCode = T9InputKey.rimeKeyCodeOf(digit)
        t9TailLock = null
        t9State.appendDigit(digit)
        echoLetter(keyCode)
        processRimeKey(keyCode, keyInAt)
        refreshT9Rail()
    }

    private fun handleT9Separator(keyInAt: Long = SystemClock.uptimeMillis()) {
        if (!t9State.appendSeparator()) return
        t9TailLock = null
        echoLetter('\''.code)
        processRimeKey('\''.code, keyInAt)
        refreshT9Rail()
    }

    /**
     * 左列合并槽回调：有数字串时点选某个音节 = 原生追加/替换锁定音节
     * （多音节前缀顺序保留，如 `64426` → `mi` → `gao` 得到 `64'426'` + `["mi", "gao"]`）；
     * 部分确认态（如 `米426`）仅锁定尾部过滤不清空已确认前缀；空闲时上屏标点。
     */
    private fun onT9RailPick(item: String) {
        if (t9State.isNotEmpty || hasT9ConfirmedPrefix()) {
            lockT9Syllable(item)
            return
        }
        if (item in t9RailPunctuation) {
            val ascii =
                when (item) {
                    "，" -> ","
                    "。" -> "."
                    "？" -> "?"
                    "！" -> "!"
                    "、" -> "\\"
                    "：" -> ":"
                    "；" -> ";"
                    "…" -> "."
                    else -> item
                }
            dispatchKey(
                Key(
                    label = item,
                    kind = KeyKind.LETTER,
                    action = KeyAction.Symbol(item, ascii, ascii[0].code),
                ),
            )
        }
    }

    /** 九键左侧音节栏锁定：部分确认态仅设尾部过滤锁不抹掉已确认字；全未确认态重建组合串喂给原生 wanwen_t9 */
    private fun lockT9Syllable(syllable: String) {
        if (syllable !in t9RailPunctuation && syllable != "…") {
            if (hasT9ConfirmedPrefix()) {
                t9TailLock = syllable
                refreshT9Rail()
                syncCandidatesToUi()
                Timber.d("t9 tail lock: syllable=$syllable composing=$composingText")
                return
            }
            val locked = t9State.lockSyllable(syllable)
            if (locked != null) {
                refeedT9Composition(locked)
                Timber.d("t9 lock: locked=${t9State.lockedSyllables} input=${locked.digits}")
                return
            }
        }
        handleT9Separator()
    }

    /** 从引擎真实 raw input 同步九键数字串，防止部分选词或 ReopenPreviousSelection 后本地状态失步 */
    private fun syncT9DigitsFromEngine() {
        if (!isT9Active() || asciiMode || t9RefeedSuppressReset) return
        if (pendingKeyCount.get() > 0) return
        scope.launch(engineThread) {
            if (pendingKeyCount.get() > 0 || t9RefeedSuppressReset) return@launch
            val raw = runCatching { rime.runOnReady { getRawInput() } }.getOrDefault("")
            uiHandler.post {
                if (!isT9Active() || asciiMode || t9RefeedSuppressReset || pendingKeyCount.get() > 0) return@post
                if (t9State.syncFromRawInput(raw)) {
                    refreshT9Rail()
                    syncTouchBias(t9State.digits)
                }
            }
        }
    }

    /** 把九键当前组合串替换成锁定/解锁后的新串：支持 `a-z` / `2-9` / `'`，单一引擎块内先 clearComposition 再按序喂入 */
    private fun refeedT9Composition(
        locked: T9LockedInput,
    ) {
        discardPendingKeys()
        t9RefeedSuppressReset = true
        echoBuffer.setLength(0)
        echoBuffer.append(locked.digits)
        refreshT9Rail()
        val display = formatDisplayPreedit(locked.digits)
        candidateBar?.setPreedit(display)
        floatingWindow?.setPreedit(display)
        updateSlot()
        val feedDigits = locked.digits
        scope.launch(engineThread) {
            try {
                rime.runOnReady {
                    clearComposition()
                    for (ch in feedDigits) {
                        val keyCode =
                            when {
                                ch == '\'' -> '\''.code
                                ch in 'a'..'z' -> ch.code
                                ch in '2'..'9' -> T9InputKey.rimeKeyCodeOf(ch - '0')
                                else -> continue
                            }
                        processKey(keyCode, 0u)
                    }
                }
            } finally {
                t9RefeedSuppressReset = false
                uiHandler.post { syncT9DigitsFromEngine() }
            }
        }
    }

    private fun clearT9Input() {
        val hadInput = t9State.isNotEmpty || composingText.isNotEmpty() || echoBuffer.isNotEmpty()
        if (!hadInput) return
        discardPendingKeys()
        t9TailLock = null
        t9State.reset()
        composingText = ""
        echoBuffer.setLength(0)
        candidates = emptyList()
        candidateStreamGeneration++
        candidateLoadMoreInFlight = false
        highlighted = 0
        hasPrevPage = false
        hasNextPage = false
        scope.launch(engineThread) { rime.runOnReady { clearComposition() } }
        refreshT9Rail()
        syncTouchBias("")
        syncCandidatesToUi()
        updateSlot()
    }

    private fun handleT9Backspace() {
        if (t9State.isEmpty && composingText.isEmpty()) return
        t9TailLock = null
        // 已有已确认汉字片段时退格可能触发 RIME ReopenPreviousSelection，
        // 不盲目删本地状态，交由引擎响应后通过 getRawInput() 精确对齐。
        val hasConfirmedPrefix = composingText.any { it.code > 0x7F }
        if (!hasConfirmedPrefix) {
            when (t9State.backspace()) {
                T9SessionState.BackspaceResult.REFEED_UNLOCKED -> {
                    val unlocked = T9LockedInput(t9State.digits, t9State.lockedEntries.lastOrNull()?.prefixEnd ?: 0)
                    predictionChain.onBackspace(hasComposition = true)
                    refeedT9Composition(unlocked)
                    return
                }
                T9SessionState.BackspaceResult.SINGLE_CHAR -> echoBackspace()
                T9SessionState.BackspaceResult.NONE -> Unit
            }
        }
        predictionChain.onBackspace(hasComposition = true)
        processRimeKey(RimeKeyMapping.RimeKey_BackSpace)
        refreshT9Rail()
    }

    /** 英文态字母：上档 ONCE / LOCKED 时出大写，ONCE 用完即复位 */
    private fun commitAsciiLetter(value: Int) {
        val letter = value.toChar()
        val text = if (shiftState == ShiftState.OFF) letter else letter.uppercaseChar()
        if (englishAssistAllowed()) {
            appendEnglishComposingChar(text)
        } else {
            commitText(text.toString())
        }
        if (shiftState == ShiftState.ONCE) {
            shiftState = ShiftState.OFF
            shiftAutoArmed = false
            applyShiftVisual()
        }
    }

    /** 纯英文组合中：给缓冲词加一个字母/撇号并立刻 setComposingText（所见即所得） */
    private fun appendEnglishComposingChar(c: Char) {
        englishComposing.append(c)
        EnglishSuggester.ensureLoaded(applicationContext)
        val ic = currentInputConnection
        if (ic != null) {
            runCatching { ic.setComposingText(englishComposing.toString(), 1) }
            composingShown = true
        }
        localPredictions = emptyList()
        candidateBar?.lastTypingTapAtMs = SystemClock.uptimeMillis()
        candidateBar?.setPreedit(null)
        floatingWindow?.setPreedit(null)
        syncTouchBias("")
        syncCandidatesToUi()
        updateSlot()
    }

    /** 英文退格：删缓冲最后一个字符并同步 composing / 候选；删空则 finish 清候选 */
    private fun handleEnglishBackspace() {
        if (englishComposing.isEmpty()) return
        englishComposing.deleteCharAt(englishComposing.length - 1)
        val ic = currentInputConnection
        if (englishComposing.isEmpty()) {
            runCatching { ic?.finishComposingText() }
            composingShown = false
            englishWord.setLength(0)
            spacePeriodGuard.clear()
            localPredictions = emptyList()
            candidateBar?.setPreedit(null)
            floatingWindow?.setPreedit(null)
            syncEnglishAutoCap()
        } else {
            runCatching { ic?.setComposingText(englishComposing.toString(), 1) }
            composingShown = true
        }
        syncTouchBias("")
        syncCandidatesToUi()
        updateSlot()
    }

    /**
     * 安全结束英文 composing：保留用户原样敲入的词，再清空缓冲与候选。
     * 直接按空格 / 标点 / 回车、切中英、切输入框、收起键盘、光标移动都走这里。
     */
    private fun finishEnglishComposing() {
        if (englishComposing.isEmpty()) return
        val committed = englishComposing.toString()
        if (inputProfile.stats) localStats.onWordCommitted(committed)
        if (inputProfile.learn && !inputProfile.sensitive) {
            EnglishSuggester.recordCommitted(committed)
            lastEnglishWord?.let { prev -> EnglishSuggester.recordPair(prev, committed) }
        }
        lastEnglishWord = committed
        val ic = currentInputConnection
        runCatching { ic?.finishComposingText() }
        englishComposing.setLength(0)
        composingShown = false
        if (asciiMode) {
            localPredictions = emptyList()
            candidates = emptyList()
            candidateBar?.setPreedit(null)
            floatingWindow?.setPreedit(null)
            syncCandidatesToUi()
            updateSlot()
            syncTouchBias("")
        }
    }

    private fun englishAssistAllowed(): Boolean =
        EnglishTypingAssist.assistAllowed(
            inputProfile.allowEnglishComposing,
            settings.englishSuggest,
            rawMode = false,
        )

    private fun syncEnglishModePill() {
        val visible =
            EnglishTypingAssist.shouldShowModePill(
                asciiMode,
                inputProfile.allowEnglishComposing,
                EnglishTypingAssist.anyAssistEnabled(
                    settings.englishSuggest,
                    settings.englishAutoCap,
                    settings.doubleSpacePeriod,
                ),
            )
        topBar?.englishModePillVisible = visible
        topBar?.englishRawMode = false
        candidateBar?.englishModePillVisible = visible
        candidateBar?.englishRawMode = false
        floatingWindow?.englishModePillVisible = visible
        floatingWindow?.englishRawMode = false
    }

    private fun toggleEnglishRawMode() {
        val nextRaw = !settings.englishRawMode
        settings.englishRawMode = nextRaw
        if (nextRaw && englishComposing.isNotEmpty()) {
            // 保留已敲入的原始字符（不替换、不补空格、不学习被中止的半截词）
            runCatching { currentInputConnection?.finishComposingText() }
            englishComposing.setLength(0)
            composingShown = false
            localPredictions = emptyList()
            candidates = emptyList()
            candidateStreamGeneration++
            candidateLoadMoreInFlight = false
            highlighted = 0
            hasPrevPage = false
            hasNextPage = false
            engineCandidatesStale = false
            candidateBar?.setPreedit(null)
            floatingWindow?.setPreedit(null)
        }
        englishAutoSpacePending = false
        spacePeriodGuard.clear()
        syncEnglishModePill()
        syncEnglishAutoCap()
        syncTouchBias("")
        syncCandidatesToUi()
        updateSlot()
    }

    private fun englishComposingActive(): Boolean =
        englishComposing.isNotEmpty() && asciiMode && englishAssistAllowed()

    /** 点击英文候选：整词替换当前 composing 并补空格 */
    private fun commitEnglishSuggestion(word: String) {
        if (inputProfile.learn && !inputProfile.sensitive) {
            EnglishSuggester.recordCommitted(word)
            lastEnglishWord?.let { prev -> EnglishSuggester.recordPair(prev, word) }
        }
        lastEnglishWord = word
        englishWordModeActive = true
        englishComposing.setLength(0)
        localPredictions = emptyList()
        candidates = emptyList()
        candidateStreamGeneration++
        candidateLoadMoreInFlight = false
        highlighted = 0
        hasPrevPage = false
        hasNextPage = false
        engineCandidatesStale = false
        composingShown = false
        if (inputProfile.logText) Timber.d("english suggestion commit: '$word'")
        val appendSpace = settings.englishAutoSpace
        spaceGuardBypassClear = true
        try {
            commitText(if (appendSpace) "$word " else word)
        } finally {
            spaceGuardBypassClear = false
        }
        if (appendSpace && EnglishTypingAssist.isWordAssistActive(englishWordModeActive, settings.doubleSpacePeriod)) {
            spacePeriodGuard.armAfterAutoSpace(SystemClock.uptimeMillis())
        } else {
            spacePeriodGuard.clear()
        }
        englishAutoSpacePending = appendSpace
        syncCandidatesToUi()
        syncEnglishAutoCap()
    }

    /**
     * 上档。
     *
     * - 中文态：进临时英文（不清空中文态，按词结束自动回来）
     * - 英文态：走 [ShiftCycle] 的三态循环——锁定→解除、单次→（慢点）解除 /（快点）锁定、
     *   未上档→（快点）锁定 /（慢点）单次。旧实现在 ONCE 上再点仍落 ONCE，等于关不掉
     *   （主人原话：「英文的大小写切换经常卡住」）
     */
    private fun handleShift() {
        val now = SystemClock.uptimeMillis()
        if (!asciiMode) {
            // setAsciiMode 会把 lastShiftTapMs 清零：这一下是「进临时英文」，不算英文态双击的第一下
            val oneShot = AsciiModePolicy.enterOneShot()
            setAsciiMode(oneShot.ascii, oneShot = oneShot.oneShot)
            return
        }
        val gap = if (lastShiftTapMs == 0L) Long.MAX_VALUE else now - lastShiftTapMs
        shiftState = ShiftCycle.next(shiftState, gap, WanwenSpec.SHIFT_DOUBLE_TAP_MS)
        shiftAutoArmed = false
        lastShiftTapMs = now
        applyShiftVisual()
    }

    /**
     * 上档视觉下发到**两个键盘**：普通键盘与悬浮键盘读的是同一个 [shiftState]。
     *
     * 只画一边会出现「浮窗里没标记、其实已经是大写」这种看不出来的状态。
     */
    private fun applyShiftVisual() {
        val armed = shiftState != ShiftState.OFF
        val locked = shiftState == ShiftState.LOCKED
        keyboardView?.setShiftVisual(armed = armed, locked = locked)
        floatingWindow?.setShiftVisual(armed = armed, locked = locked)
    }

    /** 临时英文的结束点：只有空格 / 标点 / 回车（退格不结束，空输入退格更不能回中文） */
    private fun endOneShotAscii() {
        if (!asciiOneShot) return
        val next = AsciiModePolicy.endOneShot(AsciiModePolicy.State(ascii = asciiMode, oneShot = asciiOneShot))
        setAsciiMode(next.ascii, oneShot = next.oneShot)
    }

    /**
     * 标点 / 数字：英文态直接上半角；中文态没有组合时直接上屏键面字，
     * 正在组合时交给引擎的 punctuator（顺序与上屏时机由引擎保证）。
     */
    private fun handleSymbol(symbol: KeyAction.Symbol) {
        if (asciiMode) {
            finishEnglishComposing()
            val ic = currentInputConnection
            val before = runCatching { ic?.getTextBeforeCursor(2, 0)?.toString() }.getOrNull().orEmpty()
            if (ic != null && EnglishTypingAssist.shouldTrimAutoSpaceBefore(symbol.ascii, before, englishAutoSpacePending)) {
                ic.deleteSurroundingText(1, 0)
            }
            englishAutoSpacePending = false
            commitSymbol(symbol.ascii)
            endOneShotAscii()
            if (asciiMode) syncEnglishAutoCap()
            return
        }
        // F-02：组合中或队列有待处理字母时统一入 KeyBatchQueue（KeyBatchKind.SINGLE），
        // 严禁另开协程绕过 pendingKeyCount 与字母键乱序；空组合且无待处理键时直出键面字。
        if (composingText.isNotEmpty() || echoBuffer.isNotEmpty() || pendingKeyCount.get() > 0) {
            symbolFallbackText[symbol.rimeValue] = symbol.text
            processRimeKey(symbol.rimeValue)
        } else {
            commitSymbol(symbol.text)
        }
    }

    /**
     * 所有引擎按键的统一入口：只入队，不启动协程。
     * 消费端（单协程）按 [KeyBatchQueue] 把连续同类型键合并为一批，
     * 中间键只推进引擎上下文，最后一批只触发一次 Compose。
     */
    /** 原子扣减并写回夹紧后的非负待处理按键计数，防止变负穿透 EchoStaleGuard */
    private fun decrementPendingClamped(delta: Int): Int =
        if (delta <= 0) pendingKeyCount.get().coerceAtLeast(0)
        else pendingKeyCount.updateAndGet { (it - delta).coerceAtLeast(0) }

    /** 会话收口 / 清空组合 / 切方案：废弃尚未消费的按键，杜绝 pending 永久 >0 误拦候选。 */
    private fun discardPendingKeys() {
        keyBatchSignal.trySend(Unit)
        // 原子获取并清空队列，避免 size()+clear() TOCTOU 重复扣减；在飞批次会自行扣减 batch.size
        val dropped = keyBatchQueue.clearAndCount()
        if (dropped > 0) {
            decrementPendingClamped(dropped)
        }
        // 队列被作废时补复位取消位，避免没有下一批 poll 复位导致后续构建永远中止
        symbolFallbackText.clear()
        Rime.nativeResetCancelCompose()
        cancelNeuralRerank()
        keyEmitCoalescer.reset()
    }

    private fun processRimeKey(value: Int, keyInAt: Long = SystemClock.uptimeMillis()) {
        // 部署空闲门：只记时间，不做任何事。任何要 deploy 的路径都先 DeployGate.awaitIdle()，
        // 保证「打字过程中不部署」——deploy 与按键共用同一把锁，部署期间每个键都在排队。
        DeployGate.noteKey()
        if (composingText.isEmpty() && echoBuffer.isEmpty()) {
            refreshContextSnapshot(syncToRime = true)
        }
        cancelNeuralRerank()
        pendingKeyCount.incrementAndGet()
        keyBatchQueue.enqueue(value, keyInAt)
        keyBatchSignal.trySend(Unit)
    }

    /** P4.1：消费一个可合并批次（连续字母 / 九键数字 / 连续退格），末批一次构图。 */
    private suspend fun handleKeyBatch(batch: KeyBatch) {
        val started = SystemClock.uptimeMillis()
        var handled = 0
        var failure: Throwable? = null
        try {
            drainSpatialHintOps()
            val pendingCtx = pendingRimePrefix
            if (pendingCtx != null) {
                pendingRimePrefix = null
                rime.runOnReady { syncPrecedingText(pendingCtx) }
            }
            rime.runOnReady {
                handled = processKeyBatch(batch.values, modifiers = 0u, isVirtual = true)
            }
            if (handled < batch.size) {
                if (batch.kind == KeyBatchKind.BACKSPACE) {
                    // F-14：组合删空后先收口一次引擎响应，再用 deleteOneGrapheme 逐个直删编辑框，
                    // 避免主线程补发 KEYCODE_DEL 连拍被宿主吞键。
                    runCatching { rime.runOnReady { flushResponseNow() } }
                    val remain = batch.size - handled
                    withContext(Dispatchers.Main.immediate) {
                        repeat(remain) { deleteOneGrapheme() }
                    }
                } else {
                    withContext(Dispatchers.Main.immediate) {
                        for (i in handled until batch.size) {
                            val v = batch.values[i]
                            val fallback = if (batch.kind == KeyBatchKind.SINGLE) symbolFallbackText.remove(v) else null
                            if (fallback != null) {
                                commitSymbol(fallback)
                            } else {
                                forwardUnhandledRimeKey(v)
                            }
                        }
                    }
                }
            } else if (batch.kind == KeyBatchKind.SINGLE && batch.size == 1) {
                symbolFallbackText.remove(batch.values[0])
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            failure = e
            Timber.w(e, "rime key batch failed (kind=${batch.kind}, n=${batch.size})")
        } finally {
            val remaining = decrementPendingClamped(batch.size)
            val now = SystemClock.uptimeMillis()
            // P4.2：队列还有键时默认压制中间帧；退格连删完全压制；最后一键（remaining==0）
            // 必刷新。stale guard 双重守门：队列非空时不允许滞后响应覆盖本地回显。
            val suppress =
                keyEmitCoalescer.shouldSuppress(
                    pendingCount = remaining + 1,
                    nowMs = now,
                    isBackspace = batch.kind == KeyBatchKind.BACKSPACE,
                )
            val allowUi = EchoStaleGuard.shouldApplyEnginePreedit(remaining)
            if (!suppress && allowUi) {
                keyEmitCoalescer.markEmitted(now)
                runCatching { rime.runOnReady { flushResponseNow() } }
                    .onFailure { Timber.e(it, "flushResponseNow failed (pending=%d batch=%d)", remaining, batch.size) }
            }
            val cost = now - started
            if (failure == null) {
                keyCostSum += cost
                keyCostCount++
                keyCostMax = maxOf(keyCostMax, cost)
                if (cost >= 25) Timber.w("rime batch %d keys %d ms", batch.size, cost)
                if (keyCostCount % 20 == 0) {
                    Timber.i(
                        "rime batch avg %.1f ms, max %d ms, n=%d",
                        keyCostSum.toDouble() / keyCostCount,
                        keyCostMax,
                        keyCostCount,
                    )
                }
            }
        }
    }

    /** 按键队列排空等待：直接走引擎的符号 / 回车 / 选词必须排在已入队按键之后 */
    private suspend fun awaitKeyQueueDrained() {
        // 消费协程会按批把真实剩余数扣掉；给 5s 上限防止异常计数把整条输入链卡死
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (pendingKeyCount.get() > 0 && SystemClock.uptimeMillis() < deadline) delay(2L)
        val leaked = pendingKeyCount.get()
        if (leaked > 0) {
            Timber.w("key queue drain timeout: pending=%d, resetting", leaked)
            pendingKeyCount.set(0)
            keyBatchQueue.clear()
            keyEmitCoalescer.reset()
        }
    }

    /** 批次里未处理的 Rime 键转发给编辑框（退格删空后继续删正文 / 空格 / 字母兜底）。 */
    private fun forwardUnhandledRimeKey(value: Int) {
        val keyCode = RimeKeyMapping.valToKeyCode(value)
        when {
            value == RimeKeyMapping.RimeKey_Return -> sendEnterToEditor()
            keyCode != KeyEvent.KEYCODE_UNKNOWN -> sendDownUpKeyEvents(keyCode)
            value > 0 -> commitText(value.toChar().toString())
            else -> Timber.w("Unhandled batch key: $value")
        }
    }

    /** 还在引擎队列里的按键数 */
    private val pendingKeyCount = AtomicInteger(0)

    /** 组合态经 KeyBatchQueue 入队的标点原文回退（若引擎未消化则返回 handled=0，按原中文标点直出） */
    private val symbolFallbackText = java.util.concurrent.ConcurrentHashMap<Int, String>()

    private var keyCostSum = 0L
    private var keyCostCount = 0
    private var keyCostMax = 0L

    /**
     * 直接上屏。
     *
     * 组合中**不能**先 `finishComposingText()`——那会把组合串（`ni hao`）留成正文，
     * 再 `commitText` 就变成「ni hao你好」。`commitText` 本身会替换组合区。
     */
    /**
     * 清空编辑框：前后各删到没有为止。
     *
     * `deleteSurroundingText` 一次删太多会被部分 App 拒绝，所以按 1000 字一段循环，
     * 最多 100 段（10 万字），并在一次 batch edit 里完成——避免每删一段触发一次重排。
     */
    private fun clearEditor() {
        currentInputConnection?.finishComposingText()
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        try {
            for (i in 0 until 100) {
                val before = ic.getTextBeforeCursor(1000, 0)?.length ?: 0
                val after = ic.getTextAfterCursor(1000, 0)?.length ?: 0
                if (before == 0 && after == 0) break
                ic.deleteSurroundingText(before, after)
            }
        } finally {
            ic.endBatchEdit()
        }
    }

    /**
     * 打开轻量 AI 重写 / 翻译浮层：抓取选中文本，无选区时兜底光标前最近 500 字。
     * 密码 / 邮箱 / 网址框强制熔断；请求失败只显示脱敏中文，不打印正文与密钥。
     */
    private fun openAiPanel() {
        if (!inputProfile.allowOnlineAi) {
            toast(if (inputProfile.sensitive) "敏感输入框不可使用在线 AI" else "邮箱或网址输入框不可使用在线 AI")
            return
        }
        val ic = currentInputConnection ?: return
        val panel = aiPanel ?: return
        if (panel.visibility == View.VISIBLE) {
            closeAiPanel()
            return
        }
        if (isFloatingKeyboardShown()) hideFloatingKeyboard(byUser = false)
        dismissCandidates()
        bubbleView?.hide()
        finishEnglishComposing()
        closeOverlaysExcept(OverlaySurface.AI_ASSIST)
        val selected = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull().orEmpty()
        if (selected.length > 2000) {
            toast("选中文字太长，请控制在 2000 字以内")
            return
        }
        val before = runCatching { ic.getTextBeforeCursor(500, 0)?.toString() }.getOrNull().orEmpty()
        val source = if (selected.isNotBlank()) selected else before.takeLast(500)
        aiSourceSnapshot = selected
        aiSourceHadSelection = selected.isNotBlank()
        aiSourceText = source
        aiResultText = ""
        aiUndoSource = null
        aiUndoResult = null
        cancelAiGeneration()
        panel.prepare(source, TranslateLanguage.byId(settings.aiTargetLang))
        panel.setUndoAvailable(false)
        panel.visibility = View.VISIBLE
        syncSlotOverlayState()
        layers.push(layer(LAYER_AI) { closeAiPanel() })
        if (source.isNotBlank()) {
            requestAiGeneration()
        } else {
            panel.setInfo("")
        }
    }

    private fun closeAiPanel() {
        cancelAiGeneration()
        aiPanel?.visibility = View.GONE
        layers.remove(LAYER_AI)
        syncSlotOverlayState()
    }

    private fun openAiSettings() {
        val intent =
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(WanwenAppUi.EXTRA_ROUTE, "keyboard/ai")
        runCatching { startActivity(intent) }.onFailure { toast("打开 AI 服务设置失败") }
    }

    private fun cancelAiGeneration() {
        val call = aiCall
        aiCall = null
        val job = aiJob
        aiJob = null
        runCatching { call?.cancel() }
        runCatching { job?.cancel() }
    }

    private fun stopAiGeneration() {
        cancelAiGeneration()
        aiPanel?.setStopped()
    }

    /** 按浮层当前模式 / 风格 / 目标语言发起一次流式改写或翻译 */
    private fun requestAiGeneration() {
        val panel = aiPanel ?: return
        if (panel.visibility != View.VISIBLE) return
        if (!inputProfile.allowOnlineAi) {
            panel.setError(if (inputProfile.sensitive) "敏感输入框不可使用在线 AI" else "此输入框不可使用在线 AI")
            return
        }
        if (!settings.onlineFeaturesEnabled) {
            panel.setError("当前处于纯离线模式，请先在「我的 → 在线与更新」开启在线功能", needsConfig = true)
            return
        }
        if (!settings.llmEnabled) {
            panel.setError("未开启 AI 重写与翻译", needsConfig = true)
            return
        }
        val cfg = LlmConfig(settings.asrBaseUrl, settings.asrApiKey, settings.llmModel)
        if (!cfg.ready) {
            panel.setError("请先配置通用接口与对话模型", needsConfig = true)
            return
        }
        if (aiSourceText.isBlank()) {
            panel.setError("先在输入框里输入要处理的话")
            return
        }
        cancelAiGeneration()
        val call = LlmCall()
        aiCall = call
        val session = inputSession
        val mode = panel.mode
        val style = panel.style
        val language = panel.language
        val userPrompt =
            when (mode) {
                AiAssistPanel.Mode.REWRITE -> LlmPrompt.rewritePrompt(style, aiSourceText)
                AiAssistPanel.Mode.TRANSLATE -> LlmPrompt.translatePrompt(language, aiSourceText)
            }
        val temperature = if (mode == AiAssistPanel.Mode.TRANSLATE) 0.2 else 0.5
        aiResultText = ""
        panel.setGenerating(true)
        aiJob =
            scope.launch(Dispatchers.IO) {
                try {
                    val result =
                        LlmClient.streamChat(
                            cfg = cfg,
                            systemPrompt = LlmPrompt.SYSTEM_PROMPT,
                            userPrompt = userPrompt,
                            temperature = temperature,
                            maxTokens = 512,
                            call = call,
                        ) { delta ->
                            if (delta.isEmpty()) return@streamChat
                            uiHandler.post {
                                if (aiCall !== call || session != inputSession) return@post
                                val now = aiPanel ?: return@post
                                if (now.visibility != View.VISIBLE) return@post
                                aiResultText += delta
                                now.appendDelta(delta)
                            }
                        }
                    uiHandler.post {
                        if (aiCall !== call || session != inputSession) return@post
                        aiCall = null
                        aiJob = null
                        if (result.isBlank()) {
                            panel.setError("模型没有返回内容")
                        } else {
                            aiResultText = result
                            panel.setResult(result)
                            panel.setUndoAvailable(aiUndoSource != null)
                        }
                    }
                } catch (_: LlmCancelledException) {
                    // 停止 / 收键盘 / 切输入框：面板状态已由调用方更新
                } catch (error: Throwable) {
                    uiHandler.post {
                        if (aiCall !== call || session != inputSession) return@post
                        aiCall = null
                        aiJob = null
                        panel.setError(LlmErrorText.describe(error))
                    }
                }
            }
    }

    /** 用当前流式结果覆盖原文 / 选区；文本变化即拒绝，替换后保留一步撤销快照 */
    private fun replaceAiResult() {
        val panel = aiPanel ?: return
        if (!inputProfile.allowOnlineAi) {
            panel.setError(if (inputProfile.sensitive) "敏感输入框不可使用在线 AI" else "此输入框不可使用在线 AI")
            return
        }
        val result = aiResultText.trim()
        if (result.isEmpty()) {
            panel.setError("还没有可替换的结果")
            return
        }
        val ic = currentInputConnection ?: return
        val original = if (aiSourceHadSelection) aiSourceSnapshot else aiSourceText
        if (aiSourceHadSelection) {
            val selectedNow = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull().orEmpty()
            if (selectedNow != aiSourceSnapshot) {
                panel.setError("选区已变化，未替换")
                return
            }
            commitText(result)
        } else {
            val before =
                runCatching { ic.getTextBeforeCursor(aiSourceText.length + 8, 0)?.toString() }
                    .getOrNull().orEmpty()
            if (aiSourceText.isNotEmpty() && !before.endsWith(aiSourceText)) {
                panel.setError("原文已变化，未替换")
                return
            }
            if (aiSourceText.isNotEmpty()) ic.deleteSurroundingText(aiSourceText.length, 0)
            commitText(result)
        }
        aiUndoSource = original
        aiUndoResult = result
        aiSourceText = result
        aiSourceSnapshot = ""
        aiSourceHadSelection = false
        panel.setSource(result)
        panel.setUndoAvailable(true)
        panel.setInfo("已替换，可一步撤销")
    }

    /** 一步撤销最近一次 AI 替换（仅当光标前仍是那次结果时才允许） */
    private fun undoAiResult() {
        val panel = aiPanel ?: return
        val result = aiUndoResult ?: return
        val original = aiUndoSource ?: return
        val ic = currentInputConnection ?: return
        val before =
            runCatching { ic.getTextBeforeCursor(result.length + 8, 0)?.toString() }
                .getOrNull().orEmpty()
        if (!before.endsWith(result)) {
            panel.setError("文本已变化，无法撤销")
            return
        }
        ic.deleteSurroundingText(result.length, 0)
        commitText(original, trackStats = false)
        aiUndoResult = null
        aiUndoSource = null
        aiSourceText = original
        aiSourceSnapshot = ""
        aiSourceHadSelection = false
        panel.setSource(original)
        panel.setUndoAvailable(false)
        panel.setInfo("已撤销")
    }

    /** 复制当前 AI 结果到剪贴板，不改动输入框原文 */
    private fun copyAiResult() {
        val panel = aiPanel ?: return
        val result = aiResultText.trim()
        if (result.isEmpty()) {
            panel.setError("还没有可复制的结果")
            return
        }
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        runCatching {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("wanwen_ai", result))
            panel.setInfo("已复制到剪贴板")
        }.onFailure {
            panel.setError("复制失败")
        }
    }

    /** 空态主动粘贴剪贴板文字作为 AI 处理原文（密码框熔断） */
    private fun pasteClipboardIntoAi() {
        val panel = aiPanel ?: return
        if (!inputProfile.allowOnlineAi) {
            panel.setError(if (inputProfile.sensitive) "敏感输入框不可使用在线 AI" else "此输入框不可使用在线 AI")
            return
        }
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull()
        val sensitive =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                clip?.description?.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            } else {
                false
            }
        if (sensitive) {
            panel.setError("剪贴板为敏感内容，未读取")
            return
        }
        val text = clip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            panel.setError("剪贴板为空")
            return
        }
        if (text.length > 2000) {
            panel.setError("文字过长，请控制在 2000 字以内")
            return
        }
        aiSourceSnapshot = ""
        aiSourceHadSelection = false
        aiSourceText = text
        aiResultText = ""
        aiUndoSource = null
        aiUndoResult = null
        panel.setSource(text)
        panel.setUndoAvailable(false)
        panel.setInfo("")
        requestAiGeneration()
    }

    /**
     * 删除光标前一个完整字符（grapheme）：BreakIterator 处理代理对与组合 emoji，
     * 不留半个乱码；没有选区信息时退回一次普通 DEL。
     */
    private fun deleteOneGrapheme() {
        val ic = currentInputConnection
        if (ic == null) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return
        }
        val selected = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
            return
        }
        val before = runCatching { ic.getTextBeforeCursor(64, 0)?.toString() }.getOrNull()
        if (before.isNullOrEmpty()) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            return
        }
        val count =
            runCatching {
                val bi = BreakIterator.getCharacterInstance()
                bi.setText(before)
                val start = bi.preceding(before.length)
                if (start >= 0) (before.length - start).coerceIn(1, before.length) else fallbackGraphemeLength(before)
            }.getOrDefault(fallbackGraphemeLength(before))
        ic.deleteSurroundingText(count, 0)
    }

    private fun fallbackGraphemeLength(text: String): Int {
        if (text.isEmpty()) return 1
        val last = text[text.length - 1]
        if (Character.isLowSurrogate(last) && text.length >= 2 && Character.isHighSurrogate(text[text.length - 2])) {
            return 2
        }
        return 1
    }

    private fun commitText(
        text: String,
        trackStats: Boolean = true,
    ) {
        if (englishComposing.isNotEmpty()) finishEnglishComposing()
        val ic = currentInputConnection
        if (inputProfile.logText) {
            Timber.d("ui commit: '$text' ic=" + (ic != null))
        } else {
            Timber.d("ui commit: len=${text.length} ic=" + (ic != null))
        }
        if (ic == null) return
        ic.commitText(text, 1)
        if (inputProfile.stats && trackStats && text.isNotBlank()) {
            localStats.onWordCommitted(text)
        }
        if (!spaceGuardBypassClear) {
            spacePeriodGuard.clear()
            englishAutoSpacePending = false
        }
        updateEnglishWordAfterCommit(text)
        // 落点校准：真的上屏了才算一次「离开退格」的字符
        keyboardView?.onCharCommitted()
        floatingWindow?.onCharCommitted()
        composingShown = false
        // 面板插入 / 符号上屏也走这里：中文词组照样进词对链，标点则把链断掉
        learnPair(text)
        // 符号面板的「最近」只记纯符号（词、字母、数字不进）。密码框 / 敏感框 stats=false，不记。
        if (inputProfile.stats) {
            val symbol = text.trim()
            if (SymbolHistory.isPureSymbol(symbol)) SymbolHistory.record(this, symbol)
        }
        // 上屏之后链已经变了（符号断链 / 词换了 prev），候选栏必须立刻按新链重算：
        // 不刷的话旧的联想会一直挂着——点了「！」之后那一行还写着「你好 → ！」
        // 这种已经用过的候选，点它会把「！」再打一遍。
        // 这里只重算候选，不碰组合串，所以不会反过来再进 commitText。
        syncCandidatesToUi()
        if (asciiMode) syncTouchBias("") else pushTypingContext()
    }

    /**
     * 符号上屏：开符号在「光标后没有对应闭符号」时自动补全并把光标放在中间。
     *
     * 例：全新光标打「（」→ 上屏「（）」，光标在括号中；光标后已有「）」时只插「（」，
     * 不重复补成「（））」。选中文本时不套壳，走普通上屏，避免改选区。
     */
    private fun commitSymbol(text: String) {
        val ic = currentInputConnection ?: return
        // 符号面板的成对格（如「（）」）直接作为完整一对插入并居中光标
        SmartSymbolPair.splitPair(text)?.let { (open, close) ->
            commitPairedSymbol(ic, open, close)
            return
        }
        val close = SmartSymbolPair.closingFor(text)
        val selected = ic.getSelectedText(0)
        val after = ic.getTextAfterCursor(1, 0)?.toString().orEmpty()
        if (close != null && selected.isNullOrEmpty() && SmartSymbolPair.shouldPair(text, after)) {
            commitPairedSymbol(ic, text, close)
            return
        }
        commitText(text)
    }

    private fun commitPairedSymbol(
        ic: InputConnection,
        open: String,
        close: String,
    ) {
        val pair = open + close
        val before = runCatching { ic.getTextBeforeCursor(4096, 0)?.length }.getOrNull()
        if (inputProfile.logText) {
            Timber.d("symbol pair: '$pair' before=$before")
        } else {
            Timber.d("symbol pair: len=${pair.length} before=${before ?: -1}")
        }
        ic.commitText(pair, 1)
        if (inputProfile.stats) localStats.onWordCommitted(pair)
        spacePeriodGuard.clear()
        englishWord.setLength(0)
        // 落点校准：配对符号也是一次上屏
        keyboardView?.onCharCommitted()
        floatingWindow?.onCharCommitted()
        // 光标左移 1 格落在开闭符号中间；无选区信息时安全退回，不崩溃
        val cursor = before?.let { SmartSymbolPair.cursorAfterPair(it, open) }
        if (cursor != null) {
            val moved = runCatching { ic.setSelection(cursor, cursor) }.getOrDefault(false)
            if (!moved) {
                repeat(close.length) {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT))
                }
            }
        }
        composingShown = false
        learnPair(open)
        if (inputProfile.stats && SymbolHistory.isPureSymbol(open)) {
            SymbolHistory.record(this, open)
        }
        syncCandidatesToUi()
        if (asciiMode) syncTouchBias("")
    }

    /** 回车：有组合就先让它上屏，否则把回车本身交给引擎 / 编辑框 */
    /**
     * 回车 / 换行。
     *
     * 三条分支（`updateEnterAction` 已经按 EditorInfo 判好）：
     * 1. 还有组合串 → 先上屏组合，这一下不算回车（不让拼音丢掉）；
     * 2. 动作型（发送 / 搜索 / 前往 / 下一项 / 完成）→ `performEditorAction`，由输入框执行语义；
     * 3. 普通回车 → `commitText("\n")`：**在光标处插入换行**，不动 selection，
     *    多行输入框因此保留光标位置（以前走 RIME 的 Return 键，单行框会丢选区、多行框靠引擎转发）。
     */
    private fun sendReturn() {
        val ic = currentInputConnection
        scope.launch(engineThread) {
            awaitKeyQueueDrained()
            val composing = rime.runOnReady { compositionCached.length }
            when (ImeEnterPolicy.decide(composing > 0, enterIsAction, enterActionId)) {
                ImeEnterPolicy.Kind.COMMIT_COMPOSITION -> rime.runOnReady { commitComposition() }
                ImeEnterPolicy.Kind.PERFORM_ACTION -> ic?.performEditorAction(enterActionId)
                // 多行：在光标处插换行，不动 selection；单行框由编辑器自己决定是否吞掉
                ImeEnterPolicy.Kind.NEWLINE -> ic?.commitText("\n", 1)
            }
        }
    }

    /** 当前默认主键盘层（交由纯 Kotlin 路由器决定，英文态优先回 26 键英文） */
    private fun defaultAlphaLayout(): KeyLayout =
        layoutForSurface(ImeSurfaceRouter.defaultAlphaSurface(settings.nineKey, ascii = asciiMode))

    private fun layoutForSurface(
        surface: BaseSurface,
        restarting: Boolean = false,
    ): KeyLayout =
        when (surface) {
            BaseSurface.QWERTY_ZH,
            BaseSurface.QWERTY_EN,
            BaseSurface.PASSWORD_ALPHA,
            -> lettersLayout()
            BaseSurface.T9_ZH -> KeyLayout.t9
            BaseSurface.NUMBERS ->
                when {
                    inputProfile.phone -> KeyLayout.phoneNumbers
                    inputProfile.datetime -> KeyLayout.datetimeNumbers
                    else -> KeyLayout.numbersLayout(allowBackToLetters = !inputProfile.numeric)
                }
            BaseSurface.PASSWORD_NUMERIC -> KeyLayout.numbersLayout(allowBackToLetters = false)
            BaseSurface.PASSWORD_NUMERIC_SHUFFLED -> {
                val current = keyboardView?.layout
                if (restarting && current != null && current.id == "numbers") {
                    current
                } else {
                    KeyLayout.shuffledNumbers(allowBackToLetters = false)
                }
            }
            BaseSurface.SYMBOLS -> KeyLayout.symbols
        }

    private fun switchLayer() {
        val current = keyboardView?.layout
        setLayout(if (current === KeyLayout.symbols) defaultAlphaLayout() else KeyLayout.symbols)
    }

    // ---- 顶栏 / 宫格菜单 / 面板（符号 · 表情 · 剪贴板 · 常用语）----

    /**
     * 切键位层：字母 / 符号 / 数字。
     *
     * 数字键盘与字母键盘**同一高度**（都是四排、同一个内容槽位），
     * 所以切过去只是键面换掉，输入法总高与键区位置一像素都不动。
     */
    private fun setLayout(layout: KeyLayout) {
        val keyboard = keyboardView ?: return
        val oldRows = keyboard.layout.rowCount
        val wasT9 = keyboard.layout === KeyLayout.t9
        val toT9 = layout === KeyLayout.t9
        if (wasT9 != toT9) {
            resetSpatialHints()
            resetT9State()
            syncRimeSchemaForLayout(layout)
        }
        val wasNumbers = keyboard.layout.id == "numbers"
        val toNumbers = layout.id == "numbers"
        if (toNumbers && !wasNumbers && (composingText.isNotEmpty() || echoBuffer.isNotEmpty() || composingShown)) {
            discardPendingKeys()
            scope.launch(engineThread) { rime.runOnReady { clearComposition() } }
            composingText = ""
            echoBuffer.setLength(0)
            resetSpatialHints()
            resetT9State()
            candidates = emptyList()
            candidateStreamGeneration++
            candidateLoadMoreInFlight = false
            highlighted = 0
            hasPrevPage = false
            hasNextPage = false
            if (composingShown) {
                runCatching { currentInputConnection?.finishComposingText() }
                composingShown = false
            }
            candidateBar?.setPreedit(null)
            floatingWindow?.setPreedit(null)
        }
        if (wasNumbers != toNumbers) {
            crossFadeLayer(keyboard, layout, intoNumbers = toNumbers)
        } else {
            keyboard.layout = layout
        }
        // 4 排 ⇄ 5 排切换（如普通框切密码框、密码框切符号层再切回）时立刻按目标行数重算键区总高，
        // 避免 crossFadeLayer 动画完成前读取旧 rowCount 造成高度跳变或键帽拉伸
        if (oldRows != layout.rowCount) {
            rootView?.let { applySizes(it, rowCountOverride = layout.rowCount) }
        }
        // 数字层是层栈里的一层：仅在非纯数字输入框入栈，返回键退回当前默认字母/九键层；同时顶栏切换为高频快捷符号条
        if (toNumbers) {
            if (ImeSurfaceRouter.shouldPushNumbersBackLayer(enteringNumbers = true, fieldIsNumeric = inputProfile.numeric)) {
                layers.push(layer(LAYER_NUMBERS) { setLayout(defaultAlphaLayout()) })
            } else {
                layers.remove(LAYER_NUMBERS)
            }
            topBar?.quickSymbols = listOf(":", "/", "%", ",", "=", "(", ")")
        } else {
            layers.remove(LAYER_NUMBERS)
            topBar?.quickSymbols = emptyList()
        }
        // 换层 = 键位换了：两套键盘的待提交样本作废（同一坐标系里的拇指偏移保留）
        keyboardView?.clearTouchPending()
        // 浮窗里始终使用紧凑非分体键位：换层（字母 ⇄ 数字）两边一起同步
        floatingWindow?.layout = if (layout.id == KeyLayout.letters.id) lettersLayout(forFloating = true) else layout
        floatingWindow?.clearTouchPending()
        commandMenu?.close()
        closeKeyboardSelect()
        if (layout === KeyLayout.t9) refreshT9Rail()
        // 槽位可见性由 updateSlot 统一决定：数字层永远收起；字母层只有真的有内容时才出现。
        updateSlot()
        syncTouchBias("")
    }

    /**
     * 按当前键位切换 Rime 方案：九键用 userDir 动态派生的 `wanwen_t9`，其余回 `rime_mint`。
     * 切方案前清掉组合串，避免把旧方案输入带进新方案；部署未完成时失败会记 pending，
     * 部署结束（onDeployProgress(false)）后再补一次选择。
     */
    private fun syncRimeSchemaForLayout(layout: KeyLayout) {
        val target =
            if (layout === KeyLayout.t9) ConfigEngine.T9_SCHEMA_ID else WanwenSpec.DEFAULT_SCHEMA_ID
        if (target == activeRimeSchema && pendingSchemaId == null) return
        activeRimeSchema = target
        pendingSchemaId = target
        scope.launch(engineThread) {
            awaitKeyQueueDrained()
            rime.runOnReady {
                // 覆盖升级 / 进程重启后引擎实际选中方案可能不是默认：只按缓存判断会一直错着
                val actual = runCatching { selectedSchemaId() }.getOrDefault("")
                if (actual == target) {
                    if (pendingSchemaId == target) pendingSchemaId = null
                    // 英文完全由 Kotlin 层接管，RIME 侧恒保持中文态；即使方案未切换也要重刷运行时开关，防止老状态锁死 ascii_mode=true
                    setRuntimeOption("ascii_mode", false)
                    val isTraditional =
                        runCatching { ConfigEngine.current(applicationContext).isInsertOn(InsertRegistry.TRANSCRIPTION_CC) }
                            .getOrDefault(false)
                    setRuntimeOption("transcription", isTraditional)
                    setCandidatePagingMode(true)
                    Timber.i("rime schema ready: %s", target)
                    return@runOnReady
                }
                discardPendingKeys()
                clearComposition()
                val ok = selectSchema(target)
                if (ok) {
                    if (pendingSchemaId == target) pendingSchemaId = null
                    // 英文完全由 Kotlin 层接管，RIME 侧恒保持中文态，杜绝切方案后锁死在 ascii_mode=true
                    setRuntimeOption("ascii_mode", false)
                    val isTraditional =
                        runCatching { ConfigEngine.current(applicationContext).isInsertOn(InsertRegistry.TRANSCRIPTION_CC) }
                            .getOrDefault(false)
                    setRuntimeOption("transcription", isTraditional)
                    setCandidatePagingMode(true)
                    Timber.i("rime schema switched: %s (was %s)", target, actual)
                } else {
                    Timber.w("rime schema switch pending deploy: %s (was %s)", target, actual)
                }
            }
        }
    }

    /**
     * 字母层 ⇄ 数字键盘层：左右 12dp 交叉淡入，总时长 [WanwenSpec.ANIM_LAYER_SWITCH_MS]。
     *
     * 两块是同一个 View 的不同排版，所以要「退场 → 换层 → 进场」两段走；
     * 进用 decelerate、出用 accelerate，方向与手势一致（进数字层从右来、回字母层从左来）。
     */
    private fun crossFadeLayer(
        keyboard: KeyboardView,
        layout: KeyLayout,
        intoNumbers: Boolean,
    ) {
        val shift = dp(WanwenSpec.ANIM_LAYER_SWITCH_OFFSET_DP).toFloat()
        val half = WanwenSpec.ANIM_LAYER_SWITCH_MS / 2
        val outShift = if (intoNumbers) -shift else shift
        keyboard.animate().cancel()
        keyboard.animate()
            .alpha(0f)
            .translationX(outShift)
            .setDuration(half)
            .setInterpolator(PathInterpolator(0.4f, 0f, 1f, 1f))
            .withEndAction {
                keyboard.layout = layout
                rootView?.let { applySizes(it, rowCountOverride = layout.rowCount) }
                keyboard.translationX = -outShift
                keyboard.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(half)
                    .setInterpolator(PathInterpolator(0.2f, 0f, 0f, 1f))
                    .start()
            }.start()
    }

    /** 顶栏右侧自定义动作统一入口（14 项全复用现有面板/开关，菜单保留完整 8 项） */
    private fun onTopAction(action: TopBarAction) {
        when (action) {
            TopBarAction.KEYBOARD -> toggleKeyboardSelect()
            TopBarAction.EDIT -> toggleTextEdit()
            TopBarAction.EMOJI -> togglePanel(PanelKind.EMOJI)
            TopBarAction.VOICE -> onVoice()
            TopBarAction.CLIPBOARD -> openPanel(PanelKind.CLIPBOARD)
            TopBarAction.PHRASE -> openPanel(PanelKind.PHRASE)
            TopBarAction.SYMBOL -> togglePanel(PanelKind.SYMBOL)
            TopBarAction.ONE_HAND -> cycleOneHandMode()
            TopBarAction.FLOATING -> toggleFloatingFromMenu()
            TopBarAction.TRADITIONAL -> toggleTraditionalFromMenu()
            TopBarAction.AI_ASSIST -> openAiPanel()
            TopBarAction.APPEARANCE -> openAppRoute("keyboard/appearance")
            TopBarAction.SETTINGS -> openAppSettings(MainActivity.TAB_SETTINGS)
            TopBarAction.HIDE -> hideKeyboard()
        }
    }

    /** 键盘选择面板要做的三件事 */
    private val kbdSelectHost =
        object : KbdSelectHost {
            override fun onPickKbd(option: KbdOption) {
                when (option) {
                    // 26 键 / 9 键：先切回中文态再切布局，避免 RIME 误带 ascii_mode=true；英文仍走 26 键
                    KbdOption.PINYIN -> {
                        settings.nineKey = false
                        if (asciiMode) setAsciiMode(false, oneShot = false)
                        setLayout(lettersLayout())
                    }

                    KbdOption.NINE -> {
                        settings.nineKey = true
                        if (asciiMode) setAsciiMode(false, oneShot = false)
                        setLayout(KeyLayout.t9)
                    }

                    KbdOption.ENGLISH -> {
                        setLayout(lettersLayout())
                        if (!asciiMode) setAsciiMode(true, oneShot = false)
                    }

                    KbdOption.FLOATING -> {
                        if (isFloatingKeyboardShown()) {
                            hideFloatingKeyboard(byUser = true)
                        } else {
                            enableFloatingKeyboardFromUser()
                        }
                    }
                }
                closeKeyboardSelect()
            }

            override fun onOpenSystemImePicker() = switchToNextIme()

            override fun onFloatingState(): Boolean = isFloatingKeyboardShown()
        }

    /** 按 [ImeSurfaceRouter] 的互斥集合关闭其它上层覆盖面板（面板之间互切时传 `closePanels = false` 避免键盘闪烁） */
    private fun closeOverlaysExcept(
        opening: OverlaySurface,
        closePanels: Boolean = true,
    ) {
        val toClose = ImeSurfaceRouter.exclusiveOverlaysToClose(opening)
        var closedPanel = false
        for (surface in toClose) {
            when (surface) {
                OverlaySurface.AI_ASSIST -> closeAiPanel()
                OverlaySurface.TEXT_EDIT -> closeTextEdit()
                OverlaySurface.COMMAND_MENU -> commandMenu?.close()
                OverlaySurface.KEYBOARD_SELECT -> closeKeyboardSelect()
                OverlaySurface.CLIPBOARD,
                OverlaySurface.PHRASE,
                OverlaySurface.EMOJI,
                OverlaySurface.SYMBOL_PANEL,
                -> {
                    if (closePanels && !closedPanel) {
                        closePanel()
                        closedPanel = true
                    }
                }
            }
        }
    }

    /** 键盘选择的开关（再点同一个入口 = 收起） */
    private fun toggleKeyboardSelect() {
        val panel = keyboardSelect ?: return
        if (panel.isOpen()) {
            closeKeyboardSelect()
            return
        }
        if (isFloatingKeyboardShown()) hideFloatingKeyboard(byUser = false)
        dismissCandidates()
        bubbleView?.hide()
        closeOverlaysExcept(OverlaySurface.KEYBOARD_SELECT)
        panel.open(keyboardView?.layout?.id ?: KeyLayout.letters.id, asciiMode)
        syncSlotOverlayState()
        layers.push(layer(LAYER_KEYBOARD) { closeKeyboardSelect() })
    }

    private fun closeKeyboardSelect() {
        keyboardSelect?.close()
        layers.remove(LAYER_KEYBOARD)
        syncSlotOverlayState()
    }

    /** 品牌钮：开宫格菜单（先收面板，菜单永远从键盘态打开） */
    private fun openCommandMenu() {
        val menu = commandMenu ?: return
        if (menu.isOpen()) {
            menu.close()
            syncSlotOverlayState()
            return
        }
        if (isFloatingKeyboardShown()) hideFloatingKeyboard(byUser = false)
        closeOverlaysExcept(OverlaySurface.COMMAND_MENU)
        dismissCandidates()
        bubbleView?.hide()
        menu.open()
        syncSlotOverlayState()
        layers.push(layer(LAYER_MENU) { menu.close() })
    }

    /** 宫格菜单里的一格（8 格去重工具箱） */
    private fun onMenuCommand(command: MenuCommand) {
        commandMenu?.close()
        syncSlotOverlayState()
        when (command) {
            MenuCommand.CLIPBOARD -> openPanel(PanelKind.CLIPBOARD)
            MenuCommand.PHRASE -> openPanel(PanelKind.PHRASE)
            MenuCommand.ONE_HAND -> cycleOneHandMode()
            MenuCommand.FLOATING -> toggleFloatingFromMenu()
            MenuCommand.TRADITIONAL -> toggleTraditionalFromMenu()
            MenuCommand.AI_ASSIST -> openAiPanel()
            MenuCommand.APPEARANCE -> openAppRoute("keyboard/appearance")
            MenuCommand.SETTINGS -> openAppSettings(MainActivity.TAB_SETTINGS)
        }
    }

    /** 菜单快捷切单手：关闭 → 右手 → 左手 → 关闭 */
    private fun cycleOneHandMode() {
        val next =
            when (settings.oneHand) {
                OneHandSetting.OFF -> OneHandSetting.RIGHT
                OneHandSetting.RIGHT -> OneHandSetting.LEFT
                OneHandSetting.LEFT -> OneHandSetting.OFF
            }
        settings.oneHand = next
        toast(
            when (next) {
                OneHandSetting.RIGHT -> "已开启右手单手模式"
                OneHandSetting.LEFT -> "已开启左手单手模式"
                OneHandSetting.OFF -> "已关闭单手模式"
            },
        )
    }

    private fun toggleFloatingFromMenu() = floatingCoordinator.toggleFromMenu()

    private fun enableFloatingKeyboardFromUser() = floatingCoordinator.enableFromUser()

    /** 菜单一键切简繁：引擎 runtime option 0ms 立即生效 + 异步落盘 ConfigEngine */
    private fun toggleTraditionalFromMenu() {
        val currentOn =
            runCatching { ConfigEngine.current(applicationContext).isInsertOn(InsertRegistry.TRANSCRIPTION_CC) }
                .getOrDefault(false)
        val nextOn = !currentOn
        keyboardView?.traditionalMode = nextOn
        scope.launch(engineThread) {
            runCatching { rime.runOnReady { setRuntimeOption("transcription", nextOn) } }
        }
        scope.launch(Dispatchers.IO) {
            runCatching { ConfigEngine.setInsert(InsertRegistry.TRANSCRIPTION_CC, nextOn, applicationContext) }
        }
        toast(if (nextOn) "已切换为繁体中文" else "已切换为简体中文")
    }

    /**
     * 切换键盘：先试「下一个输入法」。
     *
     * `InputMethodManager.switchToNextInputMethod` 要的是窗口 token，输入法里拿不到，
     * 用 [InputMethodService.switchToNextInputMethod] 这个自带 token 的入口；
     * 系统只装了一个输入法时它返回 false，那就弹选择器（至少让用户看见发生了什么）。
     */
    /** 弹系统输入法选择器（与键盘选择面板底栏「系统输入法」语义一致） */
    private fun switchToNextIme() {
        runCatching {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            if (imm != null) {
                imm.showInputMethodPicker()
            } else {
                switchToNextInputMethod(false)
            }
        }.onFailure { Timber.w(it, "switch ime failed") }
    }

    private fun hasVoicePlugin(): Boolean = runCatching { pluginRegistry.asrPlugin() != null }.getOrDefault(false)

    /**
     * 顶栏「编辑」：打开 / 收起文字编辑面板。
     *
     * 与其它面板互斥：打开它时先把符号 / 表情 / 宫格菜单收掉，避免两层叠着。
     */
    private fun toggleTextEdit() {
        val editor = textEditPanel ?: return
        if (editor.isOpen()) {
            closeTextEdit()
            return
        }
        if (isFloatingKeyboardShown()) hideFloatingKeyboard(byUser = false)
        dismissCandidates()
        bubbleView?.hide()
        closeOverlaysExcept(OverlaySurface.TEXT_EDIT)
        editor.selecting = false
        selectionAnchor = -1
        selectionFocus = -1
        editor.open()
        syncSlotOverlayState()
        layers.push(layer(LAYER_EDIT) { closeTextEdit() })
    }

    /**
     * 收起文字编辑面板：**收面板与移层必须成对**。
     *
     * 面板自己的返回钮、顶栏再点一次「编辑」都走这里；只 GONE 不移层会让 LAYER_EDIT
     * 留在栈顶，下一次物理返回先被空层吃掉（主人报的「返回要按两次」）。
     */
    private fun closeTextEdit() {
        closeAiPanel()
        textEditPanel?.close()
        selectionAnchor = -1
        selectionFocus = -1
        layers.remove(LAYER_EDIT)
        syncSlotOverlayState()
    }

    /**
     * 文字编辑面板的动作。
     *
     * 光标移动 / 扩选走 `sendKeyEvent(DPAD + 可选 SHIFT)`——这是编辑器自己实现的一套，
     * 各 App 的 EditText 都支持；全选 / 复制 / 剪切 / 粘贴走 `performContextMenuAction`，
     * 由编辑器提供（不支持时静默无效，不会崩）。
     */
    /**
     * 选择模式下按字扩选：读编辑器当前 selection，把**活动端**挪 [delta] 个字。
     *
     * 单独维护 [selectionAnchor] / [selectionFocus]，确保向左扩选（delta = -1）时
     * 锚点固定在起点、活动端持续向左推进，不会在第二次左移时反向折叠回光标。
     */
    private fun extendSelection(delta: Int) {
        val ic = currentInputConnection ?: return
        val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull() ?: return
        val text = extracted.text ?: return
        val start = extracted.selectionStart.coerceIn(0, text.length)
        val end = extracted.selectionEnd.coerceIn(0, text.length)
        val selMin = minOf(start, end)
        val selMax = maxOf(start, end)
        val synced =
            selectionAnchor >= 0 &&
                selectionFocus >= 0 &&
                minOf(selectionAnchor, selectionFocus) == selMin &&
                maxOf(selectionAnchor, selectionFocus) == selMax
        if (!synced) {
            selectionAnchor = start
            selectionFocus = end
        }
        val target = (selectionFocus + delta).coerceIn(0, text.length)
        selectionFocus = target
        runCatching {
            ic.setSelection(minOf(selectionAnchor, target), maxOf(selectionAnchor, target))
        }.onFailure { Timber.w(it, "extendSelection failed") }
    }

    /** 兜底：Ctrl+字母（全选/复制/剪切/粘贴），给不认 contextMenuAction 的编辑器 */
    private fun sendCtrlKey(code: Int) {
        val ic = currentInputConnection ?: return
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        ic.sendKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, code, 0, meta))
    }

    private fun onEditAction(action: EditAction) {
        val ic = currentInputConnection ?: return
        when (action) {
            EditAction.LEFT, EditAction.RIGHT, EditAction.UP, EditAction.DOWN -> {
                val selecting = textEditPanel?.selecting == true
                if (selecting && (action == EditAction.LEFT || action == EditAction.RIGHT)) {
                    // 选择模式：直接改 selection，不指望编辑器认合成出来的 SHIFT+DPAD
                    // （以前那条路径在多数 EditText 上被忽略，所以「选择」看起来没反应）
                    extendSelection(if (action == EditAction.LEFT) -1 else 1)
                } else {
                    val code =
                        when (action) {
                            EditAction.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
                            EditAction.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
                            EditAction.UP -> KeyEvent.KEYCODE_DPAD_UP
                            else -> KeyEvent.KEYCODE_DPAD_DOWN
                        }
                    val meta = if (selecting) KeyEvent.META_SHIFT_ON else 0
                    ic.sendKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, code, 0, meta))
                    ic.sendKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, code, 0, meta))
                }
            }

            EditAction.TOGGLE_SELECT ->
                textEditPanel?.let {
                    it.selecting = !it.selecting
                    selectionAnchor = -1
                    selectionFocus = -1
                }

            EditAction.SELECT_ALL -> {
                if (!ic.performContextMenuAction(android.R.id.selectAll)) {
                    sendCtrlKey(KeyEvent.KEYCODE_A)
                }
            }

            EditAction.CLEAR_ALL -> clearEditor()

            EditAction.POLISH -> openAiPanel()

            EditAction.COPY -> {
                if (!ic.performContextMenuAction(android.R.id.copy)) sendCtrlKey(KeyEvent.KEYCODE_C)
            }

            EditAction.CUT -> {
                if (!ic.performContextMenuAction(android.R.id.cut)) sendCtrlKey(KeyEvent.KEYCODE_X)
            }

            EditAction.PASTE -> {
                if (!ic.performContextMenuAction(android.R.id.paste)) sendCtrlKey(KeyEvent.KEYCODE_V)
            }

            EditAction.DELETE -> {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
            }

            EditAction.LINE_START -> {
                val meta = if (textEditPanel?.selecting == true) KeyEvent.META_SHIFT_ON else 0
                ic.sendKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_HOME, 0, meta))
                ic.sendKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MOVE_HOME, 0, meta))
            }

            EditAction.LINE_END -> {
                val meta = if (textEditPanel?.selecting == true) KeyEvent.META_SHIFT_ON else 0
                ic.sendKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_END, 0, meta))
                ic.sendKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MOVE_END, 0, meta))
            }

            EditAction.UNDO -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || !ic.performContextMenuAction(android.R.id.undo)) {
                    sendCtrlKey(KeyEvent.KEYCODE_Z)
                }
            }

            EditAction.REDO -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || !ic.performContextMenuAction(android.R.id.redo)) {
                    sendCtrlKey(KeyEvent.KEYCODE_Y)
                }
            }
        }
    }

    /**
     * 语音入口（工具栏圆钮 / 宫格菜单）：常驻可见，点一下打开同一块语音浮层。
     *
     * 能不能录由 [startVoiceCapture] 判——密码框、没开在线识别、没填接口、没授权，
     * 各自弹一句具体的话。这里不再自己判一遍，免得两处判据走岔。
     */
    private fun onVoice() {
        val view = keyboardView
        if (view == null) {
            toast("键盘还没准备好，再试一次")
            return
        }
        view.beginVoice()
    }

    /**
     * 开始录音。键盘在画出浮层之前问这一句，false 就一个像素都不画。
     *
     * 判据全部收在这里：敏感框 → 开关 → 接口三格 → 麦克风权限 → 设备占线。
     * 每条都说清「为什么不行、去哪儿改」，不叠通用的一句「语音不可用」。
     */
    private fun startVoiceCapture(): Boolean {
        voiceStartError = null
        if (inputProfile.sensitive) {
            // 密码框不开口：这一段话会被送到外面，敏感输入一个字节都不该流出去
            keyboardView?.showVoiceError("密码框不启用语音")
            return false
        }
        if (voiceRecorder != null || voiceBusy) {
            keyboardView?.showVoiceError("正在识别，请稍候")
            return false
        }
        if (!settings.onlineFeaturesEnabled) {
            keyboardView?.showVoiceError("纯离线模式：请先在「我的 → 在线与更新」开启在线功能")
            return false
        }
        if (!settings.asrOnline) {
            keyboardView?.showVoiceError("在线语音未开启：设置 → 语音")
            return false
        }
        val config = AsrConfig(settings.asrEffectiveBaseUrl, settings.asrEffectiveApiKey, settings.asrModel)
        if (!config.ready) {
            keyboardView?.showVoiceError("先到 设置 → 语音 填 ASR 地址和模型名")
            return false
        }
        val granted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        if (!granted) {
            keyboardView?.showVoiceError("请到 万文 App → 配置 → 语音 授权麦克风")
            return false
        }
        voiceStartError = null
        // 真实 RMS 只给界面画波形：每 100ms 一次，UI 线程合并；不写文件、不参与识别
        val recorder =
            PcmRecorder(this) { level ->
                uiHandler.post { keyboardView?.setVoiceLevel(level) }
            }
        val session = inputSession
        voiceRecorder = recorder
        voiceSession = session
        // 起录的硬件调用放 IO：通过校验后立刻返回 true，语音浮层先弹出；
        // 若起录期间用户已取消/切框，后台看到代次或 recorder 身份变了就丢弃。
        voiceStartJob =
            scope.launch(Dispatchers.IO) {
                val result = recorder.start()
                if (result !is PcmStartResult.Ok) {
                    val reason = result.failureMessage ?: "麦克风打开失败"
                    withContext(Dispatchers.Main.immediate) {
                        if (voiceRecorder === recorder) {
                            voiceRecorder = null
                            voiceStartError = reason
                            keyboardView?.showVoiceError(reason)
                        }
                    }
                    return@launch
                }
                if (voiceSession != session || voiceRecorder !== recorder) {
                    recorder.cancel()
                }
            }
        return true
    }

    /**
     * 结束录音：取消（上滑）的不发请求；正常结束把这段 WAV 交给识别接口，结果直接上屏。
     *
     * 网络在后台线程跑（[AsrClient] 全是阻塞调用），回来再切主线程 `commitText`。
     * 出错只说 HTTP 状态与对方正文的前 200 字，**密钥与音频绝不进提示、也不进日志**。
     */
    private fun finishVoiceCapture(cancelled: Boolean) {
        val recorder = voiceRecorder ?: run {
            // 浮层已经切到「正在识别」，但没有录音可收：起录失败过就保留原错误，
            // 绝不再用笼统的「录音没准备好」把真实原因覆盖掉（V3）。
            if (!cancelled) {
                val preserved = voiceStartError
                keyboardView?.showVoiceError(preserved ?: "录音没准备好", createIfMissing = false)
            }
            return
        }
        val startJob = voiceStartJob
        voiceStartJob = null
        if (cancelled) {
            voiceRecorder = null
            scope.launch(Dispatchers.IO) {
                startJob?.join()
                recorder.cancel()
                Timber.d("voice cancelled")
            }
            return
        }
        val config = AsrConfig(settings.asrEffectiveBaseUrl, settings.asrEffectiveApiKey, settings.asrModel)
        val session = voiceSession
        val startedAt = SystemClock.uptimeMillis()
        voiceBusy = true
        voiceJob?.cancel()
        voiceJob =
            scope.launch(Dispatchers.IO) {
                try {
                    // start 在 IO 上跑，等它落地再 stop；stop/WAV 组装都在后台，主线程已返回给动画
                    startJob?.join()
                    val wav = recorder.stop()
                    if (wav != null) {
                        withContext(Dispatchers.Main.immediate) {
                            if (voiceRecorder === recorder) voiceRecorder = null
                        }
                    }
                    if (wav == null) {
                        withContext(Dispatchers.Main.immediate) {
                            val owned = voiceRecorder === recorder
                            if (owned) voiceRecorder = null
                            if (owned && session == voiceSession) {
                                voiceBusy = false
                                keyboardView?.showVoiceError("太短，没听清", createIfMissing = false)
                            }
                        }
                        return@launch
                    }
                    // 长语音：20 秒一段、串行上传、拼接去重。单段失败不会丢掉整段话；
                    // 第一段就失败才当整体失败（没有可上屏的内容）。
                    val result =
                        ChunkedTranscriber(maxSegmentMs = 20_000, overlapMs = 0, maxRetries = 2)
                            .transcribeStreaming(
                                wav,
                                transcribe = { segment, onDelta ->
                                    AsrClient.transcribeStreaming(config, segment, onDelta)
                                },
                                onProgress = { partial, completed, total ->
                                    // 先让用户看到字；不提交、不动组合，最终仍以 result.text 为准
                                    uiHandler.post {
                                        if (session == voiceSession && voiceBusy) {
                                            keyboardView?.showVoicePartial(partial, completed, total)
                                        }
                                    }
                                },
                            )
                    postVoiceOutcome(session, startedAt) {
                        if (voiceRecorder === recorder) voiceRecorder = null
                        val text = result.text.trim()
                        if (text.isNotEmpty()) {
                            commitText(text, trackStats = false)
                            if (inputProfile.stats) localStats.onVoiceText(text)
                            if (result.failedIndex == null) {
                                keyboardView?.showVoiceSuccess()
                            } else {
                                keyboardView?.showVoiceError(
                                    "已输入 ${text.length} 字，第 ${result.failedIndex + 1}/${result.segmentCount} 段没认出来",
                                    createIfMissing = false,
                                )
                            }
                        } else {
                            val lastErr = result.lastError
                            if (result.failedIndex != null && lastErr != null) {
                                keyboardView?.showVoiceError(AsrErrorText.describe(lastErr), createIfMissing = false)
                            } else {
                                keyboardView?.showVoiceError("没听清，再说一遍", createIfMissing = false)
                            }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "asr failed")
                    val reason = AsrErrorText.describe(e)
                    postVoiceOutcome(session, startedAt) {
                        if (voiceRecorder === recorder) voiceRecorder = null
                        keyboardView?.showVoiceError(reason, createIfMissing = false)
                    }
                }
            }
    }

    /**
     * 结果回主线程，但**至少让「正在识别」停 [WanwenSpec.VOICE_MIN_PROCESSING_MS]**：
     * 网络秒回或秒失败时，卡片不能闪一下就没；用户要看到「它在识别」。
     */
    private fun postVoiceOutcome(
        session: Int,
        startedAt: Long,
        block: () -> Unit,
    ) {
        val wait = (WanwenSpec.VOICE_MIN_PROCESSING_MS - (SystemClock.uptimeMillis() - startedAt)).coerceAtLeast(0L)
        uiHandler.postDelayed({
            if (session != inputSession) {
                Timber.d("asr result dropped: session %d != %d", session, inputSession)
                if (session == voiceSession) {
                    voiceRecorder = null
                    voiceBusy = false
                    keyboardView?.dismissVoice()
                }
                return@postDelayed
            }
            voiceBusy = false
            block()
        }, wait)
    }

    /** 收键盘 / 服务销毁时把录音器与在途识别一起收掉：避免麦克风泄漏或切框后语音被误锁死 */
    private fun cancelVoiceCapture() {
        voiceJob?.cancel()
        voiceJob = null
        voiceBusy = false
        val startJob = voiceStartJob
        voiceStartJob = null
        val recorder = voiceRecorder ?: return
        voiceRecorder = null
        // 不阻塞主线程：切框/收键盘时后台等起录落地后再 cancel
        scope.launch(Dispatchers.IO) {
            startJob?.join()
            recorder.cancel()
            Timber.d("voice recorder dropped with input view")
        }
    }

    // ---- 剪贴板提示（委托 [ClipboardHintCoordinator]） ----

    private fun pullClipboardFromSync() = clipboardCoordinator.pullFromSync()

    private fun startClipboardWatch() = clipboardCoordinator.startWatch()

    private fun stopClipboardWatch() = clipboardCoordinator.stopWatch()

    /** 正在组合 / 有引擎候选 / 部署中：不允许剪贴板提示打断 */
    private fun slotBusyForClipboard(): Boolean =
        composingText.isNotEmpty() ||
            echoBuffer.isNotEmpty() ||
            candidates.isNotEmpty() ||
            quickUtility != null ||
            deployProgressShown

    /** 候选槽现在是不是该显示候选栏（剪贴板提示激活且非组合态时，剪贴板优先于空闲联想） */
    private fun slotBusy(): Boolean {
        if (slotBusyForClipboard()) return true
        if (quickUtility != null) return true
        return SlotPolicy.localPredictionBlocks(
            hasLocalPredictions = localPredictions.isNotEmpty() || displayRows.any { it.engineIndex == NEURAL_PRED_INDEX },
            clipboardSuggestionShowing = clipboardCoordinator.isShowingSuggestion,
            pendingFresh = clipboardCoordinator.hasFreshPending,
            undoActive = suggestionStrip?.isActive == true,
        )
    }

    private fun hideClipboardSuggestion() = clipboardCoordinator.hide()

    /** 任一全幅覆盖层面板打开或悬浮窗激活时返回 true，用于隐藏主窗口顶槽防止跨进程 SurfaceView 穿透 */
    private fun isFullOverlayOpen(): Boolean =
        panelKind != PanelKind.NONE ||
            floatingWindow?.isShowing == true ||
            symbolPanel?.visibility == View.VISIBLE ||
            emojiPanel?.visibility == View.VISIBLE ||
            panelView?.visibility == View.VISIBLE ||
            commandMenu?.visibility == View.VISIBLE ||
            textEditPanel?.visibility == View.VISIBLE ||
            aiPanel?.visibility == View.VISIBLE ||
            keyboardSelect?.visibility == View.VISIBLE

    private fun syncSlotOverlayState() {
        slotBar?.setOverlayOpen(isFullOverlayOpen())
    }

    private fun markCurrentClipboardSeen() = clipboardCoordinator.markCurrentSeen()

    private fun clearClipboardSuggestion() = clipboardCoordinator.clear()

    private fun onClipboardPaste() = clipboardCoordinator.onPaste()

    private fun onClipboardDismiss() = clipboardCoordinator.onDismiss()

    private fun onClipboardUndo() = clipboardCoordinator.onUndo()

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    /** 设置 / 插件 / 关于入口：打开 App 并落到指定 tab */
    private fun openAppRoute(route: String) {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(com.osfans.trime.wanwen.ui2.WanwenAppUi.EXTRA_ROUTE, route)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { Timber.w(it, "open route failed: %s", route) }
    }

    private fun openAppSettings(tab: Int) {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, tab)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { Timber.w(it, "open settings failed") }
    }

    private fun hideKeyboard() {
        // 收起键盘 = 把所有层一起收掉（层栈空了，下次露出就是干净的键盘页）
        layers.clear()
        textEditPanel?.close()
        commandMenu?.close()
        closeKeyboardSelect()
        closePanel()
        dismissCandidates()
        requestHideSelf(0)
    }

    // ---- 悬浮键盘（T-179）----
    //
    // 与普通键盘不是两套键盘：浮窗里就是同一个 KeyboardView + 同一个 KeyLayout，
    // 按键回调进来走 [dispatchKey]，上屏仍由 currentInputConnection 完成。
    // 换掉的只有「窗口」这一层——输入法窗口缩到 1px（保住输入连接），键面浮在 overlay 里。

    /** 设置页调用：委托 [FloatingWindowCoordinator] 管理浮窗生命周期 */
    fun showFloatingKeyboard(): Boolean = floatingCoordinator.show()

    /** F2：悬浮窗关闭按钮（✕）的唯一服务端兜底 */
    fun dismissFloatingWindowAndIme() = floatingCoordinator.dismissWindowAndIme()

    /** 关掉浮窗并把输入法窗口还回正常高度 */
    fun hideFloatingKeyboard(byUser: Boolean = true) = floatingCoordinator.hide(byUser)

    private fun hideFloatingForSessionEnd() = floatingCoordinator.hideForSessionEnd()

    private fun applyLandscapeFloatingPolicy() = floatingCoordinator.applyLandscapePolicy()

    fun isFloatingKeyboardShown(): Boolean = floatingCoordinator.isShown

    private val floatingActive: Boolean get() = floatingCoordinator.isShown

    private fun refreshFloatingConnection() = floatingCoordinator.refreshConnection()

    /** 收候选展开层（同时出栈）：所有收起路径都走这里，栈里不会留一层「已关掉的」 */
    private fun dismissCandidates() {
        candidateBar?.dismissPopup()
        layers.remove(LAYER_CANDIDATES)
    }

    /** 再点同一个入口 = 回键盘 */
    private fun togglePanel(kind: PanelKind) {
        if (panelKind == kind) {
            closePanel()
        } else {
            openPanel(kind)
        }
    }

    /** 当前该露的面板视图（键盘区那块槽位里的三个之一） */
    private fun panelViewFor(kind: PanelKind): View? =
        when (kind) {
            PanelKind.SYMBOL -> symbolPanel
            PanelKind.EMOJI -> emojiPanel
            PanelKind.CLIPBOARD, PanelKind.PHRASE -> panelView
            PanelKind.NONE -> null
        }

    /** 三个面板视图（收起时一起复位） */
    private fun allPanels(): List<View> = listOfNotNull(panelView, symbolPanel, emojiPanel)

    /**
     * 键盘区让位给面板：面板顶到同一块高度。
     *
     * 面板铺满 stage（含顶部槽位）——它们自己的标题栏给左上返回与「收起键盘」，
     * 全输入法每个面板只有一个返回落点，不会出现两个返回钮。
     * 切换 0ms：不做 y / alpha 位移（面板在手指下，动一下就是「不跟手」）。
     */
    private fun openPanel(kind: PanelKind) {
        if (kind == PanelKind.EMOJI && !settings.emojiPanelEnabled) {
            toast("表情面板已关闭")
            return
        }
        if (isFloatingKeyboardShown()) hideFloatingKeyboard(byUser = false)
        val openingOverlay =
            when (kind) {
                PanelKind.CLIPBOARD -> OverlaySurface.CLIPBOARD
                PanelKind.PHRASE -> OverlaySurface.PHRASE
                PanelKind.EMOJI -> OverlaySurface.EMOJI
                PanelKind.SYMBOL -> OverlaySurface.SYMBOL_PANEL
                PanelKind.NONE -> return
            }
        closeOverlaysExcept(openingOverlay, closePanels = false)
        bubbleView?.hide()
        dismissCandidates()
        keyboardView?.visibility = View.GONE
        val target = panelViewFor(kind)
        // 先复位再露出来：上一次收起可能还在动画里，不能带着半透明进来
        for (view in allPanels()) {
            view.animate().cancel()
            view.alpha = 1f
            view.translationY = 0f
            if (view !== target) view.visibility = View.GONE
        }
        if (target === panelView) {
            when (kind) {
                PanelKind.CLIPBOARD -> {
                    panelView?.openClipTab(0)
                    panelView?.refresh()
                }

                PanelKind.PHRASE -> {
                    panelView?.openClipTab(1)
                    panelView?.refresh()
                }

                else -> Unit
            }
        }
        target?.visibility = View.VISIBLE
        // 先认下面板已开再露出来：搜索框可能在 VISIBLE 那一刻就拿到焦点
        panelKind = kind
        syncSlotOverlayState()
        // 表情面板：「最近」为空时落到「笑脸」，不再给用户一屏空白
        if (kind == PanelKind.EMOJI) emojiPanel?.onShown()
        rootView?.let { applySizes(it) }
        // 键盘/面板切换 0ms：面板铺开后立即定格，不做 y/alpha 位移（避免手指下跳与「先矮后高」）
        target?.alpha = 1f
        target?.translationY = 0f
        layers.push(layer(LAYER_PANEL) { closePanel() })
        Timber.d("panel open: ${kind.name} depth=${layers.depth}")
        rootView?.post { logGeometry("panel open:${kind.name}") }
    }

    /**
     * 收起面板：键盘立刻回来（面板是「盖」在键盘上的），直接切换避免高度/内容错位。
     */
    private fun closePanel() {
        layers.remove(LAYER_PANEL)
        if (panelKind == PanelKind.NONE) {
            for (view in allPanels()) {
                view.animate().cancel()
                view.visibility = View.GONE
                view.alpha = 1f
                view.translationY = 0f
            }
            syncSlotOverlayState()
            return
        }
        val closing = panelKind
        val target = panelViewFor(closing)
        panelView?.exitSearchMode()
        panelSearchMode = false
        Timber.d("panel close: ${closing.name}")
        keyboardView?.visibility = View.VISIBLE
        slotBar?.visibility = View.VISIBLE
        panelKind = PanelKind.NONE
        // 必须先把面板设为 GONE，再同步顶槽状态，否则 isFullOverlayOpen() 仍见 VISIBLE 导致顶槽空白
        if (target != null) target.visibility = View.GONE
        for (view in allPanels()) {
            view.animate().cancel()
            view.alpha = 1f
            view.translationY = 0f
            if (view !== target) view.visibility = View.GONE
        }
        syncSlotOverlayState()
        updateSlot()
        val root = rootView
        root?.let { applySizes(it) }
        root?.post { logGeometry("panel close") }
    }

    /**
     * 点完就收面板时延后一点：手指还按在面板上，键盘立刻露出来会让抬手那一下
     * 落到键盘上（实测会多打出一个字母）。120ms 等这次触摸序列走完，用户看不出延迟。
     */
    private fun hideAfterTap() {
        panelView?.postDelayed({ closePanel() }, WanwenSpec.PANEL_CLOSE_DELAY_MS)
    }

    /**
     * 面板里点一个格子 / 「插入」。
     *
     * 符号与表情连点居多，插完留在面板里；剪贴板插一条后收起面板，
     * 让用户直接看见上屏结果、接着打字（[collapse] = true）。
     */
    private fun insertFromPanel(
        text: String,
        collapse: Boolean,
    ) {
        if (inputProfile.logText) {
            Timber.d("panel insert: '$text' collapse=$collapse")
        } else {
            Timber.d("panel insert: len=${text.length} collapse=$collapse")
        }
        if (text.isEmpty()) return
        if (SmartSymbolPair.isPairedToken(text)) {
            commitSymbol(text)
        } else {
            commitText(text)
        }
        if (collapse) hideAfterTap()
    }

    /** 中文 ⇄ 英文：状态在 IME 存活期保持 */
    private fun toggleAscii() {
        val next = AsciiModePolicy.userToggle(AsciiModePolicy.State(ascii = asciiMode, oneShot = asciiOneShot))
        setAsciiMode(next.ascii, oneShot = next.oneShot)
    }

    private fun setAsciiMode(
        value: Boolean,
        oneShot: Boolean,
    ) {
        // 中文全键忘切英文时，点「中/英」保留刚敲的纯英文字母串，无缝转入英文输入态
        val pendingEnglish =
            if (!asciiMode && value && !isT9Active()) {
                val raw = echoBuffer.toString().ifEmpty { composingText }.trim()
                if (raw.isNotEmpty() && raw.all { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' }) {
                    raw
                } else {
                    ""
                }
            } else {
                ""
            }
        asciiMode = value
        asciiOneShot = oneShot && value
        shiftState = ShiftState.OFF
        shiftAutoArmed = false
        // 中英切换是「上一次点 ⇧」的断点：不清零的话，中文态刚点过 ⇧，切到英文第一次点 ⇧
        // 就会被算成双击、直接锁定（主人说的「大小写切换卡住」有一半是这个）
        lastShiftTapMs = 0L
        if (composingShown) {
            if (pendingEnglish.isEmpty()) {
                currentInputConnection?.finishComposingText()
            } else {
                currentInputConnection?.setComposingText("", 1)
            }
            composingShown = false
        }
        discardPendingKeys()
        scope.launch(engineThread) { rime.runOnReady { clearComposition() } }
        composingText = ""
        echoBuffer.setLength(0)
        resetSpatialHints()
        candidates = emptyList()
        candidateStreamGeneration++
        candidateLoadMoreInFlight = false
        highlighted = 0
        hasPrevPage = false
        hasNextPage = false
        englishWord.setLength(0)
        englishComposing.setLength(0)
        spacePeriodGuard.clear()
        englishAutoSpacePending = false
        // 英文态默认回到纯字母态（点选候选后再激活英文词辅助）；中文态回来清空
        englishWordModeActive = false
        syncTouchBias("")
        // 中英切换 = 样本口径换了：待提交样本作废；已学偏移留着，切回来不用重新学
        keyboardView?.clearTouchPending()
        floatingWindow?.clearTouchPending()
        // 英文态没有中文下一词可言：本地预测与词对链一起清掉
        predictionChain.clear()
        commitUndoGuard.clear()
        localPredictions = emptyList()
        engineCandidatesStale = false
        candidateBar?.setPreedit(null)
        floatingWindow?.setPreedit(null)
        if (pendingEnglish.isNotEmpty()) {
            if (englishAssistAllowed()) {
                englishComposing.append(pendingEnglish)
                currentInputConnection?.setComposingText(pendingEnglish, 1)
                composingShown = true
                EnglishSuggester.ensureLoaded(applicationContext)
            } else {
                commitText(pendingEnglish)
            }
        }
        syncEnglishModePill()
        syncCandidatesToUi()
        applyShiftVisual()
        keyboardView?.asciiMode = value
        floatingWindow?.asciiMode = value
        resetT9State()
        if (!inputProfile.numeric) {
            val desired = if (value || !settings.nineKey) lettersLayout() else KeyLayout.t9
            if (keyboardView?.layout !== desired) setLayout(desired)
        }
        if (value && !oneShot && pendingEnglish.isEmpty()) syncEnglishAutoCap()
    }

    /** 英文句首自动大写：非临时英文、开启开关、非敏感/邮箱/URL/数字框时随光标上下文自动亮/灭 ONCE */
    private fun syncEnglishAutoCap() {
        val eligible =
            asciiMode &&
                !asciiOneShot &&
                EnglishTypingAssist.isWordAssistActive(englishWordModeActive, settings.englishAutoCap) &&
                !inputProfile.sensitive &&
                !inputProfile.numeric &&
                !inputProfile.email &&
                !inputProfile.url
        if (!eligible) {
            if (shiftAutoArmed && shiftState == ShiftState.ONCE) {
                shiftState = ShiftState.OFF
                shiftAutoArmed = false
                applyShiftVisual()
            }
            return
        }
        val before = runCatching { currentInputConnection?.getTextBeforeCursor(16, 0)?.toString() }.getOrNull().orEmpty()
        val wantCap = EnglishTypingAssist.shouldAutoCap(before, eligible = true)
        if (wantCap && shiftState == ShiftState.OFF) {
            shiftState = ShiftState.ONCE
            shiftAutoArmed = true
            applyShiftVisual()
        } else if (!wantCap && shiftAutoArmed && shiftState == ShiftState.ONCE) {
            shiftState = ShiftState.OFF
            shiftAutoArmed = false
            applyShiftVisual()
        }
    }

    /**
     * 按 [inputProfile] 摆好键位与中英态：数字框给数字键盘、密码 / 邮箱 / 网址给英文直出，
     * 新的普通文本框回到中文。
     *
     * **顺序是先 layout 再 ascii**：[setAsciiMode] 会清组合串与候选，反着做等于白清一遍。
     * 两项都已经对了就不动——同一个输入框里反复收放键盘，不该每次都把候选清空。
     */
    private fun applyInputProfile(restarting: Boolean = false) {
        // 换输入框 / 换档位：待提交样本作废；已学偏移保留（同一块屏幕上的拇指偏差没变）
        keyboardView?.clearTouchPending()
        floatingWindow?.clearTouchPending()
        val profile = inputProfile
        resetT9State()
        // 密码框自动抑制按键放大气泡，防止旁观窥屏
        keyboardView?.bubbleEnabled = settings.bubbleEnabled && !profile.sensitive
        // 同框 restartInput 保留用户当前的中英态（含临时英文）；真正换框才按档位重置
        val state = AsciiModePolicy.State(ascii = asciiMode, oneShot = asciiOneShot)
        val want = AsciiModePolicy.onFieldStart(state, profile.ascii, restarting)
        val surface =
            ImeSurfaceRouter.resolveBaseSurface(
                numeric = profile.numeric,
                sensitive = profile.sensitive,
                passwordShuffleDigits = settings.passwordShuffleDigits,
                ascii = want.ascii,
                nineKey = settings.nineKey,
            )
        val layout = layoutForSurface(surface, restarting = restarting)
        if (keyboardView?.layout !== layout) setLayout(layout)
        if (asciiMode != want.ascii || asciiOneShot != want.oneShot) {
            setAsciiMode(want.ascii, oneShot = want.oneShot)
        }
        syncEnglishModePill()
        syncRimeSchemaForLayout(keyboardView?.layout ?: layout)
    }

    /**
     * 候选栏里点一条。
     *
     * 显示行里 **本地预测排在引擎候选前面**，序号不能直接喂给引擎：本地那几条必须
     * 按文本直接上屏（引擎里根本没有它们），引擎的那几条要还原成它在引擎页里的序号。
     */
    private fun selectCandidateOnPage(index: Int) {
        cancelNeuralRerank()
        val row = displayRows.getOrNull(index)
        if (row != null && row.quickKind != null) {
            commitQuickUtility(row)
            return
        }
        if (row != null && row.engineIndex == T9_RAW_DIGITS_INDEX) {
            clearT9Input()
            commitToEditor(row.text)
            return
        }
        if (row != null && row.engineIndex == NEURAL_ALT_INDEX) {
            commitNeuralAlt(row.text, searchLimit = 64)
            return
        }
        if (row != null && row.engineIndex < 0) {
            commitLocalPrediction(row.text)
            return
        }
        val engineIndex = row?.engineIndex ?: index
        val expectedText = row?.text
        val global = row?.global == true
        val hadPending = pendingKeyCount.get() > 0
        val pagedSnapshot = hasPrevPage
        if (inputProfile.stats) localStats.onCandidatePicked(engineIndex == 0)
        scope.launch(engineThread) {
            awaitKeyQueueDrained()
            rime.runOnReady {
                // F-01：等队列排空后按期望文本复核索引，防止快打后立刻点候选选到漂移词。
                if (expectedText != null && (hadPending || global || !pagedSnapshot)) {
                    val exact =
                        if (!hadPending) {
                            runCatching { getCandidates(engineIndex, 1).firstOrNull()?.text }.getOrNull()
                        } else {
                            null
                        }
                    if (!hadPending && exact == expectedText) {
                        selectCandidate(engineIndex, global = global)
                    } else {
                        val searchLimit = maxOf(engineIndex + 12, 48)
                        val cur =
                            runCatching { getCandidates(0, searchLimit).toList() }
                                .getOrDefault(emptyList())
                        val verifiedIdx =
                            if (engineIndex in cur.indices && cur[engineIndex].text == expectedText) {
                                engineIndex
                            } else {
                                cur.indexOfFirst { it.text == expectedText }
                            }
                        if (verifiedIdx >= 0) {
                            selectCandidate(verifiedIdx, global = true)
                        } else {
                            Timber.d("stale page candidate click skipped (hadPending=%s)", hadPending)
                        }
                    }
                } else {
                    selectCandidate(engineIndex, global = global)
                }
            }
            if (isT9Active() && !asciiMode) uiHandler.post { syncT9DigitsFromEngine() }
        }
    }

    /**
     * 神经晋升词上屏：优先按文本回查真实引擎候选索引走 `selectCandidate`，
     * 使 `rime_mint.userdb` 正常学习用户词频；长句 N-best 等引擎列表中不存在的项安全回退直出。
     */
    private fun commitNeuralAlt(
        text: String,
        searchLimit: Int = 64,
    ) {
        if (inputProfile.stats) localStats.onCandidatePicked(false)
        scope.launch(engineThread) {
            awaitKeyQueueDrained()
            val found =
                runCatching {
                    rime.runOnReady {
                        val idx = getCandidates(0, searchLimit).indexOfFirst { it.text == text }
                        if (idx >= 0) {
                            selectCandidate(idx, global = true)
                            true
                        } else {
                            false
                        }
                    }
                }.getOrDefault(false)
            if (!found) {
                uiHandler.post {
                    if (composingText.isNotEmpty() || echoBuffer.isNotEmpty()) {
                        commitLocalPrediction(text)
                    }
                }
            }
        }
    }

    /**
     * 点一条**本地预测**上屏：不走引擎——它不是引擎的候选，`selectCandidate` 选不到。
     *
     * 落字之后引擎那份候选属于上一个词（引擎不知道我们刚刚直出了什么），先作废，
     * 等下一次按键引擎重新给候选；这期间候选栏只显示本地的新链。
     */
    private fun commitLocalPrediction(word: String) {
        if (englishComposingActive()) {
            commitEnglishSuggestion(word)
            return
        }
        if (inputProfile.logText) Timber.d("local predict commit: '$word'")
        val emailAction = localEmailActions[word]
        if (asciiMode && emailAction == null) {
            commitEnglishSuggestion(word)
            return
        }
        // alpha79.3：点选上下文「纠错」候选时清掉当前误触组合串，避免错拼污染词-拼音映射
        if (composingText.isNotEmpty() || echoBuffer.isNotEmpty()) {
            discardPendingKeys()
            scope.launch(engineThread) { rime.runOnReady { clearComposition() } }
            composingText = ""
            echoBuffer.setLength(0)
            if (isT9Active()) t9State.reset()
            resetSpatialHints()
        }
        candidates = emptyList()
        candidateStreamGeneration++
        candidateLoadMoreInFlight = false
        highlighted = 0
        hasPrevPage = false
        hasNextPage = false
        engineCandidatesStale = true
        if (emailAction != null) {
            emailDomainSource.record(emailAction)
            if (inputProfile.logText) Timber.d("email suffix commit: '${emailAction.insertText}'")
            commitToEditor(emailAction.insertText)
        } else {
            commitToEditor(word)
        }
    }

    /**
     * 点快捷工具行：rq/sj 先清掉中文组合串再直出日期/时间；四则运算删掉光标前算式再上屏结果。
     */
    private fun commitQuickUtility(row: DisplayRow) {
        val kind = row.quickKind ?: return
        val ic = currentInputConnection
        if (kind == QuickUtilityKind.CALC && row.quickExpressionLength > 0 && ic != null) {
            val tail =
                runCatching { ic.getTextBeforeCursor(row.quickExpressionLength, 0)?.toString() }.getOrNull()
            if (tail != null && tail.endsWith("=")) {
                ic.deleteSurroundingText(row.quickExpressionLength, 0)
            }
        }
        if (composingText.isNotEmpty() || echoBuffer.isNotEmpty()) {
            discardPendingKeys()
            scope.launch(engineThread) { rime.runOnReady { clearComposition() } }
        }
        if (inputProfile.logText) Timber.d("quick utility commit: kind=${kind.name} '${row.text}'")
        commitToEditor(row.text)
    }

    private fun changePage(backward: Boolean) {
        scope.launch(engineThread) {
            rime.runOnReady { changeCandidatePage(backward) }
        }
    }

    /**
     * 候选栏横向流式追加：只向引擎取下一段全局候选拼在尾部，不动 RIME 当前页，
     * 因此 CandidateBar 保留 scrollX；展开网格仍独立走 requestExpandedCandidates。
     */
    private fun loadMoreCandidates(batchSize: Int = 20): Boolean {
        if (hasPrevPage || candidateLoadMoreInFlight || !hasNextPage || candidates.isEmpty()) return false
        if (candidates.size >= CANDIDATE_STREAM_LIMIT) return false
        candidateLoadMoreInFlight = true
        val generation = candidateStreamGeneration
        val offset = candidates.size
        val count = minOf(batchSize.coerceAtLeast(1), CANDIDATE_STREAM_LIMIT - offset)
        scope.launch(engineThread) {
            val list =
                runCatching { rime.runOnReady { getCandidates(offset, count).toList() } }
                    .getOrDefault(emptyList())
            uiHandler.post {
                if (generation != candidateStreamGeneration) return@post
                candidateLoadMoreInFlight = false
                if (list.isEmpty()) {
                    hasNextPage = false
                } else {
                    candidates = candidates + list
                    hasNextPage = list.size >= count && candidates.size < CANDIDATE_STREAM_LIMIT
                }
                syncCandidatesToUi(preserveScroll = true)
            }
        }
        return true
    }

    /**
     * 展开层要一段候选：`getCandidates(offset, count)` 取的是**从全局第 offset 条起**的
     * `count` 条（`getCandidates` 内部走 `rime_candidate_list_from_index`，没有条数上限），
     * 与候选栏的「页内序号」不是一回事，所以上屏走 [selectCandidateGlobal]。
     *
     * - `offset = 0`：首次展开，建弹层（[CandidateBar.submitExpanded]）；
     * - `offset > 0`：滚到底后追加的一段（[CandidateBar.appendExpanded]）。
     */
    private fun requestExpandedCandidates(
        offset: Int,
        count: Int,
    ) {
        if (count <= 0 || offset < 0) return
        // 调试闸门（与 wanwen_debug_dump 同一套 Settings.Global 开关）：把**首段**夹到 N 条。
        // 只对 offset=0 生效——追加段的「返回条数 == 请求条数」判到底逻辑不能被它改写。
        val debugLimit =
            runCatching { Settings.Global.getInt(contentResolver, EXPAND_LIMIT_KEY, 0) }.getOrDefault(0)
        val effective = if (offset == 0 && debugLimit > 0) minOf(count, debugLimit) else count
        // 首段要带上候选栏里已经显示的本地预测（展开层不能比收起时少几条）；
        // 追加段按独立维护的引擎原始游标继续往后取，避免文本去重后停在原 offset 重复拉取。
        val gen: Long
        val local: List<String>
        val localLearned: Set<String>
        val localLearnedSyms: Set<String>
        val engineOffset: Int
        val seenSnapshot: HashSet<String>
        val t9ActiveSnapshot: Boolean
        val t9LockSnapshot: List<String>
        val demotedSnapshot: Set<String>
        val promotedGramSnapshot: String?
        val promotedAltSnapshot: String?
        val promotedTierSnapshot: NeuralRerankPolicy.NeuralTier
        val tailGramSnapshot: String?
        val tailOrderSnapshot: List<String>
        val hasGrammarSnapshot: Boolean
        val bigramSnapshot: List<com.osfans.trime.wanwen.predict.ScoredNext>
        val trigramSnapshot: List<com.osfans.trime.wanwen.predict.ScoredNext>
        val predPromotedSnapshot: String?
        val predTailSnapshot: List<String>
        val predFreeSnapshot: List<String>
        val predPunctSnapshot: List<NeuralRerankPolicy.NeuralPunct>
        if (offset == 0) {
            expandGeneration++
            gen = expandGeneration
            val localRes = currentLocalPredictionResult()
            local = localRes.words
            localLearned = localRes.learnedWords
            localLearnedSyms = localRes.learnedSymbols
            engineOffset = 0
            seenSnapshot = HashSet()
            t9ActiveSnapshot = isT9Active()
            t9LockSnapshot = if (t9ActiveSnapshot) activeT9Locks() else emptyList()
            demotedSnapshot = localBigram.demotedSnapshot()
            hasGrammarSnapshot = hasGrammarModelCached
            val curRaw = echoBuffer.toString().ifEmpty { composingText }
            val curConfirmed = NeuralRerankPolicy.splitConfirmedPreedit(composingText).first
            val curCompPrefix = NeuralRerankPolicy.mergeContextWithConfirmed(currentContextPrefix, curConfirmed)
            val compNeuralOk =
                settings.neuralRerank && !asciiMode && local.isEmpty() &&
                    curRaw.isNotEmpty() && curCompPrefix == neuralPromotedPrefix
            promotedGramSnapshot =
                if (compNeuralOk && neuralPromotedGram != null && neuralPromotedAlt != null && curRaw == neuralPromotedRaw) {
                    neuralPromotedGram
                } else {
                    null
                }
            promotedAltSnapshot = if (promotedGramSnapshot != null) neuralPromotedAlt else null
            promotedTierSnapshot = neuralPromotedTier
            tailGramSnapshot =
                if (compNeuralOk && curRaw == neuralTailRaw && neuralTailGram != null && neuralTailOrder.size >= 2) {
                    neuralTailGram
                } else {
                    null
                }
            tailOrderSnapshot = if (tailGramSnapshot != null) neuralTailOrder else emptyList()
            if (!hasGrammarSnapshot && local.isEmpty() && !t9ActiveSnapshot) {
                val history = predictionChain.history()
                val prev = history.lastOrNull()
                val prev1 = if (history.size >= 2) history[history.size - 2] else null
                bigramSnapshot = if (prev != null) localBigram.topNextScored(prev, 12) else emptyList()
                trigramSnapshot =
                    if (prev1 != null && prev != null) localBigram.topNextTrigramScored(prev1, prev, 8) else emptyList()
            } else {
                bigramSnapshot = emptyList()
                trigramSnapshot = emptyList()
            }
            val predValid =
                settings.neuralRerank && settings.neuralPredictionEnabled &&
                    !asciiMode && composingText.isEmpty() &&
                    localEmailActions.isEmpty() &&
                    neuralPredBaseFirst != null && local.firstOrNull().orEmpty() == neuralPredBaseFirst &&
                    currentContextPrefix == neuralPredPrefix &&
                    (neuralPredBaseFirst.isNullOrEmpty() || neuralPredBaseFirst !in demotedSnapshot)
            predFreeSnapshot =
                if (predValid && neuralFreePreds.isNotEmpty()) {
                    neuralFreePreds.filter { it !in demotedSnapshot }
                } else {
                    emptyList()
                }
            predPunctSnapshot =
                if (predValid && neuralPredPuncts.isNotEmpty()) {
                    neuralPredPuncts.filter { it.symbol !in demotedSnapshot }
                } else {
                    emptyList()
                }
            predPromotedSnapshot =
                if (predValid && predFreeSnapshot.isEmpty() && neuralPredPromoted != null &&
                    neuralPredPromoted in local && neuralPredPromoted !in demotedSnapshot
                ) {
                    neuralPredPromoted
                } else {
                    null
                }
            predTailSnapshot = if (predValid && predFreeSnapshot.isEmpty() && neuralPredTailOrder.size >= 2) neuralPredTailOrder else emptyList()
        } else {
            if (offset != expandRows.size) return
            gen = expandGeneration
            local = emptyList()
            localLearned = emptySet()
            localLearnedSyms = emptySet()
            engineOffset = expandEngineCursor
            seenSnapshot = expandRows.mapTo(HashSet(expandRows.size)) { it.text }
            t9ActiveSnapshot = isT9Active()
            t9LockSnapshot = if (t9ActiveSnapshot) activeT9Locks() else emptyList()
            demotedSnapshot = localBigram.demotedSnapshot()
            promotedGramSnapshot = null
            promotedAltSnapshot = null
            promotedTierSnapshot = NeuralRerankPolicy.NeuralTier.HIGH
            tailGramSnapshot = null
            tailOrderSnapshot = emptyList()
            hasGrammarSnapshot = hasGrammarModelCached
            bigramSnapshot = emptyList()
            trigramSnapshot = emptyList()
            predPromotedSnapshot = null
            predTailSnapshot = emptyList()
            predFreeSnapshot = emptyList()
            predPunctSnapshot = emptyList()
        }
        Timber.d("expand request: offset=$offset count=$effective engine=$engineOffset local=${local.size}")
        scope.launch(engineThread) {
            val list =
                runCatching { rime.runOnReady { getCandidates(engineOffset, effective).toList() } }
                    .getOrDefault(emptyList())
            Timber.d("expand segment: offset=$offset requested=$effective got=${list.size}")
            // 本段的行：首段把本地预测排在最前并按文本去重；追加段基于主线程拍下的快照去重，保留引擎 comment
            var rows = ArrayList<DisplayRow>(list.size + local.size)
            if (offset == 0) {
                var orderedLocal =
                    when {
                        predFreeSnapshot.isNotEmpty() -> {
                            NeuralRerankPolicy.mergeFreePredictions(local, predFreeSnapshot, localLearned)
                        }

                        predPromotedSnapshot != null && local.isNotEmpty() && local.first() != predPromotedSnapshot && predPromotedSnapshot in local -> {
                            NeuralRerankPolicy.promoteToTop(local, predPromotedSnapshot) { it }
                        }

                        else -> {
                            local
                        }
                    }
                if (predFreeSnapshot.isEmpty() && predTailSnapshot.size >= 2 && orderedLocal.size >= 3) {
                    orderedLocal =
                        NeuralRerankPolicy.applyTailOrder(
                            rows = orderedLocal,
                            tailOrder = predTailSnapshot,
                            textOf = { it },
                            protectedTopCount = if (predPromotedSnapshot != null) 2 else 1,
                        )
                }
                val (punctMergedLocal, promotedPunct) =
                    NeuralRerankPolicy.applyNeuralPunctuation(
                        orderedLocal = orderedLocal,
                        neuralPuncts = predPunctSnapshot,
                        learnedSymbols = localLearnedSyms,
                        hasFreeWords = predFreeSnapshot.isNotEmpty(),
                    )
                orderedLocal = punctMergedLocal
                val badgePred = predFreeSnapshot.firstOrNull() ?: promotedPunct ?: predPromotedSnapshot
                for (word in orderedLocal) {
                    if (seenSnapshot.add(word)) {
                        rows += DisplayRow(word, if (badgePred != null && word == badgePred) NEURAL_PRED_INDEX else -1)
                    }
                }
            }
            list.forEachIndexed { i, candidate ->
                if (seenSnapshot.add(candidate.text)) {
                    rows += DisplayRow(candidate.text, engineOffset + i, candidate.comment.trim())
                }
            }
            if (t9LockSnapshot.isNotEmpty()) {
                rows = ArrayList(T9RailLock.filterByLockedSyllables(rows, t9LockSnapshot) { it.comment })
            }
            if (offset == 0 && !hasGrammarSnapshot && local.isEmpty() && !t9ActiveSnapshot && rows.size > 1) {
                rows =
                    ArrayList(
                        candidateReranker.rerankScored(
                            items = rows,
                            textOf = { it.text },
                            bigramTop = bigramSnapshot,
                            trigramTop = trigramSnapshot,
                            hasGrammarModel = false,
                            externalDemoted = demotedSnapshot,
                        ),
                    )
            } else if (rows.size > 1 && demotedSnapshot.isNotEmpty()) {
                rows =
                    ArrayList(
                        candidateReranker.applyDemotions(
                            items = rows,
                            textOf = { it.text },
                            externalDemoted = demotedSnapshot,
                            topWindow = rows.size,
                        ),
                    )
            }
            if (offset == 0 && (promotedAltSnapshot != null || tailOrderSnapshot.isNotEmpty())) {
                val (overlaid, _) =
                    NeuralRerankPolicy.applyNeuralOverlay(
                        rows = rows,
                        promotedGram = promotedGramSnapshot,
                        promotedAltRow =
                            promotedAltSnapshot?.let { alt ->
                                DisplayRow(alt, NEURAL_ALT_INDEX, rows.firstOrNull { it.text == alt }?.comment.orEmpty())
                            },
                        promotedTier = promotedTierSnapshot,
                        tailGram = tailGramSnapshot,
                        tailOrder = tailOrderSnapshot,
                        demotedWords = demotedSnapshot,
                        textOf = { it.text },
                        isAltRow = { it.engineIndex == NEURAL_ALT_INDEX },
                        isCorrectionRow = { it.engineIndex == -1 && it.comment == "纠错" },
                    )
                if (overlaid !== rows) rows = ArrayList(overlaid)
            }
            val nextEngineCursor = engineOffset + list.size
            // 是否还有后续候选按引擎原始返回条数判定，避免文本去重后误判“已到底”
            val engineHasMore = effective > 0 && list.size >= effective
            // 首段：第一页时 highlighted 就是全局序号；翻过页就不知道页首偏移，宁可不标
            val selected = if (offset == 0 && !hasPrevPage) highlightIn(rows, list) else -1
            // 弹层必须在界面线程建（PopupWindow / 动画器都只能在 Looper 线程跑）
            candidateBar?.post {
                if (gen != expandGeneration) return@post
                if (offset == 0) {
                    expandRows = rows
                    expandEngineCursor = nextEngineCursor
                    candidateBar?.submitExpanded(
                        rows.map {
                            val uiComment = if (t9ActiveSnapshot) T9RailLock.uiCommentForT9(it.comment) else it.comment
                            CandidateProto(it.text, uiComment, "")
                        },
                        selected,
                        hasMore = engineHasMore,
                    )
                } else {
                    if (offset != expandRows.size) return@post
                    expandRows = expandRows + rows
                    expandEngineCursor = nextEngineCursor
                    candidateBar?.appendExpanded(
                        offset,
                        rows.map {
                            val uiComment = if (t9ActiveSnapshot) T9RailLock.uiCommentForT9(it.comment) else it.comment
                            CandidateProto(it.text, uiComment, "")
                        },
                        count,
                        hasMore = engineHasMore,
                    )
                }
            }
        }
    }

    /**
     * 展开层里点一条：序号是**展开层累积表的全局序号**（本地预测在最前面），
     * 同样要先换算——本地那几条直接上屏，其余还原成引擎的全局序号。
     */
    private fun selectCandidateGlobal(index: Int) {
        cancelNeuralRerank()
        if (index < 0) return
        val row = expandRows.getOrNull(index)
        if (row != null && row.engineIndex == NEURAL_ALT_INDEX) {
            commitNeuralAlt(row.text, searchLimit = maxOf(expandRows.size + 12, 64))
            return
        }
        if (row != null && row.engineIndex < 0) {
            commitLocalPrediction(row.text)
            return
        }
        val engineIndex = row?.engineIndex ?: index
        val expectedText = row?.text
        val hadPending = pendingKeyCount.get() > 0
        if (inputProfile.stats) localStats.onCandidatePicked(engineIndex == 0)
        scope.launch(engineThread) {
            awaitKeyQueueDrained()
            rime.runOnReady {
                // F-01：展开层点击同样复核期望文本，防止快打队列排空后全局索引漂移。
                if (expectedText != null) {
                    val exact = runCatching { getCandidates(engineIndex, 1).firstOrNull()?.text }.getOrNull()
                    if (exact == expectedText) {
                        selectCandidate(engineIndex, global = true)
                    } else {
                        val searchLimit = maxOf(engineIndex + 12, 64)
                        val found =
                            runCatching { getCandidates(0, searchLimit).indexOfFirst { it.text == expectedText } }
                                .getOrDefault(-1)
                        if (found >= 0) {
                            selectCandidate(found, global = true)
                        } else {
                            Timber.d("stale global candidate click skipped (hadPending=%s)", hadPending)
                        }
                    }
                } else {
                    selectCandidate(engineIndex, global = true)
                }
            }
            if (isT9Active() && !asciiMode) uiHandler.post { syncT9DigitsFromEngine() }
        }
    }

    /** 长按候选词动作：以词定字（首字 / 末字）或删除用户词 / 联想词 */
    private fun handleCandidateLongPressAction(
        index: Int,
        action: CandidateAction,
        global: Boolean,
    ) {
        val row = (if (global) expandRows else displayRows).getOrNull(index) ?: return
        when (action) {
            CandidateAction.FIRST_CHAR, CandidateAction.LAST_CHAR -> {
                val text = row.text
                if (text.isEmpty()) return
                val ch =
                    if (action == CandidateAction.FIRST_CHAR) {
                        String(Character.toChars(text.codePointAt(0)))
                    } else {
                        String(Character.toChars(Character.codePointBefore(text, text.length)))
                    }
                if (composingText.isNotEmpty() || echoBuffer.isNotEmpty()) {
                    scope.launch(engineThread) { rime.runOnReady { clearComposition() } }
                }
                commitLocalPrediction(ch)
            }

            CandidateAction.DELETE -> {
                val prev = predictionChain.last
                val localRemoved = prev != null && localBigram.remove(prev, row.text)
                val localDemoted = localBigram.demote(row.text)
                val rerankerForgot = candidateReranker.forget(row.text)
                persistWordPinyinsIfDirty()
                if (row.engineIndex >= 0) {
                    val idx = row.engineIndex
                    scope.launch(engineThread) {
                        val ok = runCatching { rime.runOnReady { deleteCandidate(idx, global) } }.getOrDefault(false)
                        uiHandler.post {
                            syncCandidatesToUi()
                            val msg =
                                when {
                                    ok -> "已删除「${row.text}」"
                                    localRemoved || rerankerForgot -> "已移出常用记忆「${row.text}」"
                                    else -> "已降权「${row.text}」"
                                }
                            toast(msg)
                        }
                    }
                } else {
                    val localRes = currentLocalPredictionResult()
                    localPredictions = localRes.words
                    localLearnedPredictions = localRes.learnedWords
                    localLearnedSymbols = localRes.learnedSymbols
                    syncCandidatesToUi()
                    toast(if (localRemoved || localDemoted || rerankerForgot) "已移出联想「${row.text}」" else "无法删除「${row.text}」")
                }
            }
        }
    }

    /** 将学习到的词-拼音映射异步原子落盘（仅脏数据时写盘，零主线程阻塞） */
    private fun persistWordPinyinsIfDirty() {
        if (!::wordPinyinFile.isInitialized || !candidateReranker.consumeDirty()) return
        val payload = candidateReranker.encodeWordPinyins()
        val target = wordPinyinFile
        scope.launch(Dispatchers.IO) {
            runCatching {
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeText(payload, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(payload, Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    // ---- 部署失败提示条（屏 08）----

    private fun onDeployState(state: RimeMessage.DeployMessage.State) {
        when (state) {
            // 进度条由 daemon 的共用状态驱动（见 onDeployProgress）：这里只记一笔
            RimeMessage.DeployMessage.State.Start -> {
                Timber.i("Rime deploy: start")
                DeployRecovery.begin(deployBuildDir())
            }

            RimeMessage.DeployMessage.State.Success -> {
                Timber.i("Rime deploy: success")
                DeployRecovery.finish(deployBuildDir())
                deployFailed = false
                applyDeployState()
            }

            RimeMessage.DeployMessage.State.Failure -> {
                Timber.w("Rime deploy: failure")
                deployFailed = true
                applyDeployState()
            }
        }
    }

    /**
     * 部署进度（不论谁发起）：候选栏换成「正在准备词库…」+ 不确定进度条。
     *
     * 部署完成后候选栏要立刻按新语料重画——`syncCandidatesToUi` 顺带把顶栏互斥也算一遍。
     */
    private fun onDeployProgress(active: Boolean) {
        if (deployProgressShown == active) return
        deployProgressShown = active
        candidateBar?.setDeploying(active)
        floatingWindow?.setDeploying(active)
        updateSlot()
        if (!active) {
            // 部署结束（含重新部署/词库热更）exitRime()/startRime(true) 会重建引擎会话，
            // 无条件重新落实当前布局对应方案与 ascii_mode=false（不能只看 pendingSchemaId）。
            val target = pendingSchemaId ?: activeRimeSchema.ifEmpty {
                if (keyboardView?.layout === KeyLayout.t9) ConfigEngine.T9_SCHEMA_ID else WanwenSpec.DEFAULT_SCHEMA_ID
            }
            val layout = if (target == ConfigEngine.T9_SCHEMA_ID) KeyLayout.t9 else lettersLayout()
            activeRimeSchema = ""
            pendingSchemaId = target
            syncRimeSchemaForLayout(layout)
            syncCandidatesToUi()
        }
        Timber.d("deploy progress: $active")
    }

    /** 失败且没被关掉时才占高度；成功路径上整块 GONE，候选栏上方一像素都不多 */
    private fun applyDeployState() {
        deployBanner?.visibility = if (deployFailed && !bannerDismissed) View.VISIBLE else View.GONE
        candidateBar?.setPlaceholder(if (deployFailed) "词库未就绪" else null)
    }

    private fun retryDeploy() {
        deployFailed = false
        bannerDismissed = false
        applyDeployState()
        scope.launch(engineThread) { rime.runOnReady { deploy() } }
    }

    private fun dismissDeployBanner() {
        bannerDismissed = true
        applyDeployState()
    }

    // ---- 引擎消息 ----

    private fun onRimeMessage(message: RimeMessage<*>) {
        when (message) {
            is RimeMessage.CommitTextMessage -> commitToEditor(message.data.text)

            is RimeMessage.CompositionMessage -> {
                composingText = message.data.preedit ?: ""
                applyComposing(composingText)
            }

            is RimeMessage.PagedCandidatesMessage -> {
                if (!EchoStaleGuard.shouldApplyEngineCandidates(pendingKeyCount.get())) {
                    Timber.d("stale paged candidates skipped: pending=%d", pendingKeyCount.get())
                    return
                }
                candidates = message.data.candidates.toList()
                candidateStreamBase = candidates.size
                candidateStreamGeneration++
                candidateLoadMoreInFlight = false
                highlighted = message.data.highlighted
                hasPrevPage = message.data.hasPrevPage
                hasNextPage = message.data.hasNextPage
                // 引擎重新给了候选：本地直出上屏造成的那份过期候选可以退场了
                engineCandidatesStale = false
                syncCandidatesToUi()
                if (composingText.isNotEmpty() || candidates.isNotEmpty()) {
                    maybeScheduleNeuralRerank(candidates.firstOrNull()?.text)
                }
            }

            is RimeMessage.BulkCandidatesMessage -> {
                if (!EchoStaleGuard.shouldApplyEngineCandidates(pendingKeyCount.get())) {
                    Timber.d("stale bulk candidates skipped: pending=%d", pendingKeyCount.get())
                    return
                }
                candidates = message.data.candidates.toList()
                candidateStreamBase = candidates.size
                candidateStreamGeneration++
                candidateLoadMoreInFlight = false
                highlighted = message.data.highlighted
                hasPrevPage = false
                hasNextPage = false
                engineCandidatesStale = false
                syncCandidatesToUi()
                if (composingText.isNotEmpty() || candidates.isNotEmpty()) {
                    maybeScheduleNeuralRerank(candidates.firstOrNull()?.text)
                }
            }

            // 引擎的 schema 消息直接忽略：输入界面不显示任何方案标识
            is RimeMessage.SchemaMessage -> Unit

            is RimeMessage.KeyMessage -> forwardKeyToEditor(message.data)

            is RimeMessage.DeployMessage -> onDeployState(message.data)

            else -> Unit
        }
    }

    /**
     * 组合串写进编辑框（行内，带下划线），**同时**在候选行左侧显示这几个字母。
     *
     * 那一行高度恒为 52dp：组合中出现、上屏后清空，键盘顶边一像素都不动。
     */
    /**
     * 本地回显缓冲：按键按下**立刻**把字母画到拼音行，不等引擎。
     *
     * 为什么要它：引擎一次按键在这台机器上要 25–163ms（core translator 本身），
     * 等它回来再刷新，手指已经离开、看起来就是「不跟手」。其它输入法（小企鹅 / 微信）
     * 都是先本地回显、引擎结果回来再替换。这里只动**显示**，不动编辑框里的组合串
     * （那仍由引擎的 preedit 决定），所以不会出现「多打一个字母」。
     */
    private val echoBuffer = StringBuilder()

    /** 九键模式下把数字 preedit 格式化成拼音显示；26 键/英文态原样返回 */
    private fun formatDisplayPreedit(
        raw: String,
        topCandidateComment: String? = null,
    ): String =
        if (isT9Active() && !asciiMode && raw.isNotEmpty()) {
            T9PreeditFormatter.format(raw, topCandidateComment, activeT9Locks())
        } else {
            raw
        }

    /** 按键立即回显一个字母（仅中文态；英文态本来就直出）。[rimeKeySym] 是 ASCII/RIME keysym，不是 Android KeyEvent keyCode */
    private fun echoLetter(rimeKeySym: Int) {
        if (rimeKeySym !in 0x20..0x7E) return
        echoBuffer.append(rimeKeySym.toChar())
        val text = echoBuffer.toString()
        val display = formatDisplayPreedit(text)
        candidateBar?.lastTypingTapAtMs = SystemClock.uptimeMillis()
        candidateBar?.setPreedit(display)
        floatingWindow?.setPreedit(display)
        updateSlot()
        // 本地回显先于引擎结果：偏置跟着回显走，按键当下就能感到「下一个字母更好按」
        syncTouchBias(text)
    }

    /** 退格时同步缩回回显，避免「删了字拼音还在」 */
    private fun echoBackspace() {
        if (echoBuffer.isEmpty()) return
        echoBuffer.setLength(echoBuffer.length - 1)
        val text = echoBuffer.toString()
        val display = formatDisplayPreedit(text)
        candidateBar?.setPreedit(display.ifEmpty { null })
        floatingWindow?.setPreedit(display.ifEmpty { null })
        updateSlot()
        syncTouchBias(text)
    }

    /**
     * 动态偏置（实验）：把「开不开 / 这个输入框许不许 / 这串拼音偏向哪些字母」推给键盘。
     *
     * 三条口径：
     * - 只在**中文普通文本框**生效：英文态、数字键位、密码 / 敏感框、URL / email
     *   （后两者在 [InputProfile] 里已经是 `ascii = true`）一律清掉偏置；
     * - 开关关着时推全 0 + `enabled = false`，手势层走旧路径——手感与不开这个实验完全一致；
     * - 同一串不重算：候选行每帧都会被刷新，但偏置只跟组合串有关。
     */
    private fun updateEnglishWordAfterCommit(text: String) {
        if (!asciiMode) {
            englishWord.setLength(0)
            return
        }
        val allLetters = text.isNotEmpty() && text.all { it in 'a'..'z' || it in 'A'..'Z' }
        if (!allLetters) {
            englishWord.setLength(0)
            return
        }
        for (c in text) {
            englishWord.append(c.lowercaseChar())
            if (englishWord.length > EnglishBiasCalculator.MAX_TAIL_LETTERS) {
                englishWord.deleteCharAt(0)
            }
        }
    }

    private fun removeEnglishLetter() {
        if (englishWord.isNotEmpty()) englishWord.setLength(englishWord.length - 1)
    }

    // ---- T3.4 退格左滑快删（组合态清串 / 非组合态选区预览删除）----

    private fun handleDeleteSwipe(
        phase: BackspaceSwipePhase,
        steps: Int,
        cancelled: Boolean,
    ) {
        if (!settings.backspaceSwipeDelete) {
            if (phase == BackspaceSwipePhase.CANCEL || phase == BackspaceSwipePhase.COMMIT) {
                cancelDeleteSwipe(restoreSelection = phase == BackspaceSwipePhase.CANCEL)
            }
            return
        }
        when (phase) {
            BackspaceSwipePhase.START -> beginDeleteSwipe()
            BackspaceSwipePhase.UPDATE -> updateDeleteSwipe(steps, cancelled)
            BackspaceSwipePhase.COMMIT -> commitDeleteSwipe()
            BackspaceSwipePhase.CANCEL -> cancelDeleteSwipe(restoreSelection = true)
        }
    }

    private fun beginDeleteSwipe() {
        val ic = currentInputConnection
        deleteSwipeActive = true
        deleteSwipeSelected = 0
        deleteSwipeT9 = isT9Active() && t9State.isNotEmpty
        deleteSwipeComposing =
            deleteSwipeT9 || (!asciiMode && (composingText.isNotEmpty() || echoBuffer.isNotEmpty()))
        deleteSwipeBefore = ""
        if (deleteSwipeComposing || ic == null) return
        val et = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull() ?: return
        if (et.selectionStart < 0 || et.selectionEnd < 0) return
        val start = et.startOffset + et.selectionStart
        val end = et.startOffset + et.selectionEnd
        deleteSwipeOrigStart = start
        deleteSwipeOrigEnd = end
        deleteSwipeAnchorLeft = minOf(start, end)
        deleteSwipeAnchorRight = maxOf(start, end)
        deleteSwipeBefore =
            runCatching { ic.getTextBeforeCursor(512, 0)?.toString() }.getOrNull().orEmpty()
    }

    private fun updateDeleteSwipe(
        steps: Int,
        cancelled: Boolean,
    ) {
        if (!deleteSwipeActive || deleteSwipeComposing) return
        val ic = currentInputConnection ?: return
        if (cancelled || steps <= 0) {
            deleteSwipeSelected = 0
            runCatching { ic.setSelection(deleteSwipeOrigStart, deleteSwipeOrigEnd) }
            return
        }
        val count = GraphemeSelection.countBefore(deleteSwipeBefore, steps)
        deleteSwipeSelected = count
        val left = (deleteSwipeAnchorLeft - count).coerceAtLeast(0)
        runCatching { ic.setSelection(left, deleteSwipeAnchorRight) }
    }

    private fun commitDeleteSwipe() {
        if (!deleteSwipeActive) return
        deleteSwipeActive = false
        if (deleteSwipeComposing) {
            val wasT9 = deleteSwipeT9
            deleteSwipeComposing = false
            deleteSwipeT9 = false
            if (wasT9) clearT9Input() else clearCompositionForDelete()
            return
        }
        val ic = currentInputConnection
        val count = deleteSwipeSelected
        deleteSwipeSelected = 0
        if (ic != null && count > 0) {
            val deletedText =
                if (!inputProfile.sensitive && count >= 2 && deleteSwipeBefore.length >= count) {
                    deleteSwipeBefore.takeLast(count)
                } else {
                    null
                }
            val deleted = runCatching { ic.commitText("", 1) }.isSuccess
            if (!deleted) runCatching { ic.deleteSurroundingText(count, 0) }
            if (predictionChain.onBackspace(hasComposition = false)) {
                clearPredictionsAfterBackspace()
            }
            syncCandidatesToUi()
            if (!deletedText.isNullOrEmpty()) {
                deleteSwipeUndoText = deletedText
                clipboardCoordinator.showDeleteSwipeUndo(deletedText)
            }
        }
    }

    private fun cancelDeleteSwipe(restoreSelection: Boolean) {
        if (!deleteSwipeActive) return
        deleteSwipeActive = false
        if (restoreSelection && !deleteSwipeComposing) {
            currentInputConnection?.let { ic ->
                runCatching { ic.setSelection(deleteSwipeOrigStart, deleteSwipeOrigEnd) }
            }
        }
        deleteSwipeSelected = 0
        deleteSwipeComposing = false
        deleteSwipeT9 = false
    }

    /** 组合态退格左滑松手：一次清空当前组合拼音与候选，随后回落普通输入态 */
    private fun clearCompositionForDelete() {
        val ic = currentInputConnection
        if (composingShown) {
            ic?.finishComposingText()
            composingShown = false
        }
        discardPendingKeys()
        scope.launch(engineThread) { rime.runOnReady { clearComposition() } }
        composingText = ""
        echoBuffer.setLength(0)
        resetSpatialHints()
        candidates = emptyList()
        candidateStreamGeneration++
        candidateLoadMoreInFlight = false
        highlighted = 0
        hasPrevPage = false
        hasNextPage = false
        if (predictionChain.onBackspace(hasComposition = true)) {
            clearPredictionsAfterBackspace()
        }
        candidateBar?.setPreedit(null)
        floatingWindow?.setPreedit(null)
        updateSlot()
        syncCandidatesToUi()
        syncTouchBias("")
        Timber.d("composition cleared by backspace swipe")
    }

    private fun pushTypingContext() {
        val composingActive =
            composingText.isNotEmpty() || echoBuffer.isNotEmpty() || t9State.isNotEmpty
        val t9 = isT9Active()
        val t9Composing = t9 && t9State.isNotEmpty
        val wordLen = if (asciiMode) englishWord.length else 0
        keyboardView?.applyTypingContext(composingActive, asciiMode, wordLen, t9, t9Composing)
        floatingWindow?.applyTypingContext(composingActive, asciiMode, wordLen, t9, t9Composing)
    }

    /**
     * 动态偏置：仅服务 **26 键**！
     * - 九键完全关闭热区偏置与落点学习（右侧退格/重输防火墙仍常驻生效）；
     * - 英文纯字母 / 网址模式（`!englishAssistAllowed()`）关闭 `EnglishBiasCalculator` 字母先验，
     *   仅在非敏感/非数字框保留个人物理落点校准；
     * - 开关关着 / 数字·密码框：推全 0 + 关闭。
     */
    private fun syncTouchBias(preedit: String = composingText) {
        pushTypingContext()
        val on = settings.touchBias
        val t9 = isT9Active()
        if (t9) {
            val key = "t9:off"
            if (touchBiasKey != key) {
                touchBiasKey = key
                keyboardView?.applyTouchBias(false, false, PinyinBiasCalculator.NONE, PointerTracker.NO_DIGIT_BIAS)
                floatingWindow?.applyTouchBias(false, false, PinyinBiasCalculator.NONE, PointerTracker.NO_DIGIT_BIAS)
            }
            return
        }
        if (on && asciiMode && !inputProfile.numeric && !inputProfile.sensitive) {
            val assistOn = englishAssistAllowed()
            val prefix =
                if (assistOn) {
                    if (englishComposing.isNotEmpty()) {
                        englishComposing.toString().lowercase().takeLast(EnglishBiasCalculator.MAX_TAIL_LETTERS)
                    } else {
                        englishWord.toString()
                    }
                } else {
                    ""
                }
            val key = if (assistOn) "en:$prefix" else "en:raw"
            if (touchBiasKey != key) {
                touchBiasKey = key
                val bias = if (assistOn) englishBias.computeBias(prefix) else PinyinBiasCalculator.NONE
                keyboardView?.applyTouchBias(true, true, bias, PointerTracker.NO_DIGIT_BIAS)
                floatingWindow?.applyTouchBias(true, true, bias, PointerTracker.NO_DIGIT_BIAS)
            }
            return
        }
        val allowed = on && !asciiMode && !inputProfile.numeric && !inputProfile.ascii && !inputProfile.sensitive
        if (!allowed) {
            if (touchBiasKey != null) {
                touchBiasKey = null
                keyboardView?.applyTouchBias(false, false, PinyinBiasCalculator.NONE, PointerTracker.NO_DIGIT_BIAS)
                floatingWindow?.applyTouchBias(false, false, PinyinBiasCalculator.NONE, PointerTracker.NO_DIGIT_BIAS)
            }
            return
        }
        val scheme = runCatching { ConfigEngine.current(this).pinyinScheme }.getOrDefault(PinyinScheme.FULL)
        val key = "zh:$preedit|s:" + scheme.name
        if (touchBiasKey == key) return
        touchBiasKey = key
        // alpha75：双拼模式下暂停全拼韵母偏置（键位按双拼编码走，全拼偏置会误导）
        val bias =
            if (scheme == PinyinScheme.FULL) pinyinBias.computeBias(preedit) else PinyinBiasCalculator.NONE
        keyboardView?.applyTouchBias(true, true, bias, PointerTracker.NO_DIGIT_BIAS)
        floatingWindow?.applyTouchBias(true, true, bias, PointerTracker.NO_DIGIT_BIAS)
    }

    private fun applyComposing(preedit: String) {
        // P4.2：队列里还有待处理按键时，引擎回来的这帧已滞后：禁止拿它覆盖本地回显
        // （echoBuffer / 候选栏 preedit / 浮窗 preedit）；只保留内部 composingText，
        // 等队列排空后的最后一帧（remaining==0）再统一对齐音节分隔与候选。
        val pending = pendingKeyCount.get()
        if (!EchoStaleGuard.shouldApplyEnginePreedit(pending)) {
            Timber.d("stale engine preedit skipped: pending=%d len=%d", pending, preedit.length)
            return
        }
        // 引擎结果到了就以它为准（含音节分隔、上屏后的清空），本地回显跟着同步
        echoBuffer.setLength(0)
        echoBuffer.append(preedit)
        // 组合中按过退格、现在组合排空了：联想链跟着作废（否则候选栏把旧词的联想又画回来）
        if (predictionChain.onComposition(preedit)) clearPredictionsAfterBackspace()
        if (preedit.isEmpty()) resetSpatialHints()
        if (isT9Active() && !asciiMode) syncT9DigitsFromEngine()
        val topComment = if (isT9Active()) activeT9TopComment() else null
        val display = formatDisplayPreedit(preedit, topComment)
        val bar = candidateBar
        bar?.setPreedit(display)
        floatingWindow?.setPreedit(display)
        updateSlot()
        // 组合串变了：重算拼音偏置（同一串在计算器里命中缓存）
        syncTouchBias(preedit)
        if (!inlineComposing) return
        val ic = currentInputConnection ?: return
        if (display.isEmpty()) {
            if (composingShown) {
                ic.finishComposingText()
                composingShown = false
            }
        } else {
            ic.setComposingText(display, 1)
            composingShown = true
        }
    }

    private fun syncCandidatesToUi(preserveScroll: Boolean = false) {
        // T-154：这次刷新若是对某个键的响应，就量「submit → 候选栏可见」
        val perf = PerfTrace.claim()
        if (perf != null) perf.submitAt = SystemClock.uptimeMillis()
        // 上屏后引擎那份候选属于上一个词：等它重新给之前，先只露本地的
        val engine = if (engineCandidatesStale) emptyList() else candidates
        val localRes = currentLocalPredictionResult()
        localPredictions = localRes.words
        localLearnedPredictions = localRes.learnedWords
        localLearnedSymbols = localRes.learnedSymbols
        quickUtility = currentQuickUtility()
        if (localPredictions.isNotEmpty() && inputProfile.logText) {
            // 验收要的是读数：谁给的、给了哪几条，一眼能对上
            Timber.d(
                "local predict: " + localPredictions.joinToString("/") +
                    " (prev=" + predictionChain.last + " " + predictionChain.describe() + ")",
            )
        }
        val t9Active = isT9Active()
        val predReady =
            settings.neuralRerank && settings.neuralPredictionEnabled &&
                !asciiMode && composingText.isEmpty() &&
                localEmailActions.isEmpty() && (localPredictions.isNotEmpty() || neuralFreePreds.isNotEmpty() || neuralPredPuncts.isNotEmpty())
        val predDemoted = if (predReady) localBigram.demotedSnapshot() else emptySet()
        val predBaseValid =
            predReady &&
                neuralPredBaseFirst != null &&
                localPredictions.firstOrNull().orEmpty() == neuralPredBaseFirst &&
                currentContextPrefix == neuralPredPrefix &&
                (neuralPredBaseFirst.isNullOrEmpty() || neuralPredBaseFirst !in predDemoted)
        val freePreds =
            if (predBaseValid && neuralFreePreds.isNotEmpty()) {
                neuralFreePreds.filter { it !in predDemoted }
            } else {
                emptyList()
            }
        val predPuncts =
            if (predBaseValid && neuralPredPuncts.isNotEmpty()) {
                neuralPredPuncts.filter { it.symbol !in predDemoted }
            } else {
                emptyList()
            }
        val promotedPred =
            if (predBaseValid && freePreds.isEmpty()) {
                val cand = neuralPredPromoted
                if (cand != null && cand in localPredictions && cand !in predDemoted) cand else null
            } else {
                null
            }
        val predTailOrder = if (predBaseValid && freePreds.isEmpty() && neuralPredTailOrder.size >= 2) neuralPredTailOrder else emptyList()
        displayRows = buildDisplayRows(engine, localPredictions, quickUtility, promotedPred, predTailOrder, freePreds, localLearnedPredictions, predPuncts, localLearnedSymbols)
        val t9Locks = if (t9Active) activeT9Locks() else emptyList()
        if (t9Active && t9Locks.isNotEmpty()) {
            displayRows = T9RailLock.filterByLockedSyllables(displayRows, t9Locks) { it.comment }
        }
        if (t9Active && t9State.isNotEmpty) {
            val rawDigits = t9State.rawDigitsOnly
            if (rawDigits.length >= 2 && displayRows.none { it.text == rawDigits }) {
                displayRows = displayRows + DisplayRow(rawDigits, T9_RAW_DIGITS_INDEX, "数字")
            }
        }
        val rows =
            displayRows.map {
                val uiComment = if (t9Active) T9RailLock.uiCommentForT9(it.comment) else it.comment
                CandidateProto(it.text, uiComment, "")
            }
        val highlightedRow = highlightIn(displayRows, engine)
        val neuralBadgesOn = settings.neuralModelBadges
        val gramBadgesOn = settings.gramModelBadges
        val neuralItemIndex =
            if (neuralBadgesOn) {
                displayRows.indexOfFirst {
                    it.engineIndex == NEURAL_ALT_INDEX ||
                        it.engineIndex == NEURAL_PRED_INDEX
                }
            } else {
                -1
            }
        val gramItemIndex =
            if (gramBadgesOn && !asciiMode && !t9Active && hasGrammarModelCached && localPredictions.isEmpty() && composingText.isNotEmpty()) {
                val gw = runCatching { Rime.nativeGetGramWinner() }.getOrDefault("")
                if (gw.isNotEmpty() && gw == engine.firstOrNull()?.text) {
                    displayRows.indexOfFirst { it.text == gw && it.engineIndex != NEURAL_ALT_INDEX }
                } else {
                    -1
                }
            } else {
                -1
            }
        val neuralIsMedium =
            neuralItemIndex >= 0 &&
                displayRows[neuralItemIndex].engineIndex == NEURAL_ALT_INDEX &&
                neuralPromotedTier == NeuralRerankPolicy.NeuralTier.MEDIUM
        candidateBar?.submit(rows, highlightedRow, hasPrevPage, hasNextPage, preserveScroll, neuralItemIndex, gramItemIndex, neuralIsMedium)
        // 浮窗自带一条候选栏（浮窗显示时主键盘只有 1px，候选必须浮在这里才看得见）
        floatingWindow?.submit(rows, highlightedRow, hasPrevPage, hasNextPage, preserveScroll, neuralItemIndex, gramItemIndex, neuralIsMedium)
        if (t9Active && t9Locks.isNotEmpty() && hasNextPage && !candidateLoadMoreInFlight && candidates.size < CANDIDATE_STREAM_LIMIT) {
            val matchedCount =
                displayRows.count { it.engineIndex >= 0 && T9RailLock.matchesLockedPrefix(it.comment, t9Locks) }
            if (matchedCount < 6) {
                loadMoreCandidates(batchSize = 40)
            }
        }
        val topComment =
            if (t9Active && !asciiMode) {
                activeT9TopComment()
            } else {
                null
            }
        if (t9Active && !asciiMode) {
            refreshT9Rail(topComment)
        }
        if (t9Active && !asciiMode && echoBuffer.isNotEmpty()) {
            val display = formatDisplayPreedit(echoBuffer.toString(), topComment)
            candidateBar?.setPreedit(display)
            floatingWindow?.setPreedit(display)
            if (inlineComposing && composingShown) {
                currentInputConnection?.setComposingText(display, 1)
            }
        }
        updateSlot()
        if (!neuralPredApplying && composingText.isEmpty() && echoBuffer.isEmpty() &&
            !asciiMode && localEmailActions.isEmpty()
        ) {
            maybeScheduleNeuralPredictionRerank(localPredictions)
        }
        if (perf != null) PerfTrace.attachDraw(candidateBar, perf)
        // TODO(AI 重排)：组合停顿 300 ms 后按设置里的模式调一次重排——
        //   服务端统一 → WanwenApi.rerank()；本机直连 → WanwenApi.chatCompletion()。
        //   本轮只做配置与接线（设置页「测试连接」可验证连通性），这里不动候选顺序。
    }

    /**
     * 候选栏这一帧的行：**联想在前**，引擎候选按顺序追加，文本重复的不再出现
     * （联想与引擎候选都给「人民」时只留一条，点了走联想——不经过引擎也知道该落什么字）。
     */
    /** 当前帧的快捷工具读数（rq / sj 看组合串，四则运算只看英文或数字态的光标前文本） */
    private fun currentQuickUtility(): QuickUtilityResult? {
        if (!settings.quickCalculator) return null
        val preedit = echoBuffer.toString().ifEmpty { composingText }
        val textBefore =
            if (asciiMode || inputProfile.numeric) {
                runCatching {
                    currentInputConnection
                        ?.getTextBeforeCursor(QuickUtilitySource.MAX_EXPR_CHARS + 16, 0)
                        ?.toString()
                }.getOrNull()
            } else {
                null
            }
        return quickUtilitySource.evaluate(preedit, textBefore, System.currentTimeMillis())
    }

    private fun buildDisplayRows(
        engine: List<CandidateProto>,
        local: List<String>,
        quick: QuickUtilityResult? = null,
        promotedPred: String? = null,
        predTailOrder: List<String> = emptyList(),
        freePreds: List<String> = emptyList(),
        learnedPreds: Set<String> = emptySet(),
        neuralPuncts: List<NeuralRerankPolicy.NeuralPunct> = emptyList(),
        learnedSymbols: Set<String> = emptySet(),
    ): List<DisplayRow> {
        val rows = ArrayList<DisplayRow>(engine.size + local.size + freePreds.size + neuralPuncts.size + 1)
        val seen = HashSet<String>(engine.size + local.size + freePreds.size + neuralPuncts.size + 1)
        var orderedLocal =
            when {
                freePreds.isNotEmpty() -> {
                    NeuralRerankPolicy.mergeFreePredictions(local, freePreds, learnedPreds)
                }

                promotedPred != null && local.isNotEmpty() && local.first() != promotedPred && promotedPred in local -> {
                    NeuralRerankPolicy.promoteToTop(local, promotedPred) { it }
                }

                else -> {
                    local
                }
            }
        // 复用同一份打分对空闲联想 #1..#K（或 HIGH 置顶后的 #2..#K）做静默原地尾排，不动标点与首位
        if (freePreds.isEmpty() && predTailOrder.size >= 2 && orderedLocal.size >= 3) {
            orderedLocal =
                NeuralRerankPolicy.applyTailOrder(
                    rows = orderedLocal,
                    tailOrder = predTailOrder,
                    textOf = { it },
                    protectedTopCount = if (promotedPred != null) 2 else 1,
                )
        }
        val (punctMergedLocal, promotedPunct) =
            NeuralRerankPolicy.applyNeuralPunctuation(
                orderedLocal = orderedLocal,
                neuralPuncts = neuralPuncts,
                learnedSymbols = learnedSymbols,
                hasFreeWords = freePreds.isNotEmpty(),
            )
        orderedLocal = punctMergedLocal
        val badgePred = freePreds.firstOrNull() ?: promotedPunct ?: promotedPred
        for (word in orderedLocal) {
            if (seen.add(word)) {
                rows += DisplayRow(word, if (badgePred != null && word == badgePred) NEURAL_PRED_INDEX else -1)
            }
        }
        val engineRows = ArrayList<DisplayRow>(engine.size)
        engine.forEachIndexed { index, candidate ->
            if (seen.add(candidate.text)) {
                engineRows +=
                    DisplayRow(
                        candidate.text,
                        index,
                        candidate.comment.trim(),
                        global = index >= candidateStreamBase,
                    )
            }
        }
        // 规范化候选管线：单一权威、零打架分层
        //   - 有语法模型（V8 + V3）时：停用旧版 localBigram 次位重排，仅保留常驻长按降权 + 独立拼写纠错 + Emoji 护栏；
        //   - 无语法模型时：保留 localBigram 个人二元/三元重排兜底。
        if (!asciiMode && engineRows.isNotEmpty() && local.isEmpty()) {
            val needContextHistory = !hasGrammarModelCached || correctionOn()
            val history = if (needContextHistory) predictionChain.history() else emptyList()
            val prev = history.lastOrNull()
            val prev1 = if (history.size >= 2) history[history.size - 2] else null
            val bigramScored = if (needContextHistory && prev != null) localBigram.topNextScored(prev, 12) else emptyList()
            val trigramScored =
                if (needContextHistory && prev1 != null && prev != null) {
                    localBigram.topNextTrigramScored(prev1, prev, 8)
                } else {
                    emptyList()
                }
            val externalDemoted = localBigram.demotedSnapshot()
            if (!hasGrammarModelCached) {
                val reranked =
                    candidateReranker.rerankScored(
                        items = engineRows,
                        textOf = { it.text },
                        bigramTop = bigramScored,
                        trigramTop = trigramScored,
                        hasGrammarModel = false,
                        externalDemoted = externalDemoted,
                    )
                rows.addAll(reranked)
            } else {
                rows.addAll(
                    candidateReranker.applyDemotions(
                        items = engineRows,
                        textOf = { it.text },
                        externalDemoted = externalDemoted,
                    ),
                )
            }
            if (correctionOn() && !isT9Active()) {
                val rawPinyin = echoBuffer.toString().ifEmpty { composingText }
                val triTexts = trigramScored.map { it.text }
                val biTexts = bigramScored.map { it.text }
                val contextNext =
                    if (triTexts.isEmpty()) biTexts else (triTexts + biTexts).distinct()
                val corrected =
                    candidateReranker.findContextCorrection(
                        rawPinyin = rawPinyin,
                        contextNextWords = contextNext,
                        existingTopText = rows.firstOrNull()?.text,
                    )
                if (corrected != null && rows.take(2).none { it.text == corrected }) {
                    val insertAt = 1.coerceAtMost(rows.size)
                    rows.add(insertAt, DisplayRow(corrected, -1, "纠错"))
                } else {
                    // 通用高频词 Edit-1 错拼兜底：仅在疑似错拼态触发且只插次位「纠错」，绝不抢合法全拼首位
                    val topText = rows.firstOrNull()?.text.orEmpty()
                    val typoFix =
                        typoFallback
                            .suggest(
                                rawPinyin = rawPinyin,
                                preedit = composingText,
                                topText = topText,
                                skipWords = rows.take(2).map { it.text }.toSet(),
                                demotedWords = externalDemoted,
                                maxCount = 1,
                            ).firstOrNull()
                    if (typoFix != null) {
                        val insertAt = 1.coerceAtMost(rows.size)
                        rows.add(insertAt, DisplayRow(typoFix, -1, "纠错"))
                    }
                }
            }
            // Emoji 伴随护栏：保护中文前 3 位不被纯 Emoji 抢占，首屏最多 1 个（其余顺延至窗口末尾）
            if (rows.size > 1) {
                val guarded = EmojiCandidatePolicy.deferAndLimit(rows, textOf = { it.text })
                if (guarded !== rows) {
                    rows.clear()
                    rows.addAll(guarded)
                }
            }
        } else {
            rows.addAll(engineRows)
        }
        // 双模型协同（26 键 + 九键统一）：与展开面板共用 `applyNeuralOverlay`，并透传引擎拼音 comment 保三端对齐
        if (settings.neuralRerank && !asciiMode && local.isEmpty()) {
            val curRaw = echoBuffer.toString().ifEmpty { composingText }
            val curConfirmed = NeuralRerankPolicy.splitConfirmedPreedit(composingText).first
            val curCompPrefix = NeuralRerankPolicy.mergeContextWithConfirmed(currentContextPrefix, curConfirmed)
            val externalDemoted = localBigram.demotedSnapshot()
            val prefixMatch = curCompPrefix == neuralPromotedPrefix
            val pGram = if (prefixMatch && curRaw == neuralPromotedRaw) neuralPromotedGram else null
            val pAlt = if (pGram != null) neuralPromotedAlt else null
            val tGram = if (prefixMatch && curRaw == neuralTailRaw) neuralTailGram else null
            val (overlaid, _) =
                NeuralRerankPolicy.applyNeuralOverlay(
                    rows = rows,
                    promotedGram = pGram,
                    promotedAltRow =
                        pAlt?.let { alt ->
                            DisplayRow(alt, NEURAL_ALT_INDEX, rows.firstOrNull { it.text == alt }?.comment.orEmpty())
                        },
                    promotedTier = neuralPromotedTier,
                    tailGram = tGram,
                    tailOrder = neuralTailOrder,
                    demotedWords = externalDemoted,
                    textOf = { it.text },
                    isAltRow = { it.engineIndex == NEURAL_ALT_INDEX },
                    isCorrectionRow = { it.engineIndex == -1 && it.comment == "纠错" },
                )
            if (overlaid !== rows) {
                rows.clear()
                rows.addAll(overlaid)
            }
        }
        if (quick == null) return rows
        // 快捷工具不覆盖已有候选文本（去重后按类型插入）：日期/时间放候选次位，计算结果放首位
        val quickRows =
            quick.items
                .filter { item -> rows.none { it.text == item } }
                .map { item ->
                    DisplayRow(
                        text = item,
                        engineIndex = QUICK_UTILITY_INDEX,
                        quickKind = quick.kind,
                        quickExpressionLength = quick.expressionLength,
                    )
                }
        if (quickRows.isEmpty()) return rows
        if (quick.kind == QuickUtilityKind.CALC) {
            return ArrayList<DisplayRow>(rows.size + quickRows.size).apply {
                addAll(quickRows)
                addAll(rows)
            }
        }
        val insertAt = if (rows.isEmpty()) 0 else 1.coerceAtMost(rows.size)
        return ArrayList<DisplayRow>(rows.size + quickRows.size).apply {
            addAll(rows.take(insertAt))
            addAll(quickRows)
            addAll(rows.drop(insertAt))
        }
    }

    /** 统一读取并清洗光标前文（唯一隐私门控入口；仅非敏感纯文本框允许读取） */
    private fun readSafeContextPrefix(): String {
        val raw =
            if (!inputProfile.sensitive && !inputProfile.numeric && !inputProfile.email && !inputProfile.url) {
                runCatching { currentInputConnection?.getTextBeforeCursor(32, 0)?.toString() }.getOrNull()
            } else {
                null
            }
        return NeuralRerankPolicy.sanitizeContextPrefix(raw)
    }

    /** 刷新统一上下文真相源；[syncToRime] 为 true 时仅在变化时排队同步至 RIME 内存 CommitHistory */
    private fun refreshContextSnapshot(syncToRime: Boolean): String {
        val prefix = readSafeContextPrefix()
        currentContextPrefix = prefix
        if (syncToRime) {
            val rimeText = NeuralRerankPolicy.toRimePreceding(prefix)
            if (rimeText != lastSyncedRimePrefix) {
                lastSyncedRimePrefix = rimeText
                pendingRimePrefix = rimeText
            }
        }
        return prefix
    }

    private fun clearNeuralPredState() {
        neuralPredBaseFirst = null
        neuralPredPromoted = null
        neuralPredTailOrder = emptyList()
        neuralFreePreds = emptyList()
        neuralPredPuncts = emptyList()
        neuralPredPrefix = ""
        neuralPredPendingKey = ""
    }

    private fun cancelNeuralRerank() {
        neuralDebounceRunnable?.let { uiHandler.removeCallbacks(it) }
        neuralDebounceRunnable = null
        neuralEvalSeq.incrementAndGet()
        neuralPromotedGram = null
        neuralPromotedAlt = null
        neuralPromotedRaw = ""
        neuralPromotedPrefix = ""
        neuralPromotedTier = NeuralRerankPolicy.NeuralTier.HIGH
        neuralTailGram = null
        neuralTailRaw = ""
        neuralTailOrder = emptyList()
        clearNeuralPredState()
        WanwenCharLm.cancelPending()
    }

    private fun cancelNeuralCompositionRerank() {
        neuralDebounceRunnable?.let { uiHandler.removeCallbacks(it) }
        neuralDebounceRunnable = null
        neuralEvalSeq.incrementAndGet()
        neuralPromotedGram = null
        neuralPromotedAlt = null
        neuralPromotedRaw = ""
        neuralPromotedPrefix = ""
        neuralPromotedTier = NeuralRerankPolicy.NeuralTier.HIGH
        neuralTailGram = null
        neuralTailRaw = ""
        neuralTailOrder = emptyList()
        WanwenCharLm.cancelPending()
    }

    private fun activeT9TopComment(): String? =
        displayRows.firstOrNull { (it.engineIndex >= 0 || it.engineIndex == NEURAL_ALT_INDEX) && it.comment.isNotBlank() }?.comment
            ?: displayRows.firstOrNull { it.engineIndex >= 0 }?.comment

    private fun maybeScheduleNeuralRerank(topEngineText: String?) {
        val t9Active = isT9Active()
        val t9Locks = if (t9Active) activeT9Locks() else emptyList()
        val filteredCandidates =
            if (t9Active && t9Locks.isNotEmpty()) {
                T9RailLock.filterByLockedSyllables(candidates, t9Locks) { it.comment }
            } else {
                candidates
            }
        val top = (if (t9Active && t9Locks.isNotEmpty()) filteredCandidates.firstOrNull()?.text else topEngineText)?.trim().orEmpty()
        if (top.isEmpty() && composingText.isEmpty() && echoBuffer.isEmpty()) {
            // 上屏后引擎回传空候选列表：不要误杀刚排队的空闲联想重排任务
            return
        }
        if (!settings.neuralRerank || asciiMode) {
            cancelNeuralRerank()
            return
        }
        val preeditSnapshot = composingText
        val (confirmedPrefix, remainingPreedit) = NeuralRerankPolicy.splitConfirmedPreedit(preeditSnapshot)
        val rawSnapshot = echoBuffer.toString().ifEmpty { preeditSnapshot }
        val shortPreeditHint = if (t9Active) "" else remainingPreedit
        val loadedTopTexts = filteredCandidates.take(6).map { it.text }
        val isTypoNormMode =
            !t9Active &&
                confirmedPrefix.isEmpty() &&
                correctionOn() &&
                top.length >= 2 &&
                NeuralRerankPolicy.isAllCjk(top) &&
                TypoFallbackEngine.isTypoNormEligible(rawSnapshot, preeditSnapshot, top, loadedTopTexts)
        var effectiveLongMode =
            hasGrammarModelCached &&
                !isTypoNormMode &&
                !(t9Active && t9Locks.isNotEmpty()) &&
                top.length >= NeuralRerankPolicy.MIN_SENTENCE_CHARS
        val isFourCharFallbackEligible =
            !isTypoNormMode && top.length == 4 && settings.neuralContextEnabled && NeuralRerankPolicy.isAllCjk(top)
        var effectiveShortMode =
            !isTypoNormMode &&
                (top.length in NeuralRerankPolicy.SHORT_PHRASE_MIN_CHARS..NeuralRerankPolicy.SHORT_PHRASE_MAX_CHARS ||
                    (!effectiveLongMode && isFourCharFallbackEligible))
        if ((!isTypoNormMode && !effectiveLongMode && !effectiveShortMode) ||
            (effectiveLongMode && !settings.neuralLongEnabled && !isFourCharFallbackEligible) ||
            (effectiveShortMode && !settings.neuralContextEnabled)
        ) {
            cancelNeuralCompositionRerank()
            return
        }
        if (effectiveLongMode && !settings.neuralLongEnabled && isFourCharFallbackEligible) {
            effectiveLongMode = false
            effectiveShortMode = true
        }
        if (currentLocalPredictions().isNotEmpty()) {
            cancelNeuralCompositionRerank()
            return
        }
        if (!WanwenCharLm.isAvailable()) {
            WanwenCharLm.ensureLoadedAsync(applicationContext)
            return
        }
        // 复用统一光标前文真相源，并拼接自造词/部分选词中已选定的汉字前缀（不覆盖进行中组合的 RIME 历史）
        val baseCtxPrefix = refreshContextSnapshot(syncToRime = false)
        val ctxPrefix = NeuralRerankPolicy.mergeContextWithConfirmed(baseCtxPrefix, confirmedPrefix)
        val demoted = localBigram.demotedSnapshot()
        if (top in demoted) {
            cancelNeuralRerank()
            return
        }

        val pool: List<String>
        val delayMs: Long = NeuralRerankPolicy.clampIdleDelayMs(settings.neuralIdleDelayMs).toLong()
        var needFetchMoreShort = false
        val exactPinyinOnly = !t9Active && !isTypoNormMode && !NeuralRerankPolicy.hasAbbrevSegment(remainingPreedit)
        val hasSpatialEvidence = !t9Active && spatialHints.snapshot().isNotEmpty()
        fun collectInexactTexts(shortMode: Boolean): Set<String> =
            if (shortMode) {
                // 漏字母残缺候选（如 shao j -> 生蚝）在任何模式下均禁止进入神经池；
                // 纠错边仅在「26 键干净全拼且无真实落点偏键证据」时排除，避免误伤 spatial_hints 救回的手滑词。
                val partials = runCatching { Rime.nativeGetPartialTexts().toSet() }.getOrDefault(emptySet())
                if (exactPinyinOnly && !hasSpatialEvidence) {
                    partials + runCatching { Rime.nativeGetInexactTexts().toSet() }.getOrDefault(emptySet())
                } else {
                    partials
                }
            } else {
                emptySet()
            }
        var maxShortWordLen = if (top.length == 4) 4 else NeuralRerankPolicy.SHORT_PHRASE_MAX_CHARS
        if (isTypoNormMode) {
            // 错拼过切态专用：仅在存在非法音节/非末尾孤立单字母且候选长短不一时，按每字均分防过切
            val dedup = LinkedHashSet<String>(5)
            dedup += top
            for (c in loadedTopTexts) {
                val t = c.trim()
                if (t.length >= 2 && NeuralRerankPolicy.isAllCjk(t) && t !in demoted) dedup += t
                if (dedup.size >= 5) break
            }
            if (dedup.size < 2) {
                cancelNeuralRerank()
                return
            }
            pool = dedup.toList()
        } else if (effectiveLongMode) {
            val altArr = runCatching { Rime.nativeGetAltSentence() }.getOrDefault(emptyArray())
            val dedup = LinkedHashSet<String>(10)
            if (altArr.isNotEmpty() && altArr[0] == top) {
                dedup += top
                for (i in 1 until altArr.size) {
                    val s = altArr[i].trim()
                    if (s.length >= NeuralRerankPolicy.MIN_SENTENCE_CHARS && s !in demoted) dedup += s
                    if (dedup.size >= 10) break
                }
            }
            if (dedup.size >= 2) {
                pool = dedup.toList()
            } else if (isFourCharFallbackEligible && ctxPrefix.length >= NeuralRerankPolicy.SHORT_PHRASE_MIN_PREFIX_CHARS) {
                // 4 字词典整词/四字简拼（如 sssx/hsjt/ssgy/gmjj）没有整句 N-best 备选，无缝回退至同长词池
                effectiveLongMode = false
                effectiveShortMode = true
                maxShortWordLen = 4
                val fetchCount = NeuralRerankPolicy.shortPhraseFetchCountFor(shortPreeditHint, top)
                val maxCands =
                    NeuralRerankPolicy.shortPhraseMaxCandsFor(shortPreeditHint, top).let {
                        if (t9Active) minOf(it, 12) else it
                    }
                val loadedTexts = filteredCandidates.take(fetchCount).map { it.text }
                pool =
                    NeuralRerankPolicy.selectShortPhraseCandidates(
                        top,
                        loadedTexts,
                        demoted,
                        maxCands,
                        collectInexactTexts(true),
                        maxWordLen = 4,
                    )
                needFetchMoreShort = filteredCandidates.size < fetchCount && hasNextPage
                if (pool.size < 2 && !needFetchMoreShort) {
                    cancelNeuralRerank()
                    return
                }
            } else {
                Timber.i(
                    "neural long no_alt: topLen=%d altSize=%d match=%s",
                    top.length,
                    altArr.size,
                    altArr.firstOrNull() == top,
                )
                cancelNeuralRerank()
                return
            }
        } else {
            if (ctxPrefix.length < NeuralRerankPolicy.SHORT_PHRASE_MIN_PREFIX_CHARS || !NeuralRerankPolicy.isAllCjk(top)) {
                cancelNeuralRerank()
                return
            }
            val fetchCount = NeuralRerankPolicy.shortPhraseFetchCountFor(shortPreeditHint, top)
            val maxCands =
                NeuralRerankPolicy.shortPhraseMaxCandsFor(shortPreeditHint, top).let {
                    if (t9Active && top.length >= 2) minOf(it, 12) else it
                }
            val loadedTexts = filteredCandidates.take(fetchCount).map { it.text }
            pool =
                NeuralRerankPolicy.selectShortPhraseCandidates(
                    top,
                    loadedTexts,
                    demoted,
                    maxCands,
                    collectInexactTexts(true),
                    maxWordLen = maxShortWordLen,
                )
            needFetchMoreShort = filteredCandidates.size < fetchCount && hasNextPage
            if (pool.size < 2 && !needFetchMoreShort) {
                cancelNeuralRerank()
                return
            }
        }
        val pureAbbrevMode = !t9Active && effectiveShortMode && NeuralRerankPolicy.isPureAbbrev(preeditSnapshot)
        val allowMediumTier = effectiveLongMode || top.length >= 2

        if (((top == neuralPromotedGram && neuralPromotedAlt != null) ||
                (top == neuralTailGram && neuralTailOrder.isNotEmpty())) &&
            rawSnapshot == neuralPromotedRaw.ifEmpty { neuralTailRaw } &&
            ctxPrefix == neuralPromotedPrefix
        ) {
            return
        }
        // 空闲停顿触发：连打字母时不抢算、不耗电；用户停顿且未点击候选再介入裁决
        neuralDebounceRunnable?.let { uiHandler.removeCallbacks(it) }
        neuralDebounceRunnable = null
        val seq = neuralEvalSeq.incrementAndGet()
        neuralPromotedGram = null
        neuralPromotedAlt = null
        neuralPromotedRaw = ""
        neuralPromotedPrefix = ctxPrefix
        neuralPromotedTier = NeuralRerankPolicy.NeuralTier.HIGH
        neuralTailGram = null
        neuralTailRaw = ""
        neuralTailOrder = emptyList()
        WanwenCharLm.cancelPending()

        fun dispatchScore(finalPool: List<String>) {
            if (finalPool.size < 2 || neuralEvalSeq.get() != seq) return
            runCatching {
                neuralExecutor.execute {
                    if (neuralEvalSeq.get() != seq) return@execute
                    val modeName =
                        when {
                            isTypoNormMode -> "typo_norm"
                            effectiveLongMode -> "long"
                            else -> "short"
                        }
                    // V7.6_40M（37.6 MB）在后台守护线程空闲停顿期计算，按键即 cancelPending() 中止，绝不阻塞 UI；
                    // 放宽超时预算避免 10 条长句或 28/48 条短词在小核调度下静默超时丢弃。
                    val rankTimeoutMs =
                        when {
                            effectiveLongMode -> 650
                            t9Active -> 650
                            top.length == 1 -> 800
                            finalPool.size >= 16 -> 1200
                            isTypoNormMode -> 400
                            else -> 500
                        }
                    val t0Ms = android.os.SystemClock.elapsedRealtime()
                    val scores = WanwenCharLm.rankCandidates(ctxPrefix, finalPool, maxMs = rankTimeoutMs, addEos = true)
                    val elapsedMs = (android.os.SystemClock.elapsedRealtime() - t0Ms).coerceAtLeast(0L)
                    if (neuralEvalSeq.get() != seq) return@execute
                    if (scores == null) {
                        Timber.w(
                            "neural rank aborted/timeout: mode=%s k=%d ctxLen=%d ms=%d maxMs=%d",
                            modeName,
                            finalPool.size,
                            ctxPrefix.length,
                            elapsedMs,
                            rankTimeoutMs,
                        )
                        return@execute
                    }
                    val decision =
                        if (isTypoNormMode) {
                            NeuralRerankPolicy.decideTypoNormAlternative(finalPool, scores)
                        } else {
                            NeuralRerankPolicy.decideAlternative(
                                candidates = finalPool,
                                scores = scores,
                                isLongMode = effectiveLongMode,
                                allowMedium = allowMediumTier,
                                isPureAbbrev = pureAbbrevMode,
                            )
                        }
                    val tailOrder =
                        if (effectiveShortMode && !isTypoNormMode) {
                            NeuralRerankPolicy.computeTailOrder(finalPool, scores)
                        } else {
                            emptyList()
                        }
                    val tailChanged = tailOrder.isNotEmpty() && tailOrder != finalPool.drop(1)
                    if (decision != null || tailChanged) {
                        uiHandler.post {
                            if (neuralEvalSeq.get() != seq || pendingKeyCount.get() != 0) return@post
                            val curRaw = echoBuffer.toString().ifEmpty { composingText }
                            val curTop =
                                if (t9Active && t9Locks.isNotEmpty()) {
                                    T9RailLock.filterByLockedSyllables(candidates, t9Locks) { it.comment }.firstOrNull()?.text
                                } else {
                                    candidates.firstOrNull()?.text
                                }
                            if (curRaw != rawSnapshot || curTop != top || NeuralRerankPolicy.splitConfirmedPreedit(composingText).first != confirmedPrefix) return@post
                            neuralPromotedPrefix = ctxPrefix
                            if (decision != null) {
                                neuralPromotedGram = top
                                neuralPromotedAlt = decision.candidate
                                neuralPromotedRaw = rawSnapshot
                                neuralPromotedTier = decision.tier
                                Timber.i(
                                    "neural rerank %s: mode=%s k=%d ctxLen=%d ms=%d diff=%.2f gap12=%.2f prob=%.2f",
                                    decision.tier.name,
                                    modeName,
                                    finalPool.size,
                                    ctxPrefix.length,
                                    elapsedMs,
                                    decision.marginOverBase,
                                    decision.runnerUpGap,
                                    decision.probability,
                                )
                            }
                            if (tailChanged) {
                                neuralTailGram = top
                                neuralTailRaw = rawSnapshot
                                neuralTailOrder = tailOrder
                                if (decision == null) {
                                    Timber.i(
                                        "neural tail: mode=%s k=%d ctxLen=%d ms=%d",
                                        modeName,
                                        tailOrder.size,
                                        ctxPrefix.length,
                                        elapsedMs,
                                    )
                                }
                            }
                            syncCandidatesToUi()
                        }
                    } else {
                        Timber.i(
                            "neural skip: mode=%s k=%d ctxLen=%d ms=%d",
                            modeName,
                            finalPool.size,
                            ctxPrefix.length,
                            elapsedMs,
                        )
                    }
                }
            }
        }

        val task =
            Runnable {
                neuralDebounceRunnable = null
                if (neuralEvalSeq.get() != seq || pendingKeyCount.get() != 0) return@Runnable
                val stillRaw = echoBuffer.toString().ifEmpty { composingText }
                val stillTop =
                    if (t9Active && t9Locks.isNotEmpty()) {
                        T9RailLock.filterByLockedSyllables(candidates, t9Locks) { it.comment }.firstOrNull()?.text
                    } else {
                        candidates.firstOrNull()?.text
                    }
                if (stillRaw != rawSnapshot || stillTop != top || NeuralRerankPolicy.splitConfirmedPreedit(composingText).first != confirmedPrefix) return@Runnable
                if (needFetchMoreShort) {
                    scope.launch(engineThread) {
                        if (neuralEvalSeq.get() != seq) return@launch
                        val fetchCount = NeuralRerankPolicy.shortPhraseFetchCountFor(shortPreeditHint, top)
                        val maxCands =
                            NeuralRerankPolicy.shortPhraseMaxCandsFor(shortPreeditHint, top).let {
                                if (t9Active && top.length >= 2) minOf(it, 12) else it
                            }
                        val rawMore =
                            runCatching { rime.runOnReady { getCandidates(0, fetchCount).toList() } }
                                .getOrDefault(emptyList())
                        val more =
                            if (t9Active && t9Locks.isNotEmpty()) {
                                T9RailLock.filterByLockedSyllables(rawMore, t9Locks) { it.comment }.map { it.text }
                            } else {
                                rawMore.map { it.text }
                            }
                        if (neuralEvalSeq.get() != seq) return@launch
                        val refreshedInexact = collectInexactTexts(effectiveShortMode)
                        val expanded =
                            NeuralRerankPolicy.selectShortPhraseCandidates(
                                top,
                                more,
                                demoted,
                                maxCands,
                                refreshedInexact,
                                maxWordLen = maxShortWordLen,
                            )
                        dispatchScore(expanded)
                    }
                } else {
                    dispatchScore(pool)
                }
            }
        neuralDebounceRunnable = task
        uiHandler.postDelayed(task, delayMs)
    }

    /** 空闲下一词联想：优先用 V6_40M 自由续写（共享前缀 KV-cache tiny beam + 本机干净词表过滤，0 包体增量），无产出时回退静态重排 */
    private fun maybeScheduleNeuralPredictionRerank(rawPredictions: List<String>) {
        if (!settings.neuralRerank || !settings.neuralPredictionEnabled ||
            asciiMode || composingText.isNotEmpty() || echoBuffer.isNotEmpty() ||
            localEmailActions.isNotEmpty()
        ) {
            clearNeuralPredState()
            return
        }
        if (!WanwenCharLm.isAvailable()) {
            WanwenCharLm.ensureLoadedAsync(applicationContext)
            return
        }
        val ctxPrefix = refreshContextSnapshot(syncToRime = false)
        if (ctxPrefix.length < NeuralRerankPolicy.PREDICTION_MIN_PREFIX_CHARS) {
            clearNeuralPredState()
            return
        }
        val demoted = localBigram.demotedSnapshot()
        val fullPool =
            if (rawPredictions.size >= 2) {
                NeuralRerankPolicy.selectPredictionCandidates(rawPredictions, demoted)
            } else {
                emptyList()
            }
        val symbolTailOnly = fullPool.isEmpty()
        val pool =
            if (symbolTailOnly && rawPredictions.size >= 3) {
                NeuralRerankPolicy.selectPredictionTailPool(rawPredictions, demoted)
            } else {
                fullPool
            }
        val lexicon = freePredictLexicon
        val canFreeGen = lexicon.isNotEmpty()
        if (!canFreeGen && pool.size < 2) {
            clearNeuralPredState()
            return
        }
        val baseFirst = rawPredictions.firstOrNull().orEmpty()
        val reqKey = "$ctxPrefix\u0000$baseFirst\u0000${pool.size}\u0000${if (canFreeGen) 1 else 0}"
        if (baseFirst == neuralPredBaseFirst &&
            (neuralFreePreds.isNotEmpty() || neuralPredPuncts.isNotEmpty() || neuralPredPromoted != null || neuralPredTailOrder.isNotEmpty()) &&
            ctxPrefix == neuralPredPrefix
        ) {
            return
        }
        if (reqKey == neuralPredPendingKey && neuralDebounceRunnable != null) {
            return
        }
        neuralDebounceRunnable?.let { uiHandler.removeCallbacks(it) }
        neuralDebounceRunnable = null
        val seq = neuralEvalSeq.incrementAndGet()
        clearNeuralPredState()
        neuralPredPendingKey = reqKey
        WanwenCharLm.cancelPending()

        val delayMs = NeuralRerankPolicy.clampIdleDelayMs(settings.neuralIdleDelayMs).toLong()
        val task =
            Runnable {
                neuralDebounceRunnable = null
                if (neuralEvalSeq.get() != seq || pendingKeyCount.get() != 0) return@Runnable
                if (composingText.isNotEmpty() || echoBuffer.isNotEmpty() || asciiMode) return@Runnable
                if (currentLocalPredictions().firstOrNull().orEmpty() != baseFirst) return@Runnable
                runCatching {
                    neuralExecutor.execute {
                        if (neuralEvalSeq.get() != seq) return@execute
                        val t0Ms = android.os.SystemClock.elapsedRealtime()
                        val rawGen =
                            if (canFreeGen) {
                                WanwenCharLm.generateCandidates(
                                    prefix = ctxPrefix,
                                    beamWidth = NeuralRerankPolicy.FREE_PRED_BEAM_WIDTH,
                                    maxChars = NeuralRerankPolicy.FREE_PRED_MAX_CHARS,
                                    topEmit = NeuralRerankPolicy.FREE_PRED_TOP_EMIT,
                                    maxMs = NeuralRerankPolicy.FREE_PRED_TIMEOUT_MS,
                                )
                            } else {
                                null
                            }
                        if (neuralEvalSeq.get() != seq) return@execute
                        val freePreds =
                            if (rawGen != null) {
                                NeuralRerankPolicy.parseAndFilterFreePredictions(
                                    prefix = ctxPrefix,
                                    rawEntries = rawGen,
                                    knownWords = lexicon,
                                    demotedWords = demoted,
                                )
                            } else {
                                emptyList()
                            }
                        val neuralPuncts =
                            if (rawGen != null) {
                                NeuralRerankPolicy.parseNeuralPunctuation(
                                    rawEntries = rawGen,
                                    demotedWords = demoted,
                                )
                            } else {
                                emptyList()
                            }
                        if (freePreds.isNotEmpty()) {
                            val elapsedMs = (android.os.SystemClock.elapsedRealtime() - t0Ms).coerceAtLeast(0L)
                            uiHandler.post {
                                if (neuralEvalSeq.get() != seq || pendingKeyCount.get() != 0) return@post
                                if (composingText.isNotEmpty() || echoBuffer.isNotEmpty() || asciiMode) return@post
                                if (currentLocalPredictions().firstOrNull().orEmpty() != baseFirst) return@post
                                neuralPredBaseFirst = baseFirst
                                neuralFreePreds = freePreds
                                neuralPredPuncts = neuralPuncts
                                neuralPredPromoted = null
                                neuralPredTailOrder = emptyList()
                                neuralPredPrefix = ctxPrefix
                                neuralPredPendingKey = ""
                                Timber.i(
                                    "neural pred FREE: n=%d punct=%d ctxLen=%d ms=%d top=%s",
                                    freePreds.size,
                                    neuralPuncts.size,
                                    ctxPrefix.length,
                                    elapsedMs,
                                    freePreds.first(),
                                )
                                neuralPredApplying = true
                                try {
                                    syncCandidatesToUi()
                                } finally {
                                    neuralPredApplying = false
                                }
                            }
                            return@execute
                        }
                        if (pool.size < 2) {
                            val elapsedMs = (android.os.SystemClock.elapsedRealtime() - t0Ms).coerceAtLeast(0L)
                            if (neuralPuncts.isNotEmpty()) {
                                uiHandler.post {
                                    if (neuralEvalSeq.get() != seq || pendingKeyCount.get() != 0) return@post
                                    if (composingText.isNotEmpty() || echoBuffer.isNotEmpty() || asciiMode) return@post
                                    if (currentLocalPredictions().firstOrNull().orEmpty() != baseFirst) return@post
                                    neuralPredBaseFirst = baseFirst
                                    neuralFreePreds = emptyList()
                                    neuralPredPuncts = neuralPuncts
                                    neuralPredPromoted = null
                                    neuralPredTailOrder = emptyList()
                                    neuralPredPrefix = ctxPrefix
                                    neuralPredPendingKey = ""
                                    Timber.i(
                                        "neural pred PUNCT: n=%d ctxLen=%d ms=%d top=%s(%.2f)",
                                        neuralPuncts.size,
                                        ctxPrefix.length,
                                        elapsedMs,
                                        neuralPuncts.first().symbol,
                                        neuralPuncts.first().logProb,
                                    )
                                    neuralPredApplying = true
                                    try {
                                        syncCandidatesToUi()
                                    } finally {
                                        neuralPredApplying = false
                                    }
                                }
                            } else {
                                Timber.i(
                                    "neural pred free empty: ctxLen=%d ms=%d",
                                    ctxPrefix.length,
                                    elapsedMs,
                                )
                            }
                            return@execute
                        }
                        val tRankMs = android.os.SystemClock.elapsedRealtime()
                        val scores = WanwenCharLm.rankCandidates(ctxPrefix, pool, maxMs = 400, addEos = false)
                        val elapsedMs = (android.os.SystemClock.elapsedRealtime() - tRankMs).coerceAtLeast(0L)
                        if (neuralEvalSeq.get() != seq) return@execute
                        if (scores == null) {
                            Timber.w(
                                "neural pred aborted/timeout: k=%d ctxLen=%d ms=%d maxMs=400",
                                pool.size,
                                ctxPrefix.length,
                                elapsedMs,
                            )
                            return@execute
                        }
                        val learnedFirst = !symbolTailOnly && pool.first() in localLearnedPredictions
                        val decision =
                            if (symbolTailOnly || learnedFirst) {
                                null
                            } else {
                                NeuralRerankPolicy.decidePredictionAlternative(pool, scores)
                            }
                        val tailOrder =
                            if (symbolTailOnly) {
                                NeuralRerankPolicy.computeRankedOrder(pool, scores, rankOffset = 1)
                            } else {
                                NeuralRerankPolicy.computeTailOrder(pool, scores)
                            }
                        val baselineTail = if (symbolTailOnly) pool else pool.drop(1)
                        val tailChanged = tailOrder.isNotEmpty() && tailOrder != baselineTail
                        if (decision == null && !tailChanged && neuralPuncts.isEmpty()) {
                            Timber.i(
                                "neural pred skip: k=%d ctxLen=%d ms=%d",
                                pool.size,
                                ctxPrefix.length,
                                elapsedMs,
                            )
                        } else {
                            uiHandler.post {
                                if (neuralEvalSeq.get() != seq || pendingKeyCount.get() != 0) return@post
                                if (composingText.isNotEmpty() || echoBuffer.isNotEmpty() || asciiMode) return@post
                                if (currentLocalPredictions().firstOrNull().orEmpty() != baseFirst) return@post
                                neuralPredBaseFirst = baseFirst
                                neuralFreePreds = emptyList()
                                neuralPredPuncts = neuralPuncts
                                neuralPredPromoted = decision?.candidate
                                neuralPredTailOrder = if (tailChanged) tailOrder else emptyList()
                                neuralPredPrefix = ctxPrefix
                                neuralPredPendingKey = ""
                                if (decision != null) {
                                    Timber.i(
                                        "neural pred HIGH: k=%d punct=%d ctxLen=%d ms=%d diff=%.2f gap12=%.2f prob=%.2f",
                                        pool.size,
                                        neuralPuncts.size,
                                        ctxPrefix.length,
                                        elapsedMs,
                                        decision.marginOverBase,
                                        decision.runnerUpGap,
                                        decision.probability,
                                    )
                                } else if (tailChanged) {
                                    Timber.i(
                                        "neural pred tail: k=%d punct=%d ctxLen=%d ms=%d",
                                        tailOrder.size,
                                        neuralPuncts.size,
                                        ctxPrefix.length,
                                        elapsedMs,
                                    )
                                } else {
                                    Timber.i(
                                        "neural pred PUNCT: n=%d ctxLen=%d ms=%d top=%s(%.2f)",
                                        neuralPuncts.size,
                                        ctxPrefix.length,
                                        elapsedMs,
                                        neuralPuncts.first().symbol,
                                        neuralPuncts.first().logProb,
                                    )
                                }
                                neuralPredApplying = true
                                try {
                                    syncCandidatesToUi()
                                } finally {
                                    neuralPredApplying = false
                                }
                            }
                        }
                    }
                }
            }
        neuralDebounceRunnable = task
        uiHandler.postDelayed(task, delayMs)
    }

    /**
     * 引擎高亮的那条在**显示行**里的位置；没有（引擎候选被本地去重掉了）就按文本找。
     *
     * **本地预测在场时一律返回 -1（不画高亮）**，两个原因：
     * 1. 候选栏把「高亮那条」当成可视窗口的起点（`CandidateBar.layoutItems` 的 `start`），
     *    本地预测排在引擎候选前面，一标引擎那条就把最前面的本地预测挤出屏幕——
     *    实测就是这样：学到的「人民」明明在列表里，栏里却从「国内」开始画；
     * 2. 空格上屏的是引擎的候选，不是本地预测，标谁都误导。
     */
    private fun highlightIn(
        rows: List<DisplayRow>,
        engine: List<CandidateProto>,
    ): Int {
        val firstIdx = rows.firstOrNull()?.engineIndex
        if (firstIdx == NEURAL_ALT_INDEX) return 0
        if (firstIdx != null && firstIdx < 0) return -1
        if (highlighted == 0 && rows.firstOrNull()?.let { it.engineIndex >= 0 } == true) {
            return 0
        }
        val exact = rows.indexOfFirst { it.engineIndex == highlighted }
        if (exact >= 0) return exact
        val text = engine.getOrNull(highlighted)?.text ?: return -1
        return rows.indexOfFirst { it.text == text }
    }

    /**
     * 槽位里该露谁。
     *
     * - 有组合串 / 有候选 / 词库正在编译 → 露候选
     * - 其余（空闲、数字键盘层、搜索模式）→ 有剪贴板提示就露提示条，没有再退到工具栏
     *
     * 优先级由 [SlotPolicy] 判（内联凭据 > 候选 > 剪贴板 > 工具栏）。高度与「谁在里面」
     * 无关：槽位恒 [WanwenSpec.SLOT_BAR_HEIGHT_DP]，而且**永远可见**——数字层不再把槽收起
     * （收起会让键区多吃 58dp，切层时整个键盘高度跳一下；主人报的「先数字键盘再键入符号
     * 返回」高度打架就是这个）。
     */
    private fun updateSlot(animate: Boolean = true) {
        val slot = slotBar ?: return
        syncSlotOverlayState()
        val hasCandidates = slotBusy()
        // 有候选时不允许剪贴板条占着候选的位置。但**不能把它丢了**：退回 pending，
        // 候选一清空就再露出来——这就是「复制验证码时正好有候选」那条路。
        if (hasCandidates && slot.isShowingSuggestion) {
            clipboardCoordinator.parkActiveToPending()
        }
        // 槽位永远在：不隐藏、不组合加高。
        if (slot.visibility != View.VISIBLE) {
            slot.visibility = View.VISIBLE
            rootView?.let { applySizes(it) }
        }
        candidateBar?.setPlaceholder(null)
        if (hasCandidates) {
            val rawPreedit = echoBuffer.toString().ifEmpty { composingText }
            val topComment = if (isT9Active()) activeT9TopComment() else null
            val activePreedit = if (rawPreedit.isNotEmpty()) formatDisplayPreedit(rawPreedit, topComment) else null
            candidateBar?.setPreedit(activePreedit)
            floatingWindow?.setPreedit(activePreedit)
            if (!slot.isShowingCandidates) slot.showCandidates(true, animate)
            logSlotChange(slot)
            return
        }
        candidateBar?.setPreedit(null)
        floatingWindow?.setPreedit(null)
        if (slot.isShowingCandidates) slot.showCandidates(false, animate)
        // 键盘打开且槽空闲：把「占位时存下来」的待显示那条露出来。
        // 打字（onKeyDown）与候选出现只收显示中的条，pending 一直留到这一刻；
        // 超过 TTL 的当作没出现过，不让几分钟前的复制突然弹出来。
        clipboardCoordinator.revealPendingIfIdle(slot)
        logSlotChange(slot)
    }

    /** 上一次记进日志的槽内容：只在真的换人时打一行读数，不每次按键都刷 */
    private var lastSlotContent: SlotContent? = null

    private fun logSlotChange(slot: SlotBar) {
        val content = slot.currentContent
        if (content == lastSlotContent) return
        lastSlotContent = content
        Timber.d(
            "slot -> ${content.name.lowercase()} " +
                "(cand=${candidates.size} local=${localPredictions.size} preeditLen=${composingText.length} " +
                "deploying=$deployProgressShown clipboard=${clipboardCoordinator.isShowingSuggestion} " +
                "layout=${if (keyboardView?.layout === KeyLayout.numbers) "numbers" else "letters"})",
        )
        // 验收要的是读数：每次换槽都打一行，键盘顶边 y 与总高直接可比
        rootView?.post { logGeometry("slot=${content.name.lowercase()}") }
    }

    private fun commitToEditor(text: String?) {
        if (text.isNullOrEmpty()) return
        val ic = currentInputConnection ?: return
        // 同理：commitText 直接替换组合区，先 finish 会把拼音留在正文里
        ic.commitText(text, 1)
        // 多字词上屏记录一次性退格整词撤回窗口（密码框不记）
        if (!inputProfile.sensitive) {
            commitUndoGuard.record(text, SystemClock.uptimeMillis())
        } else {
            commitUndoGuard.clear()
        }
        // 退格 bypass 计数递减：恢复正常语言先验偏置
        val committedPinyin = echoBuffer.toString().ifEmpty { composingText }
        keyboardView?.onCharCommitted()
        floatingWindow?.onCharCommitted()
        composingShown = false
        composingText = ""
        echoBuffer.setLength(0)
        resetSpatialHints()
        resetT9State()
        // 上屏后组合区空了：偏置回到全 0，下一个音节从零开始
        syncTouchBias("")
        // 密码框 / 应用声明「不要个性化学习」：上屏不计数、不学词对
        if (inputProfile.stats) localStats.onWordCommitted(text)
        learnPair(text, committedPinyin)
        // 上屏之后，引擎那份候选属于**上一个组合**，不能留着（否则会短暂显示过期的词）
        candidates = emptyList()
        candidateStreamGeneration++
        candidateLoadMoreInFlight = false
        highlighted = 0
        hasPrevPage = false
        hasNextPage = false
        clearNeuralPredState()
        Timber.d(
            if (inputProfile.logText) "commit: $text prev=" + predictionChain.last else "commit(len=${text.length})",
        )
        syncCandidatesToUi()
    }

    /**
     * 词对学习：把**这一次上屏**与**上一次上屏**配成一条 `前 → 后`。
     *
     * 四条口径：
     * - 这一次是**中文符号**（[SymbolRules.isSymbol]）：记 `上一词 → 符号`（[LocalBigramStore.recordSymbol]），
     *   然后把链**清空**——符号是句子收尾，后面不该再推「！」后面的词；
     * - 这一次是**纯中文词**（[ChineseWord]）：记 `上一词 → 词`，它成为新的 `prev`；
     * - ASCII / 空格 / 表情 / 其它：**不记**，链清空（不跨句学）；
     * - 联想开关关着就不记（关 = 不显示也不学，不留暗地里还在记的悬念）。
     */
    private fun learnPair(
        text: String,
        committedPinyin: String = "",
    ) {
        // 密码框 / 应用声明「不要个性化学习」：一个字都不记，链当场断掉（后面也就不推「下一词」）
        if (!inputProfile.learn) {
            predictionChain.clear()
            return
        }
        val previous = LearnableWord.normalize(predictionChain.last)
        // 开关门在这里：关着就不学（previous 仍要算，但只用来判「有链」）
        val learnable = if (previous != null && predictionOn()) previous else null
        val symbol = text.trim().takeIf { SymbolRules.isSymbol(it) }
        if (symbol != null) {
            if (learnable != null) {
                localBigram.recordSymbol(learnable, symbol)
                if (inputProfile.logText) Timber.d("symbol: $learnable -> $symbol")
            }
            predictionChain.clear()
            return
        }
        val word = LearnableWord.normalize(text)
        if (word == null) {
            predictionChain.clear()
            return
        }
        if (learnable != null) {
            localBigram.record(learnable, word)
            // 同时记录三元组（前前词 + 前词 → 当前词），捕捉更具体的连续语境
            val history = predictionChain.history()
            if (history.size >= 2) {
                val prev1 = history[history.size - 2]
                localBigram.recordTrigram(prev1, learnable, word)
            }
            if (inputProfile.logText) Timber.d("bigram: $learnable -> $word")
        }
        localBigram.undemote(word)
        candidateReranker.recordCommitted(word, committedPinyin)
        predictionChain.push(word)
    }

    /** 空闲切进非敏感输入框时，异步读取光标前末尾汉字补种联想上下文（严禁在主线程首键同步 Binder IPC） */
    private fun seedPredictionFromEditor() {
        if (!inputProfile.predict || !inputProfile.learn || asciiMode || inputProfile.numeric || inputProfile.sensitive) return
        if (composingText.isNotEmpty() || (!predictionOn() && hasGrammarModelCached)) return
        val ic = currentInputConnection ?: return
        scope.launch(Dispatchers.IO) {
            val before = runCatching { ic.getTextBeforeCursor(16, 0)?.toString() }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main) {
                if (predictionChain.last == null && !asciiMode && inputProfile.predict) {
                    predictionChain.seedFromEditor(before)
                }
            }
        }
    }

    /** 「联想」总开关：显示与词对学习共用一个（关 = 不显示、也不学习） */
    private fun predictionOn(): Boolean =
        runCatching { RimeCompat.isOn(rime, RimeCompat.PREDICTION) }.getOrDefault(false)

    /** 「智能拼写纠错」总开关：关闭时三层纠错（Rime 容错、落点联合纠错、前文感知纠错）统一静默 */
    private fun correctionOn(): Boolean =
        runCatching { RimeCompat.isOn(rime, RimeCompat.CORRECTION) }.getOrDefault(true)

    /**
     * 现在该给哪几条联想：邮箱 / 网址后缀优先（`@`/域名 `.` 上下文），
     * 否则走中文下一词联想（组合中、开关关、密码框、没有上一个词 → 空）。
     */
    private fun currentLocalPredictions(): List<String> = currentLocalPredictionResult().words

    private fun currentLocalPredictionResult(): com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult {
        if (englishComposingActive()) {
            EnglishSuggester.ensureLoaded(applicationContext)
            return com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult(
                EnglishSuggester.suggest(englishComposing.toString(), 5),
                emptySet(),
            )
        }
        val email = currentEmailPredictions()
        if (email.isNotEmpty()) {
            localEmailActions = email.associateBy { it.display }
            return com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult(
                email.map { it.display },
                emptySet(),
            )
        }
        localEmailActions = emptyMap()
        if (!inputProfile.predict) {
            return com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult(emptyList(), emptySet())
        }
        if (composingText.isNotEmpty()) {
            return com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult(emptyList(), emptySet())
        }
        if (!predictionOn()) {
            return com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult(emptyList(), emptySet())
        }
        if (asciiMode) {
            if (inputProfile.sensitive || !settings.englishSuggest) {
                return com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult(emptyList(), emptySet())
            }
            val before = runCatching { currentInputConnection?.getTextBeforeCursor(32, 0)?.toString() }.getOrNull()
            val prev = extractTrailingEnglishWordAfterSpace(before) ?: lastEnglishWord?.takeIf { before?.endsWith(" ") == true }
            val eng = if (prev != null) EnglishSuggester.predictNext(prev, LOCAL_PREDICT_LIMIT) else emptyList()
            return com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult(eng, emptySet())
        }
        // 最近 3 个词的最后一个就是 prev；前面两个给未来的三元组 / 云端来源用，
        // 本地来源目前只读 prev，不会因为多传而改变结果。链空 = 不给候选。
        val context =
            predictionChain.context()
                ?: return com.osfans.trime.wanwen.predict.SmartPredictionEngine.PredictionResult(emptyList(), emptySet())
        return predictionEngine.predictDetailed(context, LOCAL_PREDICT_LIMIT)
    }

    /** 从光标前文本提取「英文词 + 空格」里的英文词，用于英文下一词预测 */
    private fun extractTrailingEnglishWordAfterSpace(before: String?): String? {
        if (before.isNullOrEmpty() || !before.endsWith(' ')) return null
        val trimmed = before.dropLast(1)
        if (trimmed.isEmpty()) return null
        var i = trimmed.length - 1
        while (i >= 0 && (trimmed[i].isLetter() || trimmed[i] == '\'')) {
            i--
        }
        val word = trimmed.substring(i + 1)
        return word.takeIf { it.isNotEmpty() && it.any { ch -> ch.isLetter() } }
    }

    /** 邮箱 / 网址后缀候选：只看光标前文本与输入框类型，不依赖中文联想开关 */
    private fun currentEmailPredictions(): List<EmailDomainPredictionSource.Suggestion> {
        if (inputProfile.sensitive || !inputProfile.predict) return emptyList()
        if (composingText.isNotEmpty()) return emptyList()
        val before =
            runCatching { currentInputConnection?.getTextBeforeCursor(128, 0)?.toString() }
                .getOrNull()
                ?: return emptyList()
        if (before.isEmpty()) return emptyList()
        return emailDomainSource.suggest(
            textBeforeCursor = before,
            limit = LOCAL_PREDICT_LIMIT,
            urlMode = isUriInput(),
        )
    }

    private fun isUriInput(): Boolean {
        val type = currentInputEditorInfo?.inputType ?: return false
        return (type and 0xFF0) == InputType.TYPE_TEXT_VARIATION_URI
    }

    /**
     * 载入单字后续表（`assets/shared/predict/char-next.tsv`，约 100 KB / 6000 个首字）。
     *
     * 读失败只让这一路闭嘴（空表），并留一条 warning——表是生成物，坏了是打包问题，
     * 不该让输入法起不来。解析在 `CharNextSource.load` 里做，这里只负责打开资产。
     */
    private fun loadCharNext(): CharNextSource =
        runCatching {
            assets.open(CharNextSource.ASSET_PATH)
                .bufferedReader(Charsets.UTF_8)
                .use { CharNextSource.load(it) }
        }.getOrElse { error ->
            Timber.w(error, "char-next 表读取失败，单字补全不可用")
            CharNextSource.empty()
        }

    /** 单字前缀词表：读失败只让这一路闭嘴，不阻塞输入法启动 */
    private fun loadWordPrefix(): WordPrefixPredictionSource =
        runCatching {
            assets.open(WordPrefixPredictionSource.ASSET_PATH)
                .bufferedReader(Charsets.UTF_8)
                .use { WordPrefixPredictionSource.load(it) }
        }.getOrElse { error ->
            Timber.w(error, "word-prefix 表读取失败，单字前缀词不可用")
            WordPrefixPredictionSource.empty()
        }

    /** 词库搭配表：读失败只让这一路闭嘴 */
    private fun loadWordBigram(): WordBigramPredictionSource =
        runCatching {
            assets.open(WordBigramPredictionSource.ASSET_PATH)
                .bufferedReader(Charsets.UTF_8)
                .use { WordBigramPredictionSource.load(it) }
        }.getOrElse { error ->
            Timber.w(error, "word-bigram 表读取失败，词库搭配不可用")
            WordBigramPredictionSource.empty()
        }

    /** 通用双词联想表：优先读在线更新目录，缺省回退随包资产，缺失时静默降级为空表 */
    private fun loadWordPairNext(): BuiltinWordPairNextSource {
        val otaFile = File(filesDir, BuiltinWordPairNextSource.OTA_REL_PATH)
        if (otaFile.isFile && otaFile.length() > 0L) {
            val loaded =
                runCatching {
                    otaFile.bufferedReader(Charsets.UTF_8).use { BuiltinWordPairNextSource.load(it) }
                }.onFailure { error ->
                    Timber.w(error, "word-pair-next 在线更新表读取失败，回退内置表")
                }.getOrNull()
            if (loaded != null && loaded.size > 0) return loaded
        }
        return runCatching {
            assets.open(BuiltinWordPairNextSource.ASSET_PATH)
                .bufferedReader(Charsets.UTF_8)
                .use { BuiltinWordPairNextSource.load(it) }
        }.getOrElse { BuiltinWordPairNextSource.empty() }
    }

    /** 通用词级联想表：优先读在线更新目录，缺省回退随包资产，缺失时静默降级为空表 */
    private fun loadWordNext(): BuiltinWordNextSource {
        val otaFile = File(filesDir, BuiltinWordNextSource.OTA_REL_PATH)
        if (otaFile.isFile && otaFile.length() > 0L) {
            val loaded =
                runCatching {
                    otaFile.bufferedReader(Charsets.UTF_8).use { BuiltinWordNextSource.load(it) }
                }.onFailure { error ->
                    Timber.w(error, "word-next 在线更新表读取失败，回退内置表")
                }.getOrNull()
            if (loaded != null && loaded.size > 0) return loaded
        }
        return runCatching {
            assets.open(BuiltinWordNextSource.ASSET_PATH)
                .bufferedReader(Charsets.UTF_8)
                .use { BuiltinWordNextSource.load(it) }
        }.getOrElse { BuiltinWordNextSource.empty() }
    }

    /** Qwen 实测标点先验表：读失败只让这一路闭嘴 */
    private fun loadPunctProbs(): com.osfans.trime.wanwen.predict.PunctProbsPredictionSource =
        runCatching {
            assets.open(com.osfans.trime.wanwen.predict.PunctProbsPredictionSource.ASSET_PATH)
                .bufferedReader(Charsets.UTF_8)
                .use { com.osfans.trime.wanwen.predict.PunctProbsPredictionSource.load(it) }
        }.getOrElse { error ->
            Timber.w(error, "punct-probs 表读取失败，长尾标点先验不可用")
            com.osfans.trime.wanwen.predict.PunctProbsPredictionSource.empty()
        }

    /** 后台加载或热重载静态联想表（含在线更新后的 word-next.tsv） */
    private fun reloadStaticPredictionTables() {
        scope.launch(Dispatchers.IO) {
            val charNext = loadCharNext()
            val wordPrefix = loadWordPrefix()
            val wordBigram = loadWordBigram()
            val wordPairNext = loadWordPairNext()
            val wordNext = loadWordNext()
            val punctProbs = loadPunctProbs()
            val lexicon = HashSet<String>(65536)
            wordNext.collectKnownWords(lexicon)
            wordPairNext.collectKnownWords(lexicon)
            wordBigram.collectKnownWords(lexicon)
            freePredictLexicon = lexicon
            predictionEngine =
                SmartPredictionEngine(
                    sources =
                        listOf(
                            LearnedSymbolPredictionSource(localBigram),
                            RuleSymbolPredictionSource(),
                            punctProbs,
                            LearnedTrigramPredictionSource(localBigram),
                            LearnedNextPredictionSource(localBigram),
                            CharNextPredictionSource(charNext),
                            wordPairNext,
                            wordBigram,
                            wordNext,
                            wordPrefix,
                        ),
                    isSuppressed = localBigram::isDemoted,
                )
        }
    }

    /** 退格把联想链作废之后：候选栏立刻按「没有上一个词」重画（含展开层收起） */
    private fun clearPredictionsAfterBackspace() {
        localPredictions = emptyList()
        localLearnedPredictions = emptySet()
        localLearnedSymbols = emptySet()
        clearNeuralPredState()
        Timber.d("predict chain cleared (backspace) ${predictionChain.describe()}")
        syncCandidatesToUi()
    }

    /** 引擎没消化的键转给编辑框：回车走动作、其余按物理键、字符直接上屏 */
    private fun forwardKeyToEditor(data: RimeMessage.KeyMessage.Data) {
        val value = data.value.value
        val keyCode = data.value.keyCode
        when {
            value == RimeKeyMapping.RimeKey_Return -> sendEnterToEditor()

            keyCode != KeyEvent.KEYCODE_UNKNOWN -> sendDownUpKeyEvents(keyCode)

            value > 0 -> commitText(value.toChar().toString())

            else -> Timber.w("Unhandled key: $value")
        }
    }

    private fun sendEnterToEditor() {
        val info = currentInputEditorInfo
        val action = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val ic = currentInputConnection
        if (ic != null && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }
    // ---- debug 实测桥（仅 debug APK）：真实 KeyboardView 触摸 → 服务按键 → 引擎 → 候选 ----

    private fun registerInputDebugReceiver() {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context?,
                    intent: Intent?,
                ) {
                    if (intent?.action != ACTION_DEBUG_INPUT) return
                    uiHandler.post { runDebugInputCommand(intent) }
                }
            }
        val filter = IntentFilter(ACTION_DEBUG_INPUT)
        ContextCompat.registerReceiver(
            this,
            receiver,
            filter,
            WanwenApplication.PERMISSION_TEST_INPUT_METHOD,
            null,
            ContextCompat.RECEIVER_EXPORTED,
        )
        debugInputReceiver = receiver
        Timber.d("debug input receiver registered")
    }

    private fun placedKeysOf(kb: KeyboardView): List<PlacedKey> {
        val f = KeyboardView::class.java.getDeclaredField("placedKeys")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(kb) as? List<PlacedKey> ?: emptyList()
    }

    private fun debugFindKey(
        placed: List<PlacedKey>,
        ch: Char,
    ): PlacedKey? {
        val actionMatch: (KeyAction) -> Boolean =
            when {
                ch == '\b' -> { a -> a is KeyAction.Backspace }
                ch == ' ' -> { a -> a == KeyAction.Space }
                ch == '\n' -> { a -> a == KeyAction.Enter }
                keyboardView?.layout === KeyLayout.t9 && ch in '2'..'9' -> { a -> (a as? KeyAction.T9Digit)?.digit == ch.digitToInt() }
                ch == '\'' -> { a -> a == KeyAction.T9Separator }
                else -> { a -> (a as? KeyAction.ToRime)?.value == ch.code }
            }
        return placed.firstOrNull { actionMatch(it.key.action) }
    }

    private fun debugTapKey(ch: Char): Boolean = debugTapKeyAt(ch, dxPx = 0f, dyPx = 0f)

    private fun debugTapKeyAt(
        ch: Char,
        dxPx: Float,
        dyPx: Float,
    ): Boolean {
        val kb = keyboardView ?: return false
        val placed = placedKeysOf(kb)
        val w = debugFindKey(placed, ch)
        if (w == null) {
            Timber.w("debug-input no key for Chars=$ch layout=${kb.layout.id} placed=${placed.size}")
            return false
        }
        val x = w.rect.centerX() + dxPx
        val y = w.rect.centerY() + dyPx
        val downTime = SystemClock.uptimeMillis()
        val props = arrayOf(PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 0.05f })
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        val up = MotionEvent.obtain(downTime, downTime + 24L, MotionEvent.ACTION_UP, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        val downRet = kb.dispatchTouchEvent(down)
        val upRet = kb.dispatchTouchEvent(up)
        Timber.d(
            "debug-input tap ch=%s xy=[%.1f,%.1f] off=[%.1f,%.1f] rect=[%.1f,%.1f,%.1f,%.1f] size=%.3f down=%s up=%s attached=%s",
            ch, x, y, dxPx, dyPx, w.rect.left, w.rect.top, w.rect.right, w.rect.bottom, down.getSize(0), downRet, upRet, kb.isAttachedToWindow,
        )
        down.recycle()
        up.recycle()
        return true
    }

    private fun debugDispatchPointers(
        kb: KeyboardView,
        downTime: Long,
        eventTime: Long,
        action: Int,
        active: List<DebugPointer>,
    ): Boolean {
        val count = active.size
        val props =
            Array(count) { i ->
                PointerProperties().apply {
                    id = active[i].id
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            }
        val coords =
            Array(count) { i ->
                PointerCoords().apply {
                    x = active[i].x
                    y = active[i].y
                    pressure = 1f
                    size = active[i].size
                }
            }
        val ev =
            MotionEvent.obtain(
                downTime,
                eventTime,
                action,
                count,
                props,
                coords,
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
        val ret = kb.dispatchTouchEvent(ev)
        ev.recycle()
        return ret
    }

    private data class DebugPointer(
        val id: Int,
        val x: Float,
        val y: Float,
        val size: Float = 0.05f,
    )

    private fun debugDumpKeys(tag: String) {
        val kb = keyboardView ?: return
        val placed = placedKeysOf(kb)
        Timber.i("debug-input keys-begin tag=%s layout=%s count=%d view=[%d,%d]", tag, kb.layout.id, placed.size, kb.width, kb.height)
        for (w in placed) {
            Timber.i(
                "debug-input key label=%s action=%s rect=[%.1f,%.1f,%.1f,%.1f]",
                w.key.label,
                w.key.action::class.simpleName + ":" + w.key.action.toString(),
                w.rect.left,
                w.rect.top,
                w.rect.right,
                w.rect.bottom,
            )
        }
        Timber.i("debug-input keys-end tag=%s", tag)
    }

    private fun debugTapXy(
        x: Float,
        y: Float,
        dx: Float,
        dy: Float,
        holdMs: Long,
        size: Float,
        dumpDelayMs: Long,
        tag: String,
    ) {
        val kb = keyboardView ?: return
        val downTime = SystemClock.uptimeMillis()
        val downPtr = DebugPointer(id = 0, x = x, y = y, size = size)
        val downRet = debugDispatchPointers(kb, downTime, downTime, MotionEvent.ACTION_DOWN, listOf(downPtr))
        Timber.d(
            "debug-input tap_xy tag=%s xy=[%.1f,%.1f] delta=[%.1f,%.1f] hold=%d size=%.3f down=%s",
            tag, x, y, dx, dy, holdMs, size, downRet,
        )
        val hasMove = dx != 0f || dy != 0f
        if (hasMove) {
            val steps = 4
            for (s in 1..steps) {
                val frac = s.toFloat() / steps
                val delay = (holdMs * s / (steps + 1)).coerceAtLeast(1L)
                uiHandler.postDelayed({
                    val cur = DebugPointer(id = 0, x = x + dx * frac, y = y + dy * frac, size = size)
                    debugDispatchPointers(kb, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, listOf(cur))
                }, delay)
            }
        }
        uiHandler.postDelayed({
            val endPtr = DebugPointer(id = 0, x = x + dx, y = y + dy, size = size)
            val upRet = debugDispatchPointers(kb, downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, listOf(endPtr))
            Timber.d("debug-input tap_xy-up tag=%s end=[%.1f,%.1f] up=%s", tag, endPtr.x, endPtr.y, upRet)
        }, holdMs)
        uiHandler.postDelayed({ debugDumpReply(tag) }, holdMs + dumpDelayMs)
    }

    private fun debugRollover(
        text: String,
        stepMs: Long,
        dwellMs: Long,
        tag: String,
    ) {
        val kb = keyboardView ?: return
        if (text.isEmpty()) {
            debugDumpReply(tag)
            return
        }
        val placed = placedKeysOf(kb)
        val targets =
            text.mapIndexedNotNull { idx, ch ->
                val w = debugFindKey(placed, ch)
                if (w == null) {
                    Timber.w("debug-input rollover missing key ch=%s", ch)
                    null
                } else {
                    DebugPointer(id = idx, x = w.rect.centerX(), y = w.rect.centerY())
                }
            }
        Timber.i("debug-input rollover tag=%s text=%s count=%d step=%d dwell=%d", tag, text, targets.size, stepMs, dwellMs)
        if (targets.isEmpty()) {
            debugDumpReply(tag)
            return
        }
        val active = mutableListOf<DebugPointer>()
        var seqDownTime = 0L
        for ((i, ptr) in targets.withIndex()) {
            val downDelay = i * stepMs
            val upDelay = downDelay + dwellMs
            uiHandler.postDelayed({
                val now = SystemClock.uptimeMillis()
                if (active.isEmpty()) seqDownTime = now
                active += ptr
                val action =
                    if (active.size == 1) {
                        MotionEvent.ACTION_DOWN
                    } else {
                        val idx = active.size - 1
                        MotionEvent.ACTION_POINTER_DOWN or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    }
                val ret = debugDispatchPointers(kb, seqDownTime, now, action, active)
                Timber.d("debug-input rollover-down tag=%s id=%d xy=[%.1f,%.1f] active=%d ret=%s", tag, ptr.id, ptr.x, ptr.y, active.size, ret)
            }, downDelay)
            uiHandler.postDelayed({
                val now = SystemClock.uptimeMillis()
                val idx = active.indexOfFirst { it.id == ptr.id }
                if (idx >= 0) {
                    val action =
                        if (active.size == 1) {
                            MotionEvent.ACTION_UP
                        } else {
                            MotionEvent.ACTION_POINTER_UP or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                        }
                    val ret = debugDispatchPointers(kb, seqDownTime, now, action, active)
                    active.removeAt(idx)
                    Timber.d("debug-input rollover-up tag=%s id=%d rem=%d ret=%s", tag, ptr.id, active.size, ret)
                }
            }, upDelay)
        }
        val totalWait = (targets.size - 1) * stepMs + dwellMs + 700L
        uiHandler.postDelayed({ debugDumpReply(tag) }, totalWait)
    }

    private fun debugHoldKey(ch: Char, holdMs: Long): Boolean {
        val kb = keyboardView ?: return false
        val placed = placedKeysOf(kb)
        val target = if (ch == '\b') placed.firstOrNull { it.key.action is KeyAction.Backspace } ?: return false else return false
        val x = target.rect.centerX()
        val y = target.rect.centerY()
        val t = SystemClock.uptimeMillis()
        val props = arrayOf(PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 0.05f })
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        kb.dispatchTouchEvent(down)
        down.recycle()
        uiHandler.postDelayed({
            val tu = SystemClock.uptimeMillis()
            val up = MotionEvent.obtain(t, tu, MotionEvent.ACTION_UP, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            kb.dispatchTouchEvent(up)
            up.recycle()
        }, holdMs)
        return true
    }

    private fun debugDumpReply(tag: String) {
        val ic = currentInputConnection
        val editor =
            ic?.let { c ->
                runCatching { c.getSurroundingText(0, 160, 0)?.text?.toString() ?: "" }.getOrNull()
            } ?: ""
        val top = candidates.take(6).joinToString("|") { it.text }
        val schema = runCatching { rime.run { statusCached.schemaId } }.getOrDefault("?")
        val kb = keyboardView
        val placed = kb?.let { placedKeysOf(it) } ?: emptyList()
        val first = placed.firstOrNull()?.rect
        val last = placed.maxByOrNull { it.rect.right }?.rect
        Timber.i(
            "debug-input dump tag=%s layout=%s rows=%d placed=%d oneHand=%s numberRow=%s first=[%.1f,%.1f,%.1f,%.1f] lastRight=%.1f schema=%s pending=%d cands=%d top=%s comp=%s echo=%s editor=%s",
            tag,
            kb?.layout?.id,
            kb?.layout?.rowCount ?: -1,
            placed.size,
            settings.oneHand.key,
            settings.numberRow,
            first?.left ?: -1f,
            first?.top ?: -1f,
            first?.right ?: -1f,
            first?.bottom ?: -1f,
            last?.right ?: -1f,
            schema,
            pendingKeyCount.get(),
            candidates.size,
            top,
            composingText,
            echoBuffer.toString(),
            editor,
        )
    }

    private fun runDebugInputCommand(intent: Intent) {
        val tag = intent.getStringExtra("tag") ?: "default"
        when (intent.getStringExtra("cmd")) {
            "layout" -> {
                val layout = if (intent.getStringExtra("value") == "t9") KeyLayout.t9 else lettersLayout()
                setLayout(layout)
                Timber.i("debug-input layout set=%s", layout.id)
                debugDumpReply(tag)
            }

            "ascii" -> {
                setAsciiMode(intent.getStringExtra("value") == "1", oneShot = false)
                Timber.i("debug-input ascii=%s", asciiMode)
                debugDumpReply(tag)
            }

            "type" -> {
                intent.getStringExtra("layout")?.let { value ->
                    setLayout(if (value == "t9") KeyLayout.t9 else lettersLayout())
                }
                val text = intent.getStringExtra("text") ?: ""
                val interval = intent.getIntExtra("intervalMs", 8).toLong().coerceAtLeast(0L)
                Timber.i("debug-input type text=%s interval=%d placed=%d", text, interval, keyboardView?.let { placedKeysOf(it).size } ?: -1)
                if (interval == 0L) {
                    // 同步扇出：模拟真机「已排队上的整串按键」，验证 P4 批量吃键
                    for (ch in text) debugTapKey(ch)
                    uiHandler.postDelayed({ debugDumpReply(tag) }, 900L)
                    return
                }
                var index = 0
                fun next() {
                    if (index >= text.length) {
                        uiHandler.postDelayed({ debugDumpReply(tag) }, 700L)
                        return
                    }
                    debugTapKey(text[index++])
                    uiHandler.postDelayed({ next() }, interval)
                }
                next()
            }

            "backspace" -> {
                val count = intent.getIntExtra("count", 1)
                val interval = intent.getIntExtra("intervalMs", 120).toLong().coerceAtLeast(4L)
                var index = 0
                fun next() {
                    if (index >= count) {
                        uiHandler.postDelayed({ debugDumpReply(tag) }, 500L)
                        return
                    }
                    debugTapKey('\b')
                    index++
                    uiHandler.postDelayed({ next() }, interval)
                }
                next()
            }

            "hold" -> {
                val holdMs = intent.getIntExtra("holdMs", 800).toLong().coerceAtLeast(100L)
                debugDumpReply(tag)
                debugHoldKey('\b', holdMs)
                uiHandler.postDelayed({ debugDumpReply("$tag-after-hold") }, holdMs + 500L)
            }

            "onehand" -> {
                settings.oneHand =
                    when (intent.getStringExtra("value")) {
                        "left" -> OneHandSetting.LEFT
                        "right" -> OneHandSetting.RIGHT
                        else -> OneHandSetting.OFF
                    }
                applyPreferences()
                Timber.i("debug-input oneHand=%s", settings.oneHand.key)
                uiHandler.postDelayed({ debugDumpReply(tag) }, 300L)
            }

            "numberrow" -> {
                settings.numberRow = intent.getStringExtra("value") == "1"
                applyPreferences()
                if (keyboardView?.layout?.id == KeyLayout.letters.id) setLayout(lettersLayout())
                Timber.i("debug-input numberRow=%s", settings.numberRow)
                uiHandler.postDelayed({ debugDumpReply(tag) }, 300L)
            }

            "scheme" -> {
                val scheme =
                    when (intent.getStringExtra("value")) {
                        "xiaohe" -> com.osfans.trime.wanwen.config.PinyinScheme.XIAOHE
                        "ziranma" -> com.osfans.trime.wanwen.config.PinyinScheme.ZIRANMA
                        else -> com.osfans.trime.wanwen.config.PinyinScheme.FULL
                    }
                ConfigEngine.setPinyinScheme(scheme, this)
                scope.launch(engineThread) {
                    rime.runOnReady { deploy() }
                    Timber.i("debug-input scheme=%s", scheme.id)
                    uiHandler.postDelayed({ debugDumpReply(tag) }, 1500L)
                }
            }

            "panel" -> {
                when (intent.getStringExtra("value")) {
                    "emoji" -> openPanel(PanelKind.EMOJI)
                    "symbol" -> openPanel(PanelKind.SYMBOL)
                    "clipboard" -> openPanel(PanelKind.CLIPBOARD)
                    "phrase" -> openPanel(PanelKind.PHRASE)
                    else -> closePanel()
                }
                uiHandler.postDelayed({ debugDumpReply("$tag-panel") }, 400L)
            }

            "dump" -> debugDumpReply(tag)

            "keys" -> debugDumpKeys(tag)

            "tap_xy" -> {
                val x = intent.getFloatExtra("x", 0f)
                val y = intent.getFloatExtra("y", 0f)
                val dx = intent.getFloatExtra("dx", 0f)
                val dy = intent.getFloatExtra("dy", 0f)
                val holdMs = intent.getIntExtra("holdMs", 24).toLong().coerceAtLeast(8L)
                val size = intent.getFloatExtra("size", 0.05f)
                val dumpDelayMs = intent.getIntExtra("dumpDelayMs", 300).toLong().coerceAtLeast(0L)
                debugTapXy(x, y, dx, dy, holdMs, size, dumpDelayMs, tag)
            }

            "type_offset" -> {
                intent.getStringExtra("layout")?.let { value ->
                    setLayout(if (value == "t9") KeyLayout.t9 else lettersLayout())
                }
                val text = intent.getStringExtra("text") ?: ""
                val offsetIndex = intent.getIntExtra("offsetIndex", -1)
                val dxPx = intent.getFloatExtra("dxPx", 0f)
                val dyPx = intent.getFloatExtra("dyPx", 0f)
                val interval = intent.getIntExtra("intervalMs", 60).toLong().coerceAtLeast(10L)
                Timber.i("debug-input type_offset text=%s idx=%d off=[%.1f,%.1f] interval=%d", text, offsetIndex, dxPx, dyPx, interval)
                var index = 0
                fun next() {
                    if (index >= text.length) {
                        uiHandler.postDelayed({ debugDumpReply(tag) }, 700L)
                        return
                    }
                    val apply = offsetIndex < 0 || index == offsetIndex
                    debugTapKeyAt(text[index], if (apply) dxPx else 0f, if (apply) dyPx else 0f)
                    index++
                    uiHandler.postDelayed({ next() }, interval)
                }
                next()
            }

            "rollover" -> {
                intent.getStringExtra("layout")?.let { value ->
                    setLayout(if (value == "t9") KeyLayout.t9 else lettersLayout())
                }
                val text = intent.getStringExtra("text") ?: ""
                val stepMs = intent.getIntExtra("stepMs", 25).toLong().coerceAtLeast(10L)
                val dwellMs = intent.getIntExtra("dwellMs", 50).toLong().coerceAtLeast(20L)
                debugRollover(text, stepMs, dwellMs, tag)
            }
        }
    }

    companion object {
        private const val ACTION_DEBUG_INPUT = "io.github.miscbox.wanwen.debug.INPUT"

        @Volatile
        private var activeBigram: LocalBigramStore? = null

        @Volatile
        private var activeService: WanwenImeService? = null

        /** 软键盘窗口是否正在前台展示（供后台词库自动更新避免打字中触发 deploy） */
        @Volatile
        var isKeyboardVisible: Boolean = false

        /** 后台自动更新已完成写盘但因正在打字延后部署，收起键盘后自动补跑 */
        @Volatile
        var pendingIdleDictDeploy: Boolean = false

        private val idleDeployInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

        /** 设置页「联想词库」管理共用服务里同一份内存表，避免两个实例互相覆盖 */
        fun activeBigramStore(): LocalBigramStore? = activeBigram

        /** 在线更新通用联想词库后热重载内存表，无需重启输入法 */
        fun reloadPredictionTables(context: Context) {
            activeService?.reloadStaticPredictionTables()
        }
    }

}
