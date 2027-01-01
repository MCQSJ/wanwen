/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.net.GitHubMirror
import com.osfans.trime.wanwen.net.UpdateHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 扩展专题词库市场条目（对应 `MCQSJ/wanwen-dicts` Release `store-dicts-manifest.json`） */
data class DictStoreItem(
    val id: String,
    val name: String,
    val dictName: String,
    val category: String,
    val description: String,
    val version: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
    val entryCount: Int = 0,
)

/** 本机已安装的词库市场条目记录（持久化于 `filesDir/dict_store_installed.json`） */
data class DictStoreRecord(
    val id: String,
    val dictName: String,
    val version: String,
    val sha256: String,
    val installedAt: Long,
)

/** 纯 Kotlin 扩展专题词库市场清单解析与校验（严禁 import android.*） */
object DictStoreLogic {
    private val SAFE_DICT_NAME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$")
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    fun isValidDictName(raw: String): Boolean {
        val clean = raw.trim()
        if (!SAFE_DICT_NAME_REGEX.matches(clean)) return false
        if (clean.contains("..")) return false
        val normalized = DictFileBuilder.normalizeDictName(clean)
        if (normalized.isEmpty()) return false
        return normalized !in DictFileBuilder.RESERVED_BUILTIN_NAMES
    }

    fun isValidSha256(raw: String): Boolean = SHA256_REGEX.matches(raw.trim().lowercase())

