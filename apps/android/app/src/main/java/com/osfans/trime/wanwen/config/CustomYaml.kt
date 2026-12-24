/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

/**
 * `rime_mint.custom.yaml` 的**唯一**生成器。
 *
 * 设计约束（`docs/设计-配置分层与模型包.md` §3.2），每一条都对应一次真实事故：
 *
 * 1. **段标记**：每类一个段，`# >>> wanwen:<owner> >>>` … `# <<< wanwen:<owner> <<<`。
 *    写＝整段替换，删＝整段移除，**段外一个字节不动**——所以别人（历史遗留、用户手写）
 *    写在这个文件里的其它内容不会被我们吃掉；
 * 2. **幂等**：同一份输入生成同一份输出，重复写不产生重复行、行序不变；
 * 3. **段里只放用户显式设置过的键**：没有值就不出现，自然回落方案本体
 *    （恢复默认＝删值，不是写回一份默认值拷贝）；
 * 4. **段外不认识的内容原样保留**：包括用户自己写的 `patch:` 行、注释、空行。
 *
 * 本对象**不碰 IO、不碰 Android**：输入是字符串，输出是字符串。这样生成规则可以在
 * JVM 单测里逐条钉死，不用起模拟器。
 */
object CustomYaml {
    const val INDENT = "  "
    const val MARKER_PREFIX = "# >>> wanwen:"
    const val MARKER_SUFFIX = " >>>"
    const val END_PREFIX = "# <<< wanwen:"
    const val END_SUFFIX = " <<<"

    /** 段 owner（v2 §4）：`base` / `params` / `insert:<id>` */
    const val BASE = "base"
    const val PARAMS = "params"
    const val INSERT_PREFIX = "insert:"

    /** 语法模型段：`grammar/language` + 三个随模型固定的参数 */
    const val GRAMMAR = "grammar"


    /**
     * 本模块拥有的段；其它 `wanwen:*` 前缀（语法模型插件的 `wanwen-grammar`、兼容层的
     * `wanwen-compat`）不归这里管，原样保留。
     *
     * v1（T-157）用过的 `toggles:*` 与 `model:*` 也算我们自己的命名空间：升级到 v2 后必须
     * **整段摘掉**，否则那些段会留在文件里继续生效（「已经关掉但还在起作用」的假开关）。
     */
    private fun owns(owner: String): Boolean =
        owner == BASE || owner == PARAMS || owner == GRAMMAR ||
            owner.startsWith(INSERT_PREFIX) ||
            owner.startsWith("toggles:") || owner.startsWith("model:")

    /** 一个段：owner（如 `params` / `toggles:fuzzy_pinyin` / `model:wanxiang`）+ 段内行（已带两格缩进） */
    data class Segment(
        val owner: String,
        val lines: List<String>,
    )

    fun markerStart(owner: String) = "$INDENT$MARKER_PREFIX$owner$MARKER_SUFFIX"

    fun markerEnd(owner: String) = "$INDENT$END_PREFIX$owner$END_SUFFIX"

    /** 旧写者（T-167 前）的两套标记；整段摘除，不参与新生成 */
    private fun stripLegacy(lines: MutableList<String>) {
        for (name in listOf("wanwen-grammar", "wanwen-compat")) {
            var i = 0
            while (i < lines.size) {
                if (lines[i].trim() == "# >>> $name >>>") {
                    val end = (i + 1 until lines.size).firstOrNull { lines[it].trim() == "# <<< $name <<<" }
                    if (end != null) {
                        lines.subList(i, end + 1).clear()
                        continue
                    }
                }
                i++
            }
        }
    }

    /** 文件头注释：只有**新建**文件时才写，避免给已有文件改第一行 */
    private const val HEADER =
        "# 本文件由万文生成，请勿手改；配置真相源是 files/wanwen/config.json\n" +
            "# 标记段之外的内容原样保留；段内每次整体重写。\n"

