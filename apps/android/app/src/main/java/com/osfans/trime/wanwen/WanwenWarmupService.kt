/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.osfans.trime.R
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.daemon.RimeDaemon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.util.Locale

/**
 * 启动即预编译：不唤起键盘也把词库编好。
 *
 * 首次安装要编译 47 MB 词库，模拟器 1–2 分钟、真机 60–120 秒。以前这段只在键盘弹起的
 * 那一刻才开始，用户看到的是一条空候选栏，以为坏了（主人的原话：「等一段时间后确实
 * 可以了，编译的问题，不知道能不能实现后台自动编译，哪怕不唤醒键盘」）。
 *
 * 这个前台服务在 App 一打开就起一个**独立引擎会话**（同进程单例，与输入法共用同一个
 * [RimeDaemon]，所以不会编两遍），干完就退：
 *
 * - 需要部署 → 常驻通知「正在准备词库…」（进度不可知，用 indeterminate），
 *   完成后变「词库已就绪」3 秒自动消失
 * - 无需部署 → 静默 stopSelf，不打扰
 * - 失败 → 「词库准备失败 · 点开重试」，点通知回到 App
 *
 * 会话名固定 [SESSION_NAME]，退出时只销毁自己那一个，输入法的会话照旧。
 */
class WanwenWarmupService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var started = false
    private var finished = false
    private var deploySeen = false
    private var forceDeploy = false
    private var isFirstInstall = true
    private var messageJob: Job? = null
    private var warmupJob: Job? = null
    private var watchdogJob: Job? = null
    private var dismissJob: Job? = null

    /** 从开火那一刻起算：日志里的「多少秒编完」就是这两个时刻之差 */
    private var startedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val hadBuildNow = hasCompiledDict()
        val force = intent?.getBooleanExtra(EXTRA_FORCE_DEPLOY, false) == true
        forceDeploy = force
        isFirstInstall = !hadBuildNow
        // Android 硬约束：startForegroundService 之后 5 秒内必须 startForeground。
        // 失败时直接 stopSelf 避免 5 秒后触发 ForegroundServiceDidNotStartInTimeException。
        if (!startForegroundCompat(preparingNotification(immediate = force, isFirstInstall = isFirstInstall))) {
            stopSelf()
            return START_NOT_STICKY
        }
        // 已有编译产物且非强制增量更新、当前也未在部署时安静退出
        if (!force && hadBuildNow && !RimeDaemon.deploying.value) {
            finishQuietly()
            return START_NOT_STICKY
        }
        // 已完成（例如失败通知 8s 倒计时期间用户点进来重试）时重置状态重新预热
        if (!started || finished) {
            started = true
            finished = false
            deploySeen = false
            runWarmup()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        Timber.w("warmup: FGS timeout (startId=$startId, type=$fgsType), stopping quietly")
        finishQuietly()
    }

    override fun onDestroy() {
        if (!finished) cancelNotification()
        scope.cancel()
        RimeDaemon.destroySession(SESSION_NAME)
        super.onDestroy()
    }

    // ---- 干活 ----

    private fun cancelActiveJobs() {
        dismissJob?.cancel()
        dismissJob = null
        messageJob?.cancel()
        messageJob = null
        warmupJob?.cancel()
        warmupJob = null
        watchdogJob?.cancel()
        watchdogJob = null
    }

    private fun runWarmup() {
        cancelActiveJobs()
        startedAt = SystemClock.elapsedRealtime()
        val hadBuild = hasCompiledDict()
        isFirstInstall = !hadBuild
        val rime =
            runCatching { RimeDaemon.createSession(SESSION_NAME) }
                .onFailure { Timber.w(it, "warmup: createSession failed") }
                .getOrNull()
        if (rime == null) {
            finishWithFailure()
            return
        }
        Timber.i("warmup: session created, hadBuild=$hadBuild")

        // 部署状态：Start / Success / Failure 三条消息都走这里
        messageJob =
            scope.launch {
            rime.run { messageFlow }.collect { message ->
                if (message !is RimeMessage.DeployMessage) return@collect
                when (message.data) {
                    RimeMessage.DeployMessage.State.Start -> {
                        deploySeen = true
                        Timber.i("warmup: deploy start at ${elapsedSeconds()}s")
                        // 真开编了：立刻显示（前面那次是 DEFERRED，可能还没露面）
                        notify(preparingNotification(immediate = true, isFirstInstall = isFirstInstall))
                    }

                    RimeMessage.DeployMessage.State.Success -> {
                        Timber.i("warmup: deploy success at ${elapsedSeconds()}s")
                        finishWithSuccess()
                    }

                    RimeMessage.DeployMessage.State.Failure -> {
                        Timber.w("warmup: deploy failure at ${elapsedSeconds()}s")
                        finishWithFailure()
                    }
                }
            }
        }

        // 判定「要不要等」。
        // 注意：引擎 READY **不等于**不用部署——部署是在就绪之后才开始跑的，
        // 所以不能拿 READY 当完成信号（第一次实测就栽在这：服务 1.7 秒自杀，词库还在编）。
        warmupJob =
            scope.launch {
            val ready =
                withTimeoutOrNull(WARMUP_TIMEOUT_MS) {
                    rime.runOnReady { }
                    true
                } ?: false
            if (finished) return@launch
            if (!ready) {
                Timber.w("warmup: engine not ready in ${WARMUP_TIMEOUT_MS}ms")
                finishWithFailure()
                return@launch
            }
            val needForceDeploy = forceDeploy && !deploySeen && !RimeDaemon.deploying.value
            val willDeploy = !hadBuild || deploySeen || RimeDaemon.deploying.value || needForceDeploy
            Timber.i("warmup: ready at ${elapsedSeconds()}s, willDeploy=$willDeploy, force=$needForceDeploy")
            if (willDeploy) {
                val forceDeployResult = java.util.concurrent.atomic.AtomicReference<Result<Unit>?>(null)
                if (needForceDeploy) {
                    deploySeen = true
                    notify(preparingNotification(immediate = true, isFirstInstall = isFirstInstall))
                    scope.launch(Dispatchers.IO) {
                        val res = com.osfans.trime.wanwen.config.DeployRunner.deploy(applicationContext)
                        forceDeployResult.set(res)
                    }
                }
                // needForceDeploy 时严格以 DeployRunner 返回值为准（杜绝旧 table.bin 仍在盘上时假报就绪）；
                // 首次启动隐式部署则结合 Success/Failure 消息与空闲稳定窗口兜底。
                withTimeoutOrNull(WARMUP_TIMEOUT_MS) {
                    var idleSince = 0L
                    while (!finished) {
                        if (needForceDeploy) {
                            val res = forceDeployResult.get()
                            if (res != null) {
                                when (resolveForceDeployOutcome(res)) {
                                    true -> {
                                        Timber.i("warmup: force deploy succeeded at ${elapsedSeconds()}s")
                                        finishWithSuccess()
                                    }

                                    false -> {
                                        Timber.w(res.exceptionOrNull(), "warmup: force deploy failed at ${elapsedSeconds()}s")
                                        finishWithFailure()
                                    }
                                }
                                break
                            }
                        } else if (!RimeDaemon.deploying.value && hasCompiledDict()) {
                            val now = SystemClock.elapsedRealtime()
                            if (idleSince == 0L) {
                                idleSince = now
                            } else if (now - idleSince >= IDLE_COMPLETE_CONFIRM_MS) {
                                Timber.i("warmup: deploy settled without Success event at ${elapsedSeconds()}s")
                                finishWithSuccess()
                                break
                            }
                        } else {
                            idleSince = 0L
                        }
                        delay(WATCHDOG_TICK_MS)
                    }
                }
                if (!finished) {
                    Timber.w("warmup: deploy did not finish in ${WARMUP_TIMEOUT_MS}ms")
                    finishWithFailure()
                }
            } else {
                // 已经有编译产物、也没有延迟启动的部署：给一点窗口再安静退出
                delay(NO_DEPLOY_GRACE_MS)
                if (!finished && !deploySeen && !RimeDaemon.deploying.value) finishQuietly()
            }
        }

        // 总兜底：任何路径卡住都不许留一条常驻通知
        watchdogJob =
            scope.launch {
            delay(WARMUP_TIMEOUT_MS + 10_000L)
            if (!finished) {
                Timber.w("warmup: watchdog timeout")
                finishWithFailure()
            }
        }
    }


    private fun elapsedSeconds(): String =
        String.format(Locale.US, "%.1f", (SystemClock.elapsedRealtime() - startedAt) / 1000f)

    /** 部署成功：先原地更新成「词库已就绪」再 DETACH 卸掉常驻态，防止国产 ROM 在 REMOVE→notify 间隙吞掉提示 */
    private fun finishWithSuccess() {
        if (finished) return
        finished = true
        cancelActiveJobs()
        notify(readyNotification())
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        dismissJob =
            scope.launch {
                delay(READY_NOTIFICATION_MS)
                cancelNotification()
                stopSelf()
            }
    }

    /** 无需部署：不打扰，直接清掉通知并退出 */
    private fun finishQuietly() {
        if (finished) return
        finished = true
        cancelActiveJobs()
        Timber.i("warmup: nothing to deploy, stop")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        cancelNotification()
        stopSelf()
    }

    private fun finishWithFailure() {
        if (finished) return
        finished = true
        cancelActiveJobs()
        notify(failureNotification())
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        dismissJob =
            scope.launch {
                delay(FAILURE_NOTIFICATION_MS)
                cancelNotification()
                stopSelf()
            }
    }

    // ---- 通知 ----

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(CHANNEL_ID, "词库准备", NotificationManager.IMPORTANCE_LOW).apply {
                description = "词库编译与更新进度"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        manager.createNotificationChannel(channel)
    }

    private fun baseBuilder(): NotificationCompat.Builder =
        NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baseline_refresh_reversed_24)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent())

    private fun openAppIntent(): PendingIntent {
        val intent =
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(this, 0, intent, flags)
    }

    /**
     * 「正在准备词库…」。
     *
     * [immediate] = false 时交给系统决定是否延后显示（`FOREGROUND_SERVICE_DEFERRED`）：
     * 已经有编译产物、几秒就退的那次，通知根本不会冒出来打扰人；真的开始编译了再
     * 用 immediate = true 重发一次，确保用户看得见。
     */
    private fun preparingNotification(
        immediate: Boolean,
        isFirstInstall: Boolean = !hasCompiledDict(),
    ): Notification =
        baseBuilder()
            .setContentTitle(if (isFirstInstall) "正在准备词库" else "正在更新词库")
            .setContentText(
                if (isFirstInstall) {
                    "首次使用需要准备词库，约需 1 分钟，仅需一次"
                } else {
                    "正在更新词库索引，请稍候"
                },
            )
            .setOngoing(true)
            .setAutoCancel(false)
            .setProgress(0, 0, true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(
                if (immediate) {
                    NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE
                } else {
                    NotificationCompat.FOREGROUND_SERVICE_DEFERRED
                },
            )
            .build()

    private fun readyNotification(): Notification =
        baseBuilder()
            .setContentTitle("词库已就绪")
            .setContentText("现在可以正常输入")
            .setOngoing(false)
            .setAutoCancel(true)
            .setTimeoutAfter(READY_NOTIFICATION_MS)
            .build()

    private fun failureNotification(): Notification =
        baseBuilder()
            .setContentTitle("词库准备失败")
            .setContentText("点击返回应用重试")
            .setOngoing(false)
            .setAutoCancel(true)
            .setTimeoutAfter(FAILURE_NOTIFICATION_MS)
            .build()

    private fun notify(notification: Notification) {
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
        }.onFailure { Timber.w(it, "warmup: notify failed") }
    }

    private fun cancelNotification() {
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }.onFailure { Timber.w(it, "warmup: cancel notification failed") }
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        val type =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
        return runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        }.onFailure { Timber.w(it, "warmup: startForeground failed") }.isSuccess
    }

    companion object {
        /** 引擎会话名：只销毁自己这一个，输入法的会话不受影响 */
        const val SESSION_NAME = "warmup"

        const val CHANNEL_ID = "wanwen-warmup"
        const val NOTIFICATION_ID = 2332

        /** 部署最长等多久：librime 自身 5 分钟，这里留一分钟余量 */
        const val WARMUP_TIMEOUT_MS = 6 * 60 * 1000L

        /** 已经有编译产物时，先给这么久看会不会冒出「延迟启动」的部署，再安静退出 */
        const val NO_DEPLOY_GRACE_MS = 3000L

        /** 等部署时的轮询粒度 */
        const val WATCHDOG_TICK_MS = 300L

        /** 漏掉 Success 事件时，确认引擎空闲且产物已落盘的稳定窗口 */
        const val IDLE_COMPLETE_CONFIRM_MS = 1500L

        /** 「词库已就绪」/「失败」通知停留时长 */
        const val READY_NOTIFICATION_MS = 3000L
        const val FAILURE_NOTIFICATION_MS = 8000L

        /** 纯函数：判定强制增量部署结果，供单测验证杜绝静默假成功 */
        internal fun resolveForceDeployOutcome(result: Result<Unit>): Boolean = result.isSuccess

        /** 已经编过没有：`<userDir>/build/<schema>.table.bin` 就是那份编译产物 */
        fun hasCompiledDict(): Boolean = runCatching {
            val build = File(UserDataManager.userDataDir, "build")
            val table = File(build, WanwenSpec.DEFAULT_SCHEMA_ID + ".table.bin")
            table.isFile && table.length() > 0
        }.getOrDefault(false)

        /** 已有编译产物但配置升级（如 schema/模型变更）时，拉起静默前台通知执行一次增量 deploy */
        const val EXTRA_FORCE_DEPLOY = "force_deploy"

        /** 由 Activity（前台）拉起前台服务：Android 12+ 后台不许起 FGS */
        fun start(context: Context) {
            // 已有编译产物且当前未在部署时，不再拉起前台服务打扰通知栏
            if (hasCompiledDict() && !RimeDaemon.deploying.value) {
                Timber.d("warmup: dict already compiled and idle, skip start")
                return
            }
            val intent = Intent(context, WanwenWarmupService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Timber.w(it, "warmup: startForegroundService failed") }
        }

        /** 覆盖升级或配置变更时恢复静默通知栏进度（「正在更新词库索引…」→「词库已就绪」3 秒消失） */
        fun startForUpdate(context: Context) {
            val intent =
                Intent(context, WanwenWarmupService::class.java)
                    .putExtra(EXTRA_FORCE_DEPLOY, true)
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Timber.w(it, "warmup: startForUpdate failed") }
        }

        /**
         * Android 13+ 的通知权限：没它前台服务的通知看不见，用户就以为没在编译。
         * 只在真的没有时才问，用户拒了也不再纠缠（引擎照常预编译）。
         */
        fun ensureNotificationPermission(activity: Activity) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
            val granted =
                ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            if (granted) return
            runCatching {
                activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
            }.onFailure { Timber.w(it, "warmup: request notification permission failed") }
        }

        const val REQ_NOTIFICATIONS = 4101
    }
}
