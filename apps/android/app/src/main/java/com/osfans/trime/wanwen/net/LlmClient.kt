/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import timber.log.Timber
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** 翻译目标语言（设置默认值与 AI 浮层快捷切换共用） */
enum class TranslateLanguage(
    val id: String,
    val label: String,
    val promptName: String,
) {
    ENGLISH("en", "英文", "English"),
    JAPANESE("ja", "日文", "Japanese"),
    SIMPLIFIED_CHINESE("zh-Hans", "简体中文", "Simplified Chinese"),
    TRADITIONAL_CHINESE("zh-Hant", "繁体中文", "Traditional Chinese"),
    KOREAN("ko", "韩文", "Korean"),
    ;

    /** AI 浮层快捷胶囊用的短标签 */
    val shortLabel: String
        get() =
            when (this) {
                SIMPLIFIED_CHINESE, TRADITIONAL_CHINESE -> "中文"
                else -> label
            }

    companion object {
        fun byId(raw: String?): TranslateLanguage =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: ENGLISH
    }
}

/** 重写风格（4 个快捷风格胶囊） */
enum class RewriteStyle(
    val label: String,
    val instruction: String,
) {
    POLISH("润色", "润色得更通顺自然，保持原意与语言"),
    FORMAL("更正式", "改写得更正式、专业、适合商务与书面场合"),
    CONCISE("更精简", "压缩冗余，表达更简短有力，保留关键信息"),
    COLLOQUIAL("改口语", "改写得自然口语化、像日常聊天"),
    ;

    companion object {
        fun byLabel(label: String?): RewriteStyle = entries.firstOrNull { it.label == label } ?: POLISH
    }
}

/** OpenAI 兼容对话接口三格配置（地址 / 密钥 / 对话模型） */
data class LlmConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
) {
    val ready: Boolean
        get() = LlmClient.endpoint(baseUrl).isNotEmpty() && model.isNotBlank()
}

class LlmException(
    val httpStatus: Int,
    val body: String,
) : Exception(if (httpStatus <= 0) body else "HTTP $httpStatus · $body")

/** 用户主动取消（停止 / 收键盘 / 切输入框），不是错误 */
class LlmCancelledException : Exception("cancelled")

/**
 * 一次对话请求的取消句柄：cancel 后立刻断开底层 HTTP 连接，读循环尽快退出。
 * 句柄由调用方持有，可跨线程 cancel（幂等）。
 */
class LlmCall {
    private val cancelledFlag = AtomicBoolean(false)

    @Volatile
    private var connection: HttpURLConnection? = null

    val cancelled: Boolean get() = cancelledFlag.get()

    fun cancel() {
        cancelledFlag.set(true)
        runCatching { connection?.disconnect() }
    }

    internal fun attach(c: HttpURLConnection) {
        connection = c
        if (cancelled) runCatching { c.disconnect() }
    }

    internal fun detach(c: HttpURLConnection) {
        if (connection === c) connection = null
    }

    internal fun checkCancelled() {
        if (cancelledFlag.get()) throw LlmCancelledException()
    }
}