    /**
     * 生成最终文件内容。
     *
     * @param existing 磁盘上现有内容（没有就传 null）
     * @param segments 本次要写的段，**按顺序**落到 `patch:` 之后
     * @return 最终全文；`null` 表示「这个文件不该存在」（没有任何段，也没有别人的内容）
     */
    fun render(
        existing: String?,
        segments: List<Segment>,
    ): String? {
        val original = existing?.lines()?.toMutableList() ?: mutableListOf()
        // 先摘掉**旧写者**的段：T-167 之前 `GrammarPluginManager` 写 `wanwen-grammar`、
        // `RimeCompat` 写 `wanwen-compat`，两套标记都不在 `wanwen:` 命名空间里。
        // 现在它们分别由 `wanwen:grammar` / `wanwen:insert:correction` 生成，旧段必须
        // 整段消失，否则同一份配置里会有两个 `grammar/language`（后者覆盖前者，谁生效看行序）。
        stripLegacy(original)
        val hadContent = original.any { it.isNotBlank() }

        // 1) 先摘掉自己管的段（整段，含标记行）
        val kept = ArrayList<String>(original.size)
        var i = 0
        while (i < original.size) {
            val owner = ownerOf(original[i], start = true)
            if (owner != null && owns(owner)) {
                val endIdx = (i + 1 until original.size).firstOrNull { ownerOf(original[it], start = false) == owner }
                i = if (endIdx != null) endIdx + 1 else i + 1
                continue
            }
            kept += original[i]
            i++
        }

        // 2) 去掉尾部空行，判断还剩什么
        while (kept.isNotEmpty() && kept.last().isBlank()) kept.removeAt(kept.size - 1)
        val remaining = kept.filter { it.isNotBlank() && !it.trimStart().startsWith("#") }

        if (segments.isEmpty() && remaining.isEmpty()) return null

        // 3) 落段：顶层 patch: 之后（允许行尾注释，不误匹配缩进嵌套的 patch:）
        val lines = ArrayList(kept)
        if (segments.isNotEmpty()) {
            val patchAt = lines.indexOfFirst { isTopLevelPatch(it) }
            val block = ArrayList<String>()
            for (seg in segments) {
                if (seg.lines.isEmpty()) continue
                block += markerStart(seg.owner)
                block += seg.lines
                block += markerEnd(seg.owner)
            }
            if (patchAt >= 0) {
                lines[patchAt] = "patch:"
                lines.addAll(patchAt + 1, block)
            } else {
                if (lines.isNotEmpty() && lines.last().isNotBlank()) lines += ""
                lines += "patch:"
                lines += block
            }
        } else {
            // 没有段但文件里还有别人的内容：只保证不留半截 patch:
            val patchAt = lines.indexOfFirst { isTopLevelPatch(it) }
            val onlyPatch = remaining.size == 1 && isTopLevelPatch(remaining.first())
            if (patchAt >= 0 && onlyPatch) lines.removeAt(patchAt)
            // 摘完自己的段之后什么都不剩（只剩空行/注释/patch:）→ 这个文件不该存在
            val left = lines.filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            if (left.isEmpty()) return null
        }

        val preamble = if (hadContent) "" else HEADER
        return (preamble + lines.joinToString("\n")).trimEnd('\n') + "\n"
    }

    /** 解析现有文件里本模块拥有的段：owner -> 段内行（用于「生成了什么」的自检/调试） */
    fun readManagedSegments(text: String): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val owner = ownerOf(lines[i], start = true)
            if (owner != null && owns(owner)) {
                val end = (i + 1 until lines.size).firstOrNull { ownerOf(lines[it], start = false) == owner }
                if (end != null) {
                    out[owner] = lines.subList(i + 1, end)
                    i = end + 1
                    continue
                }
            }
            i++
        }
        return out
    }

    /** 取标记行里的 owner；不是本模块标记返回 null */
    fun ownerOf(
        line: String,
        start: Boolean,
    ): String? {
        val trimmed = line.trim()
        val prefix = if (start) MARKER_PREFIX else END_PREFIX
        val suffix = if (start) MARKER_SUFFIX else END_SUFFIX
        if (!trimmed.startsWith(prefix) || !trimmed.endsWith(suffix)) return null
        return trimmed.removePrefix(prefix).removeSuffix(suffix).trim()
    }

    private val SAFE_INT = Regex("^(0|-?[1-9]\\d*)$")

    /** 是否为顶层 `patch:` / `patch: {}` 行（允许尾部注释，不匹配缩进行的嵌套键） */
    private fun isTopLevelPatch(line: String): Boolean {
        if (line.startsWith(" ") || line.startsWith("\t")) return false
        val body = MiniYaml.stripComment(line).trim()
        return body == "patch:" || body == "patch: {}"
    }

    /** 把一个标量写成 YAML 字面量：安全十进制整数（排除前导零八进制）/布尔原样，其它加双引号并转义控制字符 */
    fun literal(value: String): String {
        if (SAFE_INT.matches(value) && value.toIntOrNull() != null) return value
        if (value == "true" || value == "false") return value
        val escaped =
            value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t")
        return "\"$escaped\""
    }
}
