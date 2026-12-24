/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import android.content.Context
import android.net.Uri
import com.osfans.trime.wanwen.config.ConfigEngine
import com.osfans.trime.wanwen.config.ConfigStore
import com.osfans.trime.wanwen.config.DeployRunner
import com.osfans.trime.wanwen.config.DictCatalog
import com.osfans.trime.wanwen.config.DictEntries
import com.osfans.trime.wanwen.config.DictEntry
import com.osfans.trime.wanwen.config.DictPlanBuilder
import com.osfans.trime.wanwen.config.DictRefs
import com.osfans.trime.wanwen.config.DictRefsReader
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * 词库区（`docs/设计-地基规范.md` §17.4「词库」）与 Android 的接缝。
 *
 * 与 [PackBridge] 的分工：装包的四道校验只有一份（[PackInstaller]），词库只是多两步
 * ——把 `.dict.yaml` 落到 `rime/`（[DictPacks.stage]）、装完立刻部署一次。启停与状态
 * 一律走配置层（`ConfigEngine.setDict` / [DictRefsReader]），这里不写第二份真相。
 *
 * **状态从生成物反查**：`state().enabled` 的判据是「生成后的 `rime_mint.custom.yaml`
 * 有没有引用这个词库名」，不是 `config.json`、更不是界面内存。`config.json` 是用户意愿，
 * 生成物是实际生效；两者不一致时以生成物为准。
 */
object DictBridge {
    /** 界面一行 */
    data class Row(
        val entry: DictEntry,
        /** 外部词库对应的包（内置基础词库没有）；清单坏掉的包为 null */
        val pack: InstalledPack?,
        val enabled: Boolean,
        val evidence: String,
        /** 词条数；还没数完是 null（界面显示「统计中…」，数不到显示「未知」） */
        val entries: Long?,
        /** 能启用/停用的前置条件不满足时的一句话；null＝可以切 */
        val blocked: String?,
    )

    private data class Cached(
        val size: Long,
        val modified: Long,
        val entries: Long,
    )

    private val counts = ConcurrentHashMap<String, Cached>()

    fun userDataDir(context: Context): File = File(ConfigEngine.baseDir(context), DictCatalog.DIR_RIME)

    fun refs(context: Context): DictRefs? = DictRefsReader.read(ConfigEngine.generatedFile(context))

    /**
     * 词库区列表：内置基础词库 + 外部词库包。
     *
     * 外部包**即使落点文件丢了也列出来**（`blocked` 写清原因）——把坏掉的包藏起来，
     * 用户只会看到「我装过它，现在没了」。
     */
    fun rows(context: Context): List<Row> {
        val base = ConfigEngine.baseDir(context)
        val refs = refs(context)
        val entries = DictCatalog.scan(base)
        val packs = PackRegistry(
            baseDir = base,
            builtin = PackBridge.builtin(context),
            generatedFile = ConfigEngine.generatedFile(context),
            config = { ConfigStore.read(base) },
        ).installed(PackKind.DICT).associateBy { it.id }
        return entries.map { entry ->
            val file = DictCatalog.fileIn(base, entry.dictName)
            val enabled = refs?.references(entry.dictName) ?: entry.builtin
            val evidence =
                refs?.evidence(entry.dictName)
                    ?: "还没有生成过 ${ConfigEngine.generatedFile(context).name} ⇒ 按默认（${if (entry.builtin) "开" else "关"}）"
            Row(
                entry = entry,
                pack = packs[entry.id],
                enabled = enabled,
                evidence = evidence,
                entries = cachedCount(base, entry),
                blocked =
                if (!entry.builtin && file == null) {
                    "缺少 ${entry.dictName}${DictCatalog.DICT_SUFFIX}（应在 ${File(base, DictCatalog.DIR_RIME)} 下），拒绝启用"
                } else {
                    null
                },
            )
        }
    }

    /** 启停：写配置 → 重建 `rime_mint.custom.yaml` → 部署。部署失败回滚配置。**阻塞**，调用方在后台线程。 */
    fun setEnabled(
        context: Context,
        id: String,
        on: Boolean,
    ): Result<Unit> = ConfigEngine.setDict(id, on, context).mapCatching {
        DeployRunner.deploy(context).getOrElse { err ->
            // 部署失败回滚到原开关状态，避免界面与实际引擎状态长期分裂
            runCatching { ConfigEngine.setDict(id, !on, context) }
            throw err
        }
    }

