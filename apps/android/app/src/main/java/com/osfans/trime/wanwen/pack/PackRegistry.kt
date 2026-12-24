/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.pack

import com.osfans.trime.wanwen.config.CustomYaml
import com.osfans.trime.wanwen.config.DictCatalog
import com.osfans.trime.wanwen.config.DictRefsReader
import com.osfans.trime.wanwen.config.InsertRegistry
import com.osfans.trime.wanwen.config.WanwenConfig
import timber.log.Timber
import java.io.File

/**
 * Pack id → 它写进配置的那条**插入项**（`InsertRegistry` 的 id）。
 *
 * 清单（`manifest.json`）里没有「我插哪一段」这个字段——按 §五 它是纯资产描述。
 * 所以「这个包能不能生效」由客户端的白名单决定：只有登记过的包才允许改配置。
 * 现在只有一条：
 *
 * - `emoji`（内置，OpenCC 表情词典）→ 插入项 `emoji_suggestion`（方案本体里
 *   `simplifier@emoji_suggestion` + `switches` 的 `emoji_suggestion`，`rime_mint.schema.yaml:87/28-30`）。
 *
 * 没登记的包可以装、可以列出、可以卸载，但**开关是灰的**并给出原因——
 * 这比「点开开关却什么都没发生」诚实。
 */
object PackInserts {
    private val MAP: Map<String, String> = mapOf("emoji" to InsertRegistry.EMOJI_SUGGESTION)

    fun insertOf(packId: String): String? = MAP[packId]

    /** 允许改配置的包 id；界面用它把「没接通」的包标灰 */
    fun supported(packId: String): Boolean = MAP.containsKey(packId)
}

/** 一个包的**当前状态**：只从生成物反查，不从 UI 内存读（§17.4 共性要求 1） */
data class PackState(
    val enabled: Boolean,
    /** 判定依据（写进界面小字与日志，便于事后核对「为什么它说开着」） */
    val evidence: String,
    /** 不能改配置的原因；null＝可以开关。与 [enabled] 独立：缺数据时「开着」也不生效 */
    val unswitchable: String? = null,
)

/**
 * 已装包的清单（`<用户数据>/packs/<kind>/<id>/manifest.json` + 内置声明）。
 *
 * 三个职责，别混：
 * 1. **列出**：[installed] / [find]——内置项来自 `builtin_plugins.json`，外部包靠扫目录；
 * 2. **状态**：[state]——**从生成后的 `rime_mint.custom.yaml` 反查**，不看 `config.json`，
 *    更不看界面内存。`config.json` 是「用户意愿」，生成物是「实际生效」，两者不一致时
 *    以生成物为准（这正是「开关显示开但配置里没有该段」的唯一防线）；
 * 3. **卸载**：[uninstall]——先查引用，被引用就拒绝并给出原因（§17.3 硬约束：
 *    直接删目录会让下一次部署失败）。
 *
 * 不碰 Android：`context` 相关的东西在 `PackBridge` 里拼好再传进来，所以这套规则能在
 * JVM 单测里跑。
 */
