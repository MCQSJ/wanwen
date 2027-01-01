/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.File

/** alpha75 拼音方案：全拼（默认）/ 小鹤双拼 / 自然码双拼 */
enum class PinyinScheme(
    val id: String,
    val label: String,
) {
    FULL("full", "全拼"),
    XIAOHE("xiaohe", "小鹤双拼"),
    ZIRANMA("ziranma", "自然码"),
    ;

    companion object {
        fun byId(id: String?): PinyinScheme? = entries.firstOrNull { it.id == id }
    }
}

/**
 * 唯一用户配置（`files/wanwen/config.json`）的**内存模型 + 落盘**。
 *
 * v2 结构（`docs/设计-配置规范-v2.md` §4）：**只保存用户偏离项**
 *
 * ```jsonc
 * { "version": 2,
 *   "params":  { "menu/page_size": 9 },       // 只写用户改过的（等于默认值的不写）
 *   "inserts": { "fuzzy_pinyin": true } }     // 只写与默认不同的
 * ```
 *
 * 没有 `base` 块：基础内容（方案、词库入口、引擎组件）由随包方案本体 + 代码常量决定，
 * 不暴露、也不进 config.json。于是「恢复默认」＝把键删掉，而不是写回一份默认值拷贝；
 * 默认值只有一个来源——[ConfigDefaults]。
 *
 * JSON 用 kotlinx.serialization（app 已有该依赖）：这样解析逻辑能在 JVM 单测里逐条钉死，
 * 不依赖 Android 的 `org.json` stub。
 */
class WanwenConfig {
    var version: Int = VERSION

    /** 只存用户偏离项：键 → 值（字符串，整数参数存十进制） */
    val params = LinkedHashMap<String, String>()

    /** 只存与默认不同的插入项：id → 状态 */
    val inserts = LinkedHashMap<String, Boolean>()

    /**
     * 语法模型（导入的 `.gram`）挂哪个语言；`null` = 没挂。
     *
     * 这是**配置的唯一真相源**：`rime_mint.custom.yaml` 里的 grammar 段由它生成，
     * 插件管理器不再自己往 YAML 里写（T-167 ④）。
     */
    var grammar: String? = null

    /** Rime 自带的按键纠错（`translator/enable_correction`）；**默认开** */
    var correction: Boolean = true

    /**
     * 长串减负开关（alpha68 默认值由 L2 实测决定；不作为用户配置项落盘）。
     * `translator/enable_word_completion` / `translator/always_show_comments`
     */
    var enableWordCompletion: Boolean = true

    var alwaysShowComments: Boolean = true

    /** 中英混输（melt_eng / cn_en 子翻译器）；默认开，关＝在 userDir 补丁里置 null */
    var mixedInput: Boolean = true

    /** 模糊音细粒度分组（默认三组：平翘舌 / 前后鼻音 / n-l）；仅在偏离默认时写入 config.json */
    val fuzzyGroups: LinkedHashSet<String> = LinkedHashSet(ConfigEngine.DEFAULT_FUZZY_GROUPS)

    /** alpha75 拼音方案（26 键）；仅非默认 FULL 时写入 config.json */
    var pinyinScheme: PinyinScheme = PinyinScheme.FULL

    /** alpha78.2 自带扩展词库只存「关闭」的偏离项：id → false（默认四个全开） */
    val dictBuiltin: LinkedHashMap<String, Boolean> = LinkedHashMap()

    /** alpha78.2 自定义扩展词库只存「关闭」的偏离项：词库名 → false（默认导入即开） */
    val dictCustom: LinkedHashMap<String, Boolean> = LinkedHashMap()

    fun isBuiltinDictOn(@Suppress("UNUSED_PARAMETER") id: String): Boolean = true

    fun putBuiltinDict(
        id: String,
        on: Boolean,
    ) {
        if (on) dictBuiltin.remove(id) else dictBuiltin[id] = false
    }

    fun isCustomDictOn(name: String): Boolean = dictCustom[name] ?: true

    fun putCustomDict(
        name: String,
        on: Boolean,
    ) {
        if (on) dictCustom.remove(name) else dictCustom[name] = false
    }


    fun param(key: String): String? = params[key]

