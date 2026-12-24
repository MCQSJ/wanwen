/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.net

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** HTTP 非 2xx 状态异常，便于调用层区分 404（通道暂无版本）与网络故障 */
internal class HttpStatusException(
    val code: Int,
    message: String,
) : RuntimeException(message)

/**
 * 三域（App / 词库 / 模型）共享的无状态 HTTPS 下载与校验基础设施。
 *
 * - 强制 HTTPS 且拒绝降级重定向；
 * - 流式落盘边算 64 位 SHA-256（峰值内存 ~64 KB，消除大文件 OOM）；
 * - 下载前提供可用空间门控，避免写满设备存储；
 * - 与具体业务管理类（AppUpdateManager / DictUpdateManager / ModelUpdateManager）零耦合。
 */
object UpdateHttpClient {
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5
    private const val PROBE_MAX_BYTES = 1024 * 1024
    private const val DEFAULT_USER_AGENT = "WanwenIME-Updater/1.0"

    /** 校验目标目录是否有足够可用空间（防止大包下载/替换途中写满存储） */
    fun hasEnoughStorage(
        dir: File,
        requiredBytes: Long,
    ): Boolean =
        runCatching {
            dir.mkdirs()
            dir.usableSpace >= requiredBytes
        }.getOrDefault(false)

    /** 测速探测：轻量拉取目标 HTTPS 清单并返回耗时（毫秒） */
    fun probeLatencyMs(
        url: String,
        userAgent: String = DEFAULT_USER_AGENT,
    ): Result<Long> =
        runCatching {
            if (!url.lowercase().startsWith("https://")) error("仅支持 HTTPS 线路")
            val start = System.nanoTime()
            fetchTextHttps(url, PROBE_MAX_BYTES, userAgent)
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        }

    fun fetchTextHttps(
        startUrl: String,
        maxBytes: Int,
        userAgent: String = DEFAULT_USER_AGENT,
    ): String {
        val conn = openHttpsWithRedirects(startUrl, userAgent)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw HttpStatusException(code, "网络请求失败（HTTP $code）")
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            conn.inputStream.use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    if (out.size() + n > maxBytes) error("响应体积超出上限")
                    out.write(buf, 0, n)
                }
            }
            return out.toString(Charsets.UTF_8.name())
        } finally {
            conn.disconnect()
        }
    }

    fun streamDownloadWithSha256(
        startUrl: String,
        target: File,
        expectedSize: Long,
        maxBytes: Long,
        userAgent: String = DEFAULT_USER_AGENT,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): String {
        val conn = openHttpsWithRedirects(startUrl, userAgent)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw HttpStatusException(code, "下载失败（HTTP $code）")
            val total = if (conn.contentLengthLong > 0L) conn.contentLengthLong else expectedSize
            if (total > maxBytes) error("文件超过安全大小上限")
            val md = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastNotify = 0L
            val buf = ByteArray(64 * 1024)
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        downloaded += n
                        if (downloaded > maxBytes) error("文件超过安全大小上限")
                        md.update(buf, 0, n)
                        output.write(buf, 0, n)
                        if (downloaded - lastNotify >= 64 * 1024 || (total > 0L && downloaded == total)) {
                            lastNotify = downloaded
                            onProgress(downloaded, total)
                        }
                    }
                }
            }
            if (downloaded == 0L) error("下载文件为空")
            onProgress(downloaded, total)
            return md.digest().joinToString("") { "%02x".format(it) }
        } finally {
            conn.disconnect()
        }
    }

    private fun openHttpsWithRedirects(
        startUrl: String,
        userAgent: String,
    ): HttpURLConnection {
        var current = startUrl.trim()
        for (i in 0..MAX_REDIRECTS) {
            if (!current.lowercase().startsWith("https://")) {
                error("拒绝非 HTTPS 地址或降级重定向")
            }
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", userAgent)
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (loc.isEmpty()) error("重定向地址为空")
                val resolved = URL(URL(current), loc).toString()
                if (!resolved.lowercase().startsWith("https://")) {
                    error("已拦截不安全的 HTTP 降级重定向")
                }
                current = resolved
                continue
            }
            return conn
        }
        error("重定向次数过多")
    }
}
