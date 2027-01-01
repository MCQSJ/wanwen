/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core

import com.osfans.trime.BuildConfig
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.data.opencc.OpenCCDictManager
import com.osfans.trime.data.prefs.AppPrefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.minutes

/**
 * Rime JNI and instance methods
 *
 * @see [librime](https://github.com/rime/librime)
 */
class Rime :
    RimeApi,
    RimeLifecycleOwner {
    private val lifecycleRegistry = RimeLifecycleRegistry()
    override val lifecycle get() = lifecycleRegistry

    override val messageFlow = messageFlow_.asSharedFlow()

    override val isReady: Boolean
        get() = lifecycle.currentState == RimeLifecycle.State.READY

    override var schemaCached = RimeSchema(".default")
        private set

    override var statusCached = StatusProto()
        private set

    override var compositionCached = CompositionProto()
        private set

    override var hasMenu: Boolean = false
        private set

    override var paging: Boolean = false
        private set

    private val dispatcher =
        RimeDispatcher(
            object : RimeDispatcher.RimeController {
                override fun nativeStartup() {
                    startRime(false)
                    lifecycleRegistry.emitEvent(RimeLifecycle.Event.ON_READY)
                }

                override fun nativeFinalize() {
                    exitRime()
                }
            },
        )

    private val lock = Mutex()

    private val inlinePreeditMode get() = AppPrefs.defaultInstance().general.inlinePreeditMode
    private val showAsciiSwitchTips get() = AppPrefs.defaultInstance().general.asciiSwitchTips

    private var asciiSwitchTipsJob: Job? = null
    private var isNullInputType = true
    private var lastAsciiTipsText = ""
    private var pagingMode = false

    /** 最近一次按键的脱敏诊断摘要（不含具体键值），供诊断报告一锤定音区分原因 */
    @Volatile
    var lastKeyDiagnostic: String = "none"
        private set

    init {
        if (lifecycle.currentState != RimeLifecycle.State.STOPPED) {
            throw IllegalStateException("Rime has already been created!")
        }
    }

    private suspend inline fun <T> withRimeContext(crossinline block: suspend () -> T): T = withContext(dispatcher) {
        block()
    }

    override suspend fun isEmpty(): Boolean = withRimeContext {
        getCurrentRimeSchema() == ".default" // 無方案
    }

    override suspend fun deploy() = lock.withLock {
        UserDataManager.sync()
        val deployFinished = CompletableDeferred<Boolean>()
        val deployHandler: (RimeMessage<*>) -> Unit = { message ->
            if (message is RimeMessage.DeployMessage) {
                when (message.data) {
                    RimeMessage.DeployMessage.State.Start -> Unit

                    RimeMessage.DeployMessage.State.Success -> {
                        deployFinished.complete(true)
                    }

                    RimeMessage.DeployMessage.State.Failure -> {
                        deployFinished.complete(false)
                    }
                }
            }
        }
        registerRimeMessageHandler(deployHandler)
        try {
            withRimeContext {
                exitRime()
                startRime(true)
            }
            val success =
                withContext(Dispatchers.IO) {
                    withTimeout(5.minutes) {
                        deployFinished.await()
                    }
                }
            check(success) { "Rime deploy failed" }
            withRimeContext {
                // exitRime()/startRime(true) 会重建会话并清空 schema/status 缓存：部署成功后立即刷新，避免 schema= 空
                val st = getRimeStatus()
                statusCached = st
                val cur = getCurrentRimeSchema()
                schemaCached = RimeSchema(if (cur.isNotEmpty()) cur else st.schemaId)
                if (schemaCached.schemaId.isEmpty() || schemaCached.schemaId == ".default") {
                    val list = getRimeSchemaList()
                    val preferred = list.firstOrNull { it.id == "rime_mint" }?.id ?: list.firstOrNull()?.id
                    if (!preferred.isNullOrEmpty()) {
                        selectRimeSchema(preferred)
                        statusCached = getRimeStatus()
                        schemaCached = RimeSchema(getCurrentRimeSchema().ifEmpty { statusCached.schemaId })
                    }
                }
                Timber.i(
                    "deploy post-check: schema=%s stSchema=%s disabled=%s ascii=%s",
                    schemaCached.schemaId,
                    statusCached.schemaId,
                    statusCached.isDisabled,
                    statusCached.isAsciiMode,
                )
            }
            DataManager.markSharedAssetsDeployed()
            DataManager.clearPendingDictDeploy()
        } catch (t: Throwable) {
            // Ensure RimeDaemon.deployState resets even if startRime(true) threw or timed out
            if (!deployFinished.isCompleted) {
                messageFlow_.tryEmit(RimeMessage.DeployMessage(RimeMessage.DeployMessage.State.Failure))
            }
            throw t
        } finally {
            unregisterRimeMessageHandler(deployHandler)
        }
    }

    override suspend fun updateConfig() = withRimeContext {
        exitRime()
        startRime(false)
    }

    override suspend fun syncUserData(): Boolean = lock.withLock {
        UserDataManager.sync()
        // RimeSyncUserData schedules maintenance asynchronously and returns once the
        // worker is started. Wait for DeployMessage so callers (e.g. export) only
        // proceed after sync/<installation_id>/ has been written.
        val syncFinished = CompletableDeferred<Boolean>()
        val syncHandler: (RimeMessage<*>) -> Unit = { message ->
            if (message is RimeMessage.DeployMessage) {
                when (message.data) {
                    RimeMessage.DeployMessage.State.Success -> syncFinished.complete(true)
                    RimeMessage.DeployMessage.State.Failure -> syncFinished.complete(false)
                    else -> {}
                }
            }
        }
        registerRimeMessageHandler(syncHandler)
        val syncOk =
            try {
                val started = withRimeContext { syncRimeUserData() }
                if (!started) {
                    false
                } else {
                    withContext(Dispatchers.IO) {
                        withTimeout(5.minutes) {
                            syncFinished.await()
                        }
                    }
                }
            } finally {
                unregisterRimeMessageHandler(syncHandler)
            }
        // Mirror the local user data dir back to the external tree, so the
        // userdb dumps written by the maintenance above are pushed out.
        return syncOk && UserDataManager.sync()
    }

    override suspend fun processKey(
        value: Int,
        modifiers: UInt,
        isVirtual: Boolean,
    ): Boolean = withRimeContext {
        processKeyInner(value, modifiers.toInt(), isVirtual)
    }

    override suspend fun processKey(
        value: KeyValue,
        modifiers: KeyModifiers,
        isVirtual: Boolean,
    ): Boolean = withRimeContext {
        processKeyInner(value.value, modifiers.toInt(), isVirtual)
    }

    override suspend fun processKeyBatch(
        values: IntArray,
        modifiers: UInt,
        isVirtual: Boolean,
    ): Int = withRimeContext {
        // 批量接口只推进引擎并构图一次，不在这里 emit；由调用端在队列排空后 flushResponse
        val t0 = android.os.SystemClock.uptimeMillis()
        val handled = processRimeKeysBatch(values, modifiers.toInt())
        val dt = android.os.SystemClock.uptimeMillis() - t0
        val st = runCatching { getRimeStatus() }.getOrElse { statusCached }
        statusCached = st
        val curSchema = runCatching { getCurrentRimeSchema() }.getOrDefault(st.schemaId)
        if (curSchema.isNotEmpty()) schemaCached = RimeSchema(curSchema)
        val rawLen = runCatching { getRimeRawInput().length }.getOrDefault(-1)
        lastKeyDiagnostic =
            "batch(n=${values.size},handled=$handled,raw=$rawLen,disabled=${st.isDisabled},ascii=${st.isAsciiMode},schema=$curSchema,stSchema=${st.schemaId},comp=${st.isComposing},engineMs=$dt)"
        if (handled < values.size || (rawLen == 0 && !st.isComposing && values.isNotEmpty() && values[0] in 'a'.code..'z'.code)) {
            Timber.w("keyBatch anomaly: %s", lastKeyDiagnostic)
        }
        handled
    }

    override suspend fun flushResponseNow() = withRimeContext {
        emitResponse()
    }

    override suspend fun simulateKeySequence(sequence: String): Boolean = withRimeContext {
        Timber.d("simulateKeySequence: $sequence")
        if (simulateRimeKeySequence(sequence)) {
            val commit = getRimeCommit()
            val input = getRimeRawInput()
            if (!commit.text.isNullOrEmpty() || input.isNotEmpty()) {
                emitResponse(commit)
                true
            } else {
                emitResponse(CommitProto(sequence))
                false
            }
        } else {
            false
        }.also { Timber.d("simulateKeySequence ${if (it) "success" else "failed"}") }
    }

    override suspend fun selectCandidate(idx: Int, global: Boolean): Boolean = withRimeContext {
        selectRimeCandidate(idx, global).also {
            logPredictionProbe("select($idx)")
            emitResponse()
            logPredictionProbe("select($idx)+resp")
        }
    }

    override suspend fun deleteCandidate(idx: Int, global: Boolean): Boolean = withRimeContext {
        deleteRimeCandidate(idx, global).also { emitResponse() }
    }

    override suspend fun changeCandidatePage(backward: Boolean): Boolean = withRimeContext {
        changeRimeCandidatePage(backward).also { emitResponse() }
    }

    override suspend fun moveCursorPos(position: Int) = withRimeContext {
        setRimeCaretPos(position)
        emitResponse()
    }

    override suspend fun availableSchemata(): Array<SchemaItem> = withRimeContext { getAvailableRimeSchemaList() }

    override suspend fun enabledSchemata(): Array<SchemaItem> = withRimeContext { getSelectedRimeSchemaList() }

    override suspend fun setEnabledSchemata(schemaIds: Array<String>) = withRimeContext { selectRimeSchemas(schemaIds) }

    override suspend fun selectedSchemata(): Array<SchemaItem> = withRimeContext { getRimeSchemaList() }

    override suspend fun selectedSchemaId(): String = withRimeContext { getCurrentRimeSchema() }

    override suspend fun selectSchema(schemaId: String) = withRimeContext { selectRimeSchema(schemaId) }

    override suspend fun currentSchema(): RimeSchema = withRimeContext {
        RimeSchema(getCurrentRimeSchema())
    }

    override suspend fun commitComposition(): Boolean = withRimeContext { commitRimeComposition().also { if (it) emitResponse() } }

    /**
     * 引擎状态探针：把引擎侧的 composition / menu / commit_history 打一行。
     *
     * 只在 debug 包生效（release 没有 DebugTree）。排查「选完词候选没刷新 / 组合串没清」时
     * 看这一行就知道引擎那边到底给了什么。
     */
    private fun logPredictionProbe(tag: String) {
        if (!BuildConfig.DEBUG) return
        runCatching { Timber.d("probe[%s] %s", tag, debugContextDump()) }
            .onFailure { Timber.w(it, "probe failed") }
    }

    override suspend fun clearComposition() = withRimeContext {
        clearRimeComposition()
        emitResponse()
    }

    override suspend fun getRawInput(): String = withRimeContext {
        getRimeRawInput()
    }

    override suspend fun setRuntimeOption(
        option: String,
        value: Boolean,
    ): Unit = withRimeContext {
        setRimeOption(option, value)
    }

    override suspend fun getRuntimeOption(option: String): Boolean = withRimeContext {
        getRimeOption(option)
    }

    override suspend fun setNullInputType(value: Boolean) = withRimeContext {
        isNullInputType = value
    }

    override suspend fun getCandidates(
        startIndex: Int,
        limit: Int,
    ): Array<CandidateProto> = withRimeContext {
        getRimeCandidates(startIndex, limit)
    }

    override suspend fun setCandidatePagingMode(enabled: Boolean) = withRimeContext {
        pagingMode = enabled
        emitResponse()
    }

    override suspend fun setPerfProbeEnabled(enabled: Boolean) = withRimeContext {
        nativeSetPerfProbeEnabled(enabled)
    }

    override suspend fun resetPerfProbe() = withRimeContext {
        nativeResetPerfProbe()
    }

    override suspend fun readPerfProbe(): LongArray = withRimeContext {
        nativeReadPerfProbe()
    }

    override fun getAltSentence(): Array<String> = runCatching { nativeGetAltSentence() }.getOrDefault(emptyArray())

    override suspend fun syncPrecedingText(text: String) = withRimeContext {
        runCatching { nativeSyncPrecedingText(text) }
        Unit
    }

    private fun startRime(fullCheck: Boolean) {
        DataManager.sync()
        UserDataManager.migrateLegacySchemaList()
        UserDataManager.ensureOpenccOverlay()
        UserDataManager.ensureSchemaPatch()
        val sharedDataDir = DataManager.sharedDataDir.absolutePath
        val userDataDir = UserDataManager.userDataDir.absolutePath
        Timber.d(
            """
            Starting rime with:
            sharedDataDir: $sharedDataDir
            userDataDir: $userDataDir
            fullCheck: $fullCheck
            """.trimIndent(),
        )
        startupRime(
            sharedDataDir,
            userDataDir,
            BuildConfig.BUILD_VERSION_NAME,
            fullCheck,
        )
    }

    private fun processKeyInner(value: Int, modifiers: Int, isVirtual: Boolean): Boolean {
        lastAsciiTipsText = asciiTipsText(getRimeStatus())
        CoreHost.onEngineStart()
        val t0 = android.os.SystemClock.uptimeMillis()
        val handled = processRimeKey(value, modifiers)
        val t1 = android.os.SystemClock.uptimeMillis()
        CoreHost.onEngineEnd(t1 - t0)
        // 连续高速输入时**只推最终状态**：中间每个键都 emit 一次，UI 就会「一个一个跳出来」
        // （主人看到的正是这个）。由调用方在队列排空后调 [flushResponse] 统一更新一次。
        if (!suppressEmit) emitResponse()
        val t2 = android.os.SystemClock.uptimeMillis()
        val st = statusCached
        val engineMs = t1 - t0
        val emitMs = t2 - t1
        lastKeyDiagnostic =
            "handled=$handled, disabled=${st.isDisabled}, ascii=${st.isAsciiMode}, schema=${st.schemaId}, comp=${st.isComposing}, hasMenu=$hasMenu, engineMs=$engineMs"
        // 仅慢响应才入 INFO/WARN 环形缓冲，避免高频击键刷屏并消除击键节奏侧信道
        if (engineMs >= SLOW_KEY_LOG_MS || emitMs >= SLOW_KEY_LOG_MS) {
            Timber.w("key slow: engine=%d ms emit=%d ms (%s)", engineMs, emitMs, lastKeyDiagnostic)
        } else {
            Timber.d("key split: engine=%d ms emit=%d ms (%s)", engineMs, emitMs, lastKeyDiagnostic)
        }
        if (!handled) {
            handleRimeMessage(
                10, // RimeMessage.MessageType.Key,
                arrayOf(value, modifiers, isVirtual),
            )
        }
        return handled
    }

    /** 为 true 时按键只推进引擎状态、不推 UI；由 [flushResponse] 收口（见 processKeyInner） */
    @Volatile
    var suppressEmit: Boolean = false

    /** 把当前引擎状态一次性推给 UI（组合串 / 候选 / 提交） */
    fun flushResponse() {
        emitResponse()
    }

    private fun asciiTipsText(status: StatusProto): String = when {
        status.isAsciiMode -> "En"

        status.schemaName.isNotEmpty() && !status.schemaName.startsWith('.') ->
            status.schemaName.take(2)

        else -> ""
    }

    private fun emitResponse(commit: CommitProto? = null) {
        val tResp = android.os.SystemClock.uptimeMillis()
        val response = getRimeResponse(pagingMode)
        val fetchMs = android.os.SystemClock.uptimeMillis() - tResp
        CoreHost.onResponse(
            fetchMs,
            response.candidates.candidates.size,
        )
        if (fetchMs >= SLOW_KEY_LOG_MS) {
            Timber.w(
                "resp slow: fetch=%d ms composing=%d cands=%d",
                fetchMs,
                response.composition.length,
                response.candidates.candidates.size,
            )
        } else {
            Timber.d(
                "resp: fetch=%d ms composing=%d cands=%d",
                fetchMs,
                response.composition.length,
                response.candidates.candidates.size,
            )
        }
        handleRimeMessage(4, arrayOf(commit ?: response.commit))
        handlePreedit(response.composition)
        if (response.composition.length <= 0 && lastAsciiTipsText != asciiTipsText(response.status)) {
            showAsciiSwitchTips(response.status)
        }
        when (val candidates = response.candidates) {
            is Candidates.Paged -> handleRimeMessage(7, arrayOf(candidates))
            is Candidates.Bulk -> handleRimeMessage(9, arrayOf(candidates))
        }
        handleRimeMessage(8, arrayOf(response.status))
    }

    private fun handlePreedit(composition: CompositionProto) {
        val mode = if (isNullInputType) {
            InlinePreeditMode.DISABLE
        } else {
            inlinePreeditMode
        }
        val inlinePreedit = when (mode) {
            InlinePreeditMode.DISABLE -> ""
            InlinePreeditMode.COMPOSING_TEXT -> composition.preedit ?: ""
            InlinePreeditMode.COMMIT_TEXT_PREVIEW -> composition.commitTextPreview ?: ""
        }
        val composition = if (mode == InlinePreeditMode.COMPOSING_TEXT) {
            CompositionProto()
        } else {
            composition
        }
        handleRimeMessage(5, arrayOf(inlinePreedit))
        handleRimeMessage(6, arrayOf(composition))
    }

    private fun handleRimeMessage(it: RimeMessage<*>) {
        when (it) {
            is RimeMessage.SchemaMessage -> {
                statusCached = getRimeStatus()
                schemaCached = RimeSchema(it.data.id)
            }

            is RimeMessage.OptionMessage -> {
                // Option change won't trigger response update
                val status = getRimeStatus()
                statusCached = status
                updateSchemaCached(status)
                if (it.data.option == "ascii_mode") {
                    showAsciiSwitchTips(status)
                }
            }

            is RimeMessage.DeployMessage -> {
                if (it.data == RimeMessage.DeployMessage.State.Start) {
                    OpenCCDictManager.buildOpenCCDict()
                }
            }

            is RimeMessage.CompositionMessage -> {
                val composition = it.data
                compositionCached = composition
            }

            is RimeMessage.PagedCandidatesMessage -> {
                val paged = it.data
                paging = paged.hasPrevPage
                hasMenu = paged.candidates.isNotEmpty()
            }

            is RimeMessage.BulkCandidatesMessage -> {
                hasMenu = it.data.candidates.isNotEmpty()
            }

            is RimeMessage.StatusMessage -> {
                statusCached = it.data
                updateSchemaCached(it.data)
            }

            else -> {}
        }
    }

    private fun updateSchemaCached(status: StatusProto) {
        val (schemaId, schemaName) = status
        // Engine response update won't send SchemaMessage, but usually update RimeStatus
        if (schemaId != schemaCached.schemaId) {
            schemaCached = RimeSchema(schemaId)
            // notify downstream consumers that schema has changed
            messageFlow_.tryEmit(
                RimeMessage.SchemaMessage(
                    SchemaItem(schemaId, schemaName),
                ),
            )
        }
    }

    private fun showAsciiSwitchTips(status: StatusProto) {
        if (!showAsciiSwitchTips) return
        val tipsText = asciiTipsText(status)
        if (tipsText.isEmpty()) return

        lastAsciiTipsText = tipsText

        val tips = CompositionProto(tipsText)
        messageFlow_.tryEmit(RimeMessage.CompositionMessage(tips))
        compositionCached = tips
        asciiSwitchTipsJob?.cancel()
        asciiSwitchTipsJob = lifecycleScope.launch {
            delay(1000L)
            val ctx = getRimeContext()
            handleRimeMessage(6, arrayOf(ctx.composition))
        }
    }

    /**
     * Start the native Rime dispatcher when storage is ready and the lifecycle is stopped.
     *
     * @return true when startup was accepted; false when storage is unavailable or the
     * lifecycle was not stopped.
     */
    fun startup(): Boolean {
        if (!UserDataManager.isStorageAvailable()) {
            Timber.w("Skip starting rime: storage not available!")
            return false
        }
        if (lifecycle.currentState != RimeLifecycle.State.STOPPED) {
            Timber.w("Skip starting rime: not at stopped state!")
            return false
        }
        registerRimeMessageHandler(::handleRimeMessage)
        lifecycleRegistry.emitEvent(RimeLifecycle.Event.ON_START)
        dispatcher.start()
        return true
    }

    fun finalize() {
        if (lifecycle.currentState != RimeLifecycle.State.READY) {
            Timber.w("Skip stopping rime: not at ready state!")
            return
        }
        lifecycleRegistry.emitEvent(RimeLifecycle.Event.ON_STOP)
        Timber.i("Rime finalize()")
        dispatcher.stop().let {
            if (it.isNotEmpty()) {
                Timber.w("${it.size} job(s) didn't get a chance to run!")
            }
        }
        lifecycleRegistry.emitEvent(RimeLifecycle.Event.ON_STOPPED)
        unregisterRimeMessageHandler(::handleRimeMessage)
    }

    companion object {
        private val messageFlow_ =
            MutableSharedFlow<RimeMessage<*>>(
                extraBufferCapacity = 15,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

        private val rimeMessageHandlers = CopyOnWriteArrayList<(RimeMessage<*>) -> Unit>()

        init {
            System.loadLibrary("rime_jni")
        }

        // init
        @JvmStatic
        external fun startupRime(
            sharedDir: String,
            userDir: String,
            versionName: String,
            fullCheck: Boolean,
        )

        @JvmStatic
        external fun exitRime()

        @JvmStatic
        external fun deployRimeSchemaFile(schemaFile: String): Boolean

        @JvmStatic
        external fun deployRimeConfigFile(
            fileName: String,
            versionKey: String,
        ): Boolean

        @JvmStatic
        external fun syncRimeUserData(): Boolean

        // input
        @JvmStatic
        external fun processRimeKey(
            keycode: Int,
            mask: Int,
        ): Boolean

        @JvmStatic
        external fun processRimeKeysBatch(
            keycodes: IntArray,
            mask: Int,
        ): Int

        @JvmStatic
        external fun commitRimeComposition(): Boolean

        @JvmStatic
        external fun clearRimeComposition()

        // output
        @JvmStatic
        external fun getRimeCommit(): CommitProto

        @JvmStatic
        external fun getRimeContext(): ContextProto

        @JvmStatic
        external fun getRimeStatus(): StatusProto

    @JvmStatic
    external fun debugContextDump(): String

        // runtime options
        @JvmStatic
        external fun setRimeOption(
            option: String,
            value: Boolean,
        )

        @JvmStatic
        external fun getRimeOption(option: String): Boolean

        @JvmStatic
        external fun getRimeSchemaList(): Array<SchemaItem>

        @JvmStatic
        external fun getCurrentRimeSchema(): String

        @JvmStatic
        external fun selectRimeSchema(schemaId: String): Boolean

        // testing
        @JvmStatic
        external fun simulateRimeKeySequence(keySequence: String): Boolean

        @JvmStatic
        external fun getRimeRawInput(): String

        @JvmStatic
        external fun getRimeCaretPos(): Int

        @JvmStatic
        external fun setRimeCaretPos(caretPos: Int)

        @JvmStatic
        external fun selectRimeCandidate(index: Int, global: Boolean): Boolean

        @JvmStatic
        external fun deleteRimeCandidate(index: Int, global: Boolean): Boolean

        @JvmStatic
        external fun changeRimeCandidatePage(backward: Boolean): Boolean

        @JvmStatic
        external fun getAvailableRimeSchemaList(): Array<SchemaItem>

        @JvmStatic
        external fun getSelectedRimeSchemaList(): Array<SchemaItem>

        @JvmStatic
        external fun selectRimeSchemas(schemaIds: Array<String>): Boolean

        @JvmStatic
        external fun getRimeCandidates(
            startIndex: Int,
            limit: Int,
        ): Array<CandidateProto>

        @JvmStatic
        external fun getRimeResponse(pagingMode: Boolean): RimeResponse

        // alpha74：新按键入队时请求中断当前位置构图；消费新批次前复位（C++ 原子标志）
        @JvmStatic
        external fun nativeRequestCancelCompose()

        @JvmStatic
        external fun nativeResetCancelCompose()

        // alpha75 + 连续落点权重：按组合串位置登记 / 清理落点亚军字母及其连续置信度罚分
        @JvmStatic
        external fun nativeSetSpatialHint(position: Int, altChar: Int, credibility: Double)

        @JvmStatic
        external fun nativeClearSpatialHint(position: Int)

        @JvmStatic
        external fun nativeClearSpatialHints()

        // L2 性能探针：仅 instrumentation 打开；release 不调用 → 只有一次 thread_local bool 分支
        @JvmStatic
        external fun nativeSetPerfProbeEnabled(enabled: Boolean)

        @JvmStatic
        external fun nativeResetPerfProbe()

        /** 返回 [BuildSyllableGraph(excl Tolerance), ToleranceSearch, Prepare, Poet] ns */
        @JvmStatic
        external fun nativeReadPerfProbe(): LongArray

        /** 返回双模型协同候选 `[gramSentence, altNoGramSentence]`，无备选时返回空数组 */
        @JvmStatic
        external fun nativeGetAltSentence(): Array<String>

        /** 若 `.gram` 统计语言模型实际改变了当前整句首选，返回该首选句；否则返回空串 */
        @JvmStatic
        external fun nativeGetGramWinner(): String

        @JvmStatic
        external fun nativeGetInexactTexts(): Array<String>

        @JvmStatic
        external fun nativeGetPartialTexts(): Array<String>

        /** 同步真实光标前文至内存 CommitHistory（传空串清空；不写 userdb） */
        @JvmStatic
        external fun nativeSyncPrecedingText(text: String)

        /** 直读真实 Rime `.userdb`（通过共享 DbPool，零锁冲突）；返回 `text\tcode\tcommits\n` */
        @JvmStatic
        external fun nativeListUserDbEntries(
            dictName: String,
            limit: Int,
        ): String

        /** 在真实 Rime `.userdb` 中墓碑删除指定词条（立即生效，无需重新部署） */
        @JvmStatic
        external fun nativeDeleteUserDbEntry(
            dictName: String,
            code: String,
            text: String,
        ): Boolean

        /** 在真实 Rime `.userdb` 中新增或追加词条提交次数（立即生效） */
        @JvmStatic
        external fun nativeBoostUserDbEntry(
            dictName: String,
            code: String,
            text: String,
            deltaCommits: Int,
        ): Boolean

        @JvmStatic
        fun handleRimeMessage(
            type: Int,
            params: Array<Any>,
        ) {
            val message = RimeMessage.nativeCreate(type, params)
            Timber.d("Handling $message")
            rimeMessageHandlers.forEach { it.invoke(message) }
            messageFlow_.tryEmit(message)
        }

        private fun registerRimeMessageHandler(handler: (RimeMessage<*>) -> Unit) {
            if (rimeMessageHandlers.contains(handler)) return
            rimeMessageHandlers.add(handler)
        }

        private const val SLOW_KEY_LOG_MS = 100L

        private fun unregisterRimeMessageHandler(handler: (RimeMessage<*>) -> Unit) {
            rimeMessageHandlers.remove(handler)
        }
    }
}
