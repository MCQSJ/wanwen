/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import java.io.File

/** 基础词库里的一个只读组成表（界面「基础词库组成」与实际 import_tables 共用一份清单） */
data class CoreDictTable(
    val dictName: String,
    val title: String,
    val description: String,
    val sizeLabel: String,
) {
    val importPath: String get() = "dicts/$dictName"
}

/** 随包自带的专题扩展词库（按需开关，通过 userDir 的 rime_mint.dict.yaml 覆盖 import_tables） */
data class BuiltinDictExtension(
    val id: String,
    val title: String,
    val description: String,
    val dictName: String,
    val sizeLabel: String,
) {
    val importPath: String get() = "dicts/$dictName"
}

/**
 * 词库文件的纯函数层：基础表清单、import_tables 渲染、导入清洗/补头/去重检测。
 *
 * 不碰 Android，JVM 单测直接跑；文件落盘与部署由 [DictManager] / ConfigEngine 负责。
 */
object DictFileBuilder {
    const val RIME_MINT_DICT_FILE = "rime_mint.dict.yaml"
    const val DIR_RIME = "rime"
    const val DIR_DICTS = "dicts"
    const val DICT_SUFFIX = ".dict.yaml"

    val CORE_TABLES: List<CoreDictTable> =
        listOf(
            CoreDictTable("custom_simple", "自定义补充", "个人补充词条", "539 B"),
            CoreDictTable("rime_mint.chars", "标准单字", "通用规范 8105 汉字", "96 KB"),
            CoreDictTable("rime_mint.rare_chars", "生僻汉字", "人名地名与少见汉字", "197 KB"),
            CoreDictTable("wanwen_modern_zh", "现代新词", "高频网络与科技新词", "29 KB"),
            CoreDictTable("rime_mint.base", "基础词表", "日常通用词汇与短语", "16.5 MB"),
            CoreDictTable("rime_mint.correlation", "错音容错", "常见误读与错字兼容", "6.7 KB"),
            CoreDictTable("rime_mint.compatible", "多音兼容", "常用多音词读音兼容", "0.4 KB"),
            CoreDictTable("rime_ice.others", "口语补充", "日常口语与杂项补充", "123 KB"),
        )

    val BUILTIN_EXTENSIONS: List<BuiltinDictExtension> =
        listOf(
            BuiltinDictExtension("places", "地名专题", "地名、区县与地标名称", "rime_mint.places", "148 KB"),
            BuiltinDictExtension("tech", "科技与数码", "手机、电脑、车机与软件专名", "wanwen_domain_tech", "2.5 KB"),
            BuiltinDictExtension("famous", "名人姓名", "历史与公众人物姓名", "rime_mint.famous", "360 KB"),
            BuiltinDictExtension("artists", "艺人姓名", "艺人与歌手、演员姓名", "rime_mint.artists", "277 KB"),
            BuiltinDictExtension("kaomoji", "颜文字", "输入 VV 呼出颜文字", "other_kaomoji", "4.5 KB"),
        )

    val BUILTIN_IDS: Set<String> = BUILTIN_EXTENSIONS.mapTo(LinkedHashSet()) { it.id }

    /**
     * 自带扩展词库里**不在界面列开关**的条目：颜文字由表情 / 符号面板承接，
     * 词库本身仍随包保留（不修改 assets/shared/），只是「自带扩展词库」页不再展示。
     */
    val UI_HIDDEN_BUILTIN_IDS: Set<String> = setOf("kaomoji")

    /** 「自带扩展词库」页实际展示的条目 */
    fun visibleBuiltinExtensions(): List<BuiltinDictExtension> =
        BUILTIN_EXTENSIONS.filterNot { it.id in UI_HIDDEN_BUILTIN_IDS }