/** 异常文案映射：复用 AsrErrorText.safeReason，绝不回显 API Key / 正文 */
object LlmErrorText {
    fun describe(error: Throwable): String {
        val root = unwrap(error)
        val llm = findLlmException(error)
        if (llm != null) {
            return when (val status = llm.httpStatus) {
                401, 403 -> "AI 服务失败：API 密钥无效或无权限"
                404 -> "AI 服务失败：接口地址或模型名不对（404）"
                429 -> "AI 服务失败：请求过于频繁或额度不足（429）"
                in 500..599 -> "AI 服务失败：服务端异常（HTTP 5xx）"
                else -> {
                    val detail = AsrErrorText.safeReason(llm.body.ifBlank { "HTTP $status" })
                    if (detail.isEmpty()) "AI 服务失败：服务返回异常（HTTP $status）" else "AI 服务失败：$detail"
                }
            }
        }
        return when (root) {
            is SocketTimeoutException -> "AI 服务失败：请求超时，请检查网络或服务"
            is UnknownHostException, is ConnectException -> "AI 服务失败：网络不通或服务地址无法连接"
            is LlmCancelledException -> "已停止"
            else -> {
                val detail = AsrErrorText.safeReason(root.message ?: root.javaClass.simpleName)
                if (detail.isEmpty()) "AI 服务失败：${root.javaClass.simpleName}" else "AI 服务失败：$detail"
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

    private fun findLlmException(error: Throwable): LlmException? {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < 6) {
            if (e is LlmException) return e
            e = e.cause
            depth++
        }
        return null
    }
}

/** 严格纯文本 Prompt 构造：输出里不许有解释、前缀、引号、Markdown 或寒暄 */
object LlmPrompt {
    const val SYSTEM_PROMPT =
        "你是万文输入法的文本改写与翻译引擎。严格遵守：只输出最终改写或翻译后的纯文本；" +
            "严禁任何解释、前缀、后缀、引号、Markdown 代码块或寒暄。"

    fun rewritePrompt(
        style: RewriteStyle,
        text: String,
    ): String =
        "请将下面文字「${style.label}」：${style.instruction}。只输出改写后的正文。\n\n$text"

    fun translatePrompt(
        language: TranslateLanguage,
        text: String,
    ): String =
        "请将下面文字翻译成${language.promptName}（${language.label}），保持原意与格式。只输出译文。\n\n$text"
}

/** SSE 增量解析（纯 Kotlin，JVM 单测直接喂行） */
object LlmSseParser {
    data class Event(
        val delta: String = "",
        val done: Boolean = false,
        val error: String? = null,
    )

    fun parseLine(line: String): Event {
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) return Event()
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty()) return Event()
        if (payload == "[DONE]") return Event(done = true)
        val obj =
            runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
                ?: return Event()
        extractError(obj)?.let { return Event(error = it) }
        val delta = extractContent(obj, preferDelta = true)
        return Event(delta = delta)
    }

    /** SSE 解析（供 LlmClient 与单测共用）；遇到错误 payload 抛 LlmException */
    fun feedLine(
        line: String,
        onDelta: (String) -> Unit,
    ): Boolean {
        val ev = parseLine(line)
        ev.error?.let { throw LlmException(200, it.take(200)) }
        if (ev.delta.isNotEmpty()) onDelta(ev.delta)
        return ev.done
    }

    fun extractContent(
        obj: JsonObject,
        preferDelta: Boolean = true,
    ): String {
        val choices = obj["choices"] as? JsonArray ?: return ""
        val first = choices.firstOrNull() as? JsonObject ?: return ""
        if (preferDelta) {
            val deltaObj = first["delta"] as? JsonObject
            val delta = (deltaObj?.get("content") as? JsonPrimitive)?.content
            if (!delta.isNullOrEmpty()) return delta
        }
        val message = first["message"] as? JsonObject
        val messageContent = (message?.get("content") as? JsonPrimitive)?.content
        if (!messageContent.isNullOrEmpty()) return messageContent
        val text = (first["text"] as? JsonPrimitive)?.content
        return text.orEmpty()
    }

