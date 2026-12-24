/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 系统原生四角色按键音效引擎（零包体膨胀、零音频焦点抢占、尊重系统静音与震动模式）。
 *
 * - 普通键 → [AudioManager.FX_KEYPRESS_STANDARD]
 * - 退格 / 重输 → [AudioManager.FX_KEYPRESS_DELETE]
 * - 空格 → [AudioManager.FX_KEYPRESS_SPACEBAR]
 * - 回车 → [AudioManager.FX_KEYPRESS_RETURN]
 */
object KeySoundEngine {
    private class SoundRequest(
        val appContext: Context,
        val action: KeyAction,
        val enqueuedAtMs: Long,
    )

    private const val STALE_SOUND_MS = 60L

    private val soundExecutor =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "wanwen-sound").apply { isDaemon = true }
        }
    private val pendingRequest = AtomicReference<SoundRequest?>(null)
    private val draining = AtomicBoolean(false)

    @Volatile
    private var cachedAudioManager: AudioManager? = null

    /** 纯 Kotlin 角色映射（供 JVM 单测直接断言） */
    internal fun effectTypeFor(action: KeyAction): Int =
        when (action) {
            KeyAction.Backspace, KeyAction.T9Clear -> AudioManager.FX_KEYPRESS_DELETE
            KeyAction.Space -> AudioManager.FX_KEYPRESS_SPACEBAR
            KeyAction.Enter -> AudioManager.FX_KEYPRESS_RETURN
            else -> AudioManager.FX_KEYPRESS_STANDARD
        }

    /** 仅在系统正常响铃模式下发声（静音 / 震动模式自动静默） */
    internal fun shouldPlayForRingerMode(ringerMode: Int): Boolean =
        ringerMode == AudioManager.RINGER_MODE_NORMAL

    fun play(
        context: Context,
        action: KeyAction,
    ) {
        // 单槽合并异步播放：避免 AudioManager.ringerMode / playSoundEffect 同步 IPC 卡住 UI 主线程
        pendingRequest.set(
            SoundRequest(
                appContext = context.applicationContext,
                action = action,
                enqueuedAtMs = SystemClock.uptimeMillis(),
            ),
        )
        scheduleDrain()
    }

    private fun scheduleDrain() {
        if (!draining.compareAndSet(false, true)) return
        soundExecutor.execute {
            try {
                while (true) {
                    val req = pendingRequest.getAndSet(null) ?: break
                    if (SystemClock.uptimeMillis() - req.enqueuedAtMs > STALE_SOUND_MS) continue
                    val am =
                        cachedAudioManager
                            ?: (req.appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                                ?.also { cachedAudioManager = it }
                            ?: continue
                    runCatching {
                        if (!shouldPlayForRingerMode(am.ringerMode)) return@runCatching
                        am.playSoundEffect(effectTypeFor(req.action), -1f)
                    }
                }
            } finally {
                draining.set(false)
                if (pendingRequest.get() != null) {
                    scheduleDrain()
                }
            }
        }
    }
}