    fun parseManifestJson(jsonText: String): List<DictStoreItem> {
        val root = runCatching { Json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull() ?: return emptyList()
        val array = root["items"] as? JsonArray ?: return emptyList()
        val out = ArrayList<DictStoreItem>(array.size)
        for (i in 0 until array.size) {
            val obj = array[i] as? JsonObject ?: continue
            fun str(key: String, def: String = ""): String =
                (obj[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: def
            val id = str("id")
            val name = str("name", id)
            val dictName = str("dict_name").ifBlank { str("dictName") }
            val category = str("category", "通用扩展")
            val description = str("description")
            val version = str("version")
            val url = str("url")
            val sha256 = str("sha256").lowercase()
            val sizeBytes = (obj["size_bytes"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0L) ?: 0L
            val entryCount = (obj["entry_count"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
            if (id.isEmpty() || name.isEmpty() || dictName.isEmpty()) continue
            if (!isValidDictName(dictName)) continue
            if (!url.lowercase().startsWith("https://")) continue
            if (DictUpdateManager.validateSubscriptionUrl(url).isFailure) continue
            if (!isValidSha256(sha256)) continue
            out +=
                DictStoreItem(
                    id = id,
                    name = name,
                    dictName = dictName,
                    category = category,
                    description = description,
                    version = version,
                    url = url,
                    sha256 = sha256,
                    sizeBytes = sizeBytes,
                    entryCount = entryCount,
                )
        }
        return out
    }

    fun isUpdateAvailable(
        item: DictStoreItem,
        installed: DictStoreRecord?,
    ): Boolean {
        if (installed == null) return false
        return AssetVersionLogic.isRemoteNewer(
            remoteVersion = item.version,
            localVersion = installed.version,
            remoteSha = item.sha256,
            localSha = installed.sha256,
        )
    }
}

/**
 * 扩展专题词库市场管理器（复用 `MCQSJ/wanwen-dicts` + `GitHubMirror` + 离线总开关门控）。
 *
 * 市场安装的扩展词库落在 `DictManager.customDir()`，与本地导入词库统一启停/删除，
 * 并通过 `filesDir/dict_store_installed.json` 独立跟踪版本号与 SHA-256。
 */
object DictStoreManager {
    private val lock = Any()
    private const val INSTALLED_FILE = "dict_store_installed.json"
    private const val MAX_MANIFEST_BYTES = 1024 * 1024
    private const val USER_AGENT = "WanwenIME-DictStore/1.0"

    fun fetchCatalog(context: Context): Result<List<DictStoreItem>> =
        runCatching {
            val app = context.applicationContext
            val settings = WanwenSettings(app)
            if (!settings.onlineFeaturesEnabled) {
                error("当前处于纯离线模式，请先开启在线功能")
            }
            val url =
                GitHubMirror.rewriteUrl(
                    GitHubMirror.DICT_STORE_MANIFEST_URL,
                    settings.githubMirrorMode,
                    settings.githubMirrorCustomUrl,
                )
            val json = UpdateHttpClient.fetchTextHttps(url, MAX_MANIFEST_BYTES, USER_AGENT)
            DictStoreLogic.parseManifestJson(json)
        }

    fun installedItems(context: Context): Map<String, DictStoreRecord> {
        val file = File(context.applicationContext.filesDir, INSTALLED_FILE)
        if (!file.isFile) return emptyMap()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val out = LinkedHashMap<String, DictStoreRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val dictName = obj.optString("dictName", "").trim()
                if (dictName.isEmpty()) continue
                out[dictName] =
                    DictStoreRecord(
                        id = obj.optString("id", dictName),
                        dictName = dictName,
                        version = obj.optString("version", ""),
                        sha256 = obj.optString("sha256", ""),
                        installedAt = obj.optLong("installedAt", 0L),
                    )
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun installOrUpdate(
        context: Context,
        item: DictStoreItem,
        deferDeploy: Boolean = false,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<String> =
        runCatching {
            val app = context.applicationContext
            val settings = WanwenSettings(app)
            if (!settings.onlineFeaturesEnabled) {
                error("当前处于纯离线模式，请先开启在线功能")
            }
            if (!DictStoreLogic.isValidDictName(item.dictName)) {
                error("词库名称不合法或与内置词库冲突：${item.dictName}")
            }
            if (!item.url.lowercase().startsWith("https://") || !DictStoreLogic.isValidSha256(item.sha256)) {
                error("词库元数据不安全，已拒绝安装")
            }
            val dir = DictManager.customDir(app).apply { mkdirs() }
            val requiredBytes = maxOf(item.sizeBytes, 2L * 1024 * 1024) * 2 + 16L * 1024 * 1024
            if (!UpdateHttpClient.hasEnoughStorage(dir, requiredBytes)) {
                error("设备可用存储空间不足，无法下载词库")
            }
            val partFile = File(dir, ".store-${item.dictName}-${System.nanoTime()}.part")
            try {
                val url =
                    GitHubMirror.rewriteUrl(
                        item.url,
                        settings.githubMirrorMode,
                        settings.githubMirrorCustomUrl,
                    )
                val actualSha =
                    UpdateHttpClient.streamDownloadWithSha256(
                        startUrl = url,
                        target = partFile,
                        expectedSize = item.sizeBytes,
                        maxBytes = DictManager.MAX_IMPORT_BYTES,
                        userAgent = USER_AGENT,
                        onProgress = onProgress,
                    )
                if (!actualSha.equals(item.sha256, ignoreCase = true)) {
                    error("词库 SHA-256 校验失败，已拒绝安装")
                }
                val rawText = partFile.readText(Charsets.UTF_8)
                DictUpdateManager.validateRemoteDictContent("${item.dictName}${DictFileBuilder.DICT_SUFFIX}", rawText)
                    .getOrThrow()
                val prepared =
                    DictFileBuilder.prepareImport(
                        fileName = "${item.dictName}${DictFileBuilder.DICT_SUFFIX}",
                        rawText = rawText,
                        existing = emptySet(),
                    ).getOrThrow()
                val target = File(dir, "${item.dictName}${DictFileBuilder.DICT_SUFFIX}")
                synchronized(lock) {
                    val backupFile =
                        if (target.isFile) {
                            File(dir, ".${target.name}.bak-${System.nanoTime()}").also { bak ->
                                target.copyTo(bak, overwrite = true)
                            }
                        } else {
                            null
                        }
                    val tmp = File.createTempFile("store-", ".tmp", dir)
                    try {
                        tmp.writeText(prepared.text, Charsets.UTF_8)
                        if (!tmp.renameTo(target)) {
                            if (target.exists()) target.delete()
                            if (!tmp.renameTo(target)) error("无法写入词库文件：${item.dictName}")
                        }
                    } finally {
                        if (tmp.exists()) tmp.delete()
                    }
                    val prevEnabled =
                        ConfigEngine.mutate(app, regenerate = true) { cfg ->
                            val existed = cfg.dictCustom.containsKey(item.dictName)
                            val old = cfg.dictCustom[item.dictName]
                            cfg.putCustomDict(item.dictName, true)
                            existed to old
                        }
                    if (!deferDeploy) {
                        val deploy = DeployRunner.deploy(app)
                        if (deploy.isFailure) {
                            if (backupFile != null && backupFile.exists()) {
                                if (!backupFile.renameTo(target)) {
                                    backupFile.copyTo(target, overwrite = true)
                                    backupFile.delete()
                                }
                            } else {
                                target.delete()
                            }
                            ConfigEngine.mutate(app, regenerate = true) { cfg ->
                                val (existed, old) = prevEnabled
                                if (existed && old != null) cfg.dictCustom[item.dictName] = old
                                else cfg.dictCustom.remove(item.dictName)
                            }
                            throw deploy.exceptionOrNull() ?: IllegalStateException("词库部署失败")
                        }
                    }
                    backupFile?.delete()
                    val current = installedItems(app).toMutableMap()
                    current[item.dictName] =
                        DictStoreRecord(
                            id = item.id,
                            dictName = item.dictName,
                            version = item.version,
                            sha256 = actualSha.lowercase(),
                            installedAt = System.currentTimeMillis(),
                        )
                    writeInstalled(app, current.values.toList())
                }
                item.name
            } finally {
                partFile.delete()
            }
        }

    fun uninstall(
        context: Context,
        dictName: String,
    ): Result<Unit> =
        runCatching {
            val app = context.applicationContext
            DictManager.deleteCustom(app, dictName).getOrThrow()
            synchronized(lock) {
                val current = installedItems(app).toMutableMap()
                if (current.remove(dictName) != null) {
                    writeInstalled(app, current.values.toList())
                }
            }
        }

    private fun writeInstalled(
        context: Context,
        records: List<DictStoreRecord>,
    ) {
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("dictName", r.dictName)
                    put("version", r.version)
                    put("sha256", r.sha256)
                    put("installedAt", r.installedAt)
                },
            )
        }
        val file = File(context.applicationContext.filesDir, INSTALLED_FILE)
        val tmp = File.createTempFile("store-idx-", ".tmp", file.parentFile)
        try {
            tmp.writeText(arr.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