    /** 装一个本地 `.wwp`（词库包）：四道校验 → 词库结构校验 → 落 rime/ → 部署 */
    fun importFile(
        context: Context,
        file: File,
    ): Result<InstalledPack> =
        PackInstaller(ConfigEngine.baseDir(context)).install(file).mapCatching { finish(context, it) }

    /** 按扩展名分流：`.yaml/.yml` 走裸词库，其余走 `.wwp` */
    fun importPath(
        context: Context,
        file: File,
    ): Result<InstalledPack> {
        val lower = file.name.lowercase()
        val installer = PackInstaller(ConfigEngine.baseDir(context))
        return if (lower.endsWith(".yaml") || lower.endsWith(".yml")) {
            installer.installYaml(file).mapCatching { finish(context, it) }
        } else {
            installer.install(file).mapCatching { finish(context, it) }
        }
    }

    /** `.wwp` 与裸 `.dict.yaml` 装完之后走同一条收尾：校验 payload → stage → deploy */
    private fun finish(
        context: Context,
        pack: InstalledPack,
    ): InstalledPack {
        if (pack.kind != PackKind.DICT) {
            pack.dir?.deleteRecursively()
            throw PackException(PackError.KIND, "这不是词库包（kind=${pack.kind.id}），词库区只收 kind=dict")
        }
        val dir = pack.dir ?: throw PackException(PackError.STRUCTURE, "装好的词库包没有目录")
        val payload =
            DictPacks.payloadOf(dir).getOrElse { error ->
                // 结构不合规的词库包**不留**：留着只会在列表里显示一项永远开不了的词库
                dir.deleteRecursively()
                throw error
            }
        DictPacks.stage(userDataDir(context), payload).getOrElse { error ->
            dir.deleteRecursively()
            throw error
        }
        DeployRunner.deploy(context).getOrElse { error ->
            DictPacks.unstage(userDataDir(context), payload.dictName)
            dir.deleteRecursively()
            throw error
        }
        return pack
    }

