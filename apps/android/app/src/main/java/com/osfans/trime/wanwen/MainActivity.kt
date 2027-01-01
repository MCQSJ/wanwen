/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import com.osfans.trime.wanwen.plugins.GrammarModelPolicy
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import com.osfans.trime.wanwen.plugins.PluginStore
import com.osfans.trime.wanwen.ui2.WanwenAppUi
import com.osfans.trime.wanwen.ui2.WanwenTheme

/**
 * 主界面：首页 / 输入 / 扩展 / 我的。
 *
 * 四页共用一套 token 与组件（`ui2`），底部导航是悬浮玻璃胶囊；二级页隐藏导航、
 * 左上 40 圆钮返回。**不再用 ViewPager2**——横滑翻页会和二级页里的滑动打架，
 * 四个根页只做显隐，切回来滚动位置还在。
 */
class MainActivity : Activity() {
    private lateinit var appUi: WanwenAppUi

    /** 本次进程是否已经试着上报过今日统计（真去重靠 last_ingested_date） */
    private var ingestTried = false

    override fun onCreate(savedInstanceState: Bundle?) {
        WanwenTheme.apply(this)
        super.onCreate(savedInstanceState)

        val onboardingDone = WanwenSettings(this).onboardingDone
        if (!onboardingDone) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        // 仅在尚未编译词库（首次安装）时申请通知权限，避免已就绪的老用户每次进 App 被打扰
        if (!WanwenWarmupService.hasCompiledDict()) {
            WanwenWarmupService.ensureNotificationPermission(this)
        }

        val root =
            FrameLayout(this).apply {
                setBackgroundColor(WanwenTheme.canvas)
            }
        appUi = WanwenAppUi(this, ::openLogin, ::onLoggedOut)
        root.addView(
            appUi,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        WanwenAppUi.makeEdgeToEdge(this)
        setContentView(root)

        // 外部入口或深浅色切换重建：优先恢复 savedInstanceState 路由
        val restoredRoute = savedInstanceState?.getString(STATE_ROUTE)
        if (!restoredRoute.isNullOrBlank() && appUi.routeFromIntent(restoredRoute)) {
            // restored cleanly
        } else {
            dispatchIntent(intent)
        }

        // Android 13+ 的返回键走 OnBackInvokedDispatcher（15+ 默认开启预测式返回）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) {
                if (!appUi.handleBack()) finish()
            }
        }

