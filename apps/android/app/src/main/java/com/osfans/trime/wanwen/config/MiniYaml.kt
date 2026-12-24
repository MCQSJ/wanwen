/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

/**
 * 极简 YAML 拍平器：**只用来读**方案本体与随包基线补丁，不承担通用 YAML 职责。
 *
 * 为什么自己写而不是引依赖：这里只读两种我们自己随包的文件，结构固定（映射 + 标量），
 * 引一个 YAML 库等于让整个解析行为跟着第三方升级漂移，而「默认值读错」是静默错误
 * ——用户不会报错，只会觉得输入法变差。所以范围划死：
 *
 * - 只认**映射嵌套 + 标量**；列表项（`- xxx`）与流式映射/序列（`{...}` / `[...]`）、块标量（`|` `>`）**跳过**；
 * - 注释剥离按引号状态走，`#` 出现在引号里不当作注释；
 * - 键与值都可以带引号，拍平后统一去引号；
 * - 同一个键出现两次时**后者覆盖前者**（YAML 解析器的实际行为，也是我们踩过的坑：
 *   设备上 `max_homophones` 写了两遍，生效的是后一行）。
 */
object MiniYaml {
    /**
     * 把 [text] 拍成 `a/b/c -> value`。
     *
     * @param dropPrefix 去掉这个前缀（例如随包补丁整段包在 `patch:` 下，传入 `patch/`）
     */
    fun flatten(
        text: String,
        dropPrefix: String = "",
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val stack = ArrayList<Pair<Int, String>>()
        // 遇到块标量（| / >）、列表项（- ）或流式结构时，跳过后续所有缩进更深的正文行
        var skipDeeperThan = -1
        var firstLine = true
        for (rawLine in text.lineSequence()) {
            val raw = if (firstLine) rawLine.removePrefix("\uFEFF").also { firstLine = false } else rawLine
            val rawIndent = raw.indexOfFirst { it != ' ' }
            if (skipDeeperThan >= 0) {
                if (raw.isBlank() || rawIndent < 0 || rawIndent > skipDeeperThan) continue
                skipDeeperThan = -1
            }
            val line = stripComment(raw)
            if (line.isBlank()) continue
            val indent = line.indexOfFirst { it != ' ' }
            if (indent < 0) continue
            val body = line.trim()
            if (body.startsWith("- ") || body == "-") {
                skipDeeperThan = indent
                continue
            }
            val colon = keyColon(body) ?: continue
            val key = unquote(body.substring(0, colon).trim())
            val value = body.substring(colon + 1).trim()
            while (stack.isNotEmpty() && stack.last().first >= indent) stack.removeAt(stack.size - 1)
            if (value.isEmpty()) {
                stack += indent to key
                continue
            }
            if (isNonScalar(value)) {
                if (value.startsWith("|") || value.startsWith(">")) {
                    skipDeeperThan = indent
                }
                continue
            }
            val path = (stack.map { it.second } + key).joinToString("/")
            val normalized =
                if (dropPrefix.isNotEmpty() && path.startsWith(dropPrefix)) {
                    path.removePrefix(dropPrefix)
                } else {
                    path
                }
            out[normalized] = unquote(value)
        }
        return out
    }

    /**
     * 方案 `switches:` 列表里名为 [name] 的那一项的 `reset` 值。
     *
     * 只认 `- name: x` … `reset: n` 这种块状写法（薄荷与本项目的方案都是这种写法）；
     * 找不到返回 `null`——**不要给默认值**，调用方据此判断「本体没定义」。
     */
    fun switchReset(
        text: String,
        name: String,
    ): Int? = switchEntries(text).firstOrNull { it.name == name }?.reset

    /** 同上，返回它在 `switches:` 列表中的下标（用于 `switches/@<i>/reset` 补丁） */
    fun switchIndex(
        text: String,
        name: String,
    ): Int? = switchEntries(text).indexOfFirst { it.name == name }.takeIf { it >= 0 }

