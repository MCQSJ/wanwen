/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import com.osfans.trime.wanwen.WanwenImeService
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.predict.BuiltinWordNextSource
import com.osfans.trime.wanwen.predict.BuiltinWordPairNextSource
import com.osfans.trime.wanwen.predict.PunctProbsPredictionSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

/** 用户自定义远程词库订阅条目（落在 `filesDir/dict_subscriptions.json`） */
data class DictSubscription(
    val dictName: String,
    val url: String,
    val etag: String = "",
    val lastSyncedAt: Long = 0L,
    val lastError: String? = null,
)

/** 内置在线更新清单中的单条词库资产（仅限基础词库、自带扩展词库、通用联想词库，绝不覆盖个人词库） */
data class BuiltinUpdateItem(
    val id: String,
    val category: String,
    val title: String,
    val targetRelPath: String,
    val url: String,
    val sha256: String,
    val version: String,
    val sizeBytes: Long = 0L,
)

/** 一次词库检查/更新的结果汇总 */
data class DictUpdateSummary(
    val checkedAt: Long,
    val builtinUpdated: List<String>,
    val builtinUpToDate: Int,
    val subscriptionUpdated: List<String>,
    val subscriptionFailed: Map<String, String>,
    val manifestError: String? = null,
) {
    val totalUpdated: Int get() = builtinUpdated.size + subscriptionUpdated.size
}

/**
 * 词库在线更新与自定义词库订阅引擎：
 *
 * 1. **内置词库在线更新**：仅覆盖白名单内的内置基础词库、自带扩展词库与通用联想词库（`word-next.tsv`），
 *    不包含个人学习词库（`.userdb`）和用户本地自定义词库；通过清单 SHA-256 校验与原子写入落盘，
 *    失败时自动回滚并保持旧词库可用。
 * 2. **自定义词库 URL 订阅**：允许用户输入 HTTP(S) 词库订阅地址，严格限制纯词库文本（拦截 `.lua` / `.schema.yaml`），
 *    支持 `ETag` / `If-None-Match` 增量拉取、原子替换与部署失败回滚。
 */
object DictUpdateManager {
    private val lock = Any()
    private val updateInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    private const val SUBSCRIPTIONS_FILE = "dict_subscriptions.json"
    private const val BUILTIN_STATE_FILE = "dict_builtin_ota.json"
    private const val BUNDLED_VERSIONS_ASSET = "shared/bundled-versions.json"
    private const val DATA_CHECKSUMS_ASSET = "checksums.json"
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_MANIFEST_BYTES = 1024 * 1024
    private const val MAX_REDIRECTS = 5
    private const val USER_AGENT = "WanwenIME-DictUpdater/1.0"

    @Volatile
    private var cachedBundledVersions: BundledVersions? = null

    @Volatile
    private var cachedChecksums: Map<String, String>? = null

    private data class OtaRecord(
        val key: String,
        val sha256: String,
        val version: String,
        val updatedAt: Long,
        val target: String,
    )

    /** 禁止出现在订阅 URL 路径中的危险后缀（只允许纯词库，不拉取脚本或方案） */
    private val FORBIDDEN_URL_SUFFIXES =
        listOf(".lua", ".schema.yaml", ".schema.yml", ".apk", ".so", ".jar", ".dex", ".sh", ".exe", ".zip")

    /** 允许内置 OTA 写入的目标相对路径白名单（防止清单越权写任意路径或污染个人词库） */
    private val ALLOWED_BUILTIN_TARGETS: Set<String> =
        buildSet {
            for (core in DictFileBuilder.CORE_TABLES) {
                if (core.dictName != "custom_simple") {
                    add("${DictFileBuilder.DIR_RIME}/${DictFileBuilder.DIR_DICTS}/${core.dictName}${DictFileBuilder.DICT_SUFFIX}")
                }
            }
            for (ext in DictFileBuilder.BUILTIN_EXTENSIONS) {
                add("${DictFileBuilder.DIR_RIME}/${DictFileBuilder.DIR_DICTS}/${ext.dictName}${DictFileBuilder.DICT_SUFFIX}")
            }
            add(BuiltinWordNextSource.OTA_REL_PATH)
        }

    // ---- 纯函数校验与解析（JVM 单测直接覆盖）----