    /** 有效值＝用户值，没有就是我们的默认值 */
    fun paramOr(key: String): String? = params[key] ?: ConfigDefaults.value(key)

    fun isInsertOn(id: String): Boolean = inserts[id] ?: InsertRegistry.defaultOn(id)

    /** 写参数：等于默认值就删键（保持「只存偏离项」） */
    fun putParam(
        key: String,
        value: String?,
    ) {
        if (value == null || value == ConfigDefaults.value(key)) params.remove(key) else params[key] = value
    }

    /** 写插入项：等于默认状态就删键 */
    fun putInsert(
        id: String,
        on: Boolean,
    ) {
        if (on == InsertRegistry.defaultOn(id)) inserts.remove(id) else inserts[id] = on
    }

    fun toJson(): String {
        val root =
            buildJsonObject {
                put("version", version)
                put(
                    "params",
                    buildJsonObject {
                        params.forEach { (k, v) ->
                            val n = v.toIntOrNull()
                            if (n != null) put(k, n) else put(k, v)
                        }
                    },
                )
                put(
                    "inserts",
                    buildJsonObject {
                        inserts.forEach { (k, v) -> put(k, v) }
                    },
                )
                grammar?.let { put("grammar", it) }
                if (!correction) put("correction", false)
                if (!mixedInput) put("mixed_input", false)
                if (fuzzyGroups != ConfigEngine.DEFAULT_FUZZY_GROUPS) {
                    put("fuzzy_groups", fuzzyGroups.joinToString(","))
                }
                if (pinyinScheme != PinyinScheme.FULL) put("pinyin_scheme", pinyinScheme.id)
                if (dictBuiltin.isNotEmpty()) {
                    put(
                        "dict_builtin",
                        buildJsonObject {
                            dictBuiltin.forEach { (k, v) -> put(k, v) }
                        },
                    )
                }
                if (dictCustom.isNotEmpty()) {
                    put(
                        "dict_custom",
                        buildJsonObject {
                            dictCustom.forEach { (k, v) -> put(k, v) }
                        },
                    )
                }
            }
        return PRETTY.encodeToString(JsonObject.serializer(), root)
    }