    fun extractError(obj: JsonObject): String? {
        val err = obj["error"] ?: return null
        if (err is JsonPrimitive && err.content.isBlank()) return null
        if (err is JsonObject) {
            val msg = (err["message"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            return msg ?: err.toString()
        }
        return (err as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    }
}

/**
 * OpenAI 兼容 Chat Completions 客户端（`POST {base}/v1/chat/completions`）。
 *
 * - 纯 `HttpURLConnection` + `kotlinx.serialization`，不引第三方网络库；
 * - 优先 SSE `stream=true`，网关不支持流式时自动回退非流式 JSON；
 * - 支持 [LlmCall] 即时取消（断连）；
 * - 日志只打状态码与字节数，**绝不打印密钥或用户正文**。
 */
object LlmClient {
    private const val CHAT_PATH = "/chat/completions"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val MAX_RESPONSE_CHARS = 64 * 1024
    private const val MAX_ERROR_BODY = 200

    private val nonStreamingEndpoints =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    internal fun clearStreamingCache() {
        nonStreamingEndpoints.clear()
    }

    /**
     * 把用户填的地址归一成 chat completions 端点：
     * `http://h:8000` → `http://h:8000/v1/chat/completions`；
     * `http://h:8000/v1` → `.../v1/chat/completions`；完整端点原样。
     */
    fun endpoint(baseUrl: String): String {
        val base = WanwenApi.normalizeBaseUrl(baseUrl).trimEnd('/')
        if (base.isEmpty()) return ""
        return when {
            base.endsWith("/v1$CHAT_PATH", ignoreCase = true) -> base
            base.endsWith(CHAT_PATH, ignoreCase = true) -> base
            base.endsWith("/v1", ignoreCase = true) -> "$base$CHAT_PATH"
            else -> "$base/v1$CHAT_PATH"
        }
    }

    fun buildRequestBody(
        cfg: LlmConfig,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
        maxTokens: Int,
        stream: Boolean,
    ): String =
        buildJsonObject {
            put("model", cfg.model.trim())
            put("stream", stream)
            put("temperature", temperature)
            put("max_tokens", maxTokens)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                }
                addJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                }
            }
        }.toString()

    /** 非流式响应纯文本提取（单测可测）；错误体抛 [LlmException] */
    fun parseCompletion(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return ""
        val obj =
            runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                ?: throw LlmException(200, AsrErrorText.safeReason(trimmed))
        LlmSseParser.extractError(obj)?.let { throw LlmException(200, AsrErrorText.safeReason(it)) }
        return LlmSseParser.extractContent(obj, preferDelta = false)
    }

    /**
     * 流式对话：增量回调 [onDelta]；返回累计最终文本。
     * 网关拒绝 stream（400/404/415/422/500/501/502）或返回非 SSE 内容时自动回退非流式。
     */
    fun streamChat(
        cfg: LlmConfig,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
        maxTokens: Int = 512,
        call: LlmCall = LlmCall(),
        onDelta: (String) -> Unit = {},
    ): String {
        val url = endpoint(cfg.baseUrl)
        require(url.isNotEmpty()) { "没填服务地址" }
        require(cfg.model.isNotBlank()) { "没填对话模型名" }
        val streamKey = "$url|${cfg.model.trim()}"
        if (!nonStreamingEndpoints.contains(streamKey)) {
            val streamResult =
                runCatching {
                    requestOnce(
                        cfg = cfg,
                        url = url,
                        body = buildRequestBody(cfg, systemPrompt, userPrompt, temperature, maxTokens, stream = true),
                        accept = "text/event-stream, application/json",
                        call = call,
                    ) { connection, status, contentType ->
                        if (contentType.contains("text/event-stream", ignoreCase = true)) {
                            readSse(connection, call, onDelta)
                        } else {
                            val text = WanwenApi.readTextBounded(connection.inputStream)
                            val trimmed = text.trim()
                            if (trimmed.startsWith("data:")) {
                                parseSseText(trimmed, call, onDelta)
                            } else {
                                val parsed = parseCompletion(trimmed)
                                if (parsed.isNotEmpty()) onDelta(parsed)
                                parsed
                            }
                        }
                    }
                }
            streamResult.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
            val failure = streamResult.exceptionOrNull()
            if (failure is LlmCancelledException) throw failure
            if (failure is java.io.IOException) {
                // 网络超时 / 断网 / 域名解析失败属于瞬时网络故障，直接报错，不永久禁用流式也不双倍等待
                throw failure
            }
            if (failure is LlmException && failure.httpStatus in STREAM_FALLBACK_STATUS) {
                nonStreamingEndpoints.add(streamKey)
                Timber.d("llm stream rejected http=%d, fallback non-stream", failure.httpStatus)
            } else if (failure != null && failure !is LlmException) {
                // 流式解析失败（网关伪 SSE / 半截 JSON）也回退普通请求一次
                nonStreamingEndpoints.add(streamKey)
            } else if (failure != null) {
                throw failure
            }
        }
        val text = nonStreaming(cfg, systemPrompt, userPrompt, temperature, maxTokens, call)
        if (text.isNotEmpty()) onDelta(text)
        return text
    }

