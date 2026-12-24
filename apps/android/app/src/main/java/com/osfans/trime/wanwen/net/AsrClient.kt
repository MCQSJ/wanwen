/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.net

import com.osfans.trime.wanwen.audio.AsrSseFallback
import com.osfans.trime.wanwen.audio.AsrStreamParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * 在线语音识别的三格配置：接口地址 / 密钥 / 模型名。
 *
 * 只做数据搬运，不碰网络——真正的请求在 [AsrClient.transcribe]。
 * 密钥允许为空：局域网里的自建 whisper 服务多半不校验。
 */
data class AsrConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
) {
    /** 地址与模型名必填；少一个就不该开始录音 */
    val ready: Boolean
        get() = AsrClient.endpoint(baseUrl).isNotEmpty() && model.isNotBlank()
}

/** 识别接口返回非 2xx；[body] 已截断，**不含密钥与音频** */
class AsrException(
    val httpStatus: Int,
    val body: String,
) : Exception(if (httpStatus <= 0) body else "HTTP $httpStatus · $body")

/**
 * V3：把识别异常映射成精准中文，严禁带出 API Key 或音频字节。
 *
 * 纯函数放在 [AsrErrorText]（JVM 单测直接断言）。
 */
object AsrErrorText {
    fun describe(error: Throwable): String {
        val root = unwrap(error)
        val asr = findAsrException(error)
        if (asr != null) {
            return when (val status = asr.httpStatus) {
                401, 403 -> "识别失败：API 密钥无效或无权限"
                404 -> "识别失败：接口地址或模型名不对（404）"
                429 -> "识别失败：请求过于频繁或额度不足（429）"
                in 500..599 -> "识别失败：语音服务端异常（HTTP 5xx）"
                else -> {
                    val detail = safeReason(asr.body.ifBlank { "HTTP $status" })
                    if (detail.isEmpty()) "识别失败：服务返回异常（HTTP $status）" else "识别失败：$detail"
                }
            }
        }
        return when (root) {
            is SocketTimeoutException -> "识别失败：请求超时，请检查网络或服务"
            is UnknownHostException, is ConnectException -> "识别失败：网络不通或服务地址无法连接"
            else -> {
                val detail = safeReason(root.message ?: root.javaClass.simpleName)
                if (detail.isEmpty()) "识别失败：${root.javaClass.simpleName}" else "识别失败：$detail"
            }
        }
    }

    private fun unwrap(error: Throwable): Throwable {
        var e: Throwable = error
        while ((e is java.util.concurrent.ExecutionException || e is java.lang.reflect.InvocationTargetException) && e.cause != null) {
            e = e.cause!!
        }
        return e
    }

    private fun findAsrException(error: Throwable): AsrException? {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < 6) {
            if (e is AsrException) return e
            e = e.cause
            depth++
        }
        return null
    }

    /** 精简原因并擦掉疑似密钥 / 令牌，绝不回显音频字节 */
    internal fun safeReason(raw: String): String {
        var text = raw.replace(Regex("""(?i)(bearer\s+)[A-Za-z0-9._~+/-]+=*"""), "\$1***")
        text = text.replace(Regex("""\bsk-[A-Za-z0-9._-]{6,}"""), "***")
        text = text.replace(Regex("""\b(api[_-]?key|token|authorization)\s*[:=]\s*[^\s,;]+""", RegexOption.IGNORE_CASE), "\$1=***")
        text = text.replace(Regex("""\s+"""), " ").trim()
        if (text.length > 80) text = text.take(80) + "…"
        return text
    }
}

/**
 * OpenAI 兼容的语音识别客户端（`POST {base}/v1/audio/transcriptions`）。
 *
 * 只用 `HttpURLConnection` + Android 自带的 `org.json`，不引第三方库（与 [WanwenApi] 同一套）。
 * **全部是阻塞调用**——调用方负责放到后台线程。
 *
 * 三件绝对不能进日志的东西：密钥、音频字节、响应正文（正文里可能回显提示词）。
 * 这里只记状态码与上传字节数。
 */
