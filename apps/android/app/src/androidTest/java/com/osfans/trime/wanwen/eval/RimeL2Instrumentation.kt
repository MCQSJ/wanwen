/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.eval

import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import android.util.Log
import com.osfans.trime.core.Rime
import com.osfans.trime.wanwen.config.ConfigDefaults
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.ConfigStore
import com.osfans.trime.wanwen.plugins.GrammarModelPolicy
import com.osfans.trime.wanwen.plugins.PluginEntry
import com.osfans.trime.wanwen.plugins.PluginStore
import com.osfans.trime.wanwen.predict.T9Pinyin
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * R1+R2 · L2 真 RIME 引擎端到端评测执行器（androidTest 离线基准）。
 *
 * **R2 红线**：不再读取/使用随包 `bgc` 字级模型；测试模型必须由外部 `files/models/` 提供：
 * - `zh-hans-t-essay-bgw.gram`（RIME 官方词级八股文）
 * - `wanxiang-lts-zh-hans.gram`（万象词级大模型，如本机已有）
 * - `wanwen-{lite,balanced,plus}-zh-hans.gram` 与 `wanwen-llm-{lite,balanced,plus}-zh-hans.gram`（万文自研词级模型）
 *
 * 在 Android 仪器进程加载 app 自带的真实 `librime_jni`（`assets/shared/rime_mint.schema.yaml` +
 * `rime_mint.dict.yaml`），按 `RunSpec` 在真实自定义配置下重新部署并逐条走按键链路。
 * 所有变体统一 `enable_correction=true`，只切换 codeLengthLimit（25/50）与词级 grammar。
 *
 * 用法见 `tools/eval/run_rime_eval.py`；由 `adb shell am instrument` 直接启动，不依赖
 * androidx.test（framework Instrumentation）。
 */
class RimeL2Instrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        // 自定义 framework Instrumentation 必须自己触发 start()，才会回调 onStart()
        start()
    }

    override fun onStart() {
        super.onStart()
        var code = 0
        try {
            val ctx = targetContext.applicationContext
            RimeL2Runner(ctx).run()
        } catch (t: Throwable) {
            Log.e(TAG, "L2 eval aborted", t)
            code = 1
        } finally {
            finish(code, Bundle())
        }
    }

    private companion object {
        const val TAG = "WanwenL2"
    }
}

