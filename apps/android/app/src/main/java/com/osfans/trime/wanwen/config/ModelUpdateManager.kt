/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import android.net.Uri
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.net.GitHubMirror
import com.osfans.trime.wanwen.net.UpdateHttpClient
import com.osfans.trime.wanwen.plugins.GrammarPluginManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File

/** 语法模型在线更新条目（对应 `MCQSJ/wanwen-dicts` Release `models-manifest.json`） */
data class ModelUpdateItem(
    val id: String,
    val name: String,
    val language: String,
    val version: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long = 0L,
    val minAppVersionCode: Int = 1,
    val changelog: String = "",
    val description: String = "",
    val category: String = "",
)

/** 纯 Kotlin 语法模型清单解析与版本比较逻辑（JVM 单测直接覆盖） */
object ModelUpdateLogic {
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    fun parseManifestJson(jsonText: String): List<ModelUpdateItem> {
        val root = runCatching { Json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull() ?: return emptyList()
        val array = root["models"] as? JsonArray ?: return emptyList()
        val out = ArrayList<ModelUpdateItem>(array.size)
        for (i in 0 until array.size) {
            val obj = array[i] as? JsonObject ?: continue
            fun str(key: String, def: String = ""): String =
                (obj[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: def
            val id = str("id")
            val name = str("name", id)
            val language = str("language")
            val version = str("version")
            val url = str("url")
            val sha = str("sha256").lowercase()
            val sizeBytes = (obj["size_bytes"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0L) ?: 0L
            val minAppVersion = (obj["min_app_version_code"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(1) ?: 1
            val changelog = str("changelog")
            val description = str("description")
            val category = str("category")
            if (id.isEmpty() || name.isEmpty() || language.isEmpty()) continue
            if (!url.lowercase().startsWith("https://")) continue
            if (!SHA256_REGEX.matches(sha)) continue
            out +=
                ModelUpdateItem(
                    id = id,
                    name = name,
                    language = language,
                    version = version,
                    url = url,
                    sha256 = sha,
                    sizeBytes = sizeBytes,
                    minAppVersionCode = minAppVersion,
                    changelog = changelog,
                    description = description,
                    category = category,
                )
        }
        return out
    }

    fun isUpdateAvailable(
        item: ModelUpdateItem,
        installedSha256s: Set<String>,
        currentAppVersionCode: Int,
    ): Boolean =
        currentAppVersionCode >= item.minAppVersionCode &&
            item.sha256.lowercase() !in installedSha256s.map { it.lowercase() }.toSet()

    /** 带本地版本比对的重载：防止云端旧版模型误报可更新或倒退覆盖随包新版 */
    fun isUpdateAvailable(
        item: ModelUpdateItem,
        installedSha256s: Set<String>,
        installedVersions: Map<String, String>,
        currentAppVersionCode: Int,
    ): Boolean {
        if (currentAppVersionCode < item.minAppVersionCode) return false
        val lowerShas = installedSha256s.map { it.lowercase() }.toSet()
        if (item.sha256.lowercase() in lowerShas) return false
        val localVer = installedVersions[item.language].orEmpty().ifBlank { installedVersions[item.id].orEmpty() }
        if (localVer.isNotBlank() && item.version.isNotBlank()) {
            return AssetVersionLogic.compareVersions(item.version, localVer) > 0
        }
        // 异名模型（如并存的旧版轻量模型）：仅当远端版本严格高于本地已装最高版本时才提示更新，避免倒退误报
        val maxInstalledVer =
            installedVersions.values
                .filter { it.isNotBlank() }
                .maxWithOrNull { a, b -> AssetVersionLogic.compareVersions(a, b) }
        if (!maxInstalledVer.isNullOrBlank() && item.version.isNotBlank()) {
            return AssetVersionLogic.compareVersions(item.version, maxInstalledVer) > 0
        }
        return true
    }
}

/** 语法模型 `.gram` / `.zip` 在线更新器：受 `onlineFeaturesEnabled` 门控并走 `GitHubMirror` */
object ModelUpdateManager {
    private const val MODEL_UPDATES_DIR = "model_updates"
    private const val BUNDLED_GRAM_ASSET = "models/wanwen-distill-v81-gold-zh-hans.gram"
    private const val MAX_MANIFEST_BYTES = 1024 * 1024
    private const val MAX_MODEL_BYTES = 512L * 1024 * 1024
    private const val USER_AGENT = "WanwenIME-ModelUpdater/1.0"

    @Volatile
    private var cachedBundledSha: String? = null

    /**
     * 获取已具备的模型 SHA-256 集合：
     * 包含已导入的模型条目，并始终包含随包内置模型资产哈希，避免新安装首启动未完成导入时误报「有更新」。
     */
    fun installedModelSha256s(context: Context): Set<String> {
        val app = context.applicationContext
        val out = LinkedHashSet<String>()
        runCatching { GrammarPluginManager(app).grammarEntries() }
            .getOrDefault(emptyList())
            .forEach { entry ->
                val sha = entry.sha256.trim().lowercase()
                if (sha.isNotEmpty()) out += sha
            }
        bundledAssetSha256(app)?.let { out += it }
        return out
    }

    /** 返回已安装模型（含随包内置）按 language/id 索引的版本映射，用于防旧版误报可更新 */
    fun installedModelVersions(context: Context): Map<String, String> {
        val app = context.applicationContext
        val bundledVer = DictUpdateManager.bundledVersions(app).modelVersion
        val out = LinkedHashMap<String, String>()
        runCatching { GrammarPluginManager(app).grammarEntries() }
            .getOrDefault(emptyList())
            .forEach { entry ->
                val lang = entry.file.substringAfterLast('/').removeSuffix(".gram")
                val ver =
                    entry.version.ifBlank {
                        if (entry.source == com.osfans.trime.wanwen.plugins.PluginStore.SOURCE_BUILTIN) bundledVer else ""
                    }
                if (ver.isNotBlank()) {
                    if (lang.isNotBlank()) out[lang] = ver
                    out[entry.id] = ver
                }
            }
        val bundledFile = DictUpdateManager.bundledVersions(app).modelFile
        if (bundledFile.isNotBlank() && bundledVer.isNotBlank()) {
            out.putIfAbsent(bundledFile.removeSuffix(".gram"), bundledVer)
        }
        return out
    }

    private fun bundledAssetSha256(app: Context): String? {
        cachedBundledSha?.let { return it }
        return runCatching {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            app.assets.open(BUNDLED_GRAM_ASSET).use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }.also { cachedBundledSha = it }
        }.getOrNull()
    }

    fun modelUpdatesDir(context: Context): File =
        File(context.applicationContext.cacheDir, MODEL_UPDATES_DIR).apply { mkdirs() }

    /** 启动时静默清理中断遗留的模型临时下载文件 */
    fun cleanupStaleDownloads(context: Context) {
        runCatching {
            val dir = File(context.applicationContext.cacheDir, MODEL_UPDATES_DIR)
            if (!dir.isDirectory) return
            dir.listFiles()?.forEach { file ->
                if (file.isFile && (file.name.endsWith(".gram") || file.name.endsWith(".zip") || file.name.endsWith(".part"))) {
                    file.delete()
                }
            }
        }
    }

    fun checkLatest(context: Context): Result<List<ModelUpdateItem>> =
        runCatching {
            val app = context.applicationContext
            val settings = WanwenSettings(app)
            if (!settings.onlineFeaturesEnabled) {
                error("当前处于纯离线模式，请先开启在线功能")
            }
            val url =
                GitHubMirror.rewriteUrl(
                    GitHubMirror.MODEL_UPDATE_MANIFEST_URL,
                    settings.githubMirrorMode,
                    settings.githubMirrorCustomUrl,
                )
            val json = UpdateHttpClient.fetchTextHttps(url, MAX_MANIFEST_BYTES, USER_AGENT)
            ModelUpdateLogic.parseManifestJson(json)
        }

    fun downloadAndInstall(
        context: Context,
        item: ModelUpdateItem,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<String> =
        runCatching {
            val app = context.applicationContext
            val settings = WanwenSettings(app)
            if (!settings.onlineFeaturesEnabled) {
                error("当前处于纯离线模式，请先开启在线功能")
            }
            val ext = if (item.url.lowercase().substringBefore('?').endsWith(".zip")) ".zip" else ".gram"
            val dir = modelUpdatesDir(app)
            val requiredBytes = maxOf(item.sizeBytes, 16L * 1024 * 1024) * 2 + 32L * 1024 * 1024
            if (!UpdateHttpClient.hasEnoughStorage(dir, requiredBytes)) {
                error("设备可用存储空间不足，无法下载语法模型")
            }
            val safeId = item.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val file = File(dir, "$safeId$ext")
            val partFile = File(dir, "$safeId$ext.part")
            if (partFile.exists()) partFile.delete()
            if (file.exists()) file.delete()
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
                        maxBytes = MAX_MODEL_BYTES,
                        userAgent = USER_AGENT,
                        onProgress = onProgress,
                    )
                if (!actualSha.equals(item.sha256, ignoreCase = true)) {
                    error("模型 SHA-256 校验失败，已拒绝安装")
                }
                if (!partFile.renameTo(file)) {
                    partFile.copyTo(file, overwrite = true)
                    partFile.delete()
                }
                val manager = GrammarPluginManager(app)
                val imported = manager.importFrom(Uri.fromFile(file), "${item.language}$ext")
                val rawEntry = imported.entry ?: error(imported.error ?: "模型导入失败")
                val entry =
                    if (item.version.isNotBlank()) {
                        rawEntry.copy(version = item.version).also { manager.store.update(it) }
                    } else {
                        rawEntry
                    }
                val enabled = manager.enable(entry)
                if (!enabled.ok) error(enabled.error ?: "模型启用失败")
                entry.name
            } finally {
                partFile.delete()
                file.delete()
            }
        }
}