object AsrClient {
    private const val TRANSCRIPTIONS_PATH = "/audio/transcriptions"
    private const val CONNECT_TIMEOUT_MS = 15_000
    // 单段 20 秒；90 秒留给自建 CPU 服务排队，超时即失败，不无限等
    private const val READ_TIMEOUT_MS = 90_000

    /** SSE 正文留存上限：只用于「流里没出字」时的一次兜底解析，不无上限吃内存 */
    private const val MAX_SSE_BODY_CHARS = 64 * 1024

    private const val CRLF = "\r\n"

    /**
     * 已知不支持 `stream=true` 的端点缓存（`url|model`）：
     * 像 OpenVINO/Mediapipe 或部分 OneAPI 网关在 `stream=true` 下会返回错误 JSON 或 4xx/5xx，
     * 首次自动回退普通请求后记住该端点，后续语音直走 `stream=false`，零额外延迟与服务端报错。
     */
    private val nonStreamingEndpoints = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private fun streamKey(
        url: String,
        model: String,
    ): String = "$url|${model.trim()}"

    internal fun clearStreamingCache() {
        nonStreamingEndpoints.clear()
    }

    /**
     * 测试语音识别接口连通性：发送 0.4s 静音 WAV 走非流式识别，验证 TLS / 鉴权 / 模型名全链路。
     *
     * @return 成功返回往返耗时（毫秒）；失败返回带中文原因的失败 Result
     */
    fun testConnection(cfg: AsrConfig): Result<Long> =
        runCatching {
            val wav = com.osfans.trime.wanwen.audio.WavWriter.wav(ByteArray(16000 * 2 * 4 / 10))
            val t0 = System.nanoTime()
            transcribe(cfg, wav)
            ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
        }

    /**
     * 把用户填的地址归一成完整端点。
     *
     * 用户可能填 `http://host:8000`、`http://host:8000/v1`、或者直接把完整端点粘进来，
     * 三种都要能用：
     *
     * | 填的 | 归一后 |
     * |:---|:---|
     * | `http://h:8000/v1/audio/transcriptions` | 原样 |
     * | `http://h:8000/v1` | `http://h:8000/v1/audio/transcriptions` |
     * | `http://h:8000` | `http://h:8000/v1/audio/transcriptions` |
     *
     * 空白与尾部斜杠先去掉；空地址返回空串，由调用方判。
     */
    fun endpoint(baseUrl: String): String {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return ""
        return when {
            base.endsWith(TRANSCRIPTIONS_PATH) -> base
            base.endsWith("/v1") -> base + TRANSCRIPTIONS_PATH
            else -> "$base/v1$TRANSCRIPTIONS_PATH"
        }
    }

