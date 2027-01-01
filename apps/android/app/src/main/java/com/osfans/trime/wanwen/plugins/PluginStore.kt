/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import android.content.Context
import com.osfans.trime.wanwen.WanwenSpec
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 一条插件记录，字段与 `docs/架构-插件.md` §二 的 `plugins.json` 一一对应。
 *
 * [file] 是**相对** `plugins/` 的路径（如 `grammar/wanxiang-lts-zh-hans.gram`），
 * 这样应用被搬到别处（换存储、备份恢复）时清单仍然有效。
 */
data class PluginEntry(
    val id: String,
    val type: String,
    val name: String,
    val file: String,
    val size: Long,
    val sha256: String,
    val enabled: Boolean,
    val installedAt: String,
    /** 文件缺失或散列不符：不加载，设置页显示「文件缺失，请重新导入」 */
    val broken: Boolean = false,
    /** 模型来源：内置随包 / 用户自定义导入（旧清单缺省按自定义导入） */
    val source: String = PluginStore.SOURCE_CUSTOM,
    /** 模型包 v1 的 `params`（`grammar/<key>` / `translator/<key>`）；旧清单缺省为空，由 ConfigEngine 兜底 */
    val params: Map<String, String> = emptyMap(),
    /** 资产版本号（如 `2026.12.27`）；旧清单缺省为空 */
    val version: String = "",
)

/**
 * 插件清单的唯一读写者：`<files>/plugins/plugins.json`。
 *
 * 规则来自规格 §二：清单是**唯一真相源**，启停只改 `enabled`，不删文件。
 * 清单坏掉（非法 JSON、被截断）时**不抛异常**——改名成 `plugins.json.bak` 后重建空清单，
 * 让设置页照常打开，用户看到的是「未安装」而不是一次崩溃。
 *
 * 写盘走「临时文件 + 改名」，断电或进程被杀时不会留下半截 JSON。
 */
