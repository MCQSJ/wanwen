/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.plugins

import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.config.CustomYaml
import com.osfans.trime.wanwen.config.ModelPackage
import com.osfans.trime.wanwen.config.ModelPackageLoader
import java.util.Locale

enum class GrammarModelSource(
    val label: String,
) {
    BUILTIN_LIGHT("内置轻量"),
    CUSTOM_IMPORT("自定义导入"),
}

data class GrammarModelDescriptor(
    val displayName: String,
    val fileName: String,
    val source: GrammarModelSource,
    val sourceLabel: String,
    val sizeLabel: String,
    val enabled: Boolean,
)

/**
 * M1 语言模型元数据与内置资产选择口径（纯 Kotlin，JVM 单测直接断言）。
 *
 * 内置默认词级模型由 [WORD_LEVEL_BUNDLED] 按优先级自动挂载（当前为 `wanwen-distill-v81-gold-zh-hans.gram`）；
 * 拉取与构建脚本见 `tools/models/`。
 */
object GrammarModelPolicy {
    const val BUILTIN_WANWEN_DISPLAY_NAME = "万文统计语言模型（内置）"
    const val BUILTIN_LIGHT_DISPLAY_NAME = "内置轻量模型（八股文）"

    /** M2：内置模型只能启停，不可删除（删掉后无轻量兜底） */
    const val BUILTIN_DELETE_BLOCKED = "内置轻量模型不可删除，可导入其它模型切换"

    fun deleteBlockedReason(entry: PluginEntry): String? =
        if (entry.source == PluginStore.SOURCE_BUILTIN) BUILTIN_DELETE_BLOCKED else null

    fun canDelete(entry: PluginEntry): Boolean = deleteBlockedReason(entry) == null
    const val BUILTIN_GENERIC_DISPLAY_NAME = "内置轻量模型"

    /**
     * R2 严格红线：随包自动挂载只认**词级**模型（Word-level）。
     * `bgc` = BiGram Char 字级/单字级，已实测负优化，绝不能再冒充词级模型。
     * 优先挂载万文自研词级蒸馏模型（当前首选 `wanwen-distill-v81-gold-zh-hans.gram`）。
     */
    val WORD_LEVEL_BUNDLED =
        listOf(
            "wanwen-distill-v81-gold-zh-hans.gram",
            "wanwen-distill-v8-gold-zh-hans.gram",
            "wanwen-distill-v7-gentle-zh-hans.gram",
            "wanwen-distill-v61-sweet-zh-hans.gram",
            "wanwen-distill-v51-prefix-zh-hans.gram",
            "wanwen-distill-v5-best-zh-hans.gram",
            "wanwen-distill-v41-ladder-zh-hans.gram",
            "wanwen-distill-v4-homo-zh-hans.gram",
            "wanwen-distill-v3-strict-zh-hans.gram",
            "wanwen-distill-v2-zh-hans.gram",
            "zh-hans-t-essay-bgw.gram",
            "wanxiang-lts-zh-hans.gram",
        )

    /** 扫描 assets/models 的优先级：只从词级白名单里选，不做任意 `.gram` 兜底 */
    val PREFERRED_BUNDLED = WORD_LEVEL_BUNDLED

    /** alpha66 撤下的随包字级模型文件名（旧安装升级时清理已导入的 builtin 副本） */
    private val RETIRED_CHAR_LEVEL_BUNDLED =
        setOf(
            "zh-hans-t-essay-bgc-compact.gram",
            "zh-hans-t-essay-bgc.gram",
        )

    fun pickBundledAsset(names: List<String>): String? {
        val grams = names.filter { it.endsWith(".gram", ignoreCase = true) }
        return WORD_LEVEL_BUNDLED.firstOrNull { it in grams }
    }

    fun isWordLevelBundledAsset(assetName: String): Boolean {
        val name = assetName.substringAfterLast('/').lowercase(Locale.US)
        return name in WORD_LEVEL_BUNDLED
    }

    fun isRetiredCharLevelBundled(entry: PluginEntry): Boolean {
        if (entry.source != PluginStore.SOURCE_BUILTIN) return false
        val name = entry.file.substringAfterLast('/').lowercase(Locale.US)
        return name in RETIRED_CHAR_LEVEL_BUNDLED
    }

    fun displayNameForAsset(assetName: String): String =
        when {
            assetName.contains("wanwen", ignoreCase = true) -> BUILTIN_WANWEN_DISPLAY_NAME
            assetName.contains("essay", ignoreCase = true) -> BUILTIN_LIGHT_DISPLAY_NAME
            else -> BUILTIN_GENERIC_DISPLAY_NAME
        }

    fun builtinEntry(entries: List<PluginEntry>): PluginEntry? {
        val builtins = entries.filter { it.source == PluginStore.SOURCE_BUILTIN && !it.broken }
        if (builtins.isEmpty()) return null
        return WORD_LEVEL_BUNDLED.firstNotNullOfOrNull { preferred ->
            builtins.firstOrNull { it.file.substringAfterLast('/').equals(preferred, ignoreCase = true) }
        } ?: builtins.first()
    }

    fun sourceOf(entry: PluginEntry): GrammarModelSource =
        if (entry.source == PluginStore.SOURCE_BUILTIN) GrammarModelSource.BUILTIN_LIGHT else GrammarModelSource.CUSTOM_IMPORT

