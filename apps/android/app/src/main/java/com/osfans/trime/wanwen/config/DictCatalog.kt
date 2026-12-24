/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import com.osfans.trime.wanwen.WanwenSpec
import timber.log.Timber
import java.io.File

/**
 * 一个词库（`docs/设计-地基规范.md` §17.1 `kind: dict`）。
 *
 * [id] 是**包 id**（段标记 `wanwen:insert:dict:<id>` 用它），[dictName] 是 **Rime 词库名**
 * （`.dict.yaml` 的文件名去掉后缀，写进 `translator/dictionary` 或 `translator/packs` 用它）。
 * 两者分开是因为包可以改名、可以带版本，而词库名一旦被配置引用就绑死在 Rime 的文件查找上。
 *
 * 基础词库不是包：它是随包方案本体自带的 `rime_mint.dict.yaml`（47 MB，含 10 个
 * `import_tables`），在 APK 的 assets 里，没有安装目录，所以 [builtin] 恒为 true。
 */
data class DictEntry(
    val id: String,
    val dictName: String,
    val builtin: Boolean,
) {
    /** 写进 `config.json` / 生成物的插入项 id：`dict:<id>` */
    val insertId: String get() = InsertRegistry.dict(id)
}

/**
 * 盘上有哪些词库：内置基础词库 + `packs/dict/<id>/payload/<name>.dict.yaml`。
 *
 * **只做文件系统判定，不碰 Android**：配置生成与状态反查都要在 JVM 单测里跑，
 * 而这两件事最容易错成「界面说开着、配置里其实没有」。
 */
object DictCatalog {
    /** 基础词库的包 id（与 `PackManifest` 的命名规则一致：小写连字符） */
    const val BASE_ID = "rime-mint"

    const val DIR_PACKS = "packs"
    const val DIR_RIME = "rime"
    const val DIR_SHARED = "shared"
    const val KIND_DIR = "dict"
    const val PAYLOAD_DIR = "payload"
    const val DICT_SUFFIX = ".dict.yaml"
    const val MANIFEST = "manifest.json"

    /** 基础词库：词库名＝随包方案的 `translator/dictionary`（`rime_mint.schema.yaml:212`） */
    fun base(): DictEntry = DictEntry(id = BASE_ID, dictName = WanwenSpec.DEFAULT_SCHEMA_ID, builtin = true)

    /**
     * 全部词库条目（基础词库恒在第一位）。
     *
     * 目录名就是包 id（`PackRegistry` 装包时也要求目录名与清单 id 一致），payload 里
     * **恰好一个** `.dict.yaml` 才算数——多个就无法判断该引用哪个，宁可不引用。
     */
    fun scan(baseDir: File): List<DictEntry> {
        val root = File(File(baseDir, DIR_PACKS), KIND_DIR)
        val children = root.listFiles() ?: return listOf(base())
        val external =
            children
                .filter { it.isDirectory && !it.name.endsWith(".tmp") && File(it, MANIFEST).isFile }
                .mapNotNull { dir ->
                    val dictName =
                        dictNameOf(dir) ?: run {
                            Timber.w("词库包 %s 的 payload 里没有唯一的 %s，配置不引用它", dir.name, DICT_SUFFIX)
                            return@mapNotNull null
                        }
                    DictEntry(id = dir.name, dictName = dictName, builtin = false)
                }.filter { it.id != BASE_ID }
                .sortedBy { it.id }
        return listOf(base()) + external
    }

    /** 词库包里的词库名（payload 下唯一的 `.dict.yaml` 的文件名）；不合规返回 null */
    fun dictNameOf(packDir: File): String? {
        val payload = File(packDir, PAYLOAD_DIR)
        val files = payload.listFiles()?.filter { it.isFile && it.name.endsWith(DICT_SUFFIX) }.orEmpty()
        if (files.size != 1) return null
        return files.first().name.removeSuffix(DICT_SUFFIX)
    }

    /** 词库在 Rime 用户目录里的落点（`<用户数据>/rime/<词库名>.dict.yaml`） */
    fun rimeCopy(
        baseDir: File,
        dictName: String,
    ): File = File(File(baseDir, DIR_RIME), "$dictName$DICT_SUFFIX")

    /**
     * 词库文件到底在哪：用户目录优先，再随包 `shared/`。
     *
     * 这个顺序不是我们定的，是 librime 的查找顺序（`service.cc:167-172` 的
     * `FallbackResourceResolver`：root = 用户目录，fallback = 随包目录）——
     * **内置基础词库就只在 `shared/` 里**，只认 `rime/` 会把它误判成「文件不在」。
     */
    fun fileIn(
        baseDir: File,
        dictName: String,
    ): File? = rimeCopy(baseDir, dictName).takeIf { it.isFile }
        ?: File(File(baseDir, DIR_SHARED), "$dictName$DICT_SUFFIX").takeIf { it.isFile }

    /**
     * 文件真在场的词库：基础词库（随包 assets，恒在）＋ 已 stage 到 `rime/` 的外部词库。
     *
     * **配置只许引用在场的词库**：引用一个不存在的词库会让部署直接失败（`source file
     * '...' does not exist.` → `dictionary '...' failed to compile.`），比不启用更糟。
     */
    fun available(baseDir: File): List<DictEntry> = scan(baseDir).filter { it.builtin || fileIn(baseDir, it.dictName) != null }
}

