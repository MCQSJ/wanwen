/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import com.osfans.trime.wanwen.net.WanwenApi
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.nio.charset.StandardCharsets

/** WebDAV 响应（供单测注入假传输层） */
data class WebDavResponse(
    val status: Int,
    val body: ByteArray? = null,
)

/** 可替换传输层：生产用 [HttpWebDavTransport]，单测用内存 fake */
interface WebDavTransport {
    fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray? = null,
    ): WebDavResponse
}

class HttpWebDavTransport(
    private val timeoutMs: Int = 8000,
) : WebDavTransport {
    override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): WebDavResponse {
        val parsed = WanwenApi.requireValidHttpUrl(url)
        val conn = parsed.openConnection() as HttpURLConnection
        try {
            setRequestMethodCompat(conn, method)
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = false
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Length", body.size.toString())
                conn.outputStream.use { it.write(body) }
            }
            val status = conn.responseCode
            val stream: InputStream? = if (status in 200..399) conn.inputStream else conn.errorStream
            val bytes = stream?.use { readBounded(it, MAX_RESPONSE_BYTES) }
            return WebDavResponse(status, bytes)
        } finally {
            conn.disconnect()
        }
    }

    /** Android HttpURLConnection 拒绝 PROPFIND/MKCOL 等扩展方法时，回退反射写 method 字段 */
    private fun setRequestMethodCompat(
        conn: HttpURLConnection,
        method: String,
    ) {
        try {
            conn.requestMethod = method
        } catch (e: ProtocolException) {
            var cls: Class<*>? = conn.javaClass
            while (cls != null) {
                try {
                    val field = cls.getDeclaredField("method")
                    field.isAccessible = true
                    field.set(conn, method)
                    return
                } catch (_: NoSuchFieldException) {
                    cls = cls.superclass
                }
            }
            throw e
        }
    }

    private fun readBounded(
        input: InputStream,
        maxBytes: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) throw IllegalStateException("WebDAV 响应超过大小限制")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
    }
}

/**
 * 轻量 WebDAV 客户端：PROPFIND / MKCOL / GET / PUT + Basic Auth，兼容坚果云 / Alist / NAS。
 * 与 WanwenApi 共用同一套同步载荷与合并策略（由调用方决定内容）。
 */
class WebDavClient(
    baseUrl: String,
    private val user: String,
    private val password: String,
    private val transport: WebDavTransport = HttpWebDavTransport(),
) {
    private val base = baseUrl.trim().trimEnd('/')

    private fun authHeader(): String =
        "Basic " + Base64Compat.encode("$user:$password".toByteArray(StandardCharsets.UTF_8))

    private fun url(path: String): String = base + "/" + path.trimStart('/')

    private fun headers(extra: Map<String, String> = emptyMap()): Map<String, String> =
        mapOf("Authorization" to authHeader()) + extra

    /** 连通性探测：PROPFIND 根路径返回 2xx / 207 即视为可达；若服务端拒绝扩展方法则回退 OPTIONS */
    fun ping(): Boolean {
        val res =
            runCatching {
                transport.request(
                    "PROPFIND",
                    url(""),
                    headers(mapOf("Depth" to "0", "Content-Type" to "application/xml")),
                    """<?xml version="1.0"?><propfind xmlns="DAV:"><prop><getcontentlength/></prop></propfind>""".toByteArray(),
                )
            }.getOrNull()
        if (res != null && (res.status in 200..299 || res.status == 207)) return true
        val opt = runCatching { transport.request("OPTIONS", url(""), headers()) }.getOrNull()
        return opt != null && opt.status in 200..299
    }

    /** 创建远端集合目录：2xx / 405（已存在）视为成功 */
    fun mkcol(path: String): Boolean {
        val res = runCatching { transport.request("MKCOL", url(path), headers()) }.getOrNull() ?: return false
        return res.status in 200..299 || res.status == 405
    }

    fun propfind(path: String = ""): List<String> {
        val res =
            transport.request(
                "PROPFIND",
                url(path),
                headers(mapOf("Depth" to "1", "Content-Type" to "application/xml")),
                """<?xml version="1.0"?><propfind xmlns="DAV:"><prop><getcontentlength/></prop></propfind>""".toByteArray(),
            )
        if (res.status !in 200..299 && res.status != 207) return emptyList()
        val xml = res.body?.toString(StandardCharsets.UTF_8).orEmpty()
        return Regex("<D:href>([^<]+)</D:href>|<href>([^<]+)</href>")
            .findAll(xml)
            .mapNotNull { it.groupValues[1].ifBlank { it.groupValues[2] } }
            .toList()
    }

    fun getWithStatus(path: String): WebDavResponse =
        transport.request("GET", url(path), headers())

    fun get(path: String): ByteArray? {
        val res = getWithStatus(path)
        return if (res.status in 200..299) res.body else null
    }

    fun put(
        path: String,
        bytes: ByteArray,
    ): Boolean {
        val res = transport.request("PUT", url(path), headers(mapOf("Content-Type" to "application/octet-stream")), bytes)
        return res.status in 200..299
    }
}
