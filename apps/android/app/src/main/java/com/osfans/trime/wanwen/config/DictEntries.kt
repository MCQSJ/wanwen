/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import java.io.InputStream

/**
 * 词条数：`.dict.yaml` 里**非空非注释**的行数（`docs/设计-地基规范.md` §17.4 词库区）。
 *
 * 三个必须说清的判定（每条都会被单测钉住）：
 *
 * 1. **只数 `...` 之后**：`---` 到 `...` 之间是 YAML 头（`name/version/sort/columns/
 *    import_tables`），数进去会把配置项当成词条；
 * 2. **`import_tables` 只展开一层**：这是引擎的真实行为——`DictCompiler` 只读**顶层**
 *    词库文件的头（`dict_compiler.cc:78-83` 的 `load_dict_settings_from_file`），
 *    被导入的文件只被当作词条来源（`:38-56` 的 `EntryCollector::Collect`），
 *    它自己的 `import_tables` **不会**再展开（`dict_settings.cc:84` 只有一处读取）。
 *    所以「基础词库 47 MB 全算进去」是**一层**展开的结果，不是递归；
 * 3. **数不到就失败**：任何一个被导入的文件读不到都返回失败（界面显示「未知」），
 *    绝不拿部分结果冒充总数——那正是「假数据比没有数据更糟」的情形。
 *
 * 本对象不碰 Android：`open` 由调用方注入（assets / 磁盘 / 测试里的内存流）。
 */
object DictEntries {
    /** 一个词库的词条数与参与统计的文件数（基础词库是 10 个文件） */
    data class Count(
        val entries: Long,
        val files: Int,
    )

    /**
     * @param open 词库名（可带路径，如 `dicts/rime_mint.base`）→ 输入流；null＝这名字读不到
     * @param depth `import_tables` 最多再展开几层；默认 1（与引擎一致）
     */
    fun count(
        open: (String) -> InputStream?,
        dictName: String,
        depth: Int = 1,
    ): Result<Count> = runCatching { countOrThrow(open, dictName, depth) }

    private fun countOrThrow(
        open: (String) -> InputStream?,
        dictName: String,
        depth: Int,
    ): Count {
        val stream = open(dictName) ?: throw IllegalStateException("读不到 $dictName$SUFFIX")
        val imports = ArrayList<String>()
        var own = 0L
        stream.bufferedReader(Charsets.UTF_8).use { reader ->
            var inHeader = true
            var inImports = false
            while (true) {
                val line = reader.readLine() ?: break
                if (!inHeader) {
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                    own++
                    continue
                }
                val trimmed = line.trim()
                when {
                    trimmed == HEADER_END -> inHeader = false

                    trimmed.isEmpty() || trimmed.startsWith("#") -> Unit

                    trimmed.startsWith("$IMPORT_KEY:") -> {
                        inImports = true
                        imports += inlineList(trimmed.removePrefix("$IMPORT_KEY:"))
                    }

                    inImports && trimmed.startsWith("-") -> imports += scalar(trimmed.removePrefix("-"))

                    else -> if (inImports) inImports = false
                }
            }
            if (inHeader) throw IllegalStateException("$dictName$SUFFIX 头部没有结束标记 $HEADER_END")
        }
        if (depth <= 0 || imports.isEmpty()) return Count(own, 1)
        var total = own
        var files = 1
        imports.distinct().forEach { imported ->
            val sub = countOrThrow(open, imported, depth - 1)
            total += sub.entries
            files += sub.files
        }
        return Count(total, files)
    }

    /** `[dicts/a, dicts/b]` 这种行内写法 */
    private fun inlineList(raw: String): List<String> {
        val text = scalar(raw)
        if (!text.startsWith("[") || !text.endsWith("]")) return emptyList()
        return text.removePrefix("[").removeSuffix("]").split(',').mapNotNull { scalar(it).ifEmpty { null } }
    }

    private fun scalar(raw: String): String = raw.substringBefore('#').trim().trim('"', '\'')

    /** `.dict.yaml` 的头部结束标记（`dict_settings.cc:24`：读到 `...` 为止） */
    private const val HEADER_END = "..."

    private const val IMPORT_KEY = "import_tables"

    private const val SUFFIX = ".dict.yaml"
}