        // 单一后台启动流程：清理 → schema 升级 → 内置模型就位 → 最多触发一次 deploy/warmup
        runStartupBootstrap()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::appUi.isInitialized) dispatchIntent(intent)
    }

    private fun dispatchIntent(intent: Intent?) {
        val route = intent?.getStringExtra(WanwenAppUi.EXTRA_ROUTE)
        if (!appUi.routeFromIntent(route)) {
            when (intent?.getIntExtra(EXTRA_TAB, TAB_HOME) ?: TAB_HOME) {
                TAB_SETTINGS -> appUi.switchRoot(1)
                TAB_ME -> appUi.switchRoot(3)
                else -> appUi.switchRoot(0)
            }
        }
    }

    /**
     * 随包轻量语法模型一次性就位（M1）。
     *
     * - 扫描 `assets/models/` 下任意 `.gram`，按 [GrammarModelPolicy.PREFERRED_BUNDLED] 优先；
     * - 首次启动自动导入并启用内置词级 `.gram` 模型（如 `wanwen-distill-v81-gold-zh-hans.gram`）；
     * - **已有用户启用的模型（如万象大模型）绝不覆盖**：只把内置模型放进列表（停用态），
     *   用户可在「语言模型」页一键切换 / 恢复；
     * - 全程 applicationContext 后台线程，不持有已销毁的 Activity；
     * - 用 SharedPreferences 记录已 bootstrap，避免用户手动停用内置模型后又被自动启用。
     */
    /**
     * 启动初始化合流（单一后台线程，彻底避免 T9 schema 升级、内置模型与预热服务重复触发两次 deploy）：
     * 1. 静默清理过期 APK 与中断遗留模型下载；
     * 2. 按需一次性升级旧版 `wanwen_t9.schema.yaml`（只写盘，不单独 deploy）；
     * 3. 一次性导入并默认启用内置轻量 `.gram` 模型（`deploy = false`，不单独 deploy）；
     * 4. 统一单次决策：未编译过 → 拉起一次 `WanwenWarmupService`；已编译且配置变更 → 增量 `DeployRunner.deploy()` 一次。
     */
    private fun runStartupBootstrap() {
        val appCtx = applicationContext
        val weakSelf = java.lang.ref.WeakReference(this)
        Thread({
            val res = prepareBundledAssetsSync(appCtx)
            val toast = res.toast
            val compiled = WanwenWarmupService.hasCompiledDict()
            if (!compiled) {
                val act = weakSelf.get()
                if (act != null && !act.isDestroyed && !act.isFinishing) {
                    act.runOnUiThread {
                        if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                        WanwenWarmupService.start(act)
                        if (toast != null) {
                            Toast.makeText(act, toast, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } else {
                val act = weakSelf.get()
                if (res.configChanged) {
                    if (act != null && !act.isDestroyed && !act.isFinishing) {
                        act.runOnUiThread {
                            if (act.isDestroyed || act.isFinishing) {
                                Thread({
                                    runCatching { com.osfans.trime.wanwen.config.DeployRunner.deploy(appCtx) }
                                }, "wanwen-upgrade-deploy").apply { isDaemon = true }.start()
                            } else {
                                WanwenWarmupService.startForUpdate(act)
                            }
                            if (toast != null) Toast.makeText(act, toast, Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        runCatching { com.osfans.trime.wanwen.config.DeployRunner.deploy(appCtx) }
                    }
                } else if (toast != null && act != null && !act.isDestroyed && !act.isFinishing) {
                    act.runOnUiThread {
                        if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                        Toast.makeText(act, toast, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }, "wanwen-startup-bootstrap").apply { isDaemon = true }.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::appUi.isInitialized) {
            appUi.currentRoute()?.let { outState.putString(STATE_ROUTE, it) }
        }
    }

    /** 主题明暗或 OLED 基底变化时无闪烁原地重建，保留当前停留的路由 */
    fun recreateForTheme() {
        if (::appUi.isInitialized) {
            appUi.currentRoute()?.let { intent?.putExtra(WanwenAppUi.EXTRA_ROUTE, it) }
        }
        WanwenTheme.apply(this)
        recreate()
    }

    override fun onResume() {
        super.onResume()
        if (WanwenTheme.apply(this)) {
            recreateForTheme()
            return
        }
        if (::appUi.isInitialized) appUi.refreshCurrent()
        reportStatsOnce()
        com.osfans.trime.wanwen.config.DictUpdateScheduler.triggerForegroundCheckIfDue(applicationContext)
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        if (::appUi.isInitialized && appUi.onActivityResult(requestCode, resultCode, data)) return
        super.onActivityResult(requestCode, resultCode, data)
    }

    /** 统计上报告一天只发一次；未登录、没权限都在这里挡掉，请求本身也不在主线程 */
    private fun reportStatsOnce() {
        if (ingestTried) return
        val appCtx = applicationContext
        val account = com.osfans.trime.wanwen.account.AccountStore(appCtx)
        if (!account.isLoggedIn) return
        ingestTried = true
        Thread({ com.osfans.trime.wanwen.sync.SyncEngine(appCtx).ingestStatsIfNeeded() }, "wanwen-stats-ingest")
            .apply { isDaemon = true }
            .start()
    }

    private fun onLoggedOut() {
        appUi.refreshCurrent()
    }

    private fun openLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!appUi.handleBack()) super.onBackPressed()
    }

    companion object {
        /** 从输入法的宫格菜单跳过来时带的目标页 */
        const val EXTRA_TAB = "extra_tab"
        private const val STATE_ROUTE = "wanwen_saved_route"

        /** 随包轻量模型目录：.gram 由 tools/models 拉取脚本放进 assets/models/（大二进制不进 git） */
        private const val BUNDLED_MODEL_DIR = "models"
        private const val BUNDLED_MODEL_PREFS = "wanwen_bundled_grammar"
        private const val BUNDLED_MODEL_FLAG = "bootstrapped_wanwen_v2"
        private const val RETIRED_CHAR_CLEANUP_FLAG = "retired_char_cleaned"
        private val bootstrapLock = Any()

        const val TAB_HOME = 0
        const val TAB_SETTINGS = 1
        const val TAB_ME = 2

        data class BootstrapAssetsResult(
            val configChanged: Boolean,
            val modelReady: Boolean,
            val toast: String?,
        )

        /** 幂等准备随包配置与内置语法模型（供 MainActivity 与首次引导页共用，绝不触发 deploy） */
        fun prepareBundledAssetsSync(appCtx: android.content.Context): BootstrapAssetsResult =
            synchronized(bootstrapLock) {
                // 必须在导入新版内置 .gram 之前清理旧时代残渣，避免与 WanwenImeService.onCreate() 并发误删
                com.osfans.trime.wanwen.plugins.StaleModelCleanup.runOnce(appCtx)
                val prefs = appCtx.getSharedPreferences(BUNDLED_MODEL_PREFS, MODE_PRIVATE)
                com.osfans.trime.wanwen.config.AppUpdateManager.cleanupStaleApks(appCtx)
                com.osfans.trime.wanwen.config.ModelUpdateManager.cleanupStaleDownloads(appCtx)

                var configChanged = false
                runCatching {
                    if (com.osfans.trime.core.data.DataManager.hasPendingSharedAssetDeploy() ||
                        com.osfans.trime.core.data.DataManager.hasPendingDictDeploy()
                    ) {
                        configChanged = true
                    }
                }
                runCatching {
                    if (com.osfans.trime.wanwen.config.DictUpdateManager.reconcileBundledOverOta(appCtx)) {
                        configChanged = true
                    }
                }
                runCatching {
                    if (com.osfans.trime.wanwen.config.ConfigEngine.needsT9SchemaUpgrade(appCtx)) {
                        com.osfans.trime.wanwen.config.ConfigEngine.init(appCtx)
                        com.osfans.trime.wanwen.config.ConfigEngine.regenerate(appCtx)
                        configChanged = true
                    }
                }

                var toast: String? = null
                var modelReady = false
                runCatching {
                    val manager = GrammarPluginManager(appCtx)
                    manager.cleanupRetiredBundledChars()
                    if (manager.grammarEntries().none { GrammarModelPolicy.isRetiredCharLevelBundled(it) }) {
                        prefs.edit().putBoolean(RETIRED_CHAR_CLEANUP_FLAG, true).apply()
                    }
                    val names =
                        runCatching {
                            appCtx.assets.list(BUNDLED_MODEL_DIR)?.toList().orEmpty()
                        }.getOrDefault(emptyList())
                    val chosen = GrammarModelPolicy.pickBundledAsset(names)
                    if (chosen == null) {
                        if (manager.ensureActiveModelSynced()) configChanged = true
                        modelReady = manager.enabledEntry() != null
                        return@runCatching
                    }
                    val bootstrappedAsset = prefs.getString("bundled_model_asset_v2", null)
                    val activeCheck = manager.enabledEntry()
                    val builtinCheck = manager.builtinEntry()
                    val builtinDiskOk =
                        builtinCheck != null &&
                            manager.store.absolutePath(builtinCheck).let { it.isFile && it.length() > 0L }
                    val customActive =
                        activeCheck != null && activeCheck.source != PluginStore.SOURCE_BUILTIN
                    if (bootstrappedAsset == chosen && (customActive || builtinDiskOk)) {
                        manager.cleanupSupersededBundled(chosen)
                        if (manager.ensureActiveModelSynced()) configChanged = true
                        modelReady = true
                        return@runCatching
                    }
                    val active = activeCheck
                    val existing = builtinCheck
                    val entry =
                        if (existing != null &&
                            existing.file.endsWith(chosen, ignoreCase = true) &&
                            manager.store.absolutePath(existing).let { it.isFile && it.length() > 0L }
                        ) {
                            existing
                        } else {
                            val imported = manager.importBundled("$BUNDLED_MODEL_DIR/$chosen", chosen)
                            imported.entry ?: return@runCatching
                        }
                    val upgradingBuiltin =
                        active != null && active.source == PluginStore.SOURCE_BUILTIN && active.id != entry.id
                    var modelBootstrapSucceeded = true
                    if (GrammarModelPolicy.shouldEnableBundled(active != null) || upgradingBuiltin) {
                        val result = manager.enable(entry, deploy = false)
                        if (result.ok) {
                            configChanged = true
                            modelReady = true
                            manager.cleanupSupersededBundled(chosen)
                            toast = if (upgradingBuiltin) "内置语言模型已升级并启用" else "内置语言模型已默认启用"
                        } else {
                            modelBootstrapSucceeded = false
                            toast = "语言模型启用失败：${result.error}"
                        }
                    } else {
                        manager.cleanupSupersededBundled(chosen)
                        if (manager.ensureActiveModelSynced()) configChanged = true
                        modelReady = true
                    }
                    if (shouldPersistBundledModelFlag(modelBootstrapSucceeded)) {
                        prefs.edit()
                            .putBoolean(BUNDLED_MODEL_FLAG, true)
                            .putString("bundled_model_asset_v2", chosen)
                            .apply()
                    }
                }
                BootstrapAssetsResult(configChanged = configChanged, modelReady = modelReady, toast = toast)
            }

        /** 仅在内置模型启用成功（或已存在用户模型无需启用）时持久化引导标记，失败留待下次启动重试 */
        internal fun shouldPersistBundledModelFlag(enableSucceeded: Boolean): Boolean = enableSucceeded
    }
}
