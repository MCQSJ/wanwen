/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.osfans.trime.BuildConfig
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.core.data.DataStorageMode
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.receiver.RimeIntentReceiver
import com.osfans.trime.wanwen.config.ConfigDebugReceiver
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.plus
import splitties.systemservices.userManager
import timber.log.Timber
import java.io.File
import kotlin.system.exitProcess

/**
 * 诊断开关：为 true 时每键同步追加一行 JSON 到
 * `Android/data/<包名>/files/logs/perf-*.log`。
 *
 * 诊断期临时打开，平时关掉——每键同步写盘本身就是负担。
 * 关闭只停落盘，[PerfTrace] 的打点与 logcat（tag `WanwenPerf`）照旧。
 */
private const val PERF_LOG_TO_FILE = false

/**
 * 万文输入法的 Application。
 *
 * 只做引擎需要的那几件事：日志、偏好存储、外部数据目录、崩溃日志、部署广播接收。
 * （原 Trime 的初始化里与界面/主题/剪贴板/后台同步相关的部分随界面一起删除了。）
 */
class WanwenApplication : Application() {
    val coroutineScope = MainScope() + CoroutineName("WanwenApplication")

    private val rimeIntentReceiver = RimeIntentReceiver()

    private val configDebugReceiver = ConfigDebugReceiver()

