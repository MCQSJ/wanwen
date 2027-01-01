/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.DeployRunner
import com.osfans.trime.wanwen.config.ModelPackage
import com.osfans.trime.wanwen.config.ModelPackageLoader
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * 语法模型插件：导入 `.gram`、挂到当前方案、部署生效。
 *
 * 生效链路（T-167 ④ 之后）：复制文件到 RIME 用户目录 → `ConfigEngine.setGrammar()` 写
 * `config.json` 并重建 `rime_mint.custom.yaml` → `DeployRunner.deploy()`；失败就
 * `setGrammar(previous)` 回滚再部署一次。**本类不直接写任何 YAML**。
 *
 * 几个刻意的取舍：
 * - **写前先验文件**：librime 的 `.gram` 是 `Rime::Grammar/1.0` 头的映射文件，加载失败时
 *   引擎只在日志里报错、`deploy` 照样返回成功。所以格式在写配置**之前**校验，
 *   不让「假 .gram」变成一次静默的假成功。
 * - **同一时刻只挂一个语法模型**：`grammar/language` 只有一个值。启用 B 会先停用 A，
 *   并如实告诉用户。
 * - **幂等**：`config.json` 里只存一个 language，重复启用不会叠出第二段。
 */
class GrammarPluginManager(
    context: Context,
    val store: PluginStore = PluginStore(context),
) {
    private val appContext = context.applicationContext

    data class ImportResult(
        val entry: PluginEntry? = null,
        val error: String? = null,
    ) {
        val ok: Boolean get() = entry != null
    }

    data class OpResult(
        val ok: Boolean,
        val error: String? = null,
        val note: String? = null,
    )

    fun grammarEntries(): List<PluginEntry> = store.list().filter { it.type == PluginStore.TYPE_GRAMMAR }

    fun enabledEntry(): PluginEntry? = grammarEntries().firstOrNull { it.enabled && !it.broken }

    /** 随包内置轻量模型（未损坏）；没有则 null */
    fun builtinEntry(): PluginEntry? = GrammarModelPolicy.builtinEntry(grammarEntries())

    /**
     * R2：撤下旧版随包字级模型。仅清理 `source=BUILTIN` 且文件名是已撤下 bgc 的条目，
     * 不碰用户自行导入的任何自定义模型；正在使用时先按正常链路停用（摘配置 + 部署）再删文件。
     */
    fun cleanupRetiredBundledChars(): List<String> {
        val removed = ArrayList<String>()
        for (entry in grammarEntries().filter { GrammarModelPolicy.isRetiredCharLevelBundled(it) }) {
            if (entry.enabled) {
                val disabled = disable(entry)
                if (!disabled.ok) continue
            }
            store.absolutePath(entry).delete()
            store.remove(entry.id)
            removed += entry.name
        }
        return removed
    }

    /**
     * 清理已被新版内置模型取代的旧版 `SOURCE_BUILTIN` 条目（绝不碰用户 `SOURCE_CUSTOM` 模型）。
     * 同时清理插件存储副本与 RIME 用户目录下的 `<language>.gram` 文件。
     */
    fun cleanupSupersededBundled(keepFileName: String): List<String> {
        val removed = ArrayList<String>()
        val keep = keepFileName.substringAfterLast('/')
        val obsolete =
            grammarEntries().filter { entry ->
                entry.source == PluginStore.SOURCE_BUILTIN &&
                    !entry.file.substringAfterLast('/').equals(keep, ignoreCase = true)
            }
        val rimeDir = UserDataManager.userDataDir
        for (entry in obsolete) {
            runCatching { store.absolutePath(entry).delete() }
            runCatching { File(rimeDir, "${languageOf(entry)}${WanwenSpec.GRAMMAR_EXTENSION}").delete() }
            store.remove(entry.id)
            removed += entry.name
        }
        return removed
    }

    /** 展示名 / 体积 / 来源标签的唯一计算口径 */
    fun describe(entry: PluginEntry): GrammarModelDescriptor = GrammarModelPolicy.describe(entry)

    /**
     * 启动时一致性自愈：核对「已启用模型记录」与运行时三处状态是否一致。
     * 全部一致时仅做轻量 stat 与小 YAML 校验，零复制、零 deploy；
     * 若发现任意漂移（`.gram` 缺失/残缺、`config.json` 未挂载、`custom.yaml` 变更或
     * `build/rime_mint.schema.yaml` 缺少 `language: <lang>`），原地修复并返回 true，
     * 由调用方合流至单次 deploy。
     */
    fun ensureActiveModelSynced(): Boolean {
        val active = enabledEntry() ?: return false
        val language = languageOf(active)
        if (language.isBlank()) return false
        val rimeDir = UserDataManager.userDataDir.also { it.mkdirs() }
        var repaired = false

        // 检查 1：userDir/<language>.gram 在盘且大小一致
        val target = File(rimeDir, "$language${WanwenSpec.GRAMMAR_EXTENSION}")
        if (!target.isFile || (active.size > 0L && target.length() != active.size)) {
            val source = store.absolutePath(active)
            if (!source.isFile) {
                store.markBroken(active.id)
                return false
            }
            val tmp = File(rimeDir, ".$language.gram.repair-${System.nanoTime()}")
            val ok =
                runCatching {
                    source.copyTo(tmp, overwrite = true)
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }.onFailure { tmp.delete() }.isSuccess
            if (ok) repaired = true
        }

        // 检查 1.5：内置模型随包官方清单参数刷新（如 V8 启用 translator/contextual_suggestions）
        if (active.source == PluginStore.SOURCE_BUILTIN) {
            val official = GrammarModelPolicy.officialParams(language, ::readAsset)
            if (GrammarModelPolicy.shouldRefreshBuiltinParams(active, language, official)) {
                store.update(active.copy(params = LinkedHashMap(official!!)))
                repaired = true
            }
        }

        // 检查 2：config.json 与 custom.yaml 一致
        if (ConfigEngine.current(appContext).grammar != language) {
            if (ConfigEngine.setGrammar(language, appContext).isSuccess) {
                repaired = true
            }
        } else if (ConfigEngine.regenerate(appContext)) {
            repaired = true
        }

        // 检查 3：编译产物 build/rime_mint.schema.yaml 中确实包含 language: <language>
        val builtSchema = File(File(rimeDir, "build"), "${WanwenSpec.DEFAULT_SCHEMA_ID}.schema.yaml")
        if (builtSchema.isFile) {
            val text = runCatching { builtSchema.readText(Charsets.UTF_8) }.getOrNull()
            if (isBuiltSchemaMissingGrammar(text, language)) {
                repaired = true
            }
        }
        return repaired
    }

    /** 只查文件在不在（一次 stat）；散列校验放到启用时做，免得每次进设置页都算 200 MB */
    fun refreshBroken() {
        for (entry in grammarEntries()) {
            if (!entry.broken && !store.absolutePath(entry).exists()) {
                store.markBroken(entry.id)
            }
        }
    }

    // ---- 导入 ----

    fun importFrom(
        uri: Uri,
        displayName: String?,
    ): ImportResult {
        val raw = (displayName ?: uri.lastPathSegment.orEmpty()).trim()
        val lower = raw.lowercase(Locale.US)
        val isZip = lower.endsWith(".zip")
        if (!lower.endsWith(WanwenSpec.GRAMMAR_EXTENSION) && !isZip) {
            return ImportResult(error = "只支持 ${WanwenSpec.GRAMMAR_EXTENSION} 或 .zip（内含 .gram）")
        }
        val resolver = appContext.contentResolver
        val incoming = File(store.grammarDir, ".import-${System.nanoTime()}.bin")
        var persisted = false
        var dest: File? = null
        try {
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                persisted = true
            }
            val input = resolver.openInputStream(uri) ?: return ImportResult(error = "打不开所选文件")
            var total = 0L
            var overflow = false
            input.use { source ->
                incoming.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > WanwenSpec.GRAMMAR_ZIP_MAX_BYTES) {
                            overflow = true
                            break
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (overflow) {
                incoming.delete()
                val limit = WanwenSpec.GRAMMAR_ZIP_MAX_BYTES / (1024 * 1024)
                return ImportResult(error = "文件超过 $limit MB 上限")
            }

            var manifest: ModelPackage? = null
            var sourceName: String = raw
            val name: String
            if (isZip) {
                val extracted = GrammarPackageImport.extract(incoming, store.grammarDir) ?: run {
                    incoming.delete()
                    return ImportResult(error = "zip 里没有 .gram（只认第一个 .gram）")
                }
                extracted.modelJson?.let { json ->
                    val parsed = ModelPackageLoader.parse(json)
                    if (parsed == null) {
                        extracted.gramFile.delete()
                        incoming.delete()
                        return ImportResult(error = "zip 里的 model.json 不是合法的模型包清单（format: 1）")
                    }
                    manifest = parsed
                }
                try {
                    sourceName = extracted.gramName
                    val targetName =
                        manifest?.let { "${it.language}${WanwenSpec.GRAMMAR_EXTENSION}" }
                            ?: extracted.gramName
                    name = PluginStore.sanitizeFileName(targetName)
                    dest = uniqueTarget(name)
                    if (!extracted.gramFile.renameTo(dest!!)) {
                        extracted.gramFile.copyTo(dest!!, overwrite = true)
                        extracted.gramFile.delete()
                    }
                } catch (e: Exception) {
                    extracted.gramFile.delete()
                    throw e
                }
                incoming.delete()
            } else {
                sourceName = raw
                name = PluginStore.sanitizeFileName(raw)
                dest = uniqueTarget(name)
                if (!incoming.renameTo(dest!!)) {
                    incoming.copyTo(dest!!, overwrite = true)
                    incoming.delete()
                }
            }

            val savedFile = dest!!
            if (!isGrammarFile(savedFile)) {
                savedFile.delete()
                return ImportResult(error = "不是有效的语法模型（缺少 Rime::Grammar 头）")
            }
            val actualSha = PluginStore.sha256(savedFile)
            manifest?.let { pkg ->
                val declared =
                    pkg.files.firstOrNull { File(it.path).name == sourceName } ?: pkg.primaryFile()
                if (declared == null || declared.size != savedFile.length() ||
                    !actualSha.equals(declared.sha256, ignoreCase = true)
                ) {
                    savedFile.delete()
                    return ImportResult(error = "模型包校验失败：.gram 与 model.json 的 size/sha256 不一致")
                }
            }
            val language = savedFile.name.removeSuffix(WanwenSpec.GRAMMAR_EXTENSION)
            val params = GrammarModelPolicy.paramsForImport(language, manifest, ::readAsset)
            val entry =
                PluginEntry(
                    id = uniqueId(savedFile.name),
                    type = PluginStore.TYPE_GRAMMAR,
                    name = name,
                    file = "${PluginStore.DIR_GRAMMAR}/${savedFile.name}",
                    size = savedFile.length(),
                    sha256 = actualSha,
                    enabled = false,
                    installedAt = PluginStore.timestamp(),
                    params = params,
                )
            store.add(entry)
            return ImportResult(entry = entry)
        } catch (e: Exception) {
            incoming.delete()
            dest?.delete()
            return ImportResult(error = "导入失败：${e.message ?: "读取文件出错"}")
        } finally {
            if (persisted) {
                runCatching {
                    resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
    }

    /**
     * 从随包 assets 导入（assets/models 目录下的 .gram）。
     *
     * 用途：出「带模型的版本」——首装后自动把模型落到插件目录并启用，
     * 用户不用自己去文件管理器里找 418 MB 的 `.gram`。
     * 与 [importFrom] 走同一套登记，后续的启用 / 停用 / 删除完全一样。
     */
    fun importBundled(
        assetPath: String,
        displayName: String,
    ): ImportResult {
        val raw = displayName.trim()
        if (!raw.lowercase(Locale.US).endsWith(WanwenSpec.GRAMMAR_EXTENSION)) {
            return ImportResult(error = "只支持 ${WanwenSpec.GRAMMAR_EXTENSION} 文件")
        }
        val name = PluginStore.sanitizeFileName(raw)
        val dest = uniqueTarget(name)
        return try {
            var total = 0L
            appContext.assets.open(assetPath).use { source ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > WanwenSpec.GRAMMAR_MAX_BYTES) {
                            dest.delete()
                            return ImportResult(error = "随包模型超过体积上限")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            val language = dest.name.removeSuffix(WanwenSpec.GRAMMAR_EXTENSION)
            val bundledVersion =
                runCatching {
                    com.osfans.trime.wanwen.config.DictUpdateManager.bundledVersions(appContext).modelVersion
                }.getOrDefault("")
            val entry =
                PluginEntry(
                    id = uniqueId(dest.name),
                    type = PluginStore.TYPE_GRAMMAR,
                    name = name,
                    file = "${PluginStore.DIR_GRAMMAR}/${dest.name}",
                    size = dest.length(),
                    sha256 = PluginStore.sha256(dest),
                    enabled = false,
                    installedAt = PluginStore.timestamp(),
                    source = PluginStore.SOURCE_BUILTIN,
                    params = GrammarModelPolicy.paramsForImport(language, null, ::readAsset),
                    version = bundledVersion,
                )
            store.add(entry)
            ImportResult(entry = entry)
        } catch (e: Exception) {
            dest.delete()
            ImportResult(error = "随包导入失败：${e.message ?: "读不到 assets"}")
        }
    }

    // ---- 启用 / 停用 / 删除 ----

    fun enable(
        entry: PluginEntry,
        onStep: (String) -> Unit = {},
        deploy: Boolean = true,
    ): OpResult {
        val source = store.absolutePath(entry)
        if (!source.exists()) {
            store.markBroken(entry.id)
            return OpResult(false, "文件缺失，请重新导入")
        }
        if (PluginStore.sha256(source) != entry.sha256) {
            store.markBroken(entry.id)
            return OpResult(false, "文件已损坏（散列不符），请重新导入")
        }
        if (!isGrammarFile(source)) {
            return OpResult(false, "不是有效的语法模型文件（缺少 Rime::Grammar 头）")
        }

        val language = languageOf(entry)
        val rimeDir = UserDataManager.userDataDir.also { it.mkdirs() }
        val target = File(rimeDir, "$language.gram")
        val targetWasSame = target.exists() && runCatching { PluginStore.sha256(target) }.getOrNull() == entry.sha256
        val backup = if (!targetWasSame && target.exists()) File(rimeDir, "$language.gram.bak-${System.nanoTime()}") else null
        val previous = ConfigEngine.current(appContext).grammar

        onStep("正在复制模型到引擎目录…")
        if (!targetWasSame) {
            val tmp = File(rimeDir, ".$language.gram.tmp-${System.nanoTime()}")
            val copyOk =
                runCatching {
                    source.copyTo(tmp, overwrite = true)
                    if (backup != null && !target.renameTo(backup)) {
                        throw IllegalStateException("无法备份旧模型")
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }.onFailure {
                    tmp.delete()
                    if (backup != null && backup.exists() && !target.exists()) backup.renameTo(target)
                }
            if (copyOk.isFailure) {
                return OpResult(false, "复制失败：${copyOk.exceptionOrNull()?.message ?: "写不进引擎目录"}")
            }
        }

        fun restoreTarget() {
            if (targetWasSame) return
            target.delete()
            if (backup != null && backup.exists()) backup.renameTo(target)
        }

        onStep("正在写入引擎配置…")
        val written = ConfigEngine.setGrammar(language, appContext)
        if (written.isFailure) {
            restoreTarget()
            return OpResult(false, "写入引擎配置失败：${written.exceptionOrNull()?.message ?: "未知错误"}")
        }

        if (deploy) {
            onStep("正在部署引擎（首次可能 1–2 分钟）…")
            val deployed = DeployRunner.deploy(appContext)
            if (deployed.isFailure) {
                onStep("部署失败，正在回滚…")
                ConfigEngine.setGrammar(previous, appContext)
                restoreTarget()
                runCatching { DeployRunner.deploy(appContext) }
                return OpResult(
                    false,
                    "部署失败：${deployed.exceptionOrNull()?.message ?: "引擎未就绪"}（已撤销配置改动）",
                )
            }
        }
        backup?.delete()
        val switched = disableOtherGrammar(entry.id)
        store.setEnabled(entry.id, true)
        return OpResult(true, note = switched)
    }

    /** 一键恢复 / 切换到内置轻量模型（无需删除重装；当前自定义模型会被自动停用） */
    fun switchToBuiltin(): OpResult {
        val builtin = builtinEntry() ?: return OpResult(false, "没有可用的内置轻量模型")
        if (builtin.enabled) return OpResult(true, note = "内置轻量模型已在使用")
        return enable(builtin)
    }

    /** 切换统计语言模型的 contextual_suggestions 后重新生成 custom.yaml 并部署生效 */
    fun applyContextSuggestionsSetting(): OpResult {
        val active = enabledEntry() ?: return OpResult(true)
        if (languageOf(active).isBlank()) return OpResult(false, "未找到生效模型")
        ConfigEngine.regenerate(appContext)
        val deployed = DeployRunner.deploy(appContext)
        return if (deployed.isSuccess) {
            OpResult(true)
        } else {
            OpResult(false, "部署失败：${deployed.exceptionOrNull()?.message ?: "引擎未就绪"}")
        }
    }

    /**
     * 停用：把 `config.json` 的 `grammar` 摘掉 → 重建生成物 → 部署 → 删本体。
     *
     * 不再按 `*.custom.yaml` 的标记反查：T-167 起配置只有一个写者（[ConfigEngine]），
     * 方案文件里也不会再出现第二份 grammar 段。
     */
    fun disable(entry: PluginEntry): OpResult {
        val language = languageOf(entry)
        val rimeDir = UserDataManager.userDataDir
        val previous = ConfigEngine.current(appContext).grammar
        if (previous == language) {
            val written = ConfigEngine.setGrammar(null, appContext)
            if (written.isFailure) {
                return OpResult(false, "写入引擎配置失败：${written.exceptionOrNull()?.message ?: "未知错误"}")
            }
            val deployed = DeployRunner.deploy(appContext)
            if (deployed.isFailure) {
                ConfigEngine.setGrammar(previous, appContext)
                return OpResult(
                    false,
                    "部署失败：${deployed.exceptionOrNull()?.message ?: "引擎未就绪"}（已撤销配置改动）",
                )
            }
        }
        File(rimeDir, "$language.gram").delete()
        store.setEnabled(entry.id, false)
        return OpResult(true)
    }

    fun delete(entry: PluginEntry): OpResult {
        // M2：业务层硬保护——内置轻量模型禁止删除，只允许启用 / 停用切换
        GrammarModelPolicy.deleteBlockedReason(entry)?.let { return OpResult(false, it) }
        if (entry.enabled) {
            val disabled = disable(entry)
            if (!disabled.ok) return disabled
        }
        store.absolutePath(entry).delete()
        store.remove(entry.id)
        return OpResult(true)
    }

    /**
     * 关掉其它已启用的语法模型（patch 里只有一个 `language`），返回给用户看的说明。
     *
     * 这一步放在部署成功之后：先确认新的能用，再撤掉旧的，失败时旧的不受影响。
     */
    private fun disableOtherGrammar(keepId: String): String? {
        val others = grammarEntries().filter { it.id != keepId && it.enabled }
        if (others.isEmpty()) return null
        val rimeDir = UserDataManager.userDataDir
        for (other in others) {
            File(rimeDir, "${languageOf(other)}.gram").delete()
            store.setEnabled(other.id, false)
        }
        return "同一时刻只挂一个语法模型，已停用 ${others.joinToString("、") { it.name }}"
    }

    private fun languageOf(entry: PluginEntry): String =
        entry.file.substringAfterLast('/').removeSuffix(WanwenSpec.GRAMMAR_EXTENSION)

    /** 读 APK assets（例如 `models/wanxiang/model.json`）；读不到返回 null，绝不抛到导入链路 */
    private fun readAsset(path: String): String? =
        runCatching { appContext.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()

    /**
     * `.gram` 是 librime 的 MappedFile：文件开头就是 `grammar::Metadata`，
     * `format` 字段为 `Rime::Grammar/1.0`（librime-octagram/src/gram_db.h · gram_db.cc 的
     * `boost::starts_with(metadata_->format, "Rime::Grammar/")`）。
     *
     * 只验开头 32 字节不够——截断的模型照样有正确的头。所以连元数据一起验：
     * `double_array_size` 必须为正且是 4 的倍数，相对指针必须落在文件内、整段数组必须装得下。
     */
    private fun isGrammarFile(file: File): Boolean {
        val length = file.length()
        if (length < WanwenSpec.GRAMMAR_METADATA_BYTES) return false
        val head = ByteArray(WanwenSpec.GRAMMAR_METADATA_BYTES)
        FileInputStream(file).use { input ->
            if (input.read(head) != head.size) return false
        }
        val format = String(head, 0, WanwenSpec.GRAMMAR_HEADER_BYTES, Charsets.ISO_8859_1)
        if (!format.startsWith(WanwenSpec.GRAMMAR_FORMAT_PREFIX)) return false
        val meta =
            ByteBuffer
                .wrap(head, WanwenSpec.GRAMMAR_HEADER_BYTES, WanwenSpec.GRAMMAR_METADATA_BYTES - WanwenSpec.GRAMMAR_HEADER_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
        meta.int // db_checksum
        val arraySize = meta.int.toLong() and 0xFFFFFFFFL
        val pointerAt = WanwenSpec.GRAMMAR_METADATA_BYTES - 4L
        val arrayOffset = meta.int.toLong()
        if (arraySize <= 0L || arraySize % 4L != 0L) return false
        if (arrayOffset <= 0L) return false
        val arrayStart = pointerAt + arrayOffset
        return arrayStart >= WanwenSpec.GRAMMAR_METADATA_BYTES && arrayStart + arraySize <= length
    }

    private fun uniqueTarget(name: String): File {
        var candidate = File(store.grammarDir, name)
        if (!candidate.exists()) return candidate
        val base = name.removeSuffix(WanwenSpec.GRAMMAR_EXTENSION)
        var n = 2
        while (candidate.exists()) {
            candidate = File(store.grammarDir, "$base-$n${WanwenSpec.GRAMMAR_EXTENSION}")
            n += 1
        }
        return candidate
    }

    private fun uniqueId(name: String): String {
        val base = "gram." + name.removeSuffix(WanwenSpec.GRAMMAR_EXTENSION)
        val taken = store.list().map { it.id }.toSet()
        if (base !in taken) return base
        var n = 2
        while ("$base-$n" in taken) n += 1
        return "$base-$n"
    }

    companion object {
        /** 设置页临时借用引擎的会话名；用完即销毁，不常驻占着 Rime */

        /** 纯逻辑检查编译产物 `build/rime_mint.schema.yaml` 是否缺失指定模型的 `language:` 项 */
        fun isBuiltSchemaMissingGrammar(
            schemaYamlText: String?,
            language: String,
        ): Boolean {
            if (schemaYamlText == null) return false
            val cleanLang = language.trim()
            if (cleanLang.isEmpty()) return false
            val regex = Regex("(?m)^\\s*language:\\s*['\"]?${Regex.escape(cleanLang)}['\"]?\\s*$")
            return !regex.containsMatchIn(schemaYamlText)
        }
    }
}
