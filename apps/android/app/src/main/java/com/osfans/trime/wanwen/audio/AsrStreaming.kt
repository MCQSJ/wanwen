/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.audio

import org.json.JSONObject

/**
 * SSE 读完却没有字时的退路（**纯字符串判断**，JVM 单测直接断言）。
 *
 * 旧实现踩过的坑：SSE 解析器没出字，又去 `readText()` 读**同一个已经消费掉的流**，
 * 必然拿到空串——看起来像「服务端没识别」，其实客户端把唯一一次机会浪费了。
 * 现在的三档：
 * - 正文本来就是 JSON / 纯文本（网关把 `Content-Type` 误报成 SSE）→ 当普通响应解析；
 * - 正文是真正的 SSE 帧 → 不重读流，回退一次**整段非流式**请求；
 * - 正文为空 → 回退一次。
 */
internal object AsrSseFallback {
    enum class Plan { RETURN_TEXT, PARSE_JSON, PLAIN_TEXT, RETRY }

    fun plan(
        parserText: String,
        rawBody: String,
    ): Plan {
        if (parserText.isNotEmpty()) return Plan.RETURN_TEXT
        val body = rawBody.trim()
        if (body.isEmpty()) return Plan.RETRY
        if (body.startsWith("{")) return Plan.PARSE_JSON
        // `data:` 是 SSE 帧标记、以 `<` 开头是网关错误页（HTML/XML）：这两种都不能当结果上屏
        if (body.contains("data:") || body.startsWith("<")) return Plan.RETRY
        return Plan.PLAIN_TEXT
    }
}

/**
 * OpenAI 兼容 ASR 的流式增量解析。
 *
 * 现状：标准 `/audio/transcriptions` 多数实现只回整段 JSON；部分自建服务支持
 * `stream=true` + SSE（`text/event-stream`），逐段回 `{"text":"..."}` 或
 * `{"choices":[{"delta":{"content":"..."}}]}`。这里两种都吃：
 *
 * - 服务端回了 SSE：每行 `data:` 解析出一个文本片段；
 * - 服务端回普通 JSON / 纯文本：[AsrClient] 不走这个解析器，直接整段回调。
 *
 * 解析器只负责**把新片段算出来**，不碰 UI、不碰网络；重复/累计文本会被去重，
 * 保证上层 `append` 不会把同一句写两遍。
 */
class AsrStreamParser {
    private val accumulated = StringBuilder()

    /** 当前累计文本（用于最终兜底与日志长度，不写正文） */
    val text: String get() = accumulated.toString()

    /**
     * 喂一行 SSE；不是 `data:` 或不是有效 JSON 时返回空串。
     *
     * @return 本次应该追加的增量；没有新增返回空串
     */
    fun feedSseLine(line: String): String {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("data:")) return ""
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty() || payload == "[DONE]") return ""
        // 解析整体包在 runCatching 里：服务端偶尔会回半截 JSON，字段类型不对时
        // org.json 也会在取值阶段抛（不只是构造阶段），流不该因此断掉。
        val candidate = runCatching { extractText(JSONObject(payload)) }.getOrNull() ?: return ""
        return accept(candidate)
    }

    /**
     * 直接喂一个 JSON 对象（非 SSE 服务也可能逐块返回 JSON）。
     *
     * @return 本次应该追加的增量
     */
    fun feedJson(payload: String): String {
        val candidate = runCatching { extractText(JSONObject(payload.trim())) }.getOrNull() ?: return ""
        return accept(candidate)
    }

    /**
     * 直接喂一段候选文本（服务端已经解出 `text` 字段之后的那一步）。
     *
     * 累计文本与增量文本都走这里：**去重规则只有一处**（[accept]），
     * 单测与自定义协议（非 JSON 的纯文本流）复用同一条路径。
     */
    fun feedText(candidate: String): String = accept(candidate)

    private fun extractText(json: JSONObject): String {
        // 常见字段按优先级取；只取一个，避免把同一句从多个字段拼两遍
        val direct =
            listOf("text", "delta", "transcript", "result")
                .asSequence()
                .map { key -> json.optString(key, "") }
                .firstOrNull { it.isNotBlank() }
        if (!direct.isNullOrBlank()) return direct
        val choices = json.optJSONArray("choices") ?: return ""
        if (choices.length() == 0) return ""
        val first = choices.optJSONObject(0) ?: return ""
        val delta = first.optJSONObject("delta")?.optString("content", "").orEmpty()
        if (delta.isNotBlank()) return delta
        return first.optString("text", "")
    }

    /**
     * 把候选文本合并进累计值。
     *
     * 服务端可能回累计文本（`你好` → `你好世界`），也可能回增量（`你好` → `世界`）。
     * 累计文本只取新增后缀；重复的整段直接忽略；无法判断时按增量追加。
     */
    private fun accept(candidate: String): String {
        val value = candidate.trim()
        if (value.isEmpty()) return ""
        val current = accumulated.toString()
        if (current.isEmpty()) {
            accumulated.append(value)
            return value
        }
        if (value == current || current.endsWith(value)) return ""
        if (value.startsWith(current)) {
            val delta = value.substring(current.length)
            accumulated.append(delta)
            return delta
        }
        accumulated.append(value)
        return value
    }
}