    /** 命中这些名字＝内容与内置核心表高度重叠，导入前弹窗提醒 */
    val RESERVED_BUILTIN_NAMES: Set<String> =
        (
            CORE_TABLES.map { it.dictName } +
                BUILTIN_EXTENSIONS.map { it.dictName } +
                listOf(
                    "rime_mint",
                    "rime_ice.base",
                    "rime_ice.en",
                    "rime_ice.ext",
                    "wanwen_modern_en",
                    "8105",
                    "8105.base",
                    "other_emoji",
                )
        ).mapTo(LinkedHashSet()) { it.lowercase() }

    const val DUPLICATE_WARNING = "该词库内容与内置基础词库高度重叠，可能导致重复候选，是否仍要导入？"

    data class PreparedDict(
        val dictName: String,
        val originalName: String,
        val fileName: String,
        val text: String,
        val duplicateWarning: String?,
    )

    private val AUX_CODE = Regex(";[^ \\t\\r\\n]*")

    fun coreTables(): List<CoreDictTable> = CORE_TABLES

    /** 界面隐藏的核心占位表：`custom_simple` 为上游示例词，不再作为「自定义补充」展示给用户（底层仍保留兼容） */
    val UI_HIDDEN_CORE_NAMES: Set<String> = setOf("custom_simple")

    /** 「基础词库」组成页实际展示的核心表 */
    fun visibleCoreTables(): List<CoreDictTable> =
        CORE_TABLES.filterNot { it.dictName in UI_HIDDEN_CORE_NAMES }

    fun builtinExtensions(): List<BuiltinDictExtension> = BUILTIN_EXTENSIONS

    /** `dicts/foo.dict.yaml` / `foo.dict.yaml` / `FOO.txt` → `foo` */
    fun normalizeDictName(raw: String): String {
        val leaf = raw.replace('\\', '/').substringAfterLast('/').trim().lowercase()
        val noSuffix =
            when {
                leaf.endsWith(".dict.yaml") -> leaf.removeSuffix(".dict.yaml")
                leaf.endsWith(".yaml") -> leaf.removeSuffix(".yaml")
                leaf.endsWith(".yml") -> leaf.removeSuffix(".yml")
                leaf.endsWith(".txt") -> leaf.removeSuffix(".txt")
                else -> leaf
            }.trim()
        val clean = noSuffix.trim('.').trim()
        return if (clean.isEmpty()) "" else clean
    }

    fun isBuiltinName(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        return normalizeDictName(raw) in RESERVED_BUILTIN_NAMES
    }

    /** 原文件名 / 词库头 name 命中内置表时返回给用户看的提醒 */
    fun duplicateWarning(
        fileName: String?,
        headerName: String? = null,
    ): String? =
        if (isBuiltinName(fileName) || isBuiltinName(headerName)) DUPLICATE_WARNING else null

    /** 生成安全的词库名（保留中文与常见标识符字符） */
    fun safeDictName(raw: String): String {
        val base = normalizeDictName(raw)
        val replaced = base.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_', '.')
        val cleaned = replaced.ifEmpty { "custom_dict" }
        return if (cleaned.all { it.isDigit() }) "dict_$cleaned" else cleaned
    }

    /** 避开已存在的自定义词库名与内置保留名（命中保留名时加 `_custom` 后缀，绝不覆盖内置表） */
    fun uniqueDictName(
        desired: String,
        existing: Set<String>,
        reserved: Set<String> = RESERVED_BUILTIN_NAMES,
    ): String {
        val taken = existing.map { it.lowercase() }.toSet() + reserved
        var candidate = safeDictName(desired)
        if (candidate.lowercase() in reserved) candidate += "_custom"
        val base = candidate
        var n = 2
        while (candidate.lowercase() in taken) {
            candidate = "${base}_$n"
            n++
        }
        return candidate
    }

    private fun hasHeader(text: String): Boolean {
        val first = text.lineSequence().firstOrNull { it.trim().isNotEmpty() }?.trim()
        if (first != "---") return false
        return text.lineSequence().any { it.trim() == "..." }
    }

