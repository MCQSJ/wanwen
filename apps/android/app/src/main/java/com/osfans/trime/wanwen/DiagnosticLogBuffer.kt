/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 正式版零磁盘开销的内存环形诊断日志缓冲（纯 Kotlin，可直接 JVM 单测）。
 *
 * - 只收 `INFO` 及以上级别（`priority >= LEVEL_INFO`），完全跳过高频按键 `DEBUG/VERBOSE` 日志；
 * - 固定容量环形覆盖（默认 300 条，内存占用 < 50 KB），不碰磁盘 IO；
 * - 仅在用户主动点「导出/复制诊断报告」时才读取快照，并对潜在密钥片段做脱敏掩码。
 */
object DiagnosticLogBuffer {
    const val DEFAULT_CAPACITY = 300

    /** 与 `android.util.Log` 常量对齐，避免纯 JVM 单测依赖 Android SDK */
    const val LEVEL_INFO = 4
    const val LEVEL_WARN = 5
    const val LEVEL_ERROR = 6
    const val LEVEL_ASSERT = 7

    private val lock = Any()
    private val ring = ArrayDeque<String>(DEFAULT_CAPACITY)
    private var capacity: Int = DEFAULT_CAPACITY

    private val bearerRegex = Regex("""(?i)\b(Bearer\s+)[A-Za-z0-9._\-+/=]{8,}""")
    private val basicRegex = Regex("""(?i)\b(Basic\s+)[A-Za-z0-9+/=]{6,}""")
    private val authHeaderRegex = Regex("""(?i)\b(Authorization\s*[:=]\s*["']?)(?!Bearer\s|Basic\s)([^"',\r\n]{6,})""")
    private val apiKeyRegex = Regex("""\b(sk-[A-Za-z0-9_-]{8,})\b""")
    private val urlCredsRegex = Regex("""(://)[^/\s:@]+:[^/\s@]+@""")
    private val kvSecretRegex =
        Regex("""(?i)(["']?(?:password|passwd|token|api[_-]?key|secret|authorization)["']?\s*[=:]\s*["']?)([^\s,&"'}]+)""")

    private val timeFormatter =
        object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        }

    fun append(
        priority: Int,
        tag: String?,
        message: String,
        throwable: Throwable? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (priority < LEVEL_INFO) return
        val level =
            when {
                priority >= LEVEL_ASSERT -> "A"
                priority >= LEVEL_ERROR -> "E"
                priority >= LEVEL_WARN -> "W"
                else -> "I"
            }
        val cleanTag = (tag ?: "wanwen").take(32)
        val cleanMsg = sanitize(message.replace('\n', ' ').trim()).take(320)
        val errSuffix =
            if (throwable != null) {
                val frame = throwable.stackTrace.firstOrNull()?.let { " @ ${it.className.substringAfterLast('.')}:${it.lineNumber}" }.orEmpty()
                val errMsg = throwable.message?.let { ": ${sanitize(it).take(120)}" }.orEmpty()
                " | ${throwable::class.java.simpleName}$errMsg$frame"
            } else {
                ""
            }
        val ts = formatTime(nowMillis)
        val line = "$ts $level/$cleanTag: $cleanMsg$errSuffix"
        synchronized(lock) {
            while (ring.size >= capacity) {
                ring.removeFirst()
            }
            ring.addLast(line)
        }
    }

    fun snapshot(maxLines: Int = 120): List<String> =
        synchronized(lock) {
            if (ring.isEmpty() || maxLines <= 0) return emptyList()
            val start = (ring.size - maxLines).coerceAtLeast(0)
            ring.drop(start)
        }

    fun size(): Int = synchronized(lock) { ring.size }

    internal fun resetForTest(newCapacity: Int = DEFAULT_CAPACITY) {
        synchronized(lock) {
            ring.clear()
            capacity = newCapacity.coerceAtLeast(1)
        }
    }

    internal fun sanitize(raw: String): String {
        var out = bearerRegex.replace(raw) { "${it.groupValues[1]}***" }
        out = basicRegex.replace(out) { "${it.groupValues[1]}***" }
        out = authHeaderRegex.replace(out) { "${it.groupValues[1]}***" }
        out = apiKeyRegex.replace(out, "sk-***")
        out = urlCredsRegex.replace(out) { "${it.groupValues[1]}***:***@" }
        out = kvSecretRegex.replace(out) { "${it.groupValues[1]}***" }
        return out
    }

    private fun formatTime(millis: Long): String = timeFormatter.get()?.format(Date(millis)).orEmpty()
}