    /** 非流式对话（测试连接 / 回退路径共用） */
    fun nonStreaming(
        cfg: LlmConfig,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double,
        maxTokens: Int = 512,
        call: LlmCall = LlmCall(),
    ): String {
        val url = endpoint(cfg.baseUrl)
        require(url.isNotEmpty()) { "没填服务地址" }
        require(cfg.model.isNotBlank()) { "没填对话模型名" }
        return requestOnce(
            cfg = cfg,
            url = url,
            body = buildRequestBody(cfg, systemPrompt, userPrompt, temperature, maxTokens, stream = false),
            accept = "application/json",
            call = call,
        ) { connection, _, _ ->
            val text = WanwenApi.readTextBounded(connection.inputStream)
            parseCompletion(text)
        }
    }

    /** 发送极简 1-token ping，返回耗时 ms */
    fun testConnection(cfg: LlmConfig): Result<Long> =
        runCatching {
            val t0 = System.nanoTime()
            nonStreaming(
                cfg = cfg,
                systemPrompt = "只输出 OK",
                userPrompt = "ping",
                temperature = 0.0,
                maxTokens = 4,
            )
            ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
        }

    private fun requestOnce(
        cfg: LlmConfig,
        url: String,
        body: String,
        accept: String,
        call: LlmCall,
        readBody: (HttpURLConnection, Int, String) -> String,
    ): String {
        call.checkCancelled()
        val normalized = WanwenApi.normalizeBaseUrl(url)
        val parsedUrl = WanwenApi.requireValidHttpUrl(normalized)
        val connection =
            parsedUrl.openConnection() as? HttpURLConnection
                ?: throw LlmException(0, "只支持 HTTP / HTTPS 地址")
        call.attach(connection)
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("Cache-Control", "no-cache")
            if (cfg.apiKey.isNotBlank()) {
                connection.setRequestProperty("Authorization", "Bearer ${cfg.apiKey}")
            }
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            call.checkCancelled()
            val status = connection.responseCode
            val contentType = connection.contentType.orEmpty()
            if (status !in 200..299) {
                val errorText =
                    runCatching { WanwenApi.readTextBounded(connection.errorStream) }
                        .getOrDefault("")
                Timber.d("llm http %d chars=%d", status, errorText.length)
                throw LlmException(status, AsrErrorText.safeReason(errorText.take(MAX_ERROR_BODY)))
            }
            val result = readBody(connection, status, contentType)
            Timber.d("llm http %d chars=%d", status, result.length)
            return result
        } finally {
            call.detach(connection)
            runCatching { connection.disconnect() }
        }
    }

    private fun readSse(
        connection: HttpURLConnection,
        call: LlmCall,
        onDelta: (String) -> Unit,
    ): String {
        val accumulated = StringBuilder()
        connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { reader ->
            while (true) {
                call.checkCancelled()
                val line = reader.readLine() ?: break
                if (accumulated.length > MAX_RESPONSE_CHARS) break
                val done =
                    LlmSseParser.feedLine(line) { delta ->
                        if (accumulated.length + delta.length <= MAX_RESPONSE_CHARS) {
                            accumulated.append(delta)
                            onDelta(delta)
                        }
                    }
                if (done) break
            }
        }
        return accumulated.toString()
    }

    private fun parseSseText(
        text: String,
        call: LlmCall,
        onDelta: (String) -> Unit,
    ): String {
        val accumulated = StringBuilder()
        for (line in text.lineSequence()) {
            call.checkCancelled()
            val done =
                LlmSseParser.feedLine(line) { delta ->
                    if (accumulated.length + delta.length <= MAX_RESPONSE_CHARS) {
                        accumulated.append(delta)
                        onDelta(delta)
                    }
                }
            if (done) break
        }
        return accumulated.toString()
    }

    private val STREAM_FALLBACK_STATUS = setOf(400, 404, 415, 422, 500, 501, 502)
}