    private fun headerNameOf(text: String): String? {
        val lines = text.lines()
        if (lines.firstOrNull { it.trim().isNotEmpty() }?.trim() != "---") return null
        for (line in lines) {
            val t = line.trim()
            if (t == "...") break
            if (t.startsWith("name:")) {
                return t.removePrefix("name:").substringBefore('#').trim().trim('"', '\'')
            }
        }
        return null
    }

    private fun cleanLine(line: String): String {
        if (line.trimStart().startsWith("#")) return line
        return AUX_CODE.replace(line, "")
    }

    /** 剥离 `;辅助码`：只清词条区（`...` 之后），无表头时清全部非注释行 */
    fun stripAuxCodes(text: String): String {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.lines()
        val headerEnd = lines.indexOfFirst { it.trim() == "..." }
        val start = if (headerEnd >= 0) headerEnd + 1 else 0
        return buildString {
            lines.forEachIndexed { index, line ->
                if (index < start) append(line) else append(cleanLine(line))
                if (index != lines.lastIndex) append('\n')
            }
        }
    }

    private fun countHeader(text: String): Int {
        val lines = text.lines()
        val start = lines.indexOfFirst { it.trim() == "..." }
        if (start < 0) return 0
        return lines.drop(start + 1).count { line ->
            val t = line.trim()
            t.isNotEmpty() && !t.startsWith("#") && t.split(Regex("[ \\t]+")).size >= 2
        }
    }

    private fun rewriteNameHeader(
        text: String,
        dictName: String,
    ): String {
        val lines = text.lines().toMutableList()
        val start = lines.indexOfFirst { it.trim() == "---" }
        val end = if (start >= 0) lines.indexOfFirst { it.trim() == "..." } else -1
        if (start < 0 || end < start) return text
        var replaced = false
        for (i in start + 1 until end) {
            if (lines[i].trim().startsWith("name:")) {
                lines[i] = "name: $dictName"
                replaced = true
                break
            }
        }
        if (!replaced) lines.add(start + 1, "name: $dictName")
        return lines.joinToString("\n")
    }

    fun txtHeader(dictName: String): String =
        listOf(
            "---",
            "name: $dictName",
            "version: \"1\"",
            "sort: by_weight",
            "use_preset_vocabulary: false",
            "...",
        ).joinToString("\n")


    /**
     * 校验并准备导入内容：自动剥离 `;辅助码`、纯 `.txt` 补 Rime 头、`.dict.yaml` 改写 name。
     *
     * @param existing 已存在的自定义词库名集合（用于生成不重名的安全词库名）
     */
    fun prepareImport(
        fileName: String,
        rawText: String,
        existing: Set<String> = emptySet(),
    ): Result<PreparedDict> {
        val leaf = fileName.replace('\\', '/').substringAfterLast('/').trim()
        val lower = leaf.lowercase()
        val isDictYaml = lower.endsWith(".dict.yaml")
        val isTxt = lower.endsWith(".txt")
        if (!isDictYaml && !isTxt) {
            return Result.failure(IllegalArgumentException("仅支持 .dict.yaml 或 .txt 词库文件"))
        }
        val text = rawText.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return Result.failure(IllegalArgumentException("文件是空的"))
        val fileNameDict = normalizeDictName(leaf)
        val headerName = headerNameOf(text)
        val warning = duplicateWarning(fileNameDict, headerName)
        val desired = fileNameDict.ifBlank { headerName ?: "" }
        val dictName = uniqueDictName(desired, existing)
        val prepared =
            if (isTxt) {
                val body = stripAuxCodes(text).trim('\n')
                "${txtHeader(dictName)}\n$body"
            } else {
                if (!hasHeader(text)) {
                    return Result.failure(IllegalArgumentException("缺少 Rime 表头（--- 与 ...）"))
                }
                val stripped = stripAuxCodes(text)
                rewriteNameHeader(stripped, dictName)
            }
        if (countHeader(prepared) == 0) {
            return Result.failure(IllegalArgumentException("没有可用词条（至少需要 词 编码 两列）"))
        }
        val out = if (prepared.endsWith("\n")) prepared else "$prepared\n"
        return Result.success(PreparedDict(dictName, fileNameDict, fileName, out, warning))
    }

