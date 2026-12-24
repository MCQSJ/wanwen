/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.util.Log
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 把 Timber 日志**异步追加**到应用外部私有目录的文件里（带单文件上限与历史轮转清理）。
 *
 * 相比旧版每键在主线程同步 `appendText` 且无上限无限追加：
 * - `SimpleDateFormat` 在单线程 writer 内部调用，彻底消除多线程并发格式化崩溃；
 * - 单文件超过 [MAX_FILE_BYTES]（2 MB）自动轮转，目录最多保留最近 [MAX_FILES] 个文件；
 * - 写入移到独立守护线程，不再阻塞输入法打字主线程。
 */
class FileLogTree(
    private val dir: File,
) : Timber.Tree() {
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Volatile
    var file: File
        private set

    init {
        dir.mkdirs()
        pruneOldFiles()
        file = newLogFile()
    }

    override fun log(
        priority: Int,
        tag: String?,
        message: String,
        t: Throwable?,
    ) {
        if (!enabled) return
        val level =
            when (priority) {
                Log.VERBOSE -> "V"
                Log.DEBUG -> "D"
                Log.INFO -> "I"
                Log.WARN -> "W"
                Log.ERROR -> "E"
                else -> "?"
            }
        val now = System.currentTimeMillis()
        val stack = t?.stackTraceToString()
        val safeTag = tag ?: "wanwen"
        val safeMsg = DiagnosticLogBuffer.sanitize(message)
        val safeStack = stack?.let { DiagnosticLogBuffer.sanitize(it) }
        writer.execute {
            runCatching {
                val timestamp = timeFormat.format(Date(now))
                val line =
                    buildString(safeMsg.length + 48) {
                        append(timestamp)
                        append(' ')
                        append(level)
                        append(' ')
                        append(safeTag)
                        append(": ")
                        append(safeMsg)
                        if (safeStack != null) {
                            append('\n')
                            append(safeStack)
                        }
                        append('\n')
                    }
                if (file.length() + line.length > MAX_FILE_BYTES) {
                    file = newLogFile()
                    pruneOldFiles()
                }
                file.appendText(line)
            }
        }
    }

    private fun newLogFile(): File = File(dir, "wanwen-${System.currentTimeMillis()}.log")

    private fun pruneOldFiles() {
        runCatching {
            val logs =
                dir.listFiles { f -> f.isFile && f.name.startsWith("wanwen-") && f.name.endsWith(".log") }
                    ?.sortedByDescending { it.lastModified() }
                    ?: return
            if (logs.size >= MAX_FILES) {
                logs.drop(MAX_FILES - 1).forEach { it.delete() }
            }
        }
    }

    companion object {
        private const val MAX_FILE_BYTES = 2L * 1024 * 1024
        private const val MAX_FILES = 5

        private val writer =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "wanwen-filelog").apply { isDaemon = true }
            }

        /** 诊断期开关：默认在 debug 构建下开启异步轮转落盘，正式包不挂载本 Tree */
        @Volatile
        var enabled: Boolean = true
    }
}
