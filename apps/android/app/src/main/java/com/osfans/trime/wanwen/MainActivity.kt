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
        super.onCreate(savedInstanceState)

        val onboardingDone = WanwenSettings(this).onboardingDone
        if (!onboardingDone) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        // 一进 App 就开始预编译词库（不用等键盘被唤起）；引导阶段不打扰权限弹窗
        WanwenWarmupService.ensureNotificationPermission(this)
        WanwenWarmupService.start(this)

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

        // 外部入口：旧的 tab extra 继续可用；新路由 extra 直达具体页
        dispatchIntent(intent)

        // Android 13+ 的返回键走 OnBackInvokedDispatcher（15+ 默认开启预测式返回）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) {
                if (!appUi.handleBack()) finish()
            }
        }

        ensureBundledGrammar()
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
     * - 首次启动自动导入并启用内置轻量模型（约 10 MB，八股文中文简体）；
     * - **已有用户启用的模型（如万象大模型）绝不覆盖**：只把内置模型放进列表（停用态），
     *   用户可在「语言模型」页一键切换 / 恢复；
     * - 全程 applicationContext 后台线程，不持有已销毁的 Activity；
     * - 用 SharedPreferences 记录已 bootstrap，避免用户手动停用内置模型后又被自动启用。
     */
    private fun ensureBundledGrammar() {
        val appCtx = applicationContext
        val prefs = appCtx.getSharedPreferences(BUNDLED_MODEL_PREFS, MODE_PRIVATE)
        val weakSelf = java.lang.ref.WeakReference(this)
        Thread({
            runCatching {
                val manager = GrammarPluginManager(appCtx)
                // R2：旧安装里已导入的 bgc-compact 随包副本先撤下，让升级后也回到无模型默认态
                manager.cleanupRetiredBundledChars()
                if (manager.grammarEntries().none { GrammarModelPolicy.isRetiredCharLevelBundled(it) }) {
                    prefs.edit().putBoolean(RETIRED_CHAR_CLEANUP_FLAG, true).apply()
                }
                val names =
                    runCatching {
                        appCtx.assets.list(BUNDLED_MODEL_DIR)?.toList().orEmpty()
                    }.getOrDefault(emptyList())
                val chosen = GrammarModelPolicy.pickBundledAsset(names) ?: return@runCatching
                // 按随包模型文件名版本化记录，避免旧无模型版本留下的布尔标志阻止新版内置模型默认开启
                val bootstrappedAsset = prefs.getString("bundled_model_asset_v2", null)
                if (bootstrappedAsset == chosen) return@runCatching
                val active = manager.enabledEntry()
                val existing = manager.builtinEntry()
                val entry =
                    if (existing != null && existing.file.endsWith(chosen, ignoreCase = true)) {
                        existing
                    } else {
                        val imported = manager.importBundled("$BUNDLED_MODEL_DIR/$chosen", chosen)
                        imported.entry ?: return@runCatching
                    }
                var toast: String? = null
                if (GrammarModelPolicy.shouldEnableBundled(active != null)) {
                    val result = manager.enable(entry)
                    toast = if (result.ok) "内置语言模型已默认启用" else "语言模型启用失败：${result.error}"
                }
                prefs.edit()
                    .putBoolean(BUNDLED_MODEL_FLAG, true)
                    .putString("bundled_model_asset_v2", chosen)
                    .apply()
                if (toast != null) {
                    val act = weakSelf.get() ?: return@runCatching
                    act.runOnUiThread {
                        if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                        Toast.makeText(act, toast, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }, "wanwen-bundled-grammar").apply { isDaemon = true }.start()
    }

    override fun onResume() {
        super.onResume()
        if (::appUi.isInitialized) appUi.refreshCurrent()
        reportStatsOnce()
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

        /** 随包轻量模型目录：.gram 由 tools/models 拉取脚本放进 assets/models/（大二进制不进 git） */
        private const val BUNDLED_MODEL_DIR = "models"
        private const val BUNDLED_MODEL_PREFS = "wanwen_bundled_grammar"
        private const val BUNDLED_MODEL_FLAG = "bootstrapped_wanwen_v2"
        private const val RETIRED_CHAR_CLEANUP_FLAG = "retired_char_cleaned"

        const val TAB_HOME = 0
        const val TAB_SETTINGS = 1
        const val TAB_ME = 2
    }
}
