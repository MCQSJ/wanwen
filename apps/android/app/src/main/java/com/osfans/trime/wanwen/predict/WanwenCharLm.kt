/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import android.content.Context
import android.content.res.AssetManager
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 端侧神经语义重排模型封装（MicroCharGPT V7.6 40M · 零伪 logits 真·双教师共识 · INT8 `.wlm` · 零第三方运行时依赖）。
 *
 * - 优先通过 `AAsset_openFileDescriptor` 直接对 APK 内未压缩 `.wlm` 做零拷贝 `mmap`；
 *   若被压缩（如测试/特殊打包），自动单次解压到 `noBackupFilesDir` 再 `mmap`；
 * - 任何缺库 / 缺文件 / 加载失败 / 超时均静默返回 `Float.NaN`，上层自动回退 `.gram` 首选；
 * - 单条结果 LRU 缓存（含光标前文键），避免同帧重绘重复打分。
 */
object WanwenCharLm {
    const val BUNDLED_ASSET_PATH = "models/wanwen-char-lm-v76-40m-int8.wlm"
    const val MODEL_VERSION = "2027.01.01.v76"
    const val MODEL_DISPLAY_NAME = "万文神经语义模型"

    private val libReady = AtomicBoolean(false)
    private val loadAttempted = AtomicBoolean(false)
    private val wantLoaded = AtomicBoolean(false)
    private val lifecycleSeq = AtomicLong(0L)
    private val lifecycleLock = Any()
    private val lifecycleExecutor =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "wanwen-char-lm-life").apply { isDaemon = true }
        }

    @Volatile
    private var lastCacheKey: String = ""

    @Volatile
    private var lastCacheVal: Float = Float.NaN

    @Volatile
    private var lastRankKey: String = ""

    @Volatile
    private var lastRankScores: FloatArray? = null

    @Volatile
    private var lastGenKey: String = ""

    @Volatile
    private var lastGenEntries: List<String>? = null

    @Volatile
    private var lastError: String? = null

    init {
        try {
            System.loadLibrary("wanwen_lm")
            libReady.set(true)
        } catch (t: Throwable) {
            Timber.w(t, "wanwen_lm native library unavailable")
            lastError = t.message ?: "native library unavailable"
        }
    }

    @JvmStatic
    private external fun nativeLoadAsset(
        assetManager: AssetManager,
        assetPath: String,
    ): Boolean

    @JvmStatic
    private external fun nativeLoadFile(path: String): Boolean

    @JvmStatic
    private external fun nativeIsLoaded(): Boolean

    @JvmStatic
    private external fun nativeCancel()

    @JvmStatic
    private external fun nativeCompare(
        a: String,
        b: String,
        maxMs: Int,
    ): Float

    @JvmStatic
    private external fun nativeRank(
        prefix: String,
        cands: Array<String>,
        maxMs: Int,
        addEos: Boolean,
    ): FloatArray?

    @JvmStatic
    private external fun nativeGenerate(
        prefix: String,
        beamWidth: Int,
        maxChars: Int,
        topEmit: Int,
        maxMs: Int,
    ): Array<String>?

    @JvmStatic
    private external fun nativeScore(
        text: String,
        maxMs: Int,
    ): Float

    @JvmStatic
    private external fun nativeInfo(): String

    @JvmStatic
    private external fun nativeClose()

    fun isAvailable(): Boolean = libReady.get() && runCatching { nativeIsLoaded() }.getOrDefault(false)

    fun info(): String =
        if (!libReady.get()) {
            "unavailable"
        } else {
            runCatching { nativeInfo() }.getOrDefault("error")
        }

    fun lastErrorMessage(): String? = lastError

    /** 幂等后台加载（应在任意线程调用，绝不阻塞键盘弹出或主线程） */
    fun ensureLoadedAsync(context: Context) {
        if (!libReady.get()) return
        wantLoaded.set(true)
        if (isAvailable()) {
            lifecycleSeq.incrementAndGet()
            return
        }
        if (!loadAttempted.compareAndSet(false, true)) return
        val seq = lifecycleSeq.incrementAndGet()
        val appCtx = context.applicationContext
        lifecycleExecutor.execute {
            if (!wantLoaded.get() || lifecycleSeq.get() != seq) {
                loadAttempted.set(false)
                return@execute
            }
            val ok = loadSync(appCtx)
            if (!ok && lifecycleSeq.get() == seq) {
                loadAttempted.set(false) // 允许后续重试（例如覆盖安装修复后）
            }
        }
    }

    /**
     * 安全释放 `mmap` 映射、C++ 复用缓冲与 Kotlin 结果缓存（零主线程阻塞）。
     * 立即递增取消代次中止在途推理，并在单线程生命周期执行器上串行 `nativeClose()`，
     * 避免开关快速切换或系统内存告警时发生并发竞态。
     */
    fun release() {
        val seq = lifecycleSeq.incrementAndGet()
        wantLoaded.set(false)
        loadAttempted.set(false)
        clearCaches()
        if (!libReady.get()) return
        runCatching { nativeCancel() }
        lifecycleExecutor.execute {
            synchronized(lifecycleLock) {
                if (!wantLoaded.get() && lifecycleSeq.get() == seq) {
                    runCatching { nativeClose() }
                    Timber.i("wanwen_lm: released mmap & scratch buffers")
                }
            }
        }
    }

    private fun clearCaches() {
        lastCacheKey = ""
        lastCacheVal = Float.NaN
        lastRankKey = ""
        lastRankScores = null
        lastGenKey = ""
        lastGenEntries = null
    }

    /** 同步加载随包 `.wlm`（供后台线程或自检调用） */
    fun loadSync(context: Context): Boolean {
        if (!libReady.get()) return false
        synchronized(lifecycleLock) {
            wantLoaded.set(true)
            if (runCatching { nativeIsLoaded() }.getOrDefault(false)) return true
            val appCtx = context.applicationContext
            val okAsset =
                runCatching {
                    nativeLoadAsset(appCtx.assets, BUNDLED_ASSET_PATH)
                }.getOrDefault(false)
            if (okAsset) {
                lastError = null
                Timber.i("wanwen_lm: mmap asset OK (${info()})")
                return true
            }
            // 回退：资产被压缩时单次解压到 noBackupFilesDir 后 mmap（同时清理旧版 v2/v3/v4-r3/v5-40m/v6-40m 缓存）
            runCatching { File(appCtx.noBackupFilesDir, "wanwen-char-lm-v2-int8.wlm").delete() }
            runCatching { File(appCtx.noBackupFilesDir, "wanwen-char-lm-v3-int8.wlm").delete() }
            runCatching { File(appCtx.noBackupFilesDir, "wanwen-char-lm-v4-r3-int8.wlm").delete() }
            runCatching { File(appCtx.noBackupFilesDir, "wanwen-char-lm-v5-40m-int8.wlm").delete() }
            runCatching { File(appCtx.noBackupFilesDir, "wanwen-char-lm-v6-40m-int8.wlm").delete() }
            val fallback = File(appCtx.noBackupFilesDir, "wanwen-char-lm-v76-40m-int8.wlm")
            val extracted =
                runCatching {
                    if (!fallback.isFile || fallback.length() < 1024L) {
                        val tmp = File(appCtx.noBackupFilesDir, ".wanwen-char-lm.tmp")
                        appCtx.assets.open(BUNDLED_ASSET_PATH).use { src ->
                            tmp.outputStream().use { dst -> src.copyTo(dst, 256 * 1024) }
                        }
                        if (!tmp.renameTo(fallback)) {
                            tmp.copyTo(fallback, overwrite = true)
                            tmp.delete()
                        }
                    }
                    nativeLoadFile(fallback.absolutePath)
                }.onFailure {
                    lastError = it.message
                    Timber.w(it, "wanwen_lm: fallback load failed")
                }.getOrDefault(false)
            if (extracted) {
                lastError = null
                Timber.i("wanwen_lm: mmap file OK (${info()})")
            }
            return extracted
        }
    }

    /** 立即中止正在后台进行的过期神经打分（新按键入队时调用） */
    fun cancelPending() {
        if (libReady.get()) {
            runCatching { nativeCancel() }
        }
    }

    /** 绕开单条缓存直接测速打分（供生效检测与硬件探针使用；支持可选光标前文） */
    fun compareDiffUncached(
        alt: String,
        gram: String,
        maxMs: Int = 400,
        prefix: String = "",
    ): Float {
        if (!isAvailable()) return Float.NaN
        return runCatching { nativeCompare(prefix + alt, prefix + gram, maxMs) }.getOrDefault(Float.NaN)
    }

    /** 比较 `logP(prefix + alt) - logP(prefix + gram)`；未加载或超时返回 `Float.NaN` */
    fun compareDiff(
        alt: String,
        gram: String,
        maxMs: Int = NeuralRerankPolicy.DEFAULT_TIMEOUT_MS,
        prefix: String = "",
    ): Float {
        if (!isAvailable()) return Float.NaN
        val key = "$prefix\u0000$alt\u0000$gram"
        if (key == lastCacheKey && !lastCacheVal.isNaN()) return lastCacheVal
        val diff =
            runCatching { nativeCompare(prefix + alt, prefix + gram, maxMs) }
                .getOrDefault(Float.NaN)
        if (!diff.isNaN() && diff.isFinite()) {
            lastCacheKey = key
            lastCacheVal = diff
        }
        return diff
    }

    /**
     * 共享前缀批量打分：计算相对 `logP(prefix + c_k)`（仅算一次前缀 Transformer 与分叉 `lm_head`）。
     * 未加载 / 中止 / 超时返回 `null`。
     */
    fun rankCandidates(
        prefix: String,
        cands: List<String>,
        maxMs: Int = 100,
        addEos: Boolean = true,
    ): FloatArray? {
        if (!isAvailable() || cands.size < 2) return null
        val key = "$prefix\u0000${if (addEos) '1' else '0'}\u0000${cands.joinToString("\u0001")}"
        val cached = lastRankScores
        if (key == lastRankKey && cached != null && cached.size == cands.size) return cached
        val arr = cands.toTypedArray()
        val scores = runCatching { nativeRank(prefix, arr, maxMs, addEos) }.getOrNull()
        if (scores != null && scores.size == cands.size) {
            lastRankKey = key
            lastRankScores = scores
        }
        return scores
    }

    /** 单句对数概率（供自检页展示） */
    fun scoreSentence(
        text: String,
        maxMs: Int = 80,
    ): Float =
        if (!isAvailable()) {
            Float.NaN
        } else {
            runCatching { nativeScore(text, maxMs) }.getOrDefault(Float.NaN)
        }

    /**
     * 共享前缀 KV-cache 极小束搜索自由续写（返回 `"word\tscore"` 降序列表）。
     * 未加载 / 取消 / 超时返回 `null`。
     */
    fun generateCandidates(
        prefix: String,
        beamWidth: Int = NeuralRerankPolicy.FREE_PRED_BEAM_WIDTH,
        maxChars: Int = NeuralRerankPolicy.FREE_PRED_MAX_CHARS,
        topEmit: Int = NeuralRerankPolicy.FREE_PRED_TOP_EMIT,
        maxMs: Int = NeuralRerankPolicy.FREE_PRED_TIMEOUT_MS,
    ): List<String>? {
        if (!isAvailable() || prefix.isEmpty()) return null
        val key = "$prefix\u0000$beamWidth\u0000$maxChars\u0000$topEmit"
        val cached = lastGenEntries
        if (key == lastGenKey && cached != null) return cached
        val arr =
            runCatching {
                nativeGenerate(prefix, beamWidth, maxChars, topEmit, maxMs)
            }.getOrNull() ?: return null
        val list = arr.toList()
        if (list.isNotEmpty()) {
            lastGenKey = key
            lastGenEntries = list
        }
        return list
    }
}