    data class Switch(
        val name: String,
        val reset: Int?,
    )

    fun switchEntries(text: String): List<Switch> {
        val entries = ArrayList<Switch>()
        var inSwitches = false
        var hasItem = false
        var current: String? = null
        var currentReset: Int? = null
        fun flush() {
            if (!hasItem) return
            // 没有 name（例如 `- options: [...]`）也要占住该槽位，避免后续 switchIndex 全部错位
            entries += Switch(current.orEmpty(), currentReset)
            hasItem = false
            current = null
            currentReset = null
        }
        var firstLine = true
        for (rawLine in text.lineSequence()) {
            val raw = if (firstLine) rawLine.removePrefix("\uFEFF").also { firstLine = false } else rawLine
            val line = stripComment(raw)
            if (line.isBlank()) continue
            if (line.startsWith("switches:")) {
                inSwitches = true
                continue
            }
            if (!inSwitches) continue
            val body = line.trim()
            // 合法 YAML 允许序列项 `- ...` 与 `switches:` 同 0 缩进；遇到其它顶层非列表键才算结束
            if (!line.startsWith(" ") && !body.startsWith("-")) break
            when {
                body.startsWith("- ") || body == "-" -> {
                    flush()
                    hasItem = true
                    val afterDash = body.removePrefix("-").trim()
                    if (afterDash.startsWith("name:")) {
                        current = unquote(afterDash.removePrefix("name:").trim())
                    } else if (afterDash.startsWith("reset:")) {
                        currentReset = afterDash.removePrefix("reset:").trim().toIntOrNull()
                    }
                }

                body.startsWith("name:") && current == null && hasItem -> {
                    current = unquote(body.removePrefix("name:").trim())
                }

                body.startsWith("reset:") && hasItem -> {
                    currentReset = body.removePrefix("reset:").trim().toIntOrNull()
                }
            }
        }
        flush()
        return entries
    }

    /** 去掉行尾注释，但引号内的 `#` 不动；支持双引号内 `\"`/`\\` 与单引号内 `''` 转义。 */
    fun stripComment(line: String): String {
        var quote: Char? = null
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quote == '"' && c == '\\' && i + 1 < line.length -> i++
                quote == '\'' && c == '\'' && i + 1 < line.length && line[i + 1] == '\'' -> i++
                quote != null -> if (c == quote) quote = null
                c == '\'' || c == '"' -> quote = c
                c == '#' && (i == 0 || line[i - 1] == ' ' || line[i - 1] == '\t') -> return line.substring(0, i)
            }
            i++
        }
        return line
    }

    fun unquote(value: String): String {
        if (value.length < 2) return value
        val first = value.first()
        val last = value.last()
        if (first == '"' && last == '"') {
            return value.substring(1, value.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
        }
        if (first == '\'' && last == '\'') {
            return value.substring(1, value.length - 1).replace("''", "'")
        }
        return value
    }

    /** 值里第一个「键的冒号」：排除 `http://` 这类带 `:` 的标量，也排除引号内的冒号 */
    private fun keyColon(body: String): Int? {
        var quote: Char? = null
        var i = 0
        while (i < body.length) {
            val c = body[i]
            when {
                quote == '"' && c == '\\' && i + 1 < body.length -> i++
                quote == '\'' && c == '\'' && i + 1 < body.length && body[i + 1] == '\'' -> i++
                quote != null -> if (c == quote) quote = null
                c == '\'' || c == '"' -> quote = c
                c == ':' -> {
                    val next = body.getOrNull(i + 1)
                    return if (next == null || next == ' ' || next == '\t') i else null
                }
            }
            i++
        }
        return null
    }

    private fun isNonScalar(value: String): Boolean =
        value.startsWith("[") || value.startsWith("{") ||
            value.startsWith("|") || value.startsWith(">") ||
            value == "null" || value == "~"
}
