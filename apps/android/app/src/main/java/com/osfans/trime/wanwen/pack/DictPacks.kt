/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import com.osfans.trime.wanwen.config.DictCatalog
import timber.log.Timber
import java.io.File

/**
 * 词库包的**落点与结构校验**（`docs/设计-地基规范.md` §14 / §17.1）。
 *
 * 装包本身走 [PackInstaller]（四道校验：扩展名 / format / kind / sha256，一条都不在这里
 * 重写）。这里只做**词库特有的三件事**，因为四道校验管不到它们、而它们错了不会报错：
 *
 * | 校验 | 不做的后果 |
 * |:---|:---|
 * | payload 里**恰好一个** `.dict.yaml` | 多个时不知道该引用哪个；零个时「装上了但没词库」 |
 * | 头部 `name:` 与文件名一致 | Rime 按 schema 里的词库名找 `<name>.dict.yaml`，不一致＝装了不生效 |
 * | 头部有 `version:` | `DictSettings::LoadDictHeader` 要求 `name` + `version` 都在，缺了部署时报 `incomplete dict header` |
 *
 * 落点（**Rime 的要求，不是我们的偏好**）：`<用户数据>/rime/<name>.dict.yaml`。
 * 词库文件的查找走 `CreateResourceResolver`（`service.cc:167-172`）：先用户目录
 * `rime/`，再随包 `shared/`——所以放别处不会被 `translator/packs` 找到。
 */
object DictPacks {
    /** 一个词库包的 payload：文件 + 词库名 */
    data class Payload(
        val file: File,
        val dictName: String,
    )

    /** 校验 payload（装包之后立刻做；失败调用方要回滚整个包目录） */
    fun payloadOf(packDir: File): Result<Payload> = runCatching { payloadOrThrow(packDir) }

    private fun payloadOrThrow(packDir: File): Payload {
        val payload = File(packDir, DictCatalog.PAYLOAD_DIR)
        if (!payload.isDirectory) {
            throw PackException(PackError.STRUCTURE, "词库包没有 ${DictCatalog.PAYLOAD_DIR}/ 目录")
        }
        val files = payload.listFiles()?.filter { it.isFile && it.name.endsWith(DictCatalog.DICT_SUFFIX) }.orEmpty()
        if (files.size != 1) {
            throw PackException(
                PackError.STRUCTURE,
                "词库包的 ${DictCatalog.PAYLOAD_DIR}/ 必须恰好一个 ${DictCatalog.DICT_SUFFIX}（现在 ${files.size} 个）",
            )
        }
        val file = files.first()
        val dictName = file.name.removeSuffix(DictCatalog.DICT_SUFFIX)
        val header = headerOf(file)
        val name = header["name"]
            ?: throw PackException(PackError.STRUCTURE, "${file.name} 头部缺 name:")
        if (name != dictName) {
            throw PackException(
                PackError.STRUCTURE,
                "词库 name=$name 与文件名 $dictName 不一致（Rime 按文件名找词库，不一致等于装了不生效）",
            )
        }
        if (header["version"].isNullOrBlank()) {
            throw PackException(PackError.STRUCTURE, "${file.name} 头部缺 version:（Rime 要求 name + version 都在）")
        }
        return Payload(file = file, dictName = dictName)
    }

    /** 读 `.dict.yaml` 头部（`---` 到 `...`）里的顶层标量；只认顶层 `key: value` 行，最多扫 512 行 */
    fun headerOf(file: File): Map<String, String> {
        val header = LinkedHashMap<String, String>()
        runCatching {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                var lines = 0
                while (lines++ < 512) {
                    val raw = reader.readLine() ?: break
                    val line = if (lines == 1) raw.removePrefix("\uFEFF") else raw
                    if (line.trim() == "...") break
                    // 只解析顶层键值，忽略缩进子键与列表项
                    if (line.startsWith(" ") || line.startsWith("\t")) continue
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("-") || trimmed == "---") continue
                    val colon = trimmed.indexOf(':')
                    if (colon <= 0) continue
                    val key = trimmed.substring(0, colon).trim()
                    if (key.isEmpty()) continue
                    val valuePart = stripCommentRespectingQuotes(trimmed.substring(colon + 1)).trim()
                    header[key] = valuePart.trim('"', '\'')
                }
            }
        }.onFailure { Timber.w(it, "读词库头部失败：%s", file.absolutePath) }
        return header
    }

    private fun stripCommentRespectingQuotes(s: String): String {
        var quote: Char? = null
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quote != null) {
                if (c == '\\' && quote == '"' && i + 1 < s.length) {
                    i += 2
                    continue
                }
                if (c == quote) quote = null
            } else {
                if (c == '"' || c == '\'') quote = c
                else if (c == '#' && (i == 0 || s[i - 1].isWhitespace())) return s.substring(0, i)
            }
            i++
        }
        return s
    }

    /**
     * 把 payload 里的 `.dict.yaml` 拷到 `<用户数据>/rime/`（先写同目录临时文件再原子改名，不先删旧文件）。
     *
     * 同名词库直接覆盖：`rime/` 里的这份是**派生物**，真相源在 `packs/` 里那份带清单的包。
     */
    fun stage(
        userDataDir: File,
        payload: Payload,
    ): Result<File> = runCatching {
        if (!userDataDir.isDirectory && !userDataDir.mkdirs()) {
            throw IllegalStateException("建不了目录：${userDataDir.absolutePath}")
        }
        val target = safeDictFile(userDataDir, payload.dictName)
        val tmp = File.createTempFile("dict-stage-", ".tmp", userDataDir)
        try {
            payload.file.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        Timber.i("DICT 已落点：%s（%d 字节）", target.absolutePath, target.length())
        target
    }

    /** 取消落点（卸载包时一起删）；文件本来就不在不算失败 */
    fun unstage(
        userDataDir: File,
        dictName: String,
    ): Boolean {
        val target = runCatching { safeDictFile(userDataDir, dictName) }.getOrNull() ?: return false
        if (!target.exists()) return true
        return target.delete().also { Timber.i("DICT 已移除落点：%s", target.absolutePath) }
    }

    private fun safeDictFile(
        userDataDir: File,
        dictName: String,
    ): File {
        if (dictName.isBlank() || dictName.contains("..") || dictName.contains('/') || dictName.contains('\\')) {
            throw PackException(PackError.STRUCTURE, "词库名非法：$dictName")
        }
        val root = userDataDir.canonicalPath + File.separator
        val target = File(userDataDir, "$dictName${DictCatalog.DICT_SUFFIX}")
        if (!target.canonicalPath.startsWith(root)) {
            throw PackException(PackError.STRUCTURE, "词库落点逃出目录：$dictName")
        }
        return target
    }
}