    /** import_tables 的完整顺序：核心 6 表置顶 → 已开启自带扩展 → 底部自定义扩展 */
    fun importTables(
        cfg: WanwenConfig,
        customNames: List<String>,
    ): List<String> {
        val core = CORE_TABLES.map { it.importPath }
        val builtin = BUILTIN_EXTENSIONS.filter { cfg.isBuiltinDictOn(it.id) }.map { it.importPath }
        val custom = customNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { "dicts/$it" }
        return core + builtin + custom
    }

    /** 把 base 的 rime_mint.dict.yaml 表头复制出来，只替换 import_tables 列表 */
    fun renderRimeMintDict(
        baseText: String,
        importTables: List<String>,
    ): String {
        val eol = baseText.replace("\r\n", "\n").replace('\r', '\n')
        val lines = eol.split('\n').toMutableList()
        val out = ArrayList<String>(lines.size + importTables.size + 2)
        var replaced = false
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (!replaced && (trimmed == "import_tables:" || trimmed.startsWith("import_tables:"))) {
                out += "import_tables:"
                importTables.forEach { out += "  - $it" }
                replaced = true
                i++
                while (i < lines.size) {
                    val next = lines[i]
                    val t = next.trim()
                    if (t.startsWith("- ") || t.isEmpty() || t.startsWith("#")) {
                        i++
                        continue
                    }
                    break
                }
                continue
            }
            out += line
            i++
        }
        if (!replaced) {
            val end = out.indexOfFirst { it.trim() == "..." }
            val insertAt = if (end >= 0) end else out.size
            val block = arrayListOf("import_tables:")
            importTables.forEach { block += "  - $it" }
            out.addAll(insertAt, block)
        }
        return out.joinToString("\n").let { if (it.endsWith("\n")) it else "$it\n" }
    }

    fun customDictDir(baseDir: File): File = File(File(baseDir, DIR_RIME), DIR_DICTS)

    /** 内置核心表与自带扩展表名集合（用于把内置 OTA 文件与用户自定义词库隔离） */
    private val RESERVED_BUILTIN_DICT_NAMES: Set<String> =
        buildSet {
            CORE_TABLES.forEach { add(it.dictName) }
            BUILTIN_EXTENSIONS.forEach { add(it.dictName) }
        }

    /** 扫 `rime/dicts/` 下的自定义 `.dict.yaml` 词库名（排除内置 OTA 同名表，按文件名排序） */
    fun customDictNames(baseDir: File): List<String> {
        val dir = customDictDir(baseDir)
        val files = dir.listFiles() ?: return emptyList()
        return files
            .filter { it.isFile && it.name.endsWith(DICT_SUFFIX) }
            .map { it.name.removeSuffix(DICT_SUFFIX) }
            .filterNot { it in RESERVED_BUILTIN_DICT_NAMES }
            .distinct()
            .sorted()
    }

    /** 统计 `import_tables` 的最终行顺序（测试与诊断用） */
    fun importTableLines(text: String): List<String> {
        val out = ArrayList<String>()
        var inBlock = false
        text.lines().forEach { line ->
            val t = line.trim()
            if (t == "import_tables:") {
                inBlock = true
                return@forEach
            }
            if (inBlock) {
                if (t.startsWith("- ")) out += t.removePrefix("- ").trim()
                else if (t.isNotEmpty() && !t.startsWith("#")) inBlock = false
                if (t == "...") inBlock = false
            }
        }
        return out
    }
}
