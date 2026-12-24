/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64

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
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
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
            val bytes = stream?.use { it.readBytes() }
            return WebDavResponse(status, bytes)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * 轻量 WebDAV 客户端：PROPFIND / GET / PUT + Basic Auth，兼容坚果云 / Alist / NAS。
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
        "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray(StandardCharsets.UTF_8))

    private fun url(path: String): String = base + "/" + path.trimStart('/')

    private fun headers(extra: Map<String, String> = emptyMap()): Map<String, String> =
        mapOf("Authorization" to authHeader()) + extra

    /** 连通性探测：PROPFIND 根路径返回 2xx / 207 即视为可达 */
    fun ping(): Boolean {
        val res =
            transport.request(
                "PROPFIND",
                url(""),
                headers(mapOf("Depth" to "0", "Content-Type" to "application/xml")),
                """<?xml version="1.0"?><propfind xmlns="DAV:"><prop><getcontentlength/></prop></propfind>""".toByteArray(),
            )
        return res.status in 200..299 || res.status == 207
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

    fun get(path: String): ByteArray? {
        val res = transport.request("GET", url(path), headers())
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