class PackRegistry(
    /** 用户数据根目录（`context.getExternalFilesDir(null)`） */
    private val baseDir: File,
    /** 内置项（`builtin_plugins.json` 解析结果），按声明顺序排在列表最前 */
    private val builtin: List<PackManifest> = emptyList(),
    /** 生成物 `rime_mint.custom.yaml`；null＝还没有生成过（全部按默认） */
    private val generatedFile: File? = null,
    /** `config.json` 的当前内容（引用判定用）；null＝还没配置过 */
    private val config: () -> WanwenConfig? = { null },
    /** 包 → 插入项；默认走白名单，单测可替换 */
    private val insertOf: (String) -> String? = PackInserts::insertOf,
) {
    private val installer = PackInstaller(baseDir)

    fun packsRoot(): File = installer.packsRoot()

    /** 内置 + 外部（外部按 kind、id 排序，保证界面顺序稳定） */
    fun installed(): List<InstalledPack> {
        val external =
            PackKind.entries
                .flatMap { kind -> scanKind(kind) }
                .sortedWith(compareBy({ it.manifest.kind.id }, { it.id }))
        return builtin.map { InstalledPack(manifest = it, dir = null, builtin = true) } + external
    }

    /**
     * 只要某一类包：插件区只显示 `plugin`、词库区只显示 `dict`。
     *
     * 分开的理由：`installed()` 是「盘上有什么」，而每个页面只该显示自己那类——否则导入一个
     * 词库后，插件区会多出一行永远开不了的「未接入」。
     */
    fun installed(kind: PackKind): List<InstalledPack> =
        builtin.filter { it.kind == kind }.map { InstalledPack(manifest = it, dir = null, builtin = true) } +
            scanKind(kind).sortedBy { it.id }

    fun find(id: String): InstalledPack? = installed().firstOrNull { it.id == id }

    /** 某一类包：扫 `packs/<kind>/<id>/manifest.json`；清单坏掉的跳过并记日志（不崩界面） */
    private fun scanKind(kind: PackKind): List<InstalledPack> {
        val dir = installer.kindDir(kind)
        val children = dir.listFiles() ?: return emptyList()
        return children
            .filter { it.isDirectory && !it.name.endsWith(".tmp") }
            .mapNotNull { child ->
                val manifestFile = File(child, PackManifest.manifestName())
                if (!manifestFile.isFile) {
                    Timber.w("PACK 目录缺清单，跳过：%s", child.absolutePath)
                    return@mapNotNull null
                }
                val manifest =
                    runCatching { PackManifest.parse(manifestFile.readText()) }
                        .onFailure { Timber.w(it, "PACK 清单解析失败，跳过：%s", manifestFile.absolutePath) }
                        .getOrNull()
                        ?: return@mapNotNull null
                // 目录名与清单 id 必须一致：不一致说明有人手改过，按清单为准但不认这个目录
                if (manifest.id != child.name || manifest.kind != kind) {
                    Timber.w("PACK 目录 %s 与清单 id/kind 不一致，跳过", child.absolutePath)
                    return@mapNotNull null
                }
                InstalledPack(manifest = manifest, dir = child, builtin = false)
            }
    }

    /** 生成物里我们管的段：owner → 段内行（`CustomYaml` 是唯一解析者，不另写一份） */
    fun generatedSegments(): Map<String, List<String>> {
        val file = generatedFile ?: return emptyMap()
        if (!file.isFile) return emptyMap()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyMap()
        return CustomYaml.readManagedSegments(text)
    }

    /**
     * **状态反查**：`insert:<id>` 段在不在、`reset` 是几。
     *
     * 两种情形必须区分清楚（v2 §2.3 的例外写法）：
     * - 段在 → 以段内 `reset` 为准（`0`＝关、`1`＝开）；
     * - 段不在 → **没有覆盖**，等于随包方案本体的默认；我们的默认表里
     *   `switches/emoji_suggestion/reset = 1`（薄荷 `rime_mint.schema.yaml:28-30`）⇒ 开。
     *
     * 所以「开关显示开但配置里没有该段」在默认开的能力上是**正常且唯一正确**的形态：
     * 默认开的能力用「关＝写覆盖值、开＝删覆盖值」表达，零残留（不变量 4）。
     */
    fun state(pack: InstalledPack): PackState {
        val insertId = insertOf(pack.id)
        if (insertId == null) {
            return PackState(
                enabled = false,
                evidence = "清单没声明插入项，本版只有内置 emoji 接通引擎",
                unswitchable = "这个包只是数据，还没接到任何配置段（本版只接通 emoji）",
            )
        }
        val owner = "${CustomYaml.INSERT_PREFIX}$insertId"
        val segments = generatedSegments()
        val lines = segments[owner]
        if (lines != null) {
            val reset = lines.firstOrNull { it.contains("reset") }?.substringAfterLast(':')?.trim()
            val on = reset == "1"
            return PackState(
                enabled = on,
                evidence = "生成文件有 wanwen:$owner 段，switches 的 reset=$reset",
            )
        }
        val defaultOn = InsertRegistry.defaultOn(insertId)
        return PackState(
            enabled = defaultOn,
            evidence = "生成文件无 wanwen:$owner 段 ⇒ 走默认（${if (defaultOn) "开" else "关"}）",
        )
    }

    /**
     * 引用关系：谁在用它。返回 null＝没人引用，可以卸载。
     *
     * 当前两个引用源（Profile 层还没落地，F1 未实现；将来接上 Profile 只需在这里加一条）：
     * 1. `config.json` 的 `inserts` 说它**开着**（含「默认开」这种没写键的情形）；
     * 2. 生成物里还有 `wanwen:insert:<id>` 段（停用中的覆盖值也算引用——删了包那段就是
     *    指向不存在数据的开关）。
     */
    fun references(pack: InstalledPack): String? {
        // 词库不是「插入项」而是「词库引用」：判据是生成物里的 translator/dictionary 与
        // translator/packs 有没有它（§17.3：被引用时删文件会让下一次部署失败）
        if (pack.kind == PackKind.DICT) return dictReferences(pack)
        val insertId = insertOf(pack.id) ?: return null
        val cfg = config()
        if (cfg != null && cfg.isInsertOn(insertId)) {
            return "配置里已启用 insert:$insertId（先停用再卸载）"
        }
        if (generatedSegments().containsKey("${CustomYaml.INSERT_PREFIX}$insertId")) {
            return "生成文件里还有 wanwen:insert:$insertId 段（先停用并部署成功再卸载）"
        }
        return null
    }

    /** 词库的引用判定：配置里开着，或生成物仍引用这个词库名 */
    private fun dictReferences(pack: InstalledPack): String? {
        val dictName = pack.dir?.let { DictCatalog.dictNameOf(it) } ?: return null
        val cfg = config()
        if (cfg != null && cfg.isInsertOn(InsertRegistry.dict(pack.id))) {
            return "配置里已启用 insert:dict:${pack.id}（先停用再卸载）"
        }
        val refs = DictRefsReader.read(generatedFile)
        if (refs != null && refs.references(dictName)) {
            return "生成文件仍引用词库 $dictName（${refs.evidence(dictName)}）——先停用并部署成功再卸载"
        }
        return null
    }

    /** 卸载：内置拒绝 → 引用拒绝 → 只删 `<packs>/<kind>/<id>` 这一层 */
    fun uninstall(pack: InstalledPack): Result<Unit> =
        runCatching {
            if (pack.builtin) {
                throw PackException(PackError.BUILTIN, "${pack.displayName} 是内置项，不允许卸载（只能停用）")
            }
            references(pack)?.let { reason ->
                throw PackException(PackError.REFERENCED, "${pack.displayName} $reason")
            }
            val dir = pack.dir ?: throw PackException(PackError.NOT_FOUND, "找不到 ${pack.displayName} 的目录")
            val expected = installer.targetDir(pack.manifest).canonicalPath
            if (dir.canonicalPath != expected) {
                throw PackException(
                    PackError.STRUCTURE,
                    "拒绝删除：目录 ${dir.canonicalPath} 不是 ${pack.manifest.kind.id}/${pack.id} 的标准位置",
                )
            }
            if (!dir.deleteRecursively()) {
                throw PackException(PackError.STRUCTURE, "删除失败：${dir.absolutePath}")
            }
            Timber.i("PACK 已卸载：%s/%s", pack.manifest.kind.id, pack.id)
        }
}