/** 词库在配置里的最终形态：一个是主词库（`translator/dictionary`），其余进 packs。 */
data class DictLayout(
    val primary: DictEntry,
    val packs: List<DictEntry>,
)

/**
 * 已启用的词库 → 配置里的排布。
 *
 * 规则（`docs/设计-地基规范.md` §17.1 / 本任务 T-163）：
 * 1. 基础词库启用时排第一（沿用随包方案本体的 `dictionary: rime_mint`，行为不变）；
 * 2. 外部词库按 id 排序追加，第一个进 `translator/packs/@0`，第二个 `@1`……
 *    —— **下标是必须的**：`translator/packs/@next` 在同一个 `patch:` 映射里
 *    两条同键的补丁只有最后一条生效（YAML 重复键），两个词库就会静默丢一个；
 * 3. **一个都不剩时回落基础词库**：`translator/dictionary` 为空会让
 *    `DictionaryComponent::Create` 返回 null（`dictionary.cc:449-451`），
 *    部署随即失败（`deployment_tasks.cc:370-372`）——所以配置永远不许为空。
 */
object DictPlanBuilder {
    fun layout(
        entries: List<DictEntry>,
        enabled: Set<String>,
    ): DictLayout {
        val ordered = ArrayList<DictEntry>()
        entries.filter { it.builtin && it.id in enabled }.forEach { ordered += it }
        entries.filterNot { it.builtin }.filter { it.id in enabled }.sortedBy { it.id }.forEach { ordered += it }
        val distinct = ordered.distinctBy { it.dictName }
        if (distinct.isEmpty()) {
            val base = entries.firstOrNull { it.builtin } ?: DictCatalog.base()
            return DictLayout(primary = base, packs = emptyList())
        }
        return DictLayout(primary = distinct.first(), packs = distinct.drop(1))
    }

    /**
     * 能不能停用：停用后**至少要留一个**在场的词库，否则返回一句原因。
     *
     * 这不是洁癖：没有词库就没有 `dictionary`，部署直接失败，用户看到的是「设置改完
     * 输入法崩了」，而真正的原因藏在部署日志里。
     */
    fun blockDisable(
        entries: List<DictEntry>,
        enabled: Set<String>,
        id: String,
    ): String? {
        val target = entries.firstOrNull { it.id == id } ?: return null
        val rest = entries.filter { it.id != id && it.id in enabled }
        if (rest.isEmpty()) {
            return "「${target.dictName}」是当前唯一启用的词库：停用后没有词库可部署，先启用另一个词库"
        }
        return null
    }
}

/** 生成后的 `rime_mint.custom.yaml` 里**实际**引用了哪些词库（状态反查的唯一依据） */
data class DictRefs(
    val primary: String?,
    val packs: List<String>,
) {
    fun references(dictName: String): Boolean = dictName == primary || packs.contains(dictName)

    /**
     * 反查结论的一句话依据（写进界面小字与日志，便于事后核对「为什么它说开着」）。
     */
    fun evidence(dictName: String): String = when {
        primary == null -> "生成文件里没有 translator/dictionary 行"
        dictName == primary -> "生成文件 translator/dictionary = $dictName"
        packs.contains(dictName) -> "生成文件 translator/packs 含 $dictName"
        else -> "生成文件未引用 $dictName（dictionary=$primary，packs=${packs.ifEmpty { listOf("-") }.joinToString(",")}）"
    }
}

/**
 * 读生成物反查词库引用：`translator/dictionary` 取 base 段，`translator/packs/@<i>` 取每个
 * `wanwen:insert:dict:<id>` 段；下标顺序即 packs 顺序。
 *
 * [read] 返回 null＝还没生成过（调用方按「基础词库默认开、外部默认关」处理），
 * 与「生成了但一个都没引用」区分开——后者说明用户真的把基础词库停掉了。
 */
object DictRefsReader {
    private val PACK_KEY = Regex("\"translator/packs/@(\\d+)\"")

    fun read(generated: File?): DictRefs? {
        val file = generated ?: return null
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        val segments = CustomYaml.readManagedSegments(text)
        val primary =
            segments[CustomYaml.BASE]
                ?.firstOrNull { it.contains("\"translator/dictionary\"") }
                ?.let { valueOf(it) }
        val packs = ArrayList<Pair<Int, String>>()
        val prefix = "${CustomYaml.INSERT_PREFIX}${InsertRegistry.DICT_PREFIX}"
        segments.forEach { (owner, lines) ->
            if (!owner.startsWith(prefix)) return@forEach
            lines.forEach { line ->
                val index = PACK_KEY.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@forEach
                val name = valueOf(line) ?: return@forEach
                packs += index to name
            }
        }
        if (primary == null && packs.isEmpty()) return null
        return DictRefs(primary = primary, packs = packs.sortedBy { it.first }.map { it.second })
    }

    private fun valueOf(line: String): String? {
        val raw = line.substringAfter(':', "").trim().removeSurrounding("\"").trim()
        return raw.ifEmpty { null }
    }
}
