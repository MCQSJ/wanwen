/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.net

import com.osfans.trime.wanwen.WanwenSpec
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 极简 HTTP 客户端。
 *
 * 不引第三方库（Retrofit / OkHttp 都不加）：只用 `HttpURLConnection` + Android 自带的
 * `org.json`。每条请求连接与读取各 5 s 超时（[WanwenSpec.NET_TIMEOUT_MS]）。
 *
 * **本类全部是阻塞调用**——调用方负责放到后台线程（`Thread` / `Executor`），
 * 本类不碰 UI。
 *
 * 地址与路径：`baseUrl` 由用户填（如 `https://example.com`），路径统一挂在
 * `/api/v1/` 下；路径常量只在本文件里出现。
 */
class WanwenApi(
    baseUrl: String,
    private val token: String? = null,
) {
    private val base = baseUrl.trim().trimEnd('/')

    /** 后端返回的结构化错误；`code` 用来给中文提示，不做字符串匹配 */
    class ApiException(
        val httpStatus: Int,
        val code: String,
        val detail: String,
    ) : Exception("$code/$httpStatus $detail")

    /** 登录 / 注册成功后拿到的会话 */
    data class Session(
        val token: String,
        val userId: String,
        val username: String,
        val role: String,
        /** 组名：契约里是 `user.group.name`，界面上叫「组名」 */
        val groupName: String,
        val permissions: Set<String>,
    )

    /** 公开配置：注册开关等服务端下发的开关 */
    data class PublicConfig(
        val registrationOpen: Boolean,
        val serverName: String,
    )

    /** 一份同步文档：版本号（`null` = 服务端还没有这一项）+ 内容 */
    data class SyncDoc(
        val version: String?,
        val payload: JSONObject,
    )

    /** 一条同步结果：成功带新版本，失败带原因 */
    data class SyncResult(
        val ok: Boolean,
        val version: String?,
        val reason: String,
    )

    private class Response(
        val status: Int,
        val body: String,
    )

    // ---- 公开配置 / 账号 ----

    /** `GET /api/v1/public/config`：注册开关决定登录页要不要显示「注册」页签 */
    fun publicConfig(): PublicConfig {
        val response = send("GET", PATH_PUBLIC_CONFIG, null)
        if (response.status !in 200..299) throw errorOf(response)
        val json = parseJsonOrThrow(response)
        val root = json.optJSONObject("data") ?: json
        return PublicConfig(
            registrationOpen = root.optBoolean("registration_open", false),
            serverName = root.optString("name", root.optString("server_name", "")),
        )
    }

    /** `POST /api/v1/auth/login` */
    fun login(
        username: String,
        password: String,
        deviceUid: String,
        deviceName: String,
    ): Session = auth(PATH_LOGIN, username, password, deviceUid, deviceName)

    /** `POST /api/v1/auth/register` */
    fun register(
        username: String,
        password: String,
        deviceUid: String,
        deviceName: String,
    ): Session = auth(PATH_REGISTER, username, password, deviceUid, deviceName)

    private fun auth(
        path: String,
        username: String,
        password: String,
        deviceUid: String,
        deviceName: String,
    ): Session {
        val body =
            JSONObject()
                .put("username", username)
                .put("password", password)
                .put("device_uid", deviceUid)
                .put("device_name", deviceName)
                .put("platform", "android")
        val response = send("POST", path, body.toString())
        if (response.status !in 200..299) throw errorOf(response)
        val json = parseJsonOrThrow(response)
        // 服务端可能把会话放在顶层，也可能包一层 data；两种都认
        val root = json.optJSONObject("data") ?: json
        val tokenValue = root.optString("token", root.optString("access_token", ""))
        val user = root.optJSONObject("user") ?: JSONObject()
        if (tokenValue.isEmpty()) {
            throw ApiException(response.status, "bad_response", "服务端没有返回登录令牌")
        }
        // 契约把 permissions 放在顶层；有的实现会塞进 user 里，两种都认
        val permissions = parsePermissions(root.opt("permissions")).ifEmpty {
            parsePermissions(user.opt("permissions"))
        }
        return Session(
            token = tokenValue,
            userId = user.optString("id", user.optString("user_id", "")),
            username = user.optString("username", username),
            role = user.optString("role", ""),
            groupName = user.optJSONObject("group")?.optString("name", "").orEmpty(),
            permissions = permissions,
        )
    }

    // ---- 同步 ----

    /**
     * `GET /api/v1/sync/{kind}`。
     *
     * 服务端还没有这一项时回 404——这里不当作错误，返回空文档（版本 `null`），
     * 让调用方直接 PUT 新建。
     */
    fun syncGet(kind: String): SyncDoc {
        val encodedKind = URLEncoder.encode(kind, "UTF-8")
        val response = send("GET", "$PATH_SYNC/$encodedKind", null)
        if (response.status == 404) return SyncDoc(null, JSONObject())
        if (response.status !in 200..299) throw errorOf(response)
        val json = parseJsonOrThrow(response)
        val root = json.optJSONObject("data") ?: json
        val version =
            root.optString("version", "").ifEmpty {
                root.optLong("version", -1L).takeIf { it >= 0 }?.toString().orEmpty()
            }
        return SyncDoc(
            version = version.ifEmpty { null },
            payload = root.optJSONObject("payload") ?: JSONObject(),
        )
    }

    /**
     * `PUT /api/v1/sync/{kind}`，带 `If-Match: <version>`。
     *
     * 版本对不上时服务端回 409，这里翻译成 `code = version_conflict`，由
     * [com.osfans.trime.wanwen.sync.SyncEngine] 决定合并后重试。
     */
    fun syncPut(
        kind: String,
        payload: JSONObject,
        ifMatch: String?,
    ): SyncResult {
        val encodedKind = URLEncoder.encode(kind, "UTF-8")
        val body =
            JSONObject()
                .put("version", ifMatch?.toIntOrNull() ?: 0)
                .put("payload", payload)
                .toString()
        val response = send("PUT", "$PATH_SYNC/$encodedKind", body, ifMatch)
        if (response.status == 409) {
            return SyncResult(false, null, SyncEngineReason.CONFLICT)
        }
        if (response.status !in 200..299) throw errorOf(response)
        val json = runCatching { JSONObject(response.body) }.getOrDefault(JSONObject())
        val root = json.optJSONObject("data") ?: json
        val version =
            root.optString("version", "").ifEmpty {
                root.optLong("version", -1L).takeIf { it >= 0 }?.toString().orEmpty()
            }
        return SyncResult(true, version.ifEmpty { null }, "")
    }

    // ---- 统计 ----

    /** `POST /api/v1/stats/ingest`：一天的汇总，按日期去重由调用方保证 */
    fun statsIngest(body: JSONObject) {
        val response = send("POST", PATH_STATS_INGEST, body.toString())
        if (response.status !in 200..299) throw errorOf(response)
    }

    /** `GET /api/v1/stats/summary?range=7d|30d`：首页服务端统计；失败由调用方降级，不阻塞界面 */
    fun statsSummary(range: String): JSONObject {
        val encodedRange = URLEncoder.encode(range, "UTF-8")
        val response = send("GET", "$PATH_STATS_SUMMARY?range=$encodedRange", null)
        if (response.status !in 200..299) throw errorOf(response)
        val json = parseJsonOrThrow(response)
        return json.optJSONObject("data") ?: json
    }

    // ---- AI ----

    /**
     * `POST /api/v1/llm/rerank`：服务端统一模式的候选重排。
     *
     * 返回排好序的候选；服务端只回文本时按行切。失败抛 [ApiException]。
     */
    fun rerank(
        input: String,
        candidates: List<String>,
    ): List<String> {
        val body =
            JSONObject()
                .put("input", input)
                .put("candidates", JSONArray(candidates))
        val response = send("POST", PATH_LLM_RERANK, body.toString())
        if (response.status !in 200..299) throw errorOf(response)
        val json = parseJsonOrThrow(response)
        val root = json.optJSONObject("data") ?: json
        val ordered = root.optJSONArray("ranked") ?: root.optJSONArray("candidates") ?: root.optJSONArray("result")
        if (ordered != null) {
            return (0 until ordered.length()).mapNotNull { index ->
                ordered.optString(index, "").ifBlank { null }
            }
        }
        val text = root.optString("text", "")
        return text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    // ---- 底层 ----

    private fun parseJsonOrThrow(response: Response): JSONObject =
        try {
            JSONObject(response.body)
        } catch (e: JSONException) {
            throw ApiException(response.status, "bad_response", "服务端返回格式异常")
        }

    private fun send(
        method: String,
        path: String,
        body: String?,
        ifMatch: String? = null,
    ): Response {
        val url = requireValidHttpUrl(base + path)
        val connection = url.openConnection() as? HttpURLConnection
            ?: throw ApiException(0, "bad_url", "只支持 HTTP / HTTPS 地址")
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.connectTimeout = WanwenSpec.NET_TIMEOUT_MS
            connection.readTimeout = WanwenSpec.NET_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            token?.takeIf { it.isNotEmpty() }?.let {
                connection.setRequestProperty("Authorization", "Bearer $it")
            }
            ifMatch?.takeIf { it.isNotEmpty() }?.let {
                connection.setRequestProperty("If-Match", it)
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = readTextBounded(stream, MAX_RESPONSE_BYTES)
            return Response(status, text)
        } finally {
            connection.disconnect()
        }
    }

    /** 把错误响应翻译成 [ApiException]；`{"error":{"code":…,"message":…}}` 或平铺都认 */
    private fun errorOf(response: Response): ApiException {
        val json = runCatching { JSONObject(response.body) }.getOrNull()
        val error = json?.optJSONObject("error")
        val code =
            error?.optString("code", "").orEmpty().ifEmpty {
                json?.optString("code", "").orEmpty()
            }
        val detail =
            error?.optString("message", "").orEmpty().ifEmpty {
                json?.optString("message", "").orEmpty()
            }
        return ApiException(response.status, code.ifEmpty { "http_${response.status}" }, detail)
    }

    private fun parsePermissions(raw: Any?): Set<String> {
        val array =
            when (raw) {
                is JSONArray -> raw
                is String -> runCatching { JSONArray(raw) }.getOrNull()
                else -> null
            } ?: return emptySet()
        return (0 until array.length()).mapNotNull { index ->
            array.optString(index, "").ifBlank { null }
        }.toSet()
    }

    companion object {
        const val PATH_PUBLIC_CONFIG = "/api/v1/public/config"
        const val PATH_LOGIN = "/api/v1/auth/login"
        const val PATH_REGISTER = "/api/v1/auth/register"
        const val PATH_SYNC = "/api/v1/sync"
        const val PATH_STATS_INGEST = "/api/v1/stats/ingest"
        const val PATH_STATS_SUMMARY = "/api/v1/stats/summary"
        const val PATH_LLM_RERANK = "/api/v1/llm/rerank"

        private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024

        /** 有界读取 HTTP 响应，防止异常/恶意服务端无限响应导致 OOM */
        internal fun readTextBounded(
            stream: InputStream?,
            maxBytes: Int = MAX_RESPONSE_BYTES,
        ): String {
            if (stream == null) return ""
            val out = java.io.ByteArrayOutputStream()
            stream.use { input ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    val take = minOf(n, maxBytes - total)
                    if (take > 0) {
                        out.write(buf, 0, take)
                        total += take
                    }
                    if (total >= maxBytes) break
                }
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }

        /** 严格校验 HTTP / HTTPS URL：必须有合法 host，拒绝 file:// 等非 HTTP 协议与空白字符 */
        fun isValidHttpUrl(raw: String): Boolean = runCatching { requireValidHttpUrl(raw) }.isSuccess

        internal fun requireValidHttpUrl(raw: String): URL {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) {
                throw ApiException(0, "bad_url", "服务器地址格式不对")
            }
            val uri =
                try {
                    URI(trimmed)
                } catch (e: Exception) {
                    throw ApiException(0, "bad_url", "服务器地址格式不对")
                }
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                throw ApiException(0, "bad_url", "只支持 http 或 https 地址")
            }
            if (uri.host.isNullOrBlank()) {
                throw ApiException(0, "bad_url", "服务器地址缺少主机名")
            }
            if (uri.port < -1 || uri.port > 65535) {
                throw ApiException(0, "bad_url", "端口号超出范围")
            }
            return uri.toURL()
        }

        /**
         * 「本机直连」模式的连通性测试与重排：直接打用户填的那台模型服务，
         * 走 OpenAI 兼容的 `POST {base}/chat/completions`。
         *
         * @return 模型回复的正文（截断后给界面显示一行）
         */
        fun chatCompletion(
            baseUrl: String,
            apiKey: String,
            model: String,
            prompt: String,
            maxTokens: Int = 64,
        ): String {
            val base = normalizeBaseUrl(baseUrl)
            val url = requireValidHttpUrl("$base/chat/completions")
            val connection = url.openConnection() as? HttpURLConnection
                ?: throw ApiException(0, "bad_url", "只支持 HTTP / HTTPS 地址")
            try {
                connection.requestMethod = "POST"
                connection.instanceFollowRedirects = false
                connection.connectTimeout = WanwenSpec.NET_TIMEOUT_MS
                connection.readTimeout = WanwenSpec.NET_TIMEOUT_MS
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (apiKey.isNotBlank()) {
                    connection.setRequestProperty("Authorization", "Bearer $apiKey")
                }
                val body =
                    JSONObject()
                        .put("model", model)
                        .put(
                            "messages",
                            JSONArray().put(
                                JSONObject()
                                    .put("role", "user")
                                    .put("content", prompt),
                            ),
                        )
                        .put("max_tokens", maxTokens)
                        .toString()
                connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val text = readTextBounded(stream, MAX_RESPONSE_BYTES)
                if (status !in 200..299) {
                    throw ApiException(status, "http_$status", text.take(120))
                }
                val json =
                    try {
                        JSONObject(text)
                    } catch (e: JSONException) {
                        throw ApiException(status, "bad_response", "模型返回格式异常")
                    }
                val choices = json.optJSONArray("choices")
                val message = choices?.optJSONObject(0)?.optJSONObject("message")
                return message?.optString("content", "").orEmpty()
            } finally {
                connection.disconnect()
            }
        }

        /** 把任意字符串地址规整成「可拼路径」的样子：不区分大小写识别协议、去尾斜杠 */
        fun normalizeBaseUrl(raw: String): String {
            var value = raw.trim().trimEnd('/')
            if (value.isEmpty()) return ""
            val hasScheme =
                value.startsWith("http://", ignoreCase = true) ||
                    value.startsWith("https://", ignoreCase = true)
            if (!hasScheme) {
                val hostPart = value.substringBefore('/').substringBefore(':').lowercase()
                val isLocal =
                    hostPart == "localhost" ||
                        hostPart.startsWith("127.") ||
                        hostPart.startsWith("10.") ||
                        hostPart.startsWith("192.168.") ||
                        Regex("^172\\.(1[6-9]|2\\d|3[0-1])\\.").containsMatchIn(hostPart)
                value = if (isLocal) "http://$value" else "https://$value"
            }
            return value
        }
    }
}

/** 同步失败原因里的固定码；界面按它翻中文，不拿异常字符串做判断 */
object SyncEngineReason {
    const val CONFLICT = "version_conflict"
    const val NETWORK = "network"
    const val UNAUTHORIZED = "unauthorized"
}
