/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.rime

import android.content.Context
import android.net.Uri
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.InsertRegistry
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import com.osfans.trime.wanwen.plugins.PluginEntry
import com.osfans.trime.wanwen.plugins.PluginStore
import timber.log.Timber

/**
 * Rime 兼容层的**唯一门面**。
 *
 * 上层（设置页 / 输入法服务）只认这里的 [Toggle] 与四个函数，不直接读 `RimeApi` 的
 * option、不自己拼 `*.custom.yaml`。原因有三条，都是踩过的：
 *
 * 1. **一个真相源**：四个开关的键名、默认值、写进配置的形态只在这里定义，界面按
 *    [TOGGLES] 渲染，不存在「界面写 fuzzy、引擎读 fuzzy_enabled」这种对不上的情况；
 * 2. **写配置必须幂等**：`rime_mint.custom.yaml` 里已经有语法模型插件的一段标记，
 *    谁都可以往里加行，但**只能动自己的那几行**——否则一开模糊音就把模型配置删了；
 * 3. **哪一项需要重建词库要说清楚**：Rime 的 option 是运行时的，`speller/algebra`
 *    与 `translator/enable_correction` 是**编译进 prism / 纠错表**的，改完必须
 *    `deploy()` 才生效。[set] 的返回值就是这件事。
 *
 * ## 四个开关各自是什么
 *
 * | key | 落点 | 生效方式 | 说明 |
 * |:---|:---|:---|:---|
 * | `touch_enhance` | 本机设置 | 立即（键盘重排命中区） | 纯客户端：键帽外、命中区内的点按 |
 * | `fuzzy` | `insert:fuzzy_pinyin` 段（config.json 生成） | **需要 deploy** | 6 条 derive 规则 |
 * | `correction` | `translator/enable_correction` | **需要 deploy** | Rime 自带的按键纠错（薄荷方案里注释掉的那一行） |
 * | `prediction` | 本机设置（config.json 的 `insert:predict`） | **立即** | 纯客户端联想：`PredictionEngine` |
 *
 * ## 关于联想（`prediction`）
 *
 * **不走引擎、不碰配置文本**。候选由客户端 `wanwen/predict/PredictionEngine` 给（当前只有
 * 本机词对 `LocalBigramSource`），显示与学习共用一个开关：关＝不显示也不学。
 *
 * 历史版本走的是 `librime-predict` 插件（方案里插 `predictor` / `predict_translator`、
 * 推 `prediction` option、用户目录放 `predict.db`）。那条路已经下线：插件要静态语料
 * 且只按「末字」给词，给不出「这个用户刚刚写过什么」。现在既不生成那些段、也不推 option，
 * 缺 `predict.db` 不再是「联想不可用」的理由。
 */
object RimeCompat {
    /** 一个开关的登记项：键名 / 界面标题 / 一行说明 / 默认值 */
    data class Toggle(
        val key: String,
        val label: String,
        val note: String,
        val default: Boolean,
    )

    const val TOUCH_ENHANCE = "touch_enhance"
    const val FUZZY = "fuzzy"
    const val CORRECTION = "correction"
    const val PREDICTION = "prediction"

    /** 兼容层写进用户目录的那一段用这两个标记包起来（与语法模型插件的标记互不相干） */

    val TOGGLES: List<Toggle> =
        listOf(
            Toggle(TOUCH_ENHANCE, "触控增强", "命中区外扩到键帽外，救回贴边点按", true),
            Toggle(FUZZY, "模糊音", "zh/z、ch/c、sh/s、n/l、an/ang、en/eng、in/ing", false),
            Toggle(CORRECTION, "智能拼写纠错", "按错键也能出正确的词", true),
            Toggle(PREDICTION, "联想", "上屏后接着给出下一词", true),
        )

    private var appContext: Context? = null
    private var settings: WanwenSettings? = null

