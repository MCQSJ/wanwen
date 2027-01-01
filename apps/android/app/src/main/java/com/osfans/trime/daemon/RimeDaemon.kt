// SPDX-FileCopyrightText: 2015 - 2026 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.daemon

import androidx.core.app.NotificationCompat
import com.osfans.trime.R
import com.osfans.trime.wanwen.WanwenApplication
import com.osfans.trime.core.Rime
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeLifecycle
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.lifecycleScope
import com.osfans.trime.core.whenReady
import com.osfans.trime.util.DeployNotification
import com.osfans.trime.util.appContext
import com.osfans.trime.util.subprocess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import splitties.systemservices.notificationManager
import timber.log.Timber
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Manage the singleton instance of [Rime]
 *
 * To use rime, client should call [createSession] to obtain a [RimeSession],
 * and call [destroySession] on client destroyed. Client should not leak the instance of [RimeApi],
 * and must use [RimeSession] to access rime functionalities.
 *
 * The instance of [Rime] always exists,but whether the dispatcher runs and callback works depend on clients, i.e.
 * if no clients are connected, [Rime.finalize] will be called.
 *
 * Functions are thread-safe in this class.
 *
 * Adapted from [fcitx5-android/FcitxDaemon.kt](https://github.com/fcitx5-android/fcitx5-android/blob/364afb44dcf0d9e3db3d43a21a32601b2190cbdf/app/src/main/java/org/fcitx/fcitx5/android/daemon/FcitxDaemon.kt)
 */
object RimeDaemon {

    /** 预热服务的会话名（[com.osfans.trime.wanwen.WanwenWarmupService.SESSION_NAME]） */
    private const val WARMUP_SESSION = "warmup"

    private val realRime by lazy { Rime() }


    private val sessions = mutableMapOf<String, RimeSession>()

    /**
     * 引擎是否正在部署（编译词库）。
     *
     * 部署由引擎线程发起，可能由预热服务（[WanwenWarmupService]）或输入法任一方触发；
     * 谁后到都拿不到已经过去的 Start 消息（`messageFlow` 没有 replay），
     * 所以这里记一份当前状态给界面看。
     */
    private val deployState = MutableStateFlow(false)

    val deploying: StateFlow<Boolean> = deployState.asStateFlow()

    @Volatile
    private var lastDeployEvent: String = "none"

    private val lock = ReentrantLock()

    /** 无副作用只读诊断快照：不启动引擎、不阻塞，供「导出诊断报告」使用 */
    fun diagnosticSnapshot(): String =
        lock.withLock {
            val activeSessions = sessions.keys.joinToString(",").ifEmpty { "none" }
            val state =
                if (sessions.isEmpty()) {
                    "STOPPED(no_session)"
                } else {
                    "${realRime.lifecycle.currentState}(ready=${realRime.isReady})"
                }
            val schema = if (sessions.isNotEmpty() && realRime.isReady) realRime.schemaCached.schemaId else "-"
            val status = if (sessions.isNotEmpty() && realRime.isReady) realRime.statusCached else null
            val statusInfo =
                status?.let { "disabled=${it.isDisabled}, ascii=${it.isAsciiMode}, stSchema=${it.schemaId}" } ?: "status=none"
            "lifecycle=$state, sessions=[$activeSessions], deploying=${deployState.value}, schema=$schema, $statusInfo, lastDeploy=$lastDeployEvent, lastKey=[${realRime.lastKeyDiagnostic}]"
        }

    private fun establish(name: String) = object : RimeSession {
        private inline fun <T> ensureEstablished(block: () -> T): T {
            val present = lock.withLock { name in sessions }
            return if (present) {
                block()
            } else {
                throw IllegalStateException("Session $name is not established")
            }
        }

        override fun <T> run(block: suspend RimeApi.() -> T): T = ensureEstablished {
            runBlocking { block(realRime) }
        }

        override var suppressEmit: Boolean
            get() = realRime.suppressEmit
            set(value) {
                realRime.suppressEmit = value
            }

        override fun flushResponse() {
            realRime.flushResponse()
        }

        override suspend fun <T> runOnReady(block: suspend RimeApi.() -> T): T = ensureEstablished {
            realRime.lifecycle.whenReady { block(realRime) }
        }

        override fun runIfReady(block: suspend RimeApi.() -> Unit) {
            ensureEstablished {
                if (realRime.isReady) {
                    realRime.lifecycleScope.launch {
                        block(realRime)
                    }
                }
            }
        }

        override val lifecycleScope: CoroutineScope
            get() = realRime.lifecycle.lifecycleScope
    }

    fun createSession(name: String): RimeSession = lock.withLock {
        if (name in sessions) {
            return@withLock sessions.getValue(name)
        }
        val session = establish(name)
        // 先登记、再启动：启动过程中就会发出 Deploy 消息，晚一步登记会让
        // 「预热会话在不在」这类判断漏掉（实测：通知栏因此多出一条重复的「正在部署」）
        sessions[name] = session
        if (realRime.lifecycle.currentState == RimeLifecycle.State.STOPPED) {
            Timber.d("RimeDaemon start rime")
            realRime.startup()
        }
        return@withLock session
    }

    fun destroySession(name: String): Unit = lock.withLock {
        if (name !in sessions) {
            return
        }
        sessions -= name
        if (sessions.isEmpty()) {
            Timber.d("RimeDaemon stop rime")
            realRime.finalize()
            deployState.value = false
            DeployNotification.cancel()
        }
    }

    /**
     * Reuse a session for remote service
     */
    fun getFirstSessionOrNull() = lock.withLock { sessions.firstNotNullOfOrNull { it.value } }

    private var restartId = 0

    init {
        DeployNotification.ensureChannel()
        WanwenApplication.getInstance().coroutineScope.launch {
            realRime.messageFlow.collect {
                handleRimeMessage(it)
            }
        }
    }

    private inline fun sendNotification(
        id: Int,
        buildAction: NotificationCompat.Builder.() -> Unit,
    ) {
        val builder =
            NotificationCompat
                .Builder(appContext, DeployNotification.CHANNEL_ID)
                .setContentTitle(appContext.getString(R.string.rime_daemon))
        builder.buildAction()
        builder.build().let { notificationManager.notify(id, it) }
    }

    /**
     * Restart Rime instance to deploy while keep the session
     */
    fun restartRime(fullCheck: Boolean = false) = lock.withLock {
        val id = restartId++
        if (!fullCheck) {
            sendNotification(id) {
                setSmallIcon(R.drawable.ic_baseline_sync_24)
                setContentTitle(appContext.getString(R.string.rime_daemon))
                setContentText(appContext.getString(R.string.restarting_rime))
                setOngoing(true)
                setProgress(100, 0, true)
                setPriority(NotificationCompat.PRIORITY_HIGH)
            }
        }
        realRime.finalize()
        realRime.startup()
        WanwenApplication.getInstance().coroutineScope.launch {
            realRime.lifecycle.whenReady {
                notificationManager.cancel(id)
            }
        }
    }

    fun stopRime() {
        lock.withLock {
            realRime.finalize()
            sessions.clear()
        }
        deployState.value = false
        DeployNotification.cancel()
    }

    /**
     * 预热服务在时，部署进度由它自己的那条通知负责（「正在准备词库…」）；
     * 这里不再叠一条引擎的「正在部署」，否则通知栏同一件事出现两条。
     */
    private val warmupRunning: Boolean get() = lock.withLock { WARMUP_SESSION in sessions }

    private suspend fun handleRimeMessage(it: RimeMessage<*>) {
        if (it is RimeMessage.DeployMessage) {
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            when (it.data) {
                RimeMessage.DeployMessage.State.Start -> {
                    lastDeployEvent = "Start@$ts"
                    deployState.value = true
                    Timber.i("RimeDaemon: deploy Start")
                    // 万文候选栏与设置页已自带部署提示，不再发常驻系统进度通知避免卡死通知栏；不再清 logcat 以保留现场
                }

                RimeMessage.DeployMessage.State.Success -> {
                    lastDeployEvent = "Success@$ts"
                    deployState.value = false
                    Timber.i("RimeDaemon: deploy Success")
                    DeployNotification.cancel()
                }

                RimeMessage.DeployMessage.State.Failure -> {
                    lastDeployEvent = "Failure@$ts"
                    deployState.value = false
                    Timber.e("RimeDaemon: deploy Failure")
                    DeployNotification.cancel()
                    if (!warmupRunning) DeployNotification.showFailure()
                }
            }
        }
    }
}