    /**
     * 上传一段 WAV，返回识别出的文字。
     *
     * @throws AsrException 非 2xx（`body` 截断到 200 字）
     * @throws java.io.IOException 连不上 / 读超时
     */
    fun transcribe(
        cfg: AsrConfig,
        wav: ByteArray,
    ): String {
        val url = endpoint(cfg.baseUrl)
        require(url.isNotEmpty()) { "没填识别地址" }
        val boundary = "wanwen-${UUID.randomUUID().toString().replace("-", "")}"
        val body = multipartBody(boundary, cfg, wav)
        val connection = openPostConnection(url, boundary, cfg.apiKey, "application/json, text/plain", body)
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = WanwenApi.readTextBounded(stream)
            Timber.d("asr http %d pcm=%d", status, wav.size)
            if (status !in 200..299) throw AsrException(status, text.trim().take(200))
            return parseText(text)
        } finally {
            connection.disconnect()
        }
    }

    fun transcribeStreaming(
        cfg: AsrConfig,
        wav: ByteArray,
        onDelta: (String) -> Unit,
    ): String {
        val url = endpoint(cfg.baseUrl)
        require(url.isNotEmpty()) { "没填识别地址" }
        val key = streamKey(url, cfg.model)
        if (nonStreamingEndpoints.contains(key)) {
            return transcribe(cfg, wav).also { if (it.isNotEmpty()) onDelta(it) }
        }
        val boundary = "wanwen-${UUID.randomUUID().toString().replace("-", "")}"
        val body = multipartBody(boundary, cfg, wav, stream = true)
        var fallbackToPlain = false
        val connection = openPostConnection(url, boundary, cfg.apiKey, "text/event-stream, application/json, text/plain", body)
        try {
            val status = connection.responseCode
            val contentType = connection.contentType.orEmpty()
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            if (status !in 200..299) {
                val text = WanwenApi.readTextBounded(stream)
                Timber.d("asr stream http %d pcm=%d", status, wav.size)
                if (status in listOf(400, 404, 415, 422, 500, 501, 502)) {
                    // 网关或推理引擎拒绝 stream=true：记住并回退普通整段识别
                    nonStreamingEndpoints.add(key)
                    fallbackToPlain = true
                } else {
                    throw AsrException(status, text.trim().take(200))
                }
            } else if (contentType.contains("text/event-stream", ignoreCase = true)) {
                val parser = AsrStreamParser()
                val raw = StringBuilder()
                stream?.bufferedReader(StandardCharsets.UTF_8)?.use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (raw.length < MAX_SSE_BODY_CHARS) raw.append(line).append('\n')
                        val delta = parser.feedSseLine(line)
                        if (delta.isNotEmpty()) onDelta(delta)
                    }
                }
                Timber.d("asr stream sse pcm=%d out=%d", wav.size, parser.text.length)
                val rawText = raw.toString()
                when (AsrSseFallback.plan(parser.text, rawText)) {
                    AsrSseFallback.Plan.RETURN_TEXT -> return parser.text
                    AsrSseFallback.Plan.PARSE_JSON -> {
                        // 常见：网关把错误 JSON 以 HTTP 200 text/event-stream 发回来（如 Mediapipe loopback 错误）
                        if (extractJsonError(rawText) != null) {
                            nonStreamingEndpoints.add(key)
                            fallbackToPlain = true
                        } else {
                            val parsed = parseText(rawText)
                            if (parsed.isNotEmpty()) {
                                onDelta(parsed)
                                return parsed
                            }
                            nonStreamingEndpoints.add(key)
                            fallbackToPlain = true
                        }
                    }
                    AsrSseFallback.Plan.PLAIN_TEXT -> {
                        val parsed = rawText.trim()
                        if (parsed.isNotEmpty()) onDelta(parsed)
                        Timber.d("asr stream plain pcm=%d out=%d", wav.size, parsed.length)
                        return parsed
                    }
                    AsrSseFallback.Plan.RETRY -> {
                        Timber.d("asr stream sse empty, retry plain pcm=%d", wav.size)
                        nonStreamingEndpoints.add(key)
                        fallbackToPlain = true
                    }
                }
            } else {
                val text = WanwenApi.readTextBounded(stream)
                if (extractJsonError(text) != null) {
                    nonStreamingEndpoints.add(key)
                    fallbackToPlain = true
                } else {
                    val parsed = parseText(text)
                    if (parsed.isNotEmpty()) onDelta(parsed)
                    Timber.d("asr stream json pcm=%d out=%d", wav.size, parsed.length)
                    return parsed
                }
            }
        } finally {
            connection.disconnect()
        }
        if (fallbackToPlain) {
            return transcribe(cfg, wav).also { if (it.isNotEmpty()) onDelta(it) }
        }
        return ""
    }

    private fun openPostConnection(
        rawUrl: String,
        boundary: String,
        apiKey: String,
        accept: String,
        body: ByteArray,
        redirectDepth: Int = 0,
    ): HttpURLConnection {
        val normalized = WanwenApi.normalizeBaseUrl(rawUrl)
        val url = WanwenApi.requireValidHttpUrl(normalized)
        val connection = url.openConnection() as? HttpURLConnection
            ?: throw AsrException(0, "只支持 HTTP / HTTPS 识别地址")
        connection.requestMethod = "POST"
        connection.instanceFollowRedirects = false
        connection.doOutput = true
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        connection.setRequestProperty("Accept", accept)
        if (apiKey.isNotBlank()) {
            connection.setRequestProperty("Authorization", "Bearer $apiKey")
        }
        connection.setFixedLengthStreamingMode(body.size)
        connection.outputStream.use { it.write(body) }
        // 仅允许同主机且不得从 HTTPS 降级为 HTTP（或更改 HTTPS 端口），防止 API Key 与语音明文泄露
        val code = connection.responseCode
        if (redirectDepth < 2 && code in listOf(301, 302, 307, 308)) {
            val location = connection.getHeaderField("Location")?.trim().orEmpty()
            val nextUrl = runCatching { java.net.URL(url, location) }.getOrNull()
            val sameHost = nextUrl != null && nextUrl.host.equals(url.host, ignoreCase = true)
            val fromHttps = url.protocol.equals("https", ignoreCase = true)
            val toHttps = nextUrl?.protocol.equals("https", ignoreCase = true)
            val safeProtocol = !fromHttps || toHttps
            val curPort = if (url.port >= 0) url.port else url.defaultPort
            val nextPort = if (nextUrl != null && nextUrl.port >= 0) nextUrl.port else nextUrl?.defaultPort ?: -1
            val safePort = !fromHttps || curPort == nextPort
            if (sameHost && safeProtocol && safePort && nextUrl != null) {
                connection.disconnect()
                return openPostConnection(nextUrl.toString(), boundary, apiKey, accept, body, redirectDepth + 1)
            }
        }
        return connection
    }

    /**
     * 解析 2xx 的响应。
     *
     * 标准的 OpenAI 兼容服务回 `{"text": "..."}`；若网关以 HTTP 200 返回 `{"error": ...}`
     * 则抛出明确异常而不是静默返回空串误报「没听清」。
     */
    internal fun parseText(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return ""
        val obj = runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return trimmed
        val textElem = obj["text"] as? JsonPrimitive
        if (textElem != null && textElem !is JsonNull) return textElem.content
        extractJsonError(trimmed)?.let { err -> throw AsrException(200, err.take(200)) }
        return ""
    }

    /** 提取 JSON 错误体中的可读信息（支持 `{"error": "..."}` 与 `{"error": {"message": "..."}}`） */
    internal fun extractJsonError(body: String): String? {
        val trimmed = body.trim()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return null
        val errElem = obj["error"] ?: return null
        if (errElem is JsonNull) return null
        if (errElem is JsonObject) {
            val msg = (errElem["message"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            return msg ?: errElem.toString()
        }
        return (errElem as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    }

    /** multipart：`model` / `language=zh` / `file` 三部分，文件字段固定叫 `audio.wav` */
    private fun multipartBody(
        boundary: String,
        cfg: AsrConfig,
        wav: ByteArray,
        stream: Boolean = false,
    ): ByteArray {
        val out = ByteArrayOutputStream(wav.size + 512)

        fun textPart(
            name: String,
            value: String,
        ) {
            out.write("--$boundary$CRLF".toByteArray(StandardCharsets.UTF_8))
            out.write(
                "Content-Disposition: form-data; name=\"$name\"$CRLF$CRLF".toByteArray(StandardCharsets.UTF_8),
            )
            out.write(value.toByteArray(StandardCharsets.UTF_8))
            out.write(CRLF.toByteArray(StandardCharsets.UTF_8))
        }

        textPart("model", cfg.model.replace("\r", "").replace("\n", "").trim())
        textPart("language", "zh")
        // 不支持 stream 的服务通常会忽略这个字段；明确 400/415 时调用方会回退重传
        if (stream) textPart("stream", "true")
        out.write("--$boundary$CRLF".toByteArray(StandardCharsets.UTF_8))
        out.write(
            "Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"$CRLF"
                .toByteArray(StandardCharsets.UTF_8),
        )
        out.write("Content-Type: audio/wav$CRLF$CRLF".toByteArray(StandardCharsets.UTF_8))
        out.write(wav)
        out.write(CRLF.toByteArray(StandardCharsets.UTF_8))
        out.write("--$boundary--$CRLF".toByteArray(StandardCharsets.UTF_8))
        return out.toByteArray()
    }
}