    /** 从系统文件选择器导入（先拷到隔离缓存目录再装，限流防 OOM/满盘） */
    fun importUri(
        context: Context,
        uri: Uri,
        displayName: String?,
    ): Result<InstalledPack> {
        val safeName =
            displayName?.let { File(it).name }?.takeIf { it.isNotBlank() }
                ?: return Result.failure(
                    PackException(PackError.EXTENSION, "读不到文件名，无法判定是不是 .${PackInstaller.EXTENSION}"),
                )
        val tempDir = File(context.cacheDir, "dict-import").apply { mkdirs() }
        val uniqueDir = File(tempDir, "imp-${System.nanoTime()}").apply { mkdirs() }
        val temp = File(uniqueDir, safeName.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    PackBridge.copyBounded(input, output, 512L * 1024 * 1024)
                }
            } ?: return Result.failure(PackException(PackError.NOT_FOUND, "打不开这个文件：$safeName"))
            importPath(context, temp)
        } catch (e: Exception) {
            Result.failure<InstalledPack>(e)
        } finally {
            uniqueDir.deleteRecursively()
        }
    }

    /**
     * 卸载：内置拒绝 → 被引用拒绝（**必须先停用**）→ 删包目录 → 删 `rime/` 里的落点。
     *
     * 顺序不能反：先删 `rime/` 里那份，部署时 `translator/packs` 就指向一个不存在的词库，
     * `dict_compiler.cc:163-176` 会打 ERROR 并跳过这一 pack；再删包目录，界面上就成了
     * 「开关还开着、词库已经没了」的假状态。
     */
    fun uninstall(
        context: Context,
        id: String,
    ): Result<Unit> {
        val base = ConfigEngine.baseDir(context)
        if (id == DictCatalog.BASE_ID) {
            return Result.failure(
                PackException(PackError.BUILTIN, "基础词库是内置项，不允许卸载（只能停用）"),
            )
        }
        val registry =
            PackRegistry(
                baseDir = base,
                builtin = PackBridge.builtin(context),
                generatedFile = ConfigEngine.generatedFile(context),
                config = { ConfigStore.read(base) },
            )
        val pack =
            registry.installed(PackKind.DICT).firstOrNull { it.id == id }
                ?: return Result.failure(PackException(PackError.NOT_FOUND, "没有这个词库包：$id"))
        val dictName = pack.dir?.let { DictCatalog.dictNameOf(it) }
        return registry.uninstall(pack).map {
            if (dictName != null) DictPacks.unstage(userDataDir(context), dictName)
            Timber.i("DICT 已卸载：%s（词库 %s）", id, dictName ?: "?")
        }
    }

    /** 词条数（带缓存：`rime/` 里那份文件的大小与 mtime 没变就不重数） */
    fun count(
        context: Context,
        entry: DictEntry,
    ): Result<Long> {
        val base = ConfigEngine.baseDir(context)
        val cached = cachedCount(base, entry)
        if (cached != null) return Result.success(cached)
        return DictEntries.count({ name -> open(context, name) }, entry.dictName).map { it.entries }
    }

    private fun cachedCount(
        base: File,
        entry: DictEntry,
    ): Long? {
        val head = headFile(base, entry.dictName) ?: return null
        val hit = counts[entry.dictName]
        if (hit != null && hit.size == head.length() && hit.modified == head.lastModified()) return hit.entries
        return null
    }

    /** 数完写进缓存（界面在后台线程数完再调一次 [rows] 就能拿到） */
    fun remember(
        context: Context,
        entry: DictEntry,
        entries: Long,
    ) {
        val head = headFile(ConfigEngine.baseDir(context), entry.dictName) ?: return
        counts[entry.dictName] = Cached(head.length(), head.lastModified(), entries)
    }

    /**
     * 词库文件的入口：用户目录优先，再随包 `shared/`，最后 assets（首次安装还没解出 shared）。
     * `name` 可以是路径（基础词库的 `import_tables` 写的是 `dicts/rime_mint.base`）。
     */
    private fun open(
        context: Context,
        name: String,
    ): InputStream? {
        if (!PackManifest.isSafeRelativePath(name)) return null
        val base = ConfigEngine.baseDir(context)
        val file = listOf(File(File(base, DictCatalog.DIR_RIME), "$name.dict.yaml"), File(File(base, "shared"), "$name.dict.yaml"))
            .firstOrNull { it.isFile }
        if (file != null) return runCatching { file.inputStream() }.getOrNull()
        return runCatching { context.assets.open("shared/$name.dict.yaml") }.getOrNull()
    }

    private fun headFile(
        base: File,
        dictName: String,
    ): File? {
        val copy = DictCatalog.rimeCopy(base, dictName)
        if (copy.isFile) return copy
        return File(File(base, "shared"), "$dictName.dict.yaml").takeIf { it.isFile }
    }

    /** 供界面/诊断：一行 JSON（logcat 里可直接断言） */
    fun rowsJson(context: Context): String {
        val array = org.json.JSONArray()
        rows(context).forEach { row ->
            array.put(
                org.json.JSONObject().apply {
                    put("id", row.entry.id)
                    put("dict", row.entry.dictName)
                    put("builtin", row.entry.builtin)
                    put("enabled", row.enabled)
                    put("evidence", row.evidence)
                    put("entries", row.entries ?: org.json.JSONObject.NULL)
                    put("blocked", row.blocked ?: org.json.JSONObject.NULL)
                    put("insertId", row.entry.insertId)
                    put("installed", row.pack != null || row.entry.builtin)
                },
            )
        }
        return array.toString()
    }

    /** 已启用的词库 id（配置口径；给界面判断「停用会不会把最后一个也关掉」） */
    fun enabledIds(context: Context): Set<String> {
        val cfg = ConfigStore.read(ConfigEngine.baseDir(context)) ?: return emptySet()
        return DictCatalog.available(ConfigEngine.baseDir(context))
            .filter { cfg.isInsertOn(it.insertId) }
            .map { it.id }
            .toSet()
    }

    /** 停用前的一句提醒：会不会把最后一个词库关掉（界面按钮上直接说清） */
    fun blockDisable(
        context: Context,
        id: String,
    ): String? = DictPlanBuilder.blockDisable(
        DictCatalog.available(ConfigEngine.baseDir(context)),
        enabledIds(context),
        id,
    )
}