    companion object {
        const val VERSION = 2

        private val PRETTY = Json { prettyPrint = true }

        /** 解析失败会抛异常：调用方（[ConfigStore.read]）决定「按未配置处理」 */
        fun fromJson(text: String): WanwenConfig {
            val cfg = WanwenConfig()
            val root = Json.parseToJsonElement(text).jsonObject
            val version = primitiveText(root["version"])?.toIntOrNull() ?: 1
            if (version >= VERSION) {
                cfg.version = version
                (root["params"] as? JsonObject)?.forEach { (key, value) ->
                    primitiveText(value)?.let { cfg.params[key] = it }
                }
                (root["inserts"] as? JsonObject)?.forEach { (key, value) ->
                    cfg.inserts[key] = booleanOf(value)
                }
                cfg.grammar = primitiveText(root["grammar"])?.takeIf { it.isNotBlank() }
                // 缺字段（旧档 / 首次生成）按默认开；显式 false 才关
                cfg.correction = root["correction"]?.let { booleanOf(it) } ?: true
                cfg.mixedInput = root["mixed_input"]?.let { booleanOf(it) } ?: true
                primitiveText(root["fuzzy_groups"])?.let { raw ->
                    val parsed =
                        raw.split(',')
                            .map { it.trim() }
                            .filterTo(LinkedHashSet()) { ConfigEngine.FuzzyGroup.byId(it) != null }
                    if (parsed.isNotEmpty()) {
                        cfg.fuzzyGroups.clear()
                        cfg.fuzzyGroups.addAll(parsed)
                    }
                }
                cfg.pinyinScheme = PinyinScheme.byId(primitiveText(root["pinyin_scheme"])) ?: PinyinScheme.FULL
                (root["dict_builtin"] as? JsonObject)?.forEach { (id, value) ->
                    if (!booleanOf(value)) cfg.dictBuiltin[id] = false
                }
                (root["dict_custom"] as? JsonObject)?.forEach { (name, value) ->
                    if (!booleanOf(value)) cfg.dictCustom[name] = false
                }
                cfg.prune()
                return cfg
            }
            // v1（T-157）：params 是 {value:…} 对象、toggles/models 两块分开、还带着
            // 「从 schema 解析」时代播种的 max_homophones。迁移规则：只搬我们还认的键
            // （max_homophones 等已归模型包，搬过来就是错）。
            cfg.version = VERSION
            (root["params"] as? JsonObject)?.forEach { (key, value) ->
                if (ParamRegistry.byKey(key) == null) return@forEach
                paramValue(value)?.let { cfg.params[key] = it }
            }
            (root["toggles"] as? JsonObject)?.forEach { (key, value) ->
                if (InsertRegistry.byId(key) == null) return@forEach
                cfg.inserts[key] = booleanOf(value)
            }
            (root["models"] as? JsonObject)?.forEach { (id, value) ->
                val insertId = InsertRegistry.model(id)
                if (InsertRegistry.byId(insertId) == null) return@forEach
                cfg.inserts[insertId] = booleanOf(value)
            }
            cfg.prune()
            Timber.i("config.json 从 v1 迁移到 v2：params=%d inserts=%d", cfg.params.size, cfg.inserts.size)
            return cfg
        }

        /** 标量 → 文本：`9` / `"9"` / `true` 都认；`null` / 复合值返回 null */
        private fun primitiveText(element: kotlinx.serialization.json.JsonElement?): String? =
            when (element) {
                null, is JsonNull -> null
                is JsonPrimitive -> element.content
                else -> null
            }

        /** v2 的裸布尔 / v1 的 `{"on": true}` 都认 */
        private fun booleanOf(element: kotlinx.serialization.json.JsonElement?): Boolean {
            primitiveText(element)?.let { return it.equals("true", ignoreCase = true) }
            return primitiveText((element as? JsonObject)?.get("on"))?.equals("true", ignoreCase = true) ?: false
        }

        /** 参数值：v2 是裸标量，v1 是 `{"value": …}` */
        private fun paramValue(element: kotlinx.serialization.json.JsonElement?): String? =
            primitiveText(element) ?: primitiveText((element as? JsonObject)?.get("value"))
    }

    /** 丢掉未登记 / 等于默认的条目，保证落盘内容永远是「最小偏离集」 */
    fun prune() {
        params.keys.retainAll { ParamRegistry.byKey(it) != null }
        params.keys.toList().forEach { key -> putParam(key, params[key]) }
        // 词库（`dict:<包 id>`）是运行期才装上的，登记表里没有它们——不能按登记表裁剪，
        // 否则导入一个词库、启用、重开设置页，启用状态就被 prune 掉了
        inserts.keys.retainAll { InsertRegistry.byId(it) != null || InsertRegistry.isDict(it) }
        inserts.keys.toList().forEach { id -> putInsert(id, inserts[id] ?: false) }
        dictBuiltin.keys.retainAll(DictFileBuilder.BUILTIN_IDS)
        dictBuiltin.keys.toList().forEach { id -> putBuiltinDict(id, dictBuiltin[id] ?: true) }
        dictCustom.keys.toList().forEach { name -> putCustomDict(name, dictCustom[name] ?: true) }
    }
}

/** `config.json` 的读写：原子替换（先写临时文件再改名），不留半写状态 */
object ConfigStore {
    fun file(baseDir: File): File = File(File(baseDir, "wanwen"), "config.json")

    fun read(baseDir: File): WanwenConfig? {
        val f = file(baseDir)
        if (!f.isFile) return null
        return runCatching { WanwenConfig.fromJson(f.readText()) }
            .onFailure { Timber.w(it, "读取 config.json 失败，按未配置处理") }
            .getOrNull()
    }

    fun write(
        baseDir: File,
        cfg: WanwenConfig,
    ) {
        val target = file(baseDir)
        val dir = target.parentFile ?: throw IllegalStateException("config.json 父目录为空")
        dir.mkdirs()
        // 唯一临时文件名，避免多线程/并发写互踩 config.json.tmp
        val tmp = File.createTempFile("config-", ".tmp", dir)
        try {
            tmp.writeText(cfg.toJson())
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                }
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