    /** 校验订阅地址：仅允许合法 HTTP(S) URL，且路径不得指向脚本/方案/二进制文件 */
    fun validateSubscriptionUrl(rawUrl: String): Result<String> =
        runCatching {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) throw IllegalArgumentException("请输入订阅地址")
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "https" && scheme != "http") {
                throw IllegalArgumentException("仅支持 http 或 https 订阅地址")
            }
            if (uri.host.isNullOrBlank()) {
                throw IllegalArgumentException("订阅地址缺少有效域名")
            }
            val lowerPath = (uri.path ?: "").lowercase()
            val forbidden = FORBIDDEN_URL_SUFFIXES.firstOrNull { lowerPath.endsWith(it) }
            if (forbidden != null) {
                throw IllegalArgumentException("仅支持纯词库文件（.dict.yaml / .txt），不支持 $forbidden")
            }
            trimmed
        }

    /** 校验远程拉取的纯词库内容：拦截 Lua 脚本与 Rime 方案文件 */
    fun validateRemoteDictContent(
        fileName: String,
        content: String,
    ): Result<Unit> =
        runCatching {
            if (content.isBlank()) throw IllegalArgumentException("远程词库内容为空")
            val lowerName = fileName.lowercase()
            if (lowerName.endsWith(".lua") || lowerName.endsWith(".schema.yaml") || lowerName.endsWith(".schema.yml")) {
                throw IllegalArgumentException("仅支持纯词库文件，已拒绝脚本或方案文件：$fileName")
            }
            val headLines =
                content.lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .take(30)
                    .toList()
            if (headLines.isEmpty()) throw IllegalArgumentException("远程词库没有有效词条")
            val looksLikeLua =
                headLines.any {
                    it.startsWith("local ") ||
                        it.startsWith("function ") ||
                        it.startsWith("return function")
                }
            if (looksLikeLua) {
                throw IllegalArgumentException("检测到脚本内容，自定义订阅仅允许纯词库文本")
            }
            val looksLikeSchema =
                headLines.any { it == "schema:" || it.startsWith("schema_id:") } &&
                    headLines.any { it == "engine:" || it == "switches:" }
            if (looksLikeSchema) {
                throw IllegalArgumentException("检测到 Rime 方案配置，自定义订阅仅允许纯词库文本")
            }
            Unit
        }

    /** 解析内置词库在线更新清单，只放行白名单内的目标路径 */
    fun parseManifestJson(jsonText: String): List<BuiltinUpdateItem> {
        val root = Json.parseToJsonElement(jsonText) as? JsonObject ?: return emptyList()
        val array = root["items"] as? JsonArray ?: return emptyList()
        val out = ArrayList<BuiltinUpdateItem>(array.size)
        for (i in 0 until array.size) {
            val obj = array[i] as? JsonObject ?: continue
            fun str(key: String, def: String = ""): String =
                (obj[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: def
            val id = str("id")
            val category = str("category").lowercase()
            val title = str("title", id)
            val target = str("target").replace('\\', '/').trimStart('/')
            val url = str("url")
            val sha256 = str("sha256").lowercase()
            val version = str("version")
            val sizeBytes = (obj["size_bytes"] as? JsonPrimitive)?.longOrNull?.coerceAtLeast(0L) ?: 0L
            if (id.isEmpty() || url.isEmpty() || target.isEmpty()) continue
            if (target.contains("..")) continue
            if (target !in ALLOWED_BUILTIN_TARGETS) continue
            if (category !in setOf("base", "ext", "predict")) continue
            // 内置 OTA 强制 HTTPS 且强制非空 64 位 SHA-256，防止中间人篡改词库
            if (!url.lowercase().startsWith("https://")) continue
            if (validateSubscriptionUrl(url).isFailure) continue
            if (!isValidSha256Hex(sha256)) continue
            out += BuiltinUpdateItem(id, category, title, target, url, sha256, version, sizeBytes)
        }
        return out
    }

    fun isValidSha256Hex(raw: String): Boolean {
        val clean = raw.trim().lowercase()
        return clean.length == 64 && clean.all { it in '0'..'9' || it in 'a'..'f' }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append("%02x".format(b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun isSha256Match(
        bytes: ByteArray,
        expectedHex: String,
    ): Boolean {
        val clean = expectedHex.trim().lowercase()
        // 空或非法的预期哈希一律拒绝，绝不允许空 sha256 绕过完整性校验
        if (!isValidSha256Hex(clean)) return false
        return sha256Hex(bytes) == clean
    }

    fun inferFileNameFromUrl(rawUrl: String): String {
        val path = runCatching { URI(rawUrl).path }.getOrNull().orEmpty()
        val leaf = path.substringAfterLast('/').trim()
        return if (leaf.isNotEmpty()) leaf else "remote_dict.dict.yaml"
    }

    // ---- 订阅持久化 ----

    fun listSubscriptions(context: Context): List<DictSubscription> {
        val file = File(context.applicationContext.filesDir, SUBSCRIPTIONS_FILE)
        if (!file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("dictName", "").trim()
                    val url = obj.optString("url", "").trim()
                    if (name.isEmpty() || url.isEmpty()) continue
                    add(
                        DictSubscription(
                            dictName = name,
                            url = url,
                            etag = obj.optString("etag", ""),
                            lastSyncedAt = obj.optLong("lastSyncedAt", 0L),
                            lastError = obj.optString("lastError", "").ifBlank { null },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun findSubscription(
        context: Context,
        dictName: String,
    ): DictSubscription? = listSubscriptions(context).firstOrNull { it.dictName == dictName }

    fun saveSubscription(
        context: Context,
        sub: DictSubscription,
    ) {
        synchronized(lock) {
            val current = listSubscriptions(context).filterNot { it.dictName == sub.dictName } + sub
            writeSubscriptions(context, current)
        }
    }

    fun removeSubscription(
        context: Context,
        dictName: String,
    ) {
        synchronized(lock) {
            val current = listSubscriptions(context).filterNot { it.dictName == dictName }
            writeSubscriptions(context, current)
        }
    }

    private fun writeSubscriptions(
        context: Context,
        list: List<DictSubscription>,
    ) {
        val arr = JSONArray()
        list.forEach { sub ->
            arr.put(
                JSONObject().apply {
                    put("dictName", sub.dictName)
                    put("url", sub.url)
                    put("etag", sub.etag)
                    put("lastSyncedAt", sub.lastSyncedAt)
                    if (!sub.lastError.isNullOrBlank()) put("lastError", sub.lastError)
                },
            )
        }
        val file = File(context.applicationContext.filesDir, SUBSCRIPTIONS_FILE)
        atomicWrite(file, arr.toString(2).toByteArray(Charsets.UTF_8))
    }

    // ---- 自定义词库订阅拉取 ----

    /** 新增远程词库订阅并立即导入部署 */
    fun subscribeAndImport(
        context: Context,
        rawUrl: String,
        customName: String? = null,
    ): Result<DictSubscription> =
        runCatching {
            if (!WanwenSettings(context.applicationContext).onlineFeaturesEnabled) {
                error("当前处于纯离线模式，请先开启在线功能")
            }
            val url = validateSubscriptionUrl(rawUrl).getOrThrow()
            val response = httpGet(url, etag = null, maxBytes = DictManager.MAX_IMPORT_BYTES.toInt())
            val bytes = response.bytes ?: throw IllegalStateException("远程未返回词库内容")
            val text = bytes.toString(Charsets.UTF_8)
            val rawCustom = customName?.trim().takeIf { !it.isNullOrBlank() }
            val inferredFromUrl = inferFileNameFromUrl(url)
            val inferredName =
                if (rawCustom != null) {
                    val lowerCustom = rawCustom.lowercase()
                    if (lowerCustom.endsWith(".dict.yaml") || lowerCustom.endsWith(".txt")) {
                        rawCustom
                    } else {
                        val ext = if (inferredFromUrl.lowercase().endsWith(".txt")) ".txt" else DictFileBuilder.DICT_SUFFIX
                        rawCustom + ext
                    }
                } else {
                    inferredFromUrl
                }
            validateRemoteDictContent(inferredName, text).getOrThrow()
            val existing = DictFileBuilder.customDictNames(DictManager.baseDir(context)).toSet()
            val prepared = DictFileBuilder.prepareImport(inferredName, text, existing).getOrThrow()
            DictManager.commitImport(context, prepared).getOrThrow()
            val sub =
                DictSubscription(
                    dictName = prepared.dictName,
                    url = url,
                    etag = response.etag.orEmpty(),
                    lastSyncedAt = System.currentTimeMillis(),
                    lastError = null,
                )
            saveSubscription(context, sub)
            sub
        }

    /** 拉取单条已订阅的自定义词库；返回 true 表示有更新（当 deferDeploy=false 时已完成部署），false 表示远程未变化 */
    fun syncSubscription(
        context: Context,
        dictName: String,
        deferDeploy: Boolean = false,
    ): Result<Boolean> =
        runCatching {
            if (!WanwenSettings(context.applicationContext).onlineFeaturesEnabled) {
                error("当前处于纯离线模式，请先开启在线功能")
            }
            val sub = findSubscription(context, dictName) ?: throw IllegalStateException("未找到词库订阅：$dictName")
            val url = validateSubscriptionUrl(sub.url).getOrThrow()
            val response =
                try {
                    httpGet(url, etag = sub.etag.ifBlank { null }, maxBytes = DictManager.MAX_IMPORT_BYTES.toInt())
                } catch (error: Throwable) {
                    saveSubscription(context, sub.copy(lastError = error.message ?: "网络请求失败"))
                    throw error
                }
            val now = System.currentTimeMillis()
            if (response.notModified) {
                saveSubscription(context, sub.copy(lastSyncedAt = now, lastError = null))
                return@runCatching false
            }
            val bytes = response.bytes ?: throw IllegalStateException("远程未返回词库内容")
            val text = bytes.toString(Charsets.UTF_8)
            validateRemoteDictContent(inferFileNameFromUrl(url), text).getOrThrow()
            val prepared =
                DictFileBuilder.prepareImport(
                    fileName = "${sub.dictName}${DictFileBuilder.DICT_SUFFIX}",
                    rawText = text,
                    existing = emptySet(),
                ).getOrThrow()
            val target = File(DictManager.customDir(context), "${sub.dictName}${DictFileBuilder.DICT_SUFFIX}")
            val prevBytes = if (target.isFile) target.readBytes() else null
            if (prevBytes != null && prevBytes.toString(Charsets.UTF_8) == prepared.text) {
                saveSubscription(
                    context,
                    sub.copy(etag = response.etag ?: sub.etag, lastSyncedAt = now, lastError = null),
                )
                return@runCatching false
            }
            synchronized(lock) {
                atomicWrite(target, prepared.text.toByteArray(Charsets.UTF_8))
                ConfigEngine.regenerate(context)
                if (!deferDeploy) {
                    val deploy = DeployRunner.deploy(context)
                    if (deploy.isFailure) {
                        if (prevBytes != null) atomicWrite(target, prevBytes) else target.delete()
                        ConfigEngine.regenerate(context)
                        val err = deploy.exceptionOrNull()?.message ?: "部署失败"
                        saveSubscription(context, sub.copy(lastError = err))
                        throw deploy.exceptionOrNull() ?: IllegalStateException(err)
                    }
                }
            }
            saveSubscription(
                context,
                sub.copy(
                    etag = response.etag ?: sub.etag,
                    lastSyncedAt = now,
                    lastError = null,
                ),
            )
            true
        }

    // ---- 统一检查与更新（内置词库 + 通用联想词库 + 订阅词库）----

    /**
     * 检查并应用更新：
     * - 覆盖内置基础词库、自带扩展词库与通用联想词库（`word-next.tsv`）；
     * - 当 `includeSubscriptions = true` 时一并同步用户主动添加的远程订阅词库；
     * - 绝不触碰个人词库（`.userdb`）与未订阅的本地自定义词库。
     */
    fun checkAndApplyUpdates(
        context: Context,
        includeSubscriptions: Boolean = true,
    ): DictUpdateSummary {
        val app = context.applicationContext
        val settings = WanwenSettings(app)
        val now = System.currentTimeMillis()
        if (!settings.onlineFeaturesEnabled) {
            return DictUpdateSummary(
                checkedAt = now,
                builtinUpdated = emptyList(),
                builtinUpToDate = 0,
                subscriptionUpdated = emptyList(),
                subscriptionFailed = emptyMap(),
                manifestError = "当前处于纯离线模式，请先开启在线功能",
            )
        }
        if (!updateInFlight.compareAndSet(false, true)) {
            return DictUpdateSummary(
                checkedAt = now,
                builtinUpdated = emptyList(),
                builtinUpToDate = 0,
                subscriptionUpdated = emptyList(),
                subscriptionFailed = emptyMap(),
                manifestError = "词库更新正在进行中，请稍候",
            )
        }
        try {
            return checkAndApplyUpdatesLocked(app, settings, now, includeSubscriptions)
        } finally {
            updateInFlight.set(false)
        }
    }

    private fun checkAndApplyUpdatesLocked(
        app: Context,
        settings: WanwenSettings,
        now: Long,
        includeSubscriptions: Boolean,
    ): DictUpdateSummary {
        val builtinUpdated = ArrayList<String>()
        var builtinUpToDate = 0
        var manifestError: String? = null
        var rimeDictChanged = false
        var wordNextChanged = false
        // 使用同目录临时 .bak 文件备份大词库，避免 readBytes() 全量进堆 OOM
        val backups = LinkedHashMap<File, File?>()
        val rimeUpdatedItems = ArrayList<BuiltinUpdateItem>()
        val prevStateEntries = LinkedHashMap<String, Any?>()
        val bundled = bundledVersions(app)

        val rawManifestUrl = settings.dictUpdateManifestUrl.trim()
        val manifestUrl =
            com.osfans.trime.wanwen.net.GitHubMirror.rewriteUrl(
                rawManifestUrl,
                settings.githubMirrorMode,
                settings.githubMirrorCustomUrl,
            )
        val items =
            if (rawManifestUrl.isNotEmpty()) {
                val manifestResult =
                    runCatching {
                        if (!rawManifestUrl.lowercase().startsWith("https://")) {
                            throw IllegalArgumentException("内置词库更新清单仅支持 HTTPS 地址")
                        }
                        val res = httpGet(manifestUrl, etag = null, maxBytes = MAX_MANIFEST_BYTES, enforceHttps = true)
                        val body = res.bytes?.toString(Charsets.UTF_8) ?: throw IllegalStateException("更新清单为空")
                        parseManifestJson(body)
                    }
                manifestResult.onFailure { error ->
                    manifestError = error.message ?: "无法连接更新源"
                    Timber.w(error, "dict manifest fetch failed: %s", manifestUrl)
                }
                manifestResult.getOrDefault(emptyList())
            } else {
                emptyList()
            }
        val state = readBuiltinState(app)
        for (item in items) {
            val targetFile = resolveBuiltinTarget(app, item.targetRelPath) ?: continue
            val isWordNext = item.targetRelPath == BuiltinWordNextSource.OTA_REL_PATH
            val existingRecord = readOtaRecord(state, item.id) ?: findOtaRecordForTarget(state, item.targetRelPath)
            val currentSha =
                if (targetFile.isFile) {
                    runCatching { sha256File(targetFile) }.getOrDefault("")
                } else if (isWordNext) {
                    runCatching {
                        app.assets.open(BuiltinWordNextSource.ASSET_PATH).use { sha256Stream(it) }
                    }.getOrDefault("")
                } else {
                    existingRecord?.sha256.orEmpty()
                }
            val bundledVer = bundled.versionForTarget(item.targetRelPath)
            val localVer =
                if (targetFile.isFile) {
                    existingRecord?.version.orEmpty().ifBlank { bundledVer }
                } else {
                    bundledVer
                }
            if (!AssetVersionLogic.isRemoteNewer(item.version, localVer, item.sha256, currentSha)) {
                builtinUpToDate++
                continue
            }
            val targetParent = (targetFile.parentFile ?: app.filesDir).apply { mkdirs() }
            val partFile = File(targetParent, ".${targetFile.name}.ota-${System.nanoTime()}.part")
            val requiredBytes = maxOf(item.sizeBytes, 4L * 1024 * 1024) * 2 + 32L * 1024 * 1024
            val download =
                runCatching {
                    if (!com.osfans.trime.wanwen.net.UpdateHttpClient.hasEnoughStorage(targetParent, requiredBytes)) {
                        throw IllegalStateException("设备可用存储空间不足：${item.title}")
                    }
                    val downloadUrl =
                        com.osfans.trime.wanwen.net.GitHubMirror.rewriteUrl(
                            item.url,
                            settings.githubMirrorMode,
                            settings.githubMirrorCustomUrl,
                        )
                    val actualSha =
                        com.osfans.trime.wanwen.net.UpdateHttpClient.streamDownloadWithSha256(
                            startUrl = downloadUrl,
                            target = partFile,
                            expectedSize = item.sizeBytes,
                            maxBytes = DictManager.MAX_IMPORT_BYTES,
                            userAgent = USER_AGENT,
                            onProgress = { _, _ -> },
                        )
                    if (!actualSha.equals(item.sha256, ignoreCase = true)) {
                        throw IllegalStateException("校验失败：${item.title}")
                    }
                    actualSha.lowercase()
                }
            val actualSha = download.getOrNull()
            if (actualSha == null) {
                partFile.delete()
                Timber.w(download.exceptionOrNull(), "builtin dict download failed: %s", item.id)
                continue
            }
            try {
                synchronized(lock) {
                    if (!isWordNext && !backups.containsKey(targetFile)) {
                        backups[targetFile] =
                            if (targetFile.isFile) {
                                File(targetFile.parentFile, ".${targetFile.name}.bak-${System.nanoTime()}").also { bak ->
                                    targetFile.copyTo(bak, overwrite = true)
                                }
                            } else {
                                null
                            }
                    }
                    if (!prevStateEntries.containsKey(item.id)) {
                        prevStateEntries[item.id] = if (state.has(item.id)) state.opt(item.id) else null
                    }
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }
                }
            } finally {
                if (partFile.exists()) partFile.delete()
            }
            putOtaRecord(state, item.id, actualSha, item.version, now, item.targetRelPath)
            builtinUpdated += item.title
            if (isWordNext) {
                wordNextChanged = true
            } else {
                rimeDictChanged = true
                rimeUpdatedItems += item
            }
        }

        val subUpdated = ArrayList<String>()
        val subFailed = LinkedHashMap<String, String>()
        var subOrStoreChanged = false
        if (includeSubscriptions) {
            for (sub in listSubscriptions(app)) {
                syncSubscription(app, sub.dictName, deferDeploy = true)
                    .onSuccess { changed ->
                        if (changed) {
                            subUpdated += sub.dictName
                            subOrStoreChanged = true
                        }
                    }.onFailure { err -> subFailed[sub.dictName] = err.message ?: "更新失败" }
            }
            val storeInstalled = DictStoreManager.installedItems(app)
            if (storeInstalled.isNotEmpty()) {
                DictStoreManager.fetchCatalog(app).onSuccess { catalog ->
                    for (item in catalog) {
                        val rec = storeInstalled[item.dictName] ?: continue
                        if (!DictStoreLogic.isUpdateAvailable(item, rec)) continue
                        DictStoreManager.installOrUpdate(app, item, deferDeploy = true)
                            .onSuccess {
                                subUpdated += item.name
                                subOrStoreChanged = true
                            }.onFailure { err -> subFailed[item.dictName] = err.message ?: "更新失败" }
                    }
                }
            }
        }

        if (rimeDictChanged || subOrStoreChanged) {
            // 统一闲时门 + 单次部署合流：覆盖内置 OTA、自定义订阅与词库商店更新，绝不在打字中触发编译
            val deferred =
                synchronized(lock) {
                    ConfigEngine.regenerate(app)
                    if (com.osfans.trime.wanwen.WanwenImeService.isKeyboardVisible) {
                        com.osfans.trime.core.data.DataManager.markPendingDictDeploy()
                        com.osfans.trime.wanwen.WanwenImeService.pendingIdleDictDeploy = true
                        true
                    } else {
                        false
                    }
                }
            if (deferred) {
                backups.values.forEach { it?.delete() }
            } else {
                val deploy = DeployRunner.deploy(app)
                if (deploy.isFailure) {
                    if (rimeDictChanged) {
                        // 回滚所有本次更新的 Rime 词库文件及对应 state 哈希
                        synchronized(lock) {
                            for ((file, bakFile) in backups) {
                                if (bakFile != null && bakFile.exists()) {
                                    if (!bakFile.renameTo(file)) {
                                        bakFile.copyTo(file, overwrite = true)
                                        bakFile.delete()
                                    }
                                } else {
                                    file.delete()
                                }
                            }
                            ConfigEngine.regenerate(app)
                        }
                        val failedTitles = rimeUpdatedItems.map { it.title }.toSet()
                        builtinUpdated.removeAll { it in failedTitles }
                        for (failed in rimeUpdatedItems) {
                            val oldEntry = prevStateEntries[failed.id]
                            if (oldEntry != null) state.put(failed.id, oldEntry) else state.remove(failed.id)
                        }
                    }
                    if (subOrStoreChanged) {
                        // 订阅/商店更新已落盘校验通过，保留标记待下次空闲或启动自动补编
                        com.osfans.trime.core.data.DataManager.markPendingDictDeploy()
                        com.osfans.trime.wanwen.WanwenImeService.pendingIdleDictDeploy = true
                    }
                    manifestError =
                        if (rimeDictChanged) {
                            "词库部署失败，已自动回滚"
                        } else {
                            "词库部署失败，将在空闲时重试"
                        }
                } else {
                    backups.values.forEach { it?.delete() }
                }
            }
        }
        if (builtinUpdated.isNotEmpty()) {
            writeBuiltinState(app, state)
        }
        if (wordNextChanged) {
            WanwenImeService.reloadPredictionTables(app)
        }

        settings.dictLastCheckAt = now
        return DictUpdateSummary(
            checkedAt = now,
            builtinUpdated = builtinUpdated,
            builtinUpToDate = builtinUpToDate,
            subscriptionUpdated = subUpdated,
            subscriptionFailed = subFailed,
            manifestError = manifestError,
        )
    }

    /** 通用联想词库是否已有在线更新版本 */
    fun hasOtaWordNext(context: Context): Boolean {
        val file = File(context.applicationContext.filesDir, BuiltinWordNextSource.OTA_REL_PATH)
        return file.isFile && file.length() > 0L
    }

    /** 读取随包资产版本清单（内存缓存） */
    fun bundledVersions(context: Context): BundledVersions {
        cachedBundledVersions?.let { return it }
        val app = context.applicationContext
        val parsed =
            runCatching {
                app.assets.open(BUNDLED_VERSIONS_ASSET).bufferedReader(Charsets.UTF_8).use {
                    AssetVersionLogic.parseBundledVersions(it.readText())
                }
            }.getOrDefault(BundledVersions())
        if (parsed.version.isNotEmpty() || parsed.files.isNotEmpty()) {
            cachedBundledVersions = parsed
        }
        return parsed
    }

    /**
     * 启动对账：新版 App 自带词库/联想版本 >= 已下载的云端 OTA 版本（或旧 OTA 无版本号）时，
     * 清除过期的 `userDir/dicts/` 或 `filesDir/predict/` OTA 覆写文件，干净回切至随包新版。
     * 返回 true 表示有 Rime 词库 OTA 文件被清理，调用方应合流至单次 deploy。
     */
    fun reconcileBundledOverOta(context: Context): Boolean =
        synchronized(lock) {
            val app = context.applicationContext
            val bundled = bundledVersions(app)
            if (bundled.version.isEmpty() && bundled.files.isEmpty()) return@synchronized false
            val state = readBuiltinState(app)
            var stateDirty = false
            var rimeCleared = false
            for (relPath in ALLOWED_BUILTIN_TARGETS) {
                val targetFile = resolveBuiltinTarget(app, relPath) ?: continue
                if (!targetFile.isFile) continue
                val bundledVer = bundled.versionForTarget(relPath)
                val matches = findAllOtaRecordsForTarget(state, relPath)
                val otaVer =
                    matches
                        .map { it.version }
                        .filter { it.isNotBlank() }
                        .maxWithOrNull { a, b -> AssetVersionLogic.compareVersions(a, b) }
                if (!AssetVersionLogic.shouldClearOtaOverride(bundledVer, otaVer)) continue
                if (targetFile.delete()) {
                    Timber.i("cleared stale OTA override %s (ota=%s, bundled=%s)", relPath, otaVer, bundledVer)
                    for (m in matches) {
                        state.remove(m.key)
                        stateDirty = true
                    }
                    if (relPath != BuiltinWordNextSource.OTA_REL_PATH) {
                        rimeCleared = true
                    }
                }
            }
            if (stateDirty) {
                writeBuiltinState(app, state)
            }
            if (rimeCleared) {
                runCatching { ConfigEngine.regenerate(app) }
            }
            rimeCleared
        }

    /** 读取随包资产校验表（`assets/checksums.json`，由 Gradle 自动生成并内存缓存） */
    private fun assetChecksums(context: Context): Map<String, String> {
        cachedChecksums?.let { return it }
        val app = context.applicationContext
        val parsed =
            runCatching {
                val raw = app.assets.open(DATA_CHECKSUMS_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = Json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching emptyMap()
                val filesObj = root["files"] as? JsonObject ?: return@runCatching emptyMap()
                LinkedHashMap<String, String>(filesObj.size).apply {
                    for ((k, v) in filesObj) {
                        val sha = (v as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        if (sha.isNotEmpty()) put(k.replace('\\', '/').trimStart('/'), sha)
                    }
                }
            }.getOrDefault(emptyMap())
        if (parsed.isNotEmpty()) {
            cachedChecksums = parsed
        }
        return parsed
    }

    /** 查询指定随包资产的 SHA-256（来自 `assets/checksums.json`） */
    fun assetSha256(
        context: Context,
        assetPath: String,
    ): String {
        val normalized = assetPath.replace('\\', '/').trimStart('/')
        return assetChecksums(context)[normalized].orEmpty()
    }

    private fun effectiveFileSha256(
        context: Context,
        otaFile: File?,
        assetPath: String,
        recSha: String? = null,
    ): String {
        if (otaFile != null && otaFile.isFile && otaFile.length() > 0L) {
            val recorded = recSha.orEmpty().trim().lowercase()
            if (recorded.length == 64 && recorded.all { it in '0'..'9' || it in 'a'..'f' }) return recorded
            return runCatching { sha256File(otaFile) }.getOrDefault("")
        }
        return assetSha256(context, assetPath)
    }

    /** 查询指定内置词库（按 `dictName` 或 `BuiltinDictExtension.id`）的当前生效版本 */
    fun effectiveDictVersion(
        context: Context,
        dictNameOrId: String,
    ): EffectiveVersion {
        val app = context.applicationContext
        val dictName =
            DictFileBuilder.BUILTIN_EXTENSIONS.firstOrNull { it.id == dictNameOrId }?.dictName ?: dictNameOrId
        val relPath = "${DictFileBuilder.DIR_RIME}/${DictFileBuilder.DIR_DICTS}/$dictName${DictFileBuilder.DICT_SUFFIX}"
        val assetPath = "shared/${DictFileBuilder.DIR_DICTS}/$dictName${DictFileBuilder.DICT_SUFFIX}"
        val bundled = bundledVersions(app)
        val bundledVer = bundled.versionForTarget(relPath)
        val otaFile = resolveBuiltinTarget(app, relPath)
        return if (otaFile != null && otaFile.isFile && otaFile.length() > 0L) {
            val rec = findOtaRecordForTarget(readBuiltinState(app), relPath)
            val hash = AssetVersionLogic.shortHash(effectiveFileSha256(app, otaFile, assetPath, rec?.sha256))
            EffectiveVersion(
                version = rec?.version.orEmpty().ifBlank { bundledVer },
                isOta = true,
                updatedAt = rec?.updatedAt ?: 0L,
                shortHash = hash,
            )
        } else {
            val hash = AssetVersionLogic.shortHash(assetSha256(app, assetPath))
            EffectiveVersion(version = bundledVer, isOta = false, shortHash = hash)
        }
    }

    /** 查询基础词库整体的当前生效版本（聚合所有可见组成表哈希作为内容指纹） */
    fun effectiveBaseVersion(context: Context): EffectiveVersion {
        val app = context.applicationContext
        val bundled = bundledVersions(app)
        val state = readBuiltinState(app)
        var bestOta: EffectiveVersion? = null
        val hashes = ArrayList<String>(DictFileBuilder.CORE_TABLES.size)
        for (core in DictFileBuilder.CORE_TABLES) {
            if (core.dictName == "custom_simple") continue
            val relPath = "${DictFileBuilder.DIR_RIME}/${DictFileBuilder.DIR_DICTS}/${core.dictName}${DictFileBuilder.DICT_SUFFIX}"
            val assetPath = "shared/${DictFileBuilder.DIR_DICTS}/${core.dictName}${DictFileBuilder.DICT_SUFFIX}"
            val otaFile = resolveBuiltinTarget(app, relPath)
            if (otaFile != null && otaFile.isFile && otaFile.length() > 0L) {
                val rec = findOtaRecordForTarget(state, relPath)
                hashes += effectiveFileSha256(app, otaFile, assetPath, rec?.sha256)
                val ver = rec?.version.orEmpty().ifBlank { bundled.versionForTarget(relPath) }
                val cand = EffectiveVersion(version = ver, isOta = true, updatedAt = rec?.updatedAt ?: 0L)
                if (bestOta == null || AssetVersionLogic.compareVersions(cand.version, bestOta.version) > 0) {
                    bestOta = cand
                }
            } else {
                hashes += assetSha256(app, assetPath)
            }
        }
        val combinedHash = AssetVersionLogic.combinedShortHash(hashes)
        return bestOta?.copy(shortHash = combinedHash)
            ?: EffectiveVersion(
                version = bundled.dictsVersion.ifBlank { bundled.version },
                isOta = false,
                shortHash = combinedHash,
            )
    }

    /** 查询通用联想三表（单词 `word-next` / 双词 `word-pair-next` / 标点 `punct-probs`）的聚合版本与内容指纹 */
    fun effectivePredictBundleVersion(context: Context): EffectiveVersion {
        val app = context.applicationContext
        val bundled = bundledVersions(app)
        val state = readBuiltinState(app)
        data class PredictTableSpec(val assetPath: String, val otaRelPath: String?)
        val specs =
            listOf(
                PredictTableSpec(BuiltinWordNextSource.ASSET_PATH, BuiltinWordNextSource.OTA_REL_PATH),
                PredictTableSpec(BuiltinWordPairNextSource.ASSET_PATH, BuiltinWordPairNextSource.OTA_REL_PATH),
                PredictTableSpec(PunctProbsPredictionSource.ASSET_PATH, null),
            )
        var bestVer = bundled.predictVersion.ifBlank { bundled.version }
        var anyOta = false
        var maxUpdatedAt = 0L
        val hashes = ArrayList<String>(specs.size)
        for (spec in specs) {
            val otaFile = spec.otaRelPath?.let { File(app.filesDir, it) }?.takeIf { it.isFile && it.length() > 0L }
            val rec = if (otaFile != null && spec.otaRelPath != null) findOtaRecordForTarget(state, spec.otaRelPath) else null
            if (otaFile != null) {
                anyOta = true
                if ((rec?.updatedAt ?: 0L) > maxUpdatedAt) maxUpdatedAt = rec?.updatedAt ?: 0L
            }
            val bundledVer =
                spec.otaRelPath?.let { bundled.versionForTarget(it) }
                    ?: bundled.versionForTarget(spec.assetPath.removePrefix("shared/"))
            val tableVer = if (otaFile != null) rec?.version.orEmpty().ifBlank { bundledVer } else bundledVer
            if (AssetVersionLogic.compareVersions(tableVer, bestVer) > 0) {
                bestVer = tableVer
            }
            hashes += effectiveFileSha256(app, otaFile, spec.assetPath, rec?.sha256)
        }
        return EffectiveVersion(
            version = bestVer,
            isOta = anyOta,
            updatedAt = maxUpdatedAt,
            shortHash = AssetVersionLogic.combinedShortHash(hashes),
        )
    }

    /** 查询通用联想词库（`word-next.tsv`）的当前生效版本 */
    fun effectiveWordNextVersion(context: Context): EffectiveVersion {
        val app = context.applicationContext
        val relPath = BuiltinWordNextSource.OTA_REL_PATH
        val assetPath = BuiltinWordNextSource.ASSET_PATH
        val bundled = bundledVersions(app)
        val bundledVer = bundled.versionForTarget(relPath)
        val otaFile = File(app.filesDir, relPath)
        return if (otaFile.isFile && otaFile.length() > 0L) {
            val rec = findOtaRecordForTarget(readBuiltinState(app), relPath)
            EffectiveVersion(
                version = rec?.version.orEmpty().ifBlank { bundledVer },
                isOta = true,
                updatedAt = rec?.updatedAt ?: 0L,
                shortHash = AssetVersionLogic.shortHash(effectiveFileSha256(app, otaFile, assetPath, rec?.sha256)),
            )
        } else {
            EffectiveVersion(
                version = bundledVer,
                isOta = false,
                shortHash = AssetVersionLogic.shortHash(assetSha256(app, assetPath)),
            )
        }
    }

    private fun readOtaRecord(
        state: JSONObject,
        key: String,
    ): OtaRecord? {
        if (!state.has(key)) return null
        val obj = state.optJSONObject(key)
        if (obj != null) {
            return OtaRecord(
                key = key,
                sha256 = obj.optString("sha256", ""),
                version = obj.optString("version", ""),
                updatedAt = obj.optLong("updatedAt", 0L),
                target = obj.optString("target", "").replace('\\', '/').trimStart('/'),
            )
        }
        val legacySha = state.optString(key, "").trim()
        return if (legacySha.isNotEmpty()) {
            OtaRecord(key = key, sha256 = legacySha, version = "", updatedAt = 0L, target = "")
        } else {
            null
        }
    }

    private fun putOtaRecord(
        state: JSONObject,
        key: String,
        sha256: String,
        version: String,
        updatedAt: Long,
        targetRelPath: String,
    ) {
        state.put(
            key,
            JSONObject().apply {
                put("sha256", sha256)
                put("version", version)
                put("updatedAt", updatedAt)
                put("target", targetRelPath.replace('\\', '/').trimStart('/'))
            },
        )
    }

    private fun findAllOtaRecordsForTarget(
        state: JSONObject,
        relPath: String,
    ): List<OtaRecord> {
        val normalized = relPath.replace('\\', '/').trimStart('/')
        val stem = normalized.substringAfterLast('/').removeSuffix(DictFileBuilder.DICT_SUFFIX)
        val extId = DictFileBuilder.BUILTIN_EXTENSIONS.firstOrNull { it.dictName == stem }?.id
        val isWordNext = normalized == BuiltinWordNextSource.OTA_REL_PATH
        val out = ArrayList<OtaRecord>()
        val keys = state.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val rec = readOtaRecord(state, k) ?: continue
            val matched =
                rec.target == normalized ||
                    (rec.target.isEmpty() && (k == stem || (extId != null && k == extId) || (isWordNext && (k.contains("word-next", true) || k.contains("word_next", true) || k == "predict"))))
            if (matched) out += rec
        }
        return out
    }

    private fun findOtaRecordForTarget(
        state: JSONObject,
        relPath: String,
    ): OtaRecord? = findAllOtaRecordsForTarget(state, relPath).firstOrNull()

    private fun resolveBuiltinTarget(
        context: Context,
        relPath: String,
    ): File? {
        if (relPath !in ALLOWED_BUILTIN_TARGETS) return null
        return if (relPath == BuiltinWordNextSource.OTA_REL_PATH) {
            File(context.filesDir, relPath)
        } else {
            File(ConfigEngine.baseDir(context), relPath)
        }
    }

    private fun readBuiltinState(context: Context): JSONObject {
        val file = File(context.filesDir, BUILTIN_STATE_FILE)
        if (!file.isFile) return JSONObject()
        return runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrElse { JSONObject() }
    }

    private fun writeBuiltinState(
        context: Context,
        state: JSONObject,
    ) {
        val file = File(context.filesDir, BUILTIN_STATE_FILE)
        atomicWrite(file, state.toString(2).toByteArray(Charsets.UTF_8))
    }

    private data class HttpResponse(
        val statusCode: Int,
        val notModified: Boolean,
        val etag: String?,
        val bytes: ByteArray?,
    )

    private fun sha256File(file: File): String = file.inputStream().use { sha256Stream(it) }

    private fun sha256Stream(input: java.io.InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            digest.update(buf, 0, n)
        }
        val sb = StringBuilder(64)
        for (b in digest.digest()) sb.append("%02x".format(b.toInt() and 0xFF))
        return sb.toString()
    }

    private fun httpGet(
        rawUrl: String,
        etag: String?,
        maxBytes: Int,
        enforceHttps: Boolean = false,
    ): HttpResponse {
        var currentUrl = rawUrl
        var redirects = 0
        while (true) {
            validateSubscriptionUrl(currentUrl).getOrThrow()
            val parsedUrl = URL(currentUrl)
            if (enforceHttps && !parsedUrl.protocol.equals("https", ignoreCase = true)) {
                throw IllegalArgumentException("内置更新源仅允许 HTTPS 协议")
            }
            val conn = (parsedUrl.openConnection() as HttpURLConnection)
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (!etag.isNullOrBlank()) {
                conn.setRequestProperty("If-None-Match", etag)
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val location = conn.getHeaderField("Location")?.trim()
                        ?: throw IllegalStateException("重定向缺少 Location 头")
                    if (++redirects > MAX_REDIRECTS) {
                        throw IllegalStateException("重定向次数过多")
                    }
                    val nextUrl = URL(parsedUrl, location)
                    if (parsedUrl.protocol.equals("https", ignoreCase = true) &&
                        !nextUrl.protocol.equals("https", ignoreCase = true)
                    ) {
                        throw IllegalStateException("已阻止不安全的 HTTPS→HTTP 重定向")
                    }
                    currentUrl = nextUrl.toString()
                    continue
                }
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return HttpResponse(code, notModified = true, etag = conn.getHeaderField("ETag") ?: etag, bytes = null)
                }
                if (code !in 200..299) {
                    throw IllegalStateException("服务器返回 HTTP $code")
                }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                conn.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) {
                            throw IllegalArgumentException("文件体积超出限制")
                        }
                        out.write(buf, 0, n)
                    }
                }
                return HttpResponse(
                    statusCode = code,
                    notModified = false,
                    etag = conn.getHeaderField("ETag"),
                    bytes = out.toByteArray(),
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun atomicWrite(
        target: File,
        bytes: ByteArray,
    ) {
        target.parentFile?.mkdirs()
        val tmp = File.createTempFile("ota-", ".tmp", target.parentFile)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.delete()) throw java.io.IOException("无法替换 ${target.absolutePath}")
                if (!tmp.renameTo(target)) throw java.io.IOException("原子写入 ${target.absolutePath} 失败")
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