    fun describe(entry: PluginEntry): GrammarModelDescriptor {
        val source = sourceOf(entry)
        val file = entry.file.substringAfterLast('/')
        val display =
            when (source) {
                GrammarModelSource.BUILTIN_LIGHT -> displayNameForAsset(file)
                GrammarModelSource.CUSTOM_IMPORT -> entry.name.ifBlank { file }
            }
        return GrammarModelDescriptor(
            displayName = display,
            fileName = file,
            source = source,
            sourceLabel = source.label,
            sizeLabel = formatSize(entry.size),
            enabled = entry.enabled,
        )
    }

    /** 首次启动：只有当前没有生效模型才自动启用内置轻量；已有启用模型绝不覆盖 */
    fun shouldEnableBundled(hasEnabledModel: Boolean): Boolean = !hasEnabledModel

    /**
     * 内置模型随 APK 更新官方清单参数时（如刷新 `max_homophones` 或关闭 `translator/contextual_suggestions`），
     * 仅对 `SOURCE_BUILTIN` 且 `grammar/language` 完全匹配的条目原地同步，绝不触碰自定义模型。
     */
    fun shouldRefreshBuiltinParams(
        entry: PluginEntry,
        language: String,
        official: Map<String, String>?,
    ): Boolean =
        entry.source == PluginStore.SOURCE_BUILTIN &&
            official != null &&
            official[PARAM_LANGUAGE] == language &&
            entry.params != official

    // ---- M3：模型包 v1 参数持久化 / 渲染（纯 Kotlin，JVM 单测直接跑） ----

    const val PARAM_LANGUAGE = "grammar/language"

    /** 通用安全默认参数：未知裸 `.gram` 才用（默认关闭跨上屏上下文抢排，交由神经模型统一仲裁） */
    fun genericParams(language: String): LinkedHashMap<String, String> =
        linkedMapOf(
            PARAM_LANGUAGE to language,
            "grammar/collocation_max_length" to WanwenSpec.GRAMMAR_COLLOCATION_MAX_LENGTH.toString(),
            "grammar/collocation_min_length" to WanwenSpec.GRAMMAR_COLLOCATION_MIN_LENGTH.toString(),
            "translator/contextual_suggestions" to "false",
        )

    /** 按语言名匹配随包官方清单（如 wanxiang-lts-zh-hans → 万象 9 项） */
    fun officialParams(
        language: String,
        assetLoader: (String) -> String?,
    ): Map<String, String>? =
        ModelPackageLoader.officialParamsFor(assetLoader, language)?.let { normalizeParams(it, language) }

    /**
     * 导入时决定该模型条目的 params：
     * 1. zip 带 `model.json` → 用清单里的 params；
     * 2. 裸 `.gram` / 清单缺失 → 按语言匹配随包官方清单；
     * 3. 都不匹配 → 通用安全默认。
     */
    fun paramsForImport(
        language: String,
        manifest: ModelPackage?,
        assetLoader: (String) -> String?,
    ): LinkedHashMap<String, String> =
        when {
            manifest != null -> normalizeParams(manifest.paramMap(), language)
            else -> officialParams(language, assetLoader)?.let { LinkedHashMap(it) } ?: genericParams(language)
        }

    private fun normalizeParams(
        params: Map<String, String>,
        language: String,
    ): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((key, value) in params) {
            val k = key.trim()
            if (k.isNotEmpty()) out[k] = value
        }
        if (out[PARAM_LANGUAGE].isNullOrBlank()) out[PARAM_LANGUAGE] = language
        return out
    }

    private val PARAM_ORDER =
        listOf(
            "grammar/collocation_max_length",
            "grammar/collocation_min_length",
            "grammar/collocation_penalty",
            "grammar/non_collocation_penalty",
            "grammar/weak_collocation_penalty",
            "grammar/rear_penalty",
            "translator/contextual_suggestions",
            "translator/max_homophones",
        )

    /**
     * 生成 `wanwen:grammar` 段的完整行。
     *
     * `grammar/<key>` 写进嵌套 `grammar:` 映射；其余（`translator/<key>`）写平铺路径。
     * 键序固定：官方清单 9 项逐行稳定输出，删掉/停用模型时整段随配置一起消失。
     */
    fun renderGrammarLines(
        language: String,
        params: Map<String, String>,
    ): List<String> {
        val merged = normalizeParams(params, language)
        val grammarEntries =
            merged.entries
                .filter { it.key.startsWith("grammar/") && it.key != PARAM_LANGUAGE }
                .sortedWith(compareBy({ PARAM_ORDER.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.key }))
        val otherEntries =
            merged.entries
                .filter { !it.key.startsWith("grammar/") }
                .sortedWith(compareBy({ PARAM_ORDER.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.key }))
        val indent = CustomYaml.INDENT
        val depth2 = indent + indent
        val lines = ArrayList<String>()
        lines += "${indent}grammar:"
        lines += "${depth2}language: ${CustomYaml.literal(language)}"
        for ((key, value) in grammarEntries) {
            lines += "${depth2}${key.removePrefix("grammar/")}: ${CustomYaml.literal(value)}"
        }
        for ((key, value) in otherEntries) {
            lines += "${indent}${key}: ${CustomYaml.literal(value)}"
        }
        return lines
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}