    private val unlockReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (intent.action != Intent.ACTION_USER_UNLOCKED) return
                if (!isDirectBootMode) return
                Timber.d("Device unlocked, restarting in normal mode")
                RimeDaemon.stopRime()
                exitProcess(0)
            }
        }

    var isDirectBootMode = false
        private set

    val directBootAwareContext: Context
        get() =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isDirectBootMode) {
                createDeviceProtectedStorageContext()
            } else {
                applicationContext
            }

    val externalFilesDir: File
        get() = directBootAwareContext.getExternalFilesDir(null) ?: directBootAwareContext.filesDir

    override fun onCreate() {
        super.onCreate()
        // 图标全部走 VectorDrawable，需要一次 context 缓存
        GlyphArt.init(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !userManager.isUserUnlocked) {
            isDirectBootMode = true
            registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        }
        instance = this
        // 依赖反转：把宿主能力注入 core/CoreHost，确保 core/ 零反向依赖 wanwen/
        com.osfans.trime.core.CoreHost.externalFilesDirProvider = { externalFilesDir }
        com.osfans.trime.core.CoreHost.regenerateSchemaPatch = {
            com.osfans.trime.wanwen.config.ConfigEngine.init(this)
            com.osfans.trime.wanwen.config.ConfigEngine.regenerate(this)
        }
        com.osfans.trime.core.CoreHost.onEngineStart = { PerfTrace.engineStart() }
        com.osfans.trime.core.CoreHost.onEngineEnd = { ms -> PerfTrace.engineEnd(ms) }
        com.osfans.trime.core.CoreHost.onResponse = { ms, count -> PerfTrace.response(ms, count) }
        plantTimber()
        installCrashLogger()
        val ctx = directBootAwareContext
        try {
            val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)
            val appPrefs = AppPrefs.initDefault(sharedPreferences)
            appPrefs.internal.pid = Process.myPid()
            // v1 没有「选择系统文件夹」的设置页，外部同步模式无处配置：启动时归一到应用私有目录
            if (appPrefs.profile.dataStorageMode != DataStorageMode.APP_STORAGE) {
                Timber.i("dataStorageMode=${appPrefs.profile.dataStorageMode} -> APP_STORAGE")
                appPrefs.profile.dataStorageMode = DataStorageMode.APP_STORAGE
            }
            registerDeployReceiver()
            if (BuildConfig.DEBUG) registerConfigDebugReceiver()
        } catch (e: Exception) {
            Timber.e(e, "Application init failed")
        }
    }

    private fun plantTimber() {
        // 诊断落盘默认关（PERF_LOG_TO_FILE）：PerfTrace 照旧写 logcat，只是不再每键同步写盘
        if (PERF_LOG_TO_FILE) runCatching { PerfTrace.attach(this) }

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
            // Debug 包同步写入内存环形缓冲，保证导出的诊断报告也有“内存运行日志”段
            Timber.plant(
                object : Timber.Tree() {
                    override fun log(
                        priority: Int,
                        tag: String?,
                        message: String,
                        t: Throwable?,
                    ) {
                        if (priority < Log.INFO) return
                        DiagnosticLogBuffer.append(priority, tag, message, t)
                    }
                },
            )
            // 诊断包：所有日志异步落盘到应用私有目录（DirectBoot 安全回退）。
            runCatching {
                val baseDir = directBootAwareContext.getExternalFilesDir(null) ?: directBootAwareContext.filesDir
                val tree = FileLogTree(java.io.File(baseDir, "logs"))
                Timber.plant(tree)
                Timber.i("file log: %s", tree.file.absolutePath)
            }.onFailure { Timber.w(it, "file log unavailable") }
        } else {
            Timber.plant(
                object : Timber.Tree() {
                    override fun log(
                        priority: Int,
                        tag: String?,
                        message: String,
                        t: Throwable?,
                    ) {
                        if (priority < Log.INFO) return
                        DiagnosticLogBuffer.append(priority, tag, message, t)
                        Log.println(priority, tag ?: "wanwen", message)
                    }
                },
            )
        }
    }

    /** 崩溃时把堆栈留在 logcat 与 `filesDir/crash.log`（保留最近 16KB 历史，避免连续崩溃覆盖首因） */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val entry = "thread=${thread.name} at=${System.currentTimeMillis()}\n" + throwable.stackTraceToString() + "\n---\n"
                Log.e("wanwen", entry)
                val file = File(directBootAwareContext.filesDir, "crash.log")
                val existing =
                    if (file.isFile && file.length() > 0L) {
                        runCatching {
                            val bytes = file.readBytes()
                            val keep = bytes.takeLast(8 * 1024).toByteArray()
                            String(keep, Charsets.UTF_8)
                        }.getOrDefault("")
                    } else {
                        ""
                    }
                val combined = (existing + entry).takeLast(16 * 1024)
                file.writeText(combined, Charsets.UTF_8)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun registerDeployReceiver() {
        val filter =
            IntentFilter().apply {
                addAction(RimeIntentReceiver.ACTION_DEPLOY)
                addAction(RimeIntentReceiver.ACTION_SYNC_USER_DATA)
            }
        ContextCompat.registerReceiver(
            this,
            rimeIntentReceiver,
            filter,
            PERMISSION_TEST_INPUT_METHOD,
            null,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    /**
     * 调试入口（仅 debug）：让 `adb shell am broadcast` 走**与界面相同**的 ConfigEngine API，
     * 用于在真机上验「默认一致 / 幂等 / 恢复默认 / 插拔」四条判据。
     */
    private fun registerConfigDebugReceiver() {
        val filter = IntentFilter(ConfigDebugReceiver.ACTION)
        ContextCompat.registerReceiver(
            this,
            configDebugReceiver,
            filter,
            // 仅 debug 构建注册，且加系统/shell 级权限：只允许 adb shell，阻断普通第三方 App 触发
            PERMISSION_TEST_INPUT_METHOD,
            null,
            ContextCompat.RECEIVER_EXPORTED,
        )
        Timber.d("config debug receiver registered")
    }

    companion object {
        private var instance: WanwenApplication? = null

        fun getInstance() = instance ?: throw IllegalStateException("Wanwen application is not created!")

        /** 让 `adb shell am broadcast -a <applicationId>.action.DEPLOY` 能触发部署 */
        const val PERMISSION_TEST_INPUT_METHOD = "android.permission.READ_INPUT_STATE"
    }
}