    /** 幂等：服务与设置页谁先起来都能调 */
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        settings = WanwenSettings(app)
    }

    private fun requireSettings(): WanwenSettings =
        settings ?: throw IllegalStateException("RimeCompat.init(context) 未调用")

    private fun requireContext(): Context =
        appContext ?: throw IllegalStateException("RimeCompat.init(context) 未调用")

    // ---- 开关 ----

    /**
     * 开关是否打开。
     *
     * 读的是**本机已保存的意图**，不是引擎 option：设置页在 UI 线程上调它，而
     * `RimeSession.run{}` 是 `runBlocking`，部署期间会把界面卡住几秒。引擎侧由
     * [set] 与 [applySaved] 负责对齐，两边不会长期分叉。
     *
     * [session] 允许为 null（设置页只读意图时不借引擎）；传进来也不会阻塞等待。
     */
    @Suppress("UNUSED_PARAMETER")
    fun isOn(
        session: RimeSession?,
        key: String,
    ): Boolean {
        val s = requireSettings()
        val cfg = runCatching { ConfigEngine.current(requireContext()) }.getOrNull()
        return when (key) {
            TOUCH_ENHANCE -> s.touchEnhance
            // 配置真相源是 config.json（v2）：开关状态从 ConfigEngine 读，settings 只做旧档兼容
            FUZZY -> cfg?.isInsertOn(InsertRegistry.FUZZY_PINYIN) ?: s.fuzzy
            CORRECTION -> cfg?.correction ?: s.correction
            PREDICTION -> cfg?.isInsertOn(InsertRegistry.PREDICT) ?: s.prediction
            else -> false
        }
    }

    /**
     * 写一个开关。
     *
     * @return `true` = 需要 `deploy()` 才生效（调用方据此给「正在重建词库」的反馈）
     */
    fun set(
        session: RimeSession?,
        key: String,
        on: Boolean,
    ): Boolean {
        val s = requireSettings()
        return when (key) {
            TOUCH_ENHANCE -> {
                s.touchEnhance = on
                false
            }

            FUZZY -> {
                s.fuzzy = on
                val written =
                    ConfigEngine.setInsert(InsertRegistry.FUZZY_PINYIN, on, requireContext())
                        .onFailure { Timber.w(it, "RimeCompat: 写模糊拼音失败") }
                        .isSuccess
                if (written) pushOption(session, FUZZY, on)
                written
            }

            CORRECTION -> {
                s.correction = on
                val written =
                    ConfigEngine.setCorrection(on, requireContext())
                        .onFailure { Timber.w(it, "RimeCompat: 写纠错失败") }
                        .isSuccess
                if (written) pushOption(session, CORRECTION, on)
                written
            }

            PREDICTION -> {
                // 纯客户端开关：只落 config.json，不写方案段、不推 option ⇒ 不需要 deploy
                val written =
                    ConfigEngine.setInsert(InsertRegistry.PREDICT, on, requireContext())
                        .onFailure { Timber.w(it, "写联想开关失败") }
                        .isSuccess
                if (!written) return false
                s.prediction = on
                false
            }

            else -> false
        }
    }

    /**
     * 引擎启动时把已保存的开关推回去，保证「重启后状态一致」。
     *
     * 只同步 option 与配置文本，**不主动 deploy**：服务启动本来就带着一次部署，
     * 再叠一次会把首屏拖长一倍。
     */
    fun applySaved(session: RimeSession) {
        val s = requireSettings()
        val cfg = runCatching { ConfigEngine.current(requireContext()) }.getOrNull()
        val fuzzy = cfg?.isInsertOn(InsertRegistry.FUZZY_PINYIN) ?: s.fuzzy
        // 以 config.json 为唯一真相源，不再拿 SharedPreferences 旧默认值反向覆写 config.json
        val correction = cfg?.correction ?: s.correction
        if (s.correction != correction) s.correction = correction
        session.runIfReady {
            setRuntimeOption(FUZZY, fuzzy)
            setRuntimeOption(CORRECTION, correction)
        }
        Timber.d("RimeCompat applied: touch=${s.touchEnhance} fuzzy=$fuzzy correction=$correction")
    }

    private fun pushOption(
        session: RimeSession?,
        key: String,
        on: Boolean,
    ) {
        // 引擎没开就只落盘：下次启动 applySaved 会按 config.json 推一遍
        session ?: return
        session.runIfReady { setRuntimeOption(key, on) }
    }

    // ---- 模型生命周期（薄封装，不重写那套逻辑）----

    fun loadModel(
        context: Context,
        uri: Uri,
        displayName: String?,
    ): GrammarPluginManager.ImportResult = manager(context).importFrom(uri, displayName)

    fun removeModel(
        context: Context,
        entry: PluginEntry,
    ): GrammarPluginManager.OpResult = manager(context).delete(entry)

    fun listModels(context: Context): List<PluginEntry> = manager(context).grammarEntries()

    fun setModelEnabled(
        context: Context,
        entry: PluginEntry,
        on: Boolean,
        onStep: (String) -> Unit = {},
    ): GrammarPluginManager.OpResult =
        if (on) manager(context).enable(entry, onStep) else manager(context).disable(entry)

    /**
     * 按**模型包 id** 启用/停用（v2 §2.3 的插拔口径）。
     *
     * 与上面那个按 [PluginEntry]（用户自己导入的 .gram）的入口并存：
     * 这条走模型包——清单与参数取 APK 内的 `models/<id>/model.json`，写
     * `# >>> wanwen:insert:model:<id> >>>` 整段；停用删段，模型参数随段一起消失。
     *
     * 启用前校验本体存在、字节数与 **sha256** 一致，不匹配**拒绝启用**并给出原因
     * （不制造「开关开着但不生效」）。
     */
    fun setModelEnabled(
        context: Context,
        id: String,
        on: Boolean,
    ): Result<Unit> {
        ConfigEngine.init(context)
        return ConfigEngine.setModel(id, on, context)
    }

    private fun manager(context: Context): GrammarPluginManager {
        val app = context.applicationContext
        return GrammarPluginManager(app, PluginStore(app))
    }
}