class PluginStore(
    context: Context,
) {
    private val appContext = context.applicationContext

    /** `filesDir/plugins`，内部存储：插件是应用资产，不跟着用户清理相册一起丢 */
    val root = File(appContext.filesDir, DIR_ROOT).also { it.mkdirs() }

    val grammarDir = File(root, DIR_GRAMMAR).also { it.mkdirs() }
    val asrDir = File(root, DIR_ASR).also { it.mkdirs() }

    private val manifest = File(root, FILE_MANIFEST)

    fun list(): List<PluginEntry> = synchronized(storeLock) { load() }

    fun find(id: String): PluginEntry? = synchronized(storeLock) { load().firstOrNull { it.id == id } }

    fun add(entry: PluginEntry) =
        synchronized(storeLock) {
            val all = load().toMutableList()
            all.removeAll { it.id == entry.id }
            all += entry
            save(all)
        }

    fun update(entry: PluginEntry) =
        synchronized(storeLock) {
            val all = load().toMutableList()
            val index = all.indexOfFirst { it.id == entry.id }
            if (index < 0) {
                all += entry
            } else {
                all[index] = entry
            }
            save(all)
        }

    fun setEnabled(
        id: String,
        enabled: Boolean,
    ) = synchronized(storeLock) {
        val all = load().toMutableList()
        val index = all.indexOfFirst { it.id == id }
        if (index < 0) return@synchronized
        all[index] = all[index].copy(enabled = enabled, broken = false)
        save(all)
    }

    /** 标 broken：文件没了或散列对不上，设置页据此提示重新导入 */
    fun markBroken(id: String) =
        synchronized(storeLock) {
            val all = load().toMutableList()
            val index = all.indexOfFirst { it.id == id }
            if (index < 0) return@synchronized
            all[index] = all[index].copy(enabled = false, broken = true)
            save(all)
        }

    /** 只删清单项；文件由调用方先删（停用 → 删文件 → 删清单项） */
    fun remove(id: String) =
        synchronized(storeLock) {
            val all = load().toMutableList()
            all.removeAll { it.id == id }
            save(all)
        }

    /** 清单项对应的绝对路径 */
    fun absolutePath(entry: PluginEntry): File = File(root, entry.file)

    // ---- 清单读写 ----

    private fun load(): List<PluginEntry> {
        if (!manifest.exists()) return emptyList()
        val text =
            runCatching { manifest.readText() }.getOrElse {
                return recover()
            }
        val array =
            runCatching {
                JSONObject(text).optJSONArray(KEY_PLUGINS) ?: JSONArray()
            }.getOrElse {
                return recover()
            }
        val entries = mutableListOf<PluginEntry>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString(KEY_ID)
            val file = item.optString(KEY_FILE)
            if (id.isEmpty() || file.isEmpty()) continue
            val params = LinkedHashMap<String, String>()
            item.optJSONObject(KEY_PARAMS)?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = obj.opt(key) ?: continue
                    params[key] = value.toString()
                }
            }
            entries +=
                PluginEntry(
                    id = id,
                    type = item.optString(KEY_TYPE, TYPE_GRAMMAR),
                    name = item.optString(KEY_NAME, file.substringAfterLast('/')),
                    file = file,
                    size = item.optLong(KEY_SIZE, 0L),
                    sha256 = item.optString(KEY_SHA256),
                    enabled = item.optBoolean(KEY_ENABLED, false),
                    installedAt = item.optString(KEY_INSTALLED_AT),
                    broken = item.optBoolean(KEY_BROKEN, false),
                    source = item.optString(KEY_SOURCE, SOURCE_CUSTOM).ifEmpty { SOURCE_CUSTOM },
                    params = params,
                    version = item.optString(KEY_ENTRY_VERSION, ""),
                )
        }
        return entries
    }

    /** 清单坏了：留一份 `.bak` 便于事后翻查，然后重建空清单 */
    private fun recover(): List<PluginEntry> {
        runCatching {
            val backup = File(root, FILE_MANIFEST_BAK)
            if (backup.exists()) backup.delete()
            manifest.renameTo(backup)
        }
        save(emptyList())
        return emptyList()
    }

    private fun save(entries: List<PluginEntry>) {
        val array = JSONArray()
        for (entry in entries) {
            val paramsJson = JSONObject()
            entry.params.forEach { (key, value) -> paramsJson.put(key, value) }
            array.put(
                JSONObject()
                    .put(KEY_ID, entry.id)
                    .put(KEY_TYPE, entry.type)
                    .put(KEY_NAME, entry.name)
                    .put(KEY_FILE, entry.file)
                    .put(KEY_SIZE, entry.size)
                    .put(KEY_SHA256, entry.sha256)
                    .put(KEY_ENABLED, entry.enabled)
                    .put(KEY_INSTALLED_AT, entry.installedAt)
                    .put(KEY_BROKEN, entry.broken)
                    .put(KEY_SOURCE, entry.source)
                    .put(KEY_PARAMS, paramsJson)
                    .put(KEY_ENTRY_VERSION, entry.version),
            )
        }
        val json = JSONObject().put(KEY_VERSION, MANIFEST_VERSION).put(KEY_PLUGINS, array)
        val text = json.toString(2) + "\n"
        runCatching {
            val tmp = File.createTempFile("plugins-", ".tmp", root)
            try {
                tmp.writeText(text)
                if (!tmp.renameTo(manifest)) {
                    manifest.writeText(text)
                    tmp.delete()
                }
            } catch (e: Throwable) {
                tmp.delete()
                throw e
            }
        }.onFailure { timber.log.Timber.w(it, "plugins.json 落盘失败") }
    }

    companion object {
        private val storeLock = Any()
        const val DIR_ROOT = "plugins"
        const val DIR_GRAMMAR = "grammar"
        const val DIR_ASR = "asr"
        const val FILE_MANIFEST = "plugins.json"
        const val FILE_MANIFEST_BAK = "plugins.json.bak"

        const val SOURCE_BUILTIN = "builtin"
        const val SOURCE_CUSTOM = "custom"

        const val TYPE_GRAMMAR = "grammar"
        const val TYPE_ASR = "asr"
        const val TYPE_LLM = "llm"

        private const val MANIFEST_VERSION = 1
        private const val KEY_VERSION = "version"
        private const val KEY_PLUGINS = "plugins"
        private const val KEY_ID = "id"
        private const val KEY_TYPE = "type"
        private const val KEY_NAME = "name"
        private const val KEY_FILE = "file"
        private const val KEY_SIZE = "size"
        private const val KEY_SHA256 = "sha256"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_INSTALLED_AT = "installedAt"
        private const val KEY_BROKEN = "broken"
        private const val KEY_SOURCE = "source"
        private const val KEY_PARAMS = "params"
        private const val KEY_ENTRY_VERSION = "entryVersion"

        /** 导入时间戳：ISO-8601 UTC，与规格里的 `installedAt` 同格式 */
        fun timestamp(): String {
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            return format.format(Date())
        }

        /** 大文件也不吃内存：64 KB 一块流式计算 */
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val bytes = digest.digest()
            val hex = StringBuilder(bytes.size * 2)
            for (b in bytes) hex.append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF])
            return hex.toString()
        }

        private val HEX = "0123456789abcdef".toCharArray()

        /**
         * 文件名清洗：只用字母 / 数字（含中日韩）/ `-` `_` `.`，其余换成 `-`。
         *
         * 这个名字同时是三样东西：磁盘上的文件名、RIME 用户目录里的 `<language>.gram`、
         * 写进 YAML 的 `grammar/language`。带空格或冒号会让 YAML 与路径同时出问题。
         */
        fun sanitizeFileName(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val builder = StringBuilder()
            for (ch in base) {
                if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.') {
                    builder.append(ch)
                } else if (builder.isNotEmpty() && builder.last() != '-') {
                    builder.append('-')
                }
            }
            var name = builder.toString().trim('-', '.', '_')
            if (name.isEmpty()) name = "grammar"
            if (name.length > MAX_NAME_LENGTH) name = name.take(MAX_NAME_LENGTH)
            if (!name.endsWith(WanwenSpec.GRAMMAR_EXTENSION)) name += WanwenSpec.GRAMMAR_EXTENSION
            return name
        }

        private const val MAX_NAME_LENGTH = 64
    }
}