private class RimeL2Runner(
    private val ctx: Context,
) {
    private val files: File = (ctx.getExternalFilesDir(null) ?: ctx.filesDir).also { it.mkdirs() }
    private val sharedDir = File(files, "shared")
    private val userDir = File(files, "rime")
    private val modelsDir = File(files, "models")
    private val resultFile = File(files, "rime-l2-result.json")
    private val root = JSONObject()
    private val variants = JSONArray()
    private val errors = JSONArray()
    private var nativeStarted = false

    fun run() {
        root.put("engine", "librime JNI · assets/shared/rime_mint.schema.yaml + rime_mint.dict.yaml")
        root.put("modelPolicy", "word-level only · no bundled bgc char-level model")
        root.put("runner", "androidTest framework Instrumentation (x86_64 AVD)")
        root.put("device", android.os.Build.BRAND + " " + android.os.Build.MODEL + " API " + android.os.Build.VERSION.SDK_INT)
        root.put("startedAt", System.currentTimeMillis())
        root.put("variants", variants)
        root.put("errors", errors)
        persist()

        val corpusFile = File(files, CORPUS_NAME)
        if (!corpusFile.isFile) throw IllegalStateException("缺少语料 ${corpusFile.absolutePath}（先由 run_rime_eval.py 推送）")
        val corpus =
            corpusFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { JSONObject(it) }
        root.put("corpusCount", corpus.size)
        persist()
        Log.i(TAG, "corpus=${corpus.size} modelsDir=${modelsDir.absolutePath}")

        // 每次基准从干净的 shared/rime 目录开始，保证跨次运行确定性；models/ 是外部推送的只读模型。
        sharedDir.deleteRecursively()
        userDir.deleteRecursively()
        File(files, "wanwen").deleteRecursively()
        sharedDir.mkdirs()
        userDir.mkdirs()
        copyAssetDir("shared", sharedDir)
        Log.i(TAG, "assets copied: shared=${sharedDir.walkTopDown().filter { it.isFile }.count()}")

        val bgwFile = File(modelsDir, "zh-hans-t-essay-bgw.gram")
        val wanxiangFile = File(modelsDir, "wanxiang-lts-zh-hans.gram")
        val extraModelNames = listOf(
            "wanwen-lite-zh-hans",
            "wanwen-balanced-zh-hans",
            "wanwen-plus-zh-hans",
            "wanwen-llm-lite-zh-hans",
            "wanwen-llm-balanced-zh-hans",
            "wanwen-llm-plus-zh-hans",
        )
        val extraModelFiles = extraModelNames.map { File(modelsDir, "$it.gram") }
        root.put(
            "models",
            JSONArray().apply {
                for (mf in listOf(bgwFile, wanxiangFile) + extraModelFiles) {
                    put(JSONObject().put("file", mf.name).put("kind", "word-level").put("available", mf.isFile).put("bytes", if (mf.isFile) mf.length() else 0))
                }
            },
        )
        if (!bgwFile.isFile) errors.put("缺少词级模型 ${bgwFile.absolutePath}")
        if (!wanxiangFile.isFile) errors.put("缺少词级模型 ${wanxiangFile.absolutePath}")
        persist()

        ConfigEngine.init(ctx)
        val cfg = ConfigEngine.current(ctx)
        val plan = ArrayList<RunSpec>()
        // alpha69：单变体跑满 300 条（全键 250 条走 rime_mint，t9_digits 50 条走动态派生 wanwen_t9）。
        // 配置口径与 alpha68 v0 一致，便于直接对比 Top-1/Top-3 与延迟；硬门槛 T9≥60% / 总计>80%。
        val official9 =
            GrammarModelPolicy.paramsForImport(
                "wanxiang-lts-zh-hans",
                manifest = null,
                assetLoader = { path -> runCatching { ctx.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull() },
            )
        val latestDocParams =
            official9.toMutableMap().apply {
                put("grammar/collocation_max_length", "8")
                put("grammar/collocation_penalty", "-15")
                put("grammar/non_collocation_penalty", "-5")
                put("grammar/rear_penalty", "-10")
            }
        val bgwDefaultParams =
            official9.toMutableMap().apply {
                put("grammar/collocation_max_length", "5")
                put("grammar/collocation_min_length", "2")
                put("grammar/collocation_penalty", "-12")
                put("grammar/non_collocation_penalty", "-12")
                put("grammar/weak_collocation_penalty", "-24")
                put("grammar/rear_penalty", "-18")
            }
        plan += RunSpec(
            "none_50_opt",
            correction = true,
            grammar = null,
            modelFileName = null,
            codeLengthLimit = 50,
            params = null,
            wordCompletion = true,
            showComments = true,
            spellingHints = 8,
        )
        if (wanxiangFile.isFile) {
            plan += RunSpec(
                "alpha76_grammar_current",
                correction = true,
                grammar = "wanxiang-lts-zh-hans",
                modelFileName = wanxiangFile.name,
                codeLengthLimit = 50,
                params = official9,
                wordCompletion = true,
                showComments = true,
                spellingHints = 8,
            )
            plan += RunSpec(
                "alpha76_grammar_new",
                correction = true,
                grammar = "wanxiang-lts-zh-hans",
                modelFileName = wanxiangFile.name,
                codeLengthLimit = 50,
                params = latestDocParams,
                wordCompletion = true,
                showComments = true,
                spellingHints = 8,
            )
        } else {
            errors.put("缺少万象模型，无法跑 alpha69 L2")
        }
        if (bgwFile.isFile) {
            plan += RunSpec(
                "bgw_essay",
                correction = true,
                grammar = "zh-hans-t-essay-bgw",
                modelFileName = bgwFile.name,
                codeLengthLimit = 50,
                params = latestDocParams,
                wordCompletion = true,
                showComments = true,
                spellingHints = 8,
            )
        }
        for (mf in extraModelFiles) {
            if (!mf.isFile) {
                errors.put("缺少万文模型 ${mf.absolutePath}")
                continue
            }
            val grammarName = mf.name.removeSuffix(".gram")
            plan += RunSpec(
                grammarName.replace("-", "_"),
                correction = true,
                grammar = grammarName,
                modelFileName = mf.name,
                codeLengthLimit = 50,
                params = latestDocParams,
                wordCompletion = true,
                showComments = true,
                spellingHints = 8,
            )
        }

        for (v in plan) {
            Log.i(TAG, "variant start ${v.id}")
            val deployMs = deploy(cfg, v)
            val cases = runVariant(v, corpus)
            val obj =
                JSONObject()
                    .put("id", v.id)
                    .put("codeLengthLimit", v.codeLengthLimit)
                    .put("correction", v.correction)
                    .put("grammar", v.grammar ?: JSONObject.NULL)
                    .put("modelFile", v.modelFileName ?: JSONObject.NULL)
                    .put("deployMs", deployMs)
                    .put("cases", cases)
            variants.put(obj)
            persist()
            Log.i(TAG, "variant done ${v.id} cases=${cases.length()} deployMs=$deployMs")
        }
        runCatching { root.put("p4BatchProbe", measureBatchProbe()) }
            .onFailure { errors.put("P4 批量实测失败: $it") }
        root.put("finishedAt", System.currentTimeMillis())
        persist()
        if (nativeStarted) runCatching { Rime.exitRime() }
        Log.i(TAG, "ALL DONE result=${resultFile.absolutePath}")
    }

    private fun deploy(
        cfg: com.osfans.trime.wanwen.config.WanwenConfig,
        v: RunSpec,
    ): Long {
        if (nativeStarted) {
            runCatching { Rime.exitRime() }
            nativeStarted = false
        }
        File(userDir, "build").deleteRecursively()
        // 每个变体只保留自己的 grammar，避免上一个词级模型残留在 userDir 影响加载判断
        userDir.listFiles { f -> f.isFile && f.name.endsWith(".gram") }?.forEach { it.delete() }
        val pluginStore = PluginStore(ctx)
        pluginStore.list().filter { it.id.startsWith("eval-l2-") }.forEach { pluginStore.remove(it.id) }
        if (v.grammar != null && v.params != null) {
            pluginStore.add(
                PluginEntry(
                    id = "eval-l2-${v.id}",
                    type = PluginStore.TYPE_GRAMMAR,
                    name = "eval-${v.id}",
                    file = "grammar/${v.grammar}.gram",
                    size = 0,
                    sha256 = "eval",
                    enabled = true,
                    installedAt = PluginStore.timestamp(),
                    params = v.params,
                ),
            )
        }
        cfg.correction = v.correction
        cfg.grammar = v.grammar
        cfg.enableWordCompletion = v.wordCompletion
        cfg.alwaysShowComments = v.showComments
        cfg.putParam(ConfigDefaults.CODE_LENGTH_LIMIT, v.codeLengthLimit.toString())
        v.spellingHints?.let { cfg.putParam(ConfigDefaults.SPELLING_HINTS, it.toString()) }
        ConfigStore.write(ConfigEngine.baseDir(ctx), cfg)
        ConfigEngine.regenerate(ctx)
        val custom = File(userDir, "rime_mint.custom.yaml")
        val customText = custom.readText()
        if (!customText.contains("\"codeLengthLimit_processor\": ${v.codeLengthLimit}")) {
            errors.put("变体 ${v.id} 配置缺 codeLengthLimit=${v.codeLengthLimit}")
        }
        if (v.correction && !customText.contains("\"translator/enable_correction\": true")) {
            errors.put("变体 ${v.id} 配置缺 correction=true")
        }
        if (!v.correction && customText.contains("\"translator/enable_correction\"")) {
            errors.put("变体 ${v.id} 配置残留 enable_correction 段")
        }
        if (!customText.contains("\"engine/translators/@12\": null")) {
            errors.put("变体 ${v.id} 缺 P2.2 force_gc 摘除补丁（engine/translators/@12: null）")
        }
        if (!customText.contains("\"translator/enable_word_completion\": ${v.wordCompletion}")) {
            errors.put("变体 ${v.id} 配置缺 enable_word_completion=${v.wordCompletion}")
        }
        if (!customText.contains("\"translator/always_show_comments\": ${v.showComments}")) {
            errors.put("变体 ${v.id} 配置缺 always_show_comments=${v.showComments}")
        }
        val effectiveHints = cfg.paramOr(ConfigDefaults.SPELLING_HINTS)
        if (!customText.contains("\"translator/spelling_hints\": $effectiveHints")) {
            errors.put("变体 ${v.id} 配置缺 spelling_hints=$effectiveHints")
        }
        if (v.grammar != null) {
            if (!customText.contains("language: \"${v.grammar}\"")) {
                errors.put("变体 ${v.id} 配置缺 grammar/language=${v.grammar}")
            }
            v.params?.forEach { (key, value) ->
                if (key != GrammarModelPolicy.PARAM_LANGUAGE && key.startsWith("grammar/")) {
                    val expected = "${key.removePrefix("grammar/")}: $value"
                    if (!customText.contains(expected)) {
                        errors.put("变体 ${v.id} 配置缺 $expected")
                    }
                } else if (!key.startsWith("grammar/") && !customText.contains("$key: $value")) {
                    errors.put("变体 ${v.id} 配置缺 $key: $value")
                }
            }
            val modelSource = File(modelsDir, v.modelFileName ?: "")
            if (!modelSource.isFile) {
                errors.put("变体 ${v.id} 缺少模型文件 ${modelSource.absolutePath}")
                persist()
                throw IllegalStateException("缺少模型文件 ${modelSource.absolutePath}")
            }
            val grammarTarget = File(userDir, "${v.grammar}.gram")
            modelSource.copyTo(grammarTarget, overwrite = true)
        }
        val t9Custom = File(userDir, "wanwen_t9.custom.yaml")
        val t9Schema = File(userDir, "wanwen_t9.schema.yaml")
        val defaultCustom = File(userDir, "default.custom.yaml")
        if (!t9Custom.isFile || !t9Custom.readText().contains("\"translator/enable_correction\": false")) {
            errors.put("变体 ${v.id} 缺 wanwen_t9.custom.yaml 或未固定 enable_correction=false")
        } else if (t9Custom.readText().contains("fuzzy_pinyin")) {
            errors.put("变体 ${v.id} wanwen_t9.custom.yaml 残留 26 键模糊音段")
        }
        if (!t9Schema.isFile) {
            errors.put("变体 ${v.id} 缺 wanwen_t9.schema.yaml")
        } else {
            val t9Text = t9Schema.readText()
            if (!t9Text.contains("schema_id: wanwen_t9")) errors.put("变体 ${v.id} T9 schema_id 非 wanwen_t9")
            if (!t9Text.contains("alphabet: \"23456789'\"")) errors.put("变体 ${v.id} T9 alphabet 非 23456789'")
            if (!t9Text.contains("enable_correction: false")) errors.put("变体 ${v.id} T9 schema 未禁用纠错")
            if (t9Text.contains("derive/([zcs])h")) errors.put("变体 ${v.id} T9 误带 26 键 derive 规则")
        }
        if (!defaultCustom.isFile || !defaultCustom.readText().contains("schema: wanwen_t9")) {
            errors.put("变体 ${v.id} default.custom.yaml 未注册 wanwen_t9")
        }
        Log.i(TAG, "config ${v.id} codeLength=${v.codeLengthLimit} correction=${v.correction} grammar=${v.grammar} custom=${customText.length} bytes")

        val t0 = System.currentTimeMillis()
        Rime.startupRime(sharedDir.absolutePath, userDir.absolutePath, "wanwen-l2", true)
        nativeStarted = true
        val ready = waitReady(READY_TIMEOUT_MS)
        val elapsed = System.currentTimeMillis() - t0
        if (!ready) {
            val msg = "部署超时 ${elapsed}ms variant=${v.id}"
            errors.put(msg)
            persist()
            throw IllegalStateException(msg)
        }
        runCatching { Rime.setRimeOption("ascii_mode", false) }
        runCatching { Rime.clearRimeComposition() }
        // P2：每个变体先预热几十键，避免首变体冷启动/调频把单键 P50/P95 拉偏
        runCatching {
            repeat(3) {
                for (ch in "wojintianxiangqugongyuansanbu") Rime.processRimeKey(ch.code, 0)
                Rime.clearRimeComposition()
            }
        }
        return elapsed
    }

    private fun waitReady(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastLog = 0L
        while (System.currentTimeMillis() < deadline) {
            val selected = runCatching { Rime.selectRimeSchema(SCHEMA_ID) }.getOrDefault(false)
            val status = runCatching { Rime.getRimeStatus() }.getOrNull()
            if (selected && status != null && status.schemaId == SCHEMA_ID && !status.isDisabled) {
                Rime.clearRimeComposition()
                runCatching { Rime.setRimeOption("ascii_mode", false) }
                for (c in "nihao") Rime.processRimeKey(c.code, 0)
                val probe = runCatching { Rime.getRimeCandidates(0, 5) }.getOrDefault(emptyArray())
                val raw = runCatching { Rime.getRimeRawInput() }.getOrDefault("")
                Rime.clearRimeComposition()
                if (probe.any { it.text == "你好" }) return true
                Log.i(TAG, "probe miss raw=$raw cands=${probe.joinToString("/") { it.text }}")
            }
            val now = System.currentTimeMillis()
            if (now - lastLog > 5000L) {
                Log.i(TAG, "waiting deploy: selected=$selected status=${status?.schemaId}/${status?.isDisabled}")
                lastLog = now
            }
            Thread.sleep(500L)
        }
        return false
    }

    private fun runVariant(
        v: RunSpec,
        corpus: List<JSONObject>,
    ): JSONArray {
        val out = JSONArray()
        var done = 0
        var activeSchema = ""
        for (case in corpus) {
            val category = case.getString("category")
            val rawInput = case.getString("input")
            val expected = case.getString("expected")
            val isT9 = category == "t9_digits"
            val wantSchema = if (isT9) T9_SCHEMA_ID else SCHEMA_ID
            if (activeSchema != wantSchema) {
                Rime.clearRimeComposition()
                if (!selectSchemaAndWait(wantSchema)) {
                    errors.put("无法切换方案 $wantSchema（${v.id} case=${case.getString("id")}）")
                    Log.e(TAG, "schema switch failed: $wantSchema")
                } else {
                    activeSchema = wantSchema
                    Log.i(TAG, "schema active: $activeSchema")
                }
            }
            // alpha69 T9：直接把原始 2-9 数字送进原生 wanwen_t9，不再先 T9Pinyin.decode 硬锁单路径
            val keys = rawInput
            Rime.clearRimeComposition()
            runCatching { Rime.setRimeOption("ascii_mode", false) }
            val keyTimes = JSONArray()
            val keyStages = JSONArray()
            val keyStart = System.nanoTime()
            Rime.nativeSetPerfProbeEnabled(true)
            for (ch in keys) {
                Rime.nativeResetPerfProbe()
                val kt0 = System.nanoTime()
                Rime.processRimeKey(ch.code, 0)
                val ktNs = System.nanoTime() - kt0
                val stageNs = Rime.nativeReadPerfProbe()
                val emit0 = System.nanoTime()
                runCatching { Rime.getRimeResponse(true) }
                val emitNs = System.nanoTime() - emit0
                keyTimes.put(round3(ktNs / 1_000_000.0))
                keyStages.put(
                    JSONArray()
                        .put(round3(stageNs[0] / 1_000_000.0))
                        .put(round3(stageNs[1] / 1_000_000.0))
                        .put(round3(stageNs[2] / 1_000_000.0))
                        .put(round3(stageNs[3] / 1_000_000.0))
                        .put(round3(emitNs / 1_000_000.0)),
                )
            }
            Rime.nativeSetPerfProbeEnabled(false)
            val keyTotalMs = (System.nanoTime() - keyStart) / 1_000_000.0
            val fetch0 = System.nanoTime()
            val cands =
                runCatching { Rime.getRimeCandidates(0, 5).map { it.text } }
                    .getOrElse { emptyList() }
            val fetchMs = (System.nanoTime() - fetch0) / 1_000_000.0
            Rime.clearRimeComposition()
            val obj =
                JSONObject()
                    .put("id", case.getString("id"))
                    .put("category", category)
                    .put("input", rawInput)
                    .put("schema", wantSchema)
                    .put("decoded", keys)
                    .put("expected", expected)
                    .put("top5", JSONArray(cands))
                    .put("keyMs", keyTimes)
                    .put("keyStages", keyStages)
                    .put("caseMs", round3(keyTotalMs + fetchMs))
                    .put("fetchMs", round3(fetchMs))
            out.put(obj)
            done++
            if (done % 50 == 0) Log.i(TAG, "${v.id} progress $done/${corpus.size}")
        }
        return out
    }

    private fun selectSchemaAndWait(schemaId: String): Boolean {
        val deadline = System.currentTimeMillis() + 60_000L
        while (System.currentTimeMillis() < deadline) {
            val ok = runCatching { Rime.selectRimeSchema(schemaId) }.getOrDefault(false)
            val status = runCatching { Rime.getRimeStatus() }.getOrNull()
            if (ok && status != null && status.schemaId == schemaId && !status.isDisabled) {
                Rime.clearRimeComposition()
                runCatching { Rime.setRimeOption("ascii_mode", false) }
                return true
            }
            Thread.sleep(200L)
        }
        return false
    }

    /** P4.1 实测：10 个连续字母 / 10 个连续退格的普通逐键 vs 原生批量吃键（Compose 次数与总耗时） */
    private fun measureBatchProbe(): JSONObject {
        val out = JSONObject()
        if (!selectSchemaAndWait(SCHEMA_ID)) {
            out.put("error", "无法切回 rime_mint 做 P4 批量实测")
            return out
        }
        val letters = "wojintianx"
        val bs = 0xff08
        fun clearState() {
            Rime.clearRimeComposition()
            runCatching { Rime.setRimeOption("ascii_mode", false) }
        }
        fun fillComposition(text: String) {
            clearState()
            Rime.processRimeKeysBatch(text.map { it.code }.toIntArray(), 0)
        }
        fun normalKeys(keys: IntArray): JSONObject {
            var compose = 0L
            val t0 = System.nanoTime()
            Rime.nativeSetPerfProbeEnabled(true)
            for (k in keys) {
                Rime.nativeResetPerfProbe()
                Rime.processRimeKey(k, 0)
                val arr = Rime.nativeReadPerfProbe()
                compose += if (arr.size > 4) arr[4] else 0L
            }
            Rime.nativeSetPerfProbeEnabled(false)
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            return JSONObject()
                .put("keys", keys.size)
                .put("handled", keys.size)
                .put("composeCount", compose)
                .put("totalMs", round3(ms))
        }
        fun batchKeys(keys: IntArray): JSONObject {
            Rime.nativeSetPerfProbeEnabled(true)
            Rime.nativeResetPerfProbe()
            val t0 = System.nanoTime()
            val handled = Rime.processRimeKeysBatch(keys, 0)
            val arr = Rime.nativeReadPerfProbe()
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            Rime.nativeSetPerfProbeEnabled(false)
            return JSONObject()
                .put("keys", keys.size)
                .put("handled", handled)
                .put("composeCount", if (arr.size > 4) arr[4] else -1L)
                .put("totalMs", round3(ms))
        }
        try {
            val letterKeys = letters.map { it.code }.toIntArray()
            clearState()
            out.put("lettersNormal", normalKeys(letterKeys))
            clearState()
            out.put("lettersBatch", batchKeys(letterKeys))

            fillComposition(letters)
            out.put("backspaceNormal", normalKeys(IntArray(letters.length) { bs }))
            fillComposition(letters)
            out.put("backspaceBatch", batchKeys(IntArray(letters.length) { bs }))

            // 删空后剩余退格：3 键组合 + 10 退格 → handled=3，其余 7 个由服务层交编辑框
            fillComposition("nih")
            val overrun = batchKeys(IntArray(10) { bs })
            overrun.put("expectedHandled", 3)
            overrun.put("forwardToEditor", 10 - overrun.getInt("handled"))
            out.put("backspaceOverrun", overrun)
        } catch (t: Throwable) {
            out.put("error", t.toString())
        } finally {
            Rime.nativeSetPerfProbeEnabled(false)
            clearState()
        }
        return out
    }

    private fun round3(v: Double): Double = Math.round(v * 1000.0) / 1000.0

    private fun persist() {
        root.put("updatedAt", System.currentTimeMillis())
        val tmp = File(resultFile.parentFile, "${resultFile.name}.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(resultFile)) {
            tmp.copyTo(resultFile, overwrite = true)
            tmp.delete()
        }
    }

    private fun copyAssetDir(assetPath: String, dest: File) {
        val children = ctx.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            copyAsset(assetPath, File(dest, assetPath.substringAfterLast('/')))
            return
        }
        dest.mkdirs()
        for (child in children) {
            val childPath = "$assetPath/$child"
            val childDest = File(dest, child)
            val grand = ctx.assets.list(childPath).orEmpty()
            if (grand.isNotEmpty()) {
                copyAssetDir(childPath, childDest)
            } else {
                copyAsset(childPath, childDest)
            }
        }
    }

    private fun copyAsset(assetPath: String, dest: File) {
        dest.parentFile?.mkdirs()
        ctx.assets.open(assetPath).use { input ->
            dest.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
        }
    }

    private data class RunSpec(
        val id: String,
        val correction: Boolean,
        val grammar: String?,
        val modelFileName: String?,
        val codeLengthLimit: Int,
        val params: Map<String, String>? = null,
        val wordCompletion: Boolean = true,
        val showComments: Boolean = true,
        val spellingHints: Int? = null,
    )

    private companion object {
        const val TAG = "WanwenL2"
        const val SCHEMA_ID = "rime_mint"
        const val T9_SCHEMA_ID = "wanwen_t9"
        const val CORPUS_NAME = "corpus_zh_300.jsonl"
        const val READY_TIMEOUT_MS = 300_000L
    }
}
