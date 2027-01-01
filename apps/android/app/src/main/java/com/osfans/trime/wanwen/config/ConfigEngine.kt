/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.Context
import com.osfans.trime.wanwen.WanwenSettings
import com.osfans.trime.wanwen.WanwenSpec
import com.osfans.trime.wanwen.plugins.GrammarModelPolicy
import com.osfans.trime.wanwen.plugins.PluginStore
import timber.log.Timber
import java.io.File

/**
 * 配置引擎：**唯一写者**（`docs/设计-配置规范-v2.md` §4）。
 *
 * ```
 * files/wanwen/config.json            ← 唯一用户配置（只存用户偏离项）
 *        │  ConfigEngine.regenerate()
 *        ▼
 * files/rime/rime_mint.custom.yaml    ← 唯一生成物（三段：base / params / insert:<id>）
 * ```
 *
 * 三类内容（v2 §1）：
 * - **base**：构成输入法的固定行为，谁也不能改；恒定输出（引擎组件、`speller/algebra`
 *   一律以随包方案本体为基线，**不覆盖**，这里只钉住词库入口）；
 * - **params**：一个数值；输出＝用户值或 [ConfigDefaults] 的默认值，**每个键都必须出现**；
 * - **inserts**：一整块能力；开＝整段插入、关＝整段移除，停用项**零残留行**。
 *
 * 五条不变量（v2 §4，逐条都有单测）：
 * 1. 段内归生成器，**段外一字节不动**；
 * 2. 同一份输入 → 字节级同一份输出（sha256 相同）；
 * 3. 任何 `params` 键都必须出现在输出里（值为用户值或我们的默认值）；
 * 4. 停用的插入项不得出现任何一行（含模型参数 `max_homophones` 这类）；
 * 5. 部署走空闲门（[DeployGate]），打字中不 deploy。
 */
object ConfigEngine {
    private const val DIR_WANWEN = "wanwen"
    private const val DIR_RIME = "rime"

    /** T9 原生派生方案：由 ConfigEngine 在 userDir 动态生成，不碰 assets/shared/ */
    const val T9_SCHEMA_ID = "wanwen_t9"
    private const val DEFAULT_CUSTOM_FILE = "default.custom.yaml"

    /** alpha75 双拼段 owner：覆盖 speller/algebra（随包方案本体不动），切回全拼时整段移除 */
    const val DOUBLE_PINYIN_OWNER = "insert:double_pinyin"

    /**
     * alpha75 英文混排（melt_eng）权重上限：低于中文 translator 的 1.2，
     * 实测 0.8 即可让 DeepSeek/ChatGPT/GitHub/Python/API/APK 等直出首位（18/25 精确 + Wi-Fi），
     * 同时确保 an/in/me/he 与简拼 tm（他们，不误劫持为 TM）等高频中文零劫持。
     */
    const val MELT_ENG_INITIAL_QUALITY = "0.8"

    /** 模糊拼音分组：修正 `^([zcs])([^h])` 防派生 `zhh`，并限制 `([aei])n$` 防派生无效 `ung` */
    enum class FuzzyGroup(
        val id: String,
        val title: String,
        val shortLabel: String,
        val rules: List<String>,
        val defaultOn: Boolean,
    ) {
        RETROFLEX(
            id = "zcs",
            title = "平翘舌（z/zh · c/ch · s/sh）",
            shortLabel = "平翘舌",
            rules = listOf("derive/^([zcs])h/\$1/", "derive/^([zcs])([^h])/\$1h\$2/"),
            defaultOn = true,
        ),
        NASAL(
            id = "ang",
            title = "前后鼻音（an/ang · en/eng · in/ing）",
            shortLabel = "前后鼻音",
            rules = listOf("derive/([aei])ng\$/\$1n/", "derive/([aei])n\$/\$1ng/"),
            defaultOn = true,
        ),
        NL(
            id = "nl",
            title = "鼻边音（n / l）",
            shortLabel = "n/l",
            rules = listOf("derive/^n/l/", "derive/^l/n/"),
            defaultOn = false,
        ),
        FH(
            id = "fh",
            title = "唇齿舌根（f / h）",
            shortLabel = "f/h",
            rules = listOf("derive/^f/h/", "derive/^h/f/"),
            defaultOn = false,
        ),
        RL(
            id = "rl",
            title = "边擦音（r / l）",
            shortLabel = "r/l",
            rules = listOf("derive/^r/l/", "derive/^l/r/"),
            defaultOn = false,
        ),
        ;

        companion object {
            fun byId(id: String): FuzzyGroup? = entries.firstOrNull { it.id == id }
        }
    }

    /** 默认启用的模糊音分组 id（克制默认：平翘舌 + 前后鼻音；n/l 等区域分组按需勾选） */
    val DEFAULT_FUZZY_GROUPS: Set<String> =
        FuzzyGroup.entries.filter { it.defaultOn }.mapTo(LinkedHashSet()) { it.id }

    /** 默认模糊拼音的 4 条 derive 规则（双向） */
    val FUZZY_RULES: List<String> = fuzzyRulesFor(DEFAULT_FUZZY_GROUPS)

    /** 按用户选中的分组生成模糊音 derive 规则；空集兜底为默认三组，避免总开关成空壳 */
    fun fuzzyRulesFor(groups: Set<String>): List<String> {
        val selected = FuzzyGroup.entries.filter { it.id in groups }
        val active = if (selected.isEmpty()) FuzzyGroup.entries.filter { it.defaultOn } else selected
        return active.flatMap { it.rules }
    }

    private val engineLock = Any()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var config: WanwenConfig? = null

    @Volatile
    private var switchEntries: List<MiniYaml.Switch>? = null

    // ---- 初始化与路径 ----

    fun init(context: Context) {
        if (appContext != null) return
        synchronized(engineLock) {
            if (appContext == null) appContext = context.applicationContext
        }
    }

    private fun requireContext(): Context =
        appContext ?: throw IllegalStateException("ConfigEngine.init(context) 未调用")

    fun baseDir(context: Context): File = context.getExternalFilesDir(null) ?: context.filesDir

    fun configFile(context: Context = requireContext()): File = ConfigStore.file(baseDir(context))

    fun generatedFile(context: Context = requireContext()): File =
        File(File(baseDir(context), DIR_RIME), "${WanwenSpec.DEFAULT_SCHEMA_ID}.custom.yaml")

    /**
     * 检测磁盘上已生成的 `wanwen_t9.schema.yaml` 是否仍残留旧版 `corrector_filter`
     * 或尚未升级为混合字母表 `abcdefghijklmnopqrstuvwxyz23456789'`
     * （升级 APK 后免手动重建索引，启动时按需一次性升级并重部署）。
     */
    fun needsT9SchemaUpgrade(context: Context): Boolean {
        val file = File(File(baseDir(context), DIR_RIME), "$T9_SCHEMA_ID.schema.yaml")
        if (!file.isFile) return false
        return runCatching {
            val text = file.readText(Charsets.UTF_8)
            text.contains("lua_filter@*corrector_filter") ||
                !text.contains("alphabet: \"abcdefghijklmnopqrstuvwxyz23456789'\"")
        }.getOrDefault(false)
    }

    private fun readAsset(
        context: Context,
        path: String,
    ): String? = runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()

    /**
     * 随包方案本体里 `switches:` 的清单。
     *
     * **只用来定位开关下标**（`switches/@<i>/reset`），不读任何默认值——默认值在
     * [ConfigDefaults]，v2 §〇.1 已把「从 schema 解析默认值」这条推翻。
     */
    private fun switches(context: Context): List<MiniYaml.Switch> {
        switchEntries?.let { return it }
        synchronized(engineLock) {
            switchEntries?.let { return it }
            val text = readAsset(context, "shared/${WanwenSpec.DEFAULT_SCHEMA_ID}.schema.yaml")
            val parsed = if (text != null) MiniYaml.switchEntries(text) else emptyList()
            if (parsed.isEmpty()) Timber.w("方案本体里没有 switches 段，开关类插入项无法定位下标")
            switchEntries = parsed
            return parsed
        }
    }

    fun switchIndex(
        context: Context,
        name: String,
    ): Int? = switches(context).indexOfFirst { it.name == name }.takeIf { it >= 0 }

    // ---- 读取 ----

    fun current(context: Context = requireContext()): WanwenConfig {
        // 快路径无锁返回已加载配置，避免主线程每按一字竞争 engineLock
        config?.let { return it }
        return synchronized(engineLock) {
            // 入口幂等 init：设置页可能比引擎先起来（还没人调过 init），这里兜住。
            init(context)
            config?.let { return it }
            val base = baseDir(context)
            val loaded = ConfigStore.read(base)
            val cfg = loaded ?: WanwenConfig()
            // 旧版本把「挂了哪个语法模型」写在 custom.yaml 的 `wanwen-grammar` 段里，config.json
            // 没有这个字段。升级后第一次生成会把旧段摘掉，所以这里从 plugins.json 反查一次，
            // 把已启用的模型播种进 config.json；否则升级即静默停用。
            if (loaded != null && cfg.grammar == null) {
                val enabled =
                    runCatching {
                        com.osfans.trime.wanwen.plugins.PluginStore(context)
                            .list()
                            .firstOrNull {
                                it.type == com.osfans.trime.wanwen.plugins.PluginStore.TYPE_GRAMMAR &&
                                    it.enabled && !it.broken
                            }
                    }.getOrNull()
                if (enabled != null) {
                    cfg.grammar = enabled.file.substringAfterLast('/').removeSuffix(WanwenSpec.GRAMMAR_EXTENSION)
                    ConfigStore.write(base, cfg)
                }
            }
            if (loaded == null) ConfigStore.write(base, cfg)
            config = cfg
            cfg
        }
    }

    /**
     * 在 `engineLock` 保护下安全修改并原子落盘 `config.json`（供 DictManager 等跨模块调用，
     * 严禁调用方绕开锁直接改 `current()` 返回的可变对象并调用 `ConfigStore.write`）。
     */
    fun <T> mutate(
        context: Context = requireContext(),
        regenerate: Boolean = true,
        block: (WanwenConfig) -> T,
    ): T =
        synchronized(engineLock) {
            val cfg = current(context)
            val result = block(cfg)
            ConfigStore.write(baseDir(context), cfg)
            if (regenerate) regenerate(context)
            result
        }

    // ---- 生成 ----

    /**
     * 重建 `rime_mint.custom.yaml`。
     *
     * @return true＝文件内容有变化（调用方据此决定要不要 deploy）
     */
    fun regenerate(context: Context = requireContext()): Boolean =
        synchronized(engineLock) {
            val cfg = current(context)
            val rimeDir = File(baseDir(context), DIR_RIME)
            rimeDir.mkdirs()
            var changed = false

            val mainTarget = File(rimeDir, "${WanwenSpec.DEFAULT_SCHEMA_ID}.custom.yaml")
            val mainText =
                CustomYaml.render(
                    mainTarget.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() },
                    buildSegments(context, cfg),
                )
            if (writeTextIfChanged(mainTarget, mainText)) changed = true

            // T9 派生方案：独立 custom（不带 26 键模糊音 / 不带 enable_correction），
            // 复用同一份词库、参数与万象 9 项模型参数。停用模型时 custom 里同样零残留。
            val t9Custom = File(rimeDir, "$T9_SCHEMA_ID.custom.yaml")
            val t9Text =
                CustomYaml.render(
                    t9Custom.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() },
                    buildT9Segments(context, cfg),
                )
            if (writeTextIfChanged(t9Custom, t9Text)) changed = true

            val baseSchema = readAsset(context, "shared/${WanwenSpec.DEFAULT_SCHEMA_ID}.schema.yaml")
            val t9Schema = baseSchema?.let { buildT9Schema(it, cfg) }
            val t9SchemaFile = File(rimeDir, "$T9_SCHEMA_ID.schema.yaml")
            if (writeTextIfChanged(t9SchemaFile, t9Schema)) changed = true

            val register = File(rimeDir, DEFAULT_CUSTOM_FILE)
            if (writeTextIfChanged(register, defaultCustomYaml())) changed = true

            // alpha78.2 词库：userDir 的 rime_mint.dict.yaml 覆盖 import_tables（绝不改 assets/shared）
            val baseDict = readAsset(context, "shared/${WanwenSpec.DEFAULT_SCHEMA_ID}.dict.yaml")
            if (baseDict != null) {
                val customNames =
                    DictFileBuilder.customDictNames(baseDir(context)).filter { cfg.isCustomDictOn(it) }
                val dictText =
                    DictFileBuilder.renderRimeMintDict(
                        baseDict,
                        DictFileBuilder.importTables(cfg, customNames),
                    )
                val dictTarget = File(rimeDir, DictFileBuilder.RIME_MINT_DICT_FILE)
                if (writeTextIfChanged(dictTarget, dictText)) changed = true
            }

            if (changed) {
                Timber.i("配置生成物已重建（%d 字节，含 %s）", mainText?.length ?: 0, T9_SCHEMA_ID)
            }
            changed
        }

    /** 写文本；内容相同不落盘，null 表示应删除该文件。返回是否发生磁盘变化。 */
    private fun writeTextIfChanged(
        target: File,
        text: String?,
    ): Boolean {
        if (text == null) {
            if (target.isFile && target.delete()) {
                Timber.i("生成物无内容可写，已删除 %s", target.name)
                return true
            }
            return false
        }
        val existing = if (target.isFile) runCatching { target.readText() }.getOrNull() else null
        if (existing == text) return false
        val parent = target.parentFile?.also { it.mkdirs() }
        val tmp = File.createTempFile("cfg-", ".tmp", parent)
        try {
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                if (target.exists() && !target.delete()) {
                    throw java.io.IOException("无法替换 ${target.absolutePath}")
                }
                if (!tmp.renameTo(target)) {
                    throw java.io.IOException("原子写入 ${target.absolutePath} 失败")
                }
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        return true
    }

    /**
     * T9 派生方案的 custom 段：复用主配置的全部生成段，但**剔除 26 键模糊音与纠错**，
     * 并在 base 固定 `translator/enable_correction: false`（九键图歧义多，开纠错会爆炸）。
     * 停用模型时 `cfg.grammar == null` ⇒ grammar 段不出现，零残留。
     */
    internal fun buildT9Segments(
        context: Context,
        cfg: WanwenConfig,
    ): List<CustomYaml.Segment> {
        val fuzzyOwner = "${CustomYaml.INSERT_PREFIX}${InsertRegistry.FUZZY_PINYIN}"
        val correctionOwner = "${CustomYaml.INSERT_PREFIX}correction"
        return buildSegments(context, cfg).mapNotNull { seg ->
            when (seg.owner) {
                fuzzyOwner, correctionOwner, DOUBLE_PINYIN_OWNER -> null
                CustomYaml.BASE -> {
                    val lines = ArrayList(seg.lines)
                    lines += "${CustomYaml.INDENT}\"translator/enable_correction\": false"
                    seg.copy(lines = lines)
                }
                else -> seg
            }
        }
    }

    /**
     * 把随包 `rime_mint.schema.yaml` 派生为九键方案（纯字符串变换，JVM 单测可断言）。
     *
     * - schema_id/name 改成 `wanwen_t9` / 万文九键；
     * - speller 整段替换成九键口径：字母表 `23456789'`、分隔 ` '`、去声调 + erase + xlit 数字；
     *   不塞 26 键 derive 模糊音 / 邻键纠错规则；
     * - translator 固定 `enable_correction: false`；
     * - codeLengthLimit_processor 同步主配置当前值（默认 50）。
     */
    internal fun buildT9Schema(
        base: String,
        cfg: WanwenConfig,
    ): String {
        val lines = base.lines()
        val out = ArrayList<String>(lines.size + 12)
        var i = 0
        var renamed = false
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            val indent = line.length - line.trimStart(' ').length
            // 九键数字是编码不是选词/数字功能：摘掉万象 lua 的小键盘/主键盘数字处理器，
            // 否则第二位数字会被当成「选第 n 个候选」直接上屏（首键菜单出现后轮到它）。
            if (trimmed.startsWith("- lua_processor@*kp_number_processor")) {
                i++
                continue
            }
            // 九键必须保留引擎拼音 comment（spelling_hints + always_show_comments）供
            // T9RailLock 首音节过滤与 T9PreeditFormatter 顶部反显对齐；corrector_filter.lua
            // 在未开 tone_display 时会把所有普通候选 comment 清空成 ""，故仅在 wanwen_t9 摘除。
            if (trimmed.startsWith("- lua_filter@*corrector_filter")) {
                i++
                continue
            }
            if (trimmed == "schema_id: rime_mint") {
                out += "  schema_id: $T9_SCHEMA_ID"
                i++
                continue
            }
            if (!renamed && indent == 2 && trimmed.startsWith("name:")) {
                out += "  name: 万文九键"
                renamed = true
                i++
                continue
            }
            if (indent == 0 && trimmed == "speller:") {
                out += "speller:"
                out += "  # 万文动态派生：九键混合字母表（a-z 用于引擎级音节硬锁，2-9 用于多路径解码，复用 rime_mint 词库与用户词典）"
                out += "  alphabet: \"abcdefghijklmnopqrstuvwxyz23456789'\""
                out += "  delimiter: \" '\""
                out += "  algebra:"
                out += "    - xlit/āáǎàōóǒòēéěèīíǐìūúǔùǖǘǚǜü/aaaaooooeeeeiiiiuuuuvvvvv/"
                out += "    - erase/^xx$/"
                out += "    - derive/^([a-z]+)${'$'}/${'$'}1=/"
                out += "    - xform/[abc](?=[a-z2-9]*=)/2/"
                out += "    - xform/[def](?=[a-z2-9]*=)/3/"
                out += "    - xform/[ghi](?=[a-z2-9]*=)/4/"
                out += "    - xform/[jkl](?=[a-z2-9]*=)/5/"
                out += "    - xform/[mno](?=[a-z2-9]*=)/6/"
                out += "    - xform/[pqrs](?=[a-z2-9]*=)/7/"
                out += "    - xform/[tuv](?=[a-z2-9]*=)/8/"
                out += "    - xform/[wxyz](?=[a-z2-9]*=)/9/"
                out += "    - xform/=${'$'}//"
                i++
                // 跳过原 speller 段剩余内容，直到下一个顶级键
                while (i < lines.size) {
                    val l = lines[i]
                    val t = l.trim()
                    val ind = l.length - l.trimStart(' ').length
                    if (t.isNotEmpty() && !t.startsWith("#") && ind == 0) break
                    i++
                }
                continue
            }
            if (indent == 0 && trimmed == "translator:") {
                out += "translator:"
                out += "  # 九键候选图歧义大：禁用 Rime 按键纠错"
                out += "  enable_correction: false"
                out += "  # 独立 prism：dictionary 复用 rime_mint，但 prism 名必须独立，"
                out += "  # 否则部署时会把 rime_mint.prism.bin 覆盖成九键字母表（26 键全部无候选）"
                out += "  prism: $T9_SCHEMA_ID"
                i++
                continue
            }
            if (indent == 0 && trimmed.startsWith("codeLengthLimit_processor:")) {
                val value = cfg.paramOr(ConfigDefaults.CODE_LENGTH_LIMIT) ?: "50"
                out += "codeLengthLimit_processor: $value"
                i++
                continue
            }
            out += line
            i++
        }
        return out.joinToString("\n").trimEnd('\n') + "\n"
    }

    /** 默认配置的注册补丁：schema_list 同时列出 26 键主方案与派生九键方案 */
    internal fun defaultCustomYaml(): String =
        listOf(
            "# 万文动态生成：注册原生九键派生方案 $T9_SCHEMA_ID（勿手改）",
            "patch:",
            "  schema_list:",
            "    - schema: ${WanwenSpec.DEFAULT_SCHEMA_ID}",
            "    - schema: $T9_SCHEMA_ID",
        ).joinToString("\n") + "\n"

    fun buildSegments(
        context: Context,
        cfg: WanwenConfig,
    ): List<CustomYaml.Segment> {
        val segments = ArrayList<CustomYaml.Segment>()

        // 词库排布：谁当主词库（`translator/dictionary`）、谁进 `translator/packs/@i`。
        // 只认**文件真在场**的词库——引用一个不存在的词库会让部署直接失败
        // （`dict_compiler.cc:78-83` → `dictionary '...' failed to compile.`）。
        val dicts = DictCatalog.available(baseDir(context))
        val layout = DictPlanBuilder.layout(dicts, enabledDictIds(cfg, dicts))

        // ① base：恒定输出（词库入口 + P2.2 摘除每键触发 GC 的 lua_translator@*force_gc）
        segments += CustomYaml.Segment(
            CustomYaml.BASE,
            baseLines(
                layout.primary.dictName,
                luaPerfPatchLines(context),
                cfg.enableWordCompletion,
                cfg.alwaysShowComments,
            ),
        )

        // ② params：每个登记的参数都必须出现（用户值或我们的默认值）
        val paramLines = ArrayList<String>()
        ParamRegistry.ALL.forEach { spec ->
            val value = cfg.param(spec.key) ?: spec.defaultValue
            paramLines += "${CustomYaml.INDENT}\"${spec.key}\": ${CustomYaml.literal(value)}"
        }
        segments += CustomYaml.Segment(CustomYaml.PARAMS, paramLines)

        // ③ 语法模型（用户导入的 `.gram`）：只由 config.json 的 `grammar` 字段决定，
        //    插件管理器不再自己往 YAML 里写（T-167 ④ 的唯一写者）。
        cfg.grammar?.takeIf { it.isNotBlank() }?.let { language ->
            segments += CustomYaml.Segment(CustomYaml.GRAMMAR, grammarLines(context, language))
        }

        // ③.5 纠错：Rime 自带的按键纠错，一行标量；关＝段消失，不留残留
        if (cfg.correction) {
            segments +=
                CustomYaml.Segment(
                    "${CustomYaml.INSERT_PREFIX}correction",
                    listOf("${CustomYaml.INDENT}\"translator/enable_correction\": true"),
                )
        }
        if (!cfg.mixedInput) {
            val lines =
                componentNullLines(
                    context,
                    "translators",
                    listOf("table_translator@melt_eng", "table_translator@cn_en"),
                )
            if (lines.isNotEmpty()) {
                segments += CustomYaml.Segment("${CustomYaml.INSERT_PREFIX}mixed_input", lines)
            }
        }

        // ③.6 双拼：非 FULL 时在 userDir 的补丁里覆盖 speller/algebra；切回全拼整段移除
        if (cfg.pinyinScheme != PinyinScheme.FULL) {
            doublePinyinLines(cfg.pinyinScheme)?.let {
                segments += CustomYaml.Segment(DOUBLE_PINYIN_OWNER, it)
            }
        }

        // ③ inserts：只在「与我们的默认不同」时写段；默认开的项关掉才写覆盖值
        InsertRegistry.ALL.forEach { spec ->
            val on = cfg.isInsertOn(spec.id)
            if (on == InsertRegistry.defaultOn(spec.id)) return@forEach
            val lines = insertLines(context, cfg, spec.id, on) ?: return@forEach
            segments += CustomYaml.Segment("${CustomYaml.INSERT_PREFIX}${spec.id}", lines)
        }

        // ④ 词库：每个「非主词库」的启用项各一段，按下标追加进 `translator/packs`。
        //    ★ 必须用下标 `@0/@1` 而不是 `@next`：`@next` 在同一个 `patch:` 映射里是**同一个键**，
        //    两条同键补丁只有最后一条生效（YAML 重复键），两个词库会静默丢一个。
        layout.packs.forEachIndexed { index, entry ->
            segments +=
                CustomYaml.Segment(
                    "${CustomYaml.INSERT_PREFIX}${entry.insertId}",
                    listOf(
                        "${CustomYaml.INDENT}# 外部词库 ${entry.dictName}：追加进 translator/packs（第 ${index + 1} 个）",
                        "${CustomYaml.INDENT}\"translator/packs/@$index\": ${safeYamlIdent(entry.dictName)}",
                    ),
                )
        }
        return segments
    }

    /**
     * 语法模型段：从插件条目的持久化 params（或随包官方清单 / 通用安全默认）完整生成。
     *
     * 停用或摘除模型时 `cfg.grammar == null` → 整段不生成，配置里零残留。
     */
    private fun grammarLines(
        context: Context,
        language: String,
    ): List<String> {
        val entryParams =
            runCatching {
                PluginStore(context)
                    .list()
                    .firstOrNull { entry ->
                        // 不再强要求 entry.enabled == true：enable() 在部署成功前尚未标 enabled，
                        // 否则首次启用自定义模型包时会漏掉 model.json 定制参数而静默降级
                        entry.type == PluginStore.TYPE_GRAMMAR &&
                            !entry.broken &&
                            entry.file.substringAfterLast('/').removeSuffix(WanwenSpec.GRAMMAR_EXTENSION) == language
                    }?.params
            }.getOrNull()
        val params =
            entryParams?.takeIf { it.isNotEmpty() }
                ?: GrammarModelPolicy.officialParams(language) { path -> readAsset(context, path) }
                ?: GrammarModelPolicy.genericParams(language)
        val contextualOverride =
            runCatching { WanwenSettings(context).gramContextEnabled }.getOrDefault(false)
        return grammarLinesFor(language, params, contextualOverride)
    }

    /** 纯函数入口（JVM 单测直接断言 9 项参数完整落盘与 contextual_suggestions 覆写） */
    internal fun grammarLinesFor(
        language: String,
        params: Map<String, String>,
        contextualSuggestionsOverride: Boolean? = null,
    ): List<String> {
        val merged =
            if (contextualSuggestionsOverride == null) {
                params
            } else {
                LinkedHashMap(params).apply {
                    put("translator/contextual_suggestions", contextualSuggestionsOverride.toString())
                }
            }
        return GrammarModelPolicy.renderGrammarLines(language, merged)
    }

    private fun safeYamlIdent(value: String): String =
        if (SAFE_YAML_IDENT.matches(value)) value else CustomYaml.literal(value)

    private val SAFE_YAML_IDENT = Regex("^[A-Za-z0-9._-]+$")

    /** 已启用的词库 id：值来自 `config.json`（用户意愿），生成时再按「文件在场」过滤 */
    private fun enabledDictIds(
        cfg: WanwenConfig,
        entries: List<DictEntry>,
    ): Set<String> = entries.filter { cfg.isInsertOn(it.insertId) }.map { it.id }.toSet()

    /**
     * base 段的行。
     *
     * 只有一行**钉住词库入口**：`translator/dictionary` 是当前生效的主词库——基础词库启用时
     * 就是随包那份 `rime_mint`（与方案本体一致，行为不变）；基础词库被停用、外部词库成了
     * 主词库时，这一行指向外部词库的名字。`engine/processors|translators|filters`、
     * `speller/algebra` 一律以随包方案本体为基线、**不覆盖**——它们是几十行的列表，抄一份
     * 到代码里等于把薄荷的配置变成我们的第二份副本（v2 §2.1）。
     */
    internal fun baseLines(
        primary: String,
        extraLines: List<String> = emptyList(),
        enableWordCompletion: Boolean = true,
        alwaysShowComments: Boolean = true,
    ): List<String> =
        listOf(
            "${CustomYaml.INDENT}# base：随包方案本体即基线（engine/* 与 speller/algebra 不覆盖），这里只钉词库入口",
            "${CustomYaml.INDENT}\"translator/dictionary\": ${safeYamlIdent(primary)}",
            "${CustomYaml.INDENT}\"translator/enable_word_completion\": $enableWordCompletion",
            "${CustomYaml.INDENT}\"translator/always_show_comments\": $alwaysShowComments",
            "${CustomYaml.INDENT}\"melt_eng/initial_quality\": $MELT_ENG_INITIAL_QUALITY",
        ) + extraLines

    /**
     * P2.2 Lua 减负：在生成的 custom.yaml 补丁里把 `lua_translator@*force_gc` 那一项置 null。
     *
     * 不改 `assets/shared/rime_mint.schema.yaml`（也不往 assets 引入 CRLF）；librime 的
     * `CreateComponentsFromList` 对 null 项直接 `continue`，等价于把每键都会跑、每 16 次
     * 触发 `collectgarbage("step")` 的 translator 从组件列表摘掉。
     *
     * 纯函数：按 schema 的 `translators:` 列表计数算出确切下标，找不到时返回 null（不写半截补丁）。
     */
    internal fun forceGcRemovalLine(schemaText: String?): String? =
        componentNullLine(schemaText, "translators", "lua_translator@*force_gc")

    /** 在 schema 副本里定位 engine/<section> 的组件下标，返回把该项置 null 的补丁行 */
    internal fun componentNullLine(
        schemaText: String?,
        section: String,
        itemName: String,
    ): String? {
        if (schemaText.isNullOrEmpty()) return null
        var inSection = false
        var index = -1
        var found = -1
        for (line in schemaText.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val indent = line.length - line.trimStart(' ').length
            if (!inSection) {
                if (indent == 2 && trimmed == "$section:") inSection = true
                continue
            }
            if (indent <= 2 && !trimmed.startsWith("- ")) break
            if (trimmed.startsWith("- ")) {
                index += 1
                val item = trimmed.removePrefix("- ").substringBefore('#').trim()
                if (item == itemName) found = index
            }
        }
        if (found < 0) return null
        return "${CustomYaml.INDENT}\"engine/$section/@$found\": null"
    }

    private fun componentNullLines(
        context: Context,
        section: String,
        items: List<String>,
    ): List<String> {
        val schema = readAsset(context, "shared/${WanwenSpec.DEFAULT_SCHEMA_ID}.schema.yaml")
        return items.mapNotNull { componentNullLine(schema, section, it) }
    }

    /** Lua 输入工具关闭稿：只保留能安全置 null 的组件，不改 assets/shared */
    internal fun luaToolNullLines(
        context: Context,
        id: String,
    ): List<String> =
        when (id) {
            InsertRegistry.LUA_DATETIME ->
                componentNullLines(context, "translators", listOf("lua_translator@*shijian"))
            InsertRegistry.LUA_LUNAR ->
                componentNullLines(context, "translators", listOf("lua_translator@*chineseLunarCalendar_translator"))
            InsertRegistry.LUA_CALCULATOR ->
                componentNullLines(context, "translators", listOf("lua_translator@*mint_calculator_translator"))
            InsertRegistry.LUA_NUMBER_UNICODE ->
                componentNullLines(
                    context,
                    "translators",
                    listOf("lua_translator@*number_translator", "lua_translator@*unicode_translator"),
                )
            InsertRegistry.LUA_CORRECTOR ->
                componentNullLines(context, "filters", listOf("lua_filter@*corrector_filter"))
            else -> emptyList()
        }

    private fun luaPerfPatchLines(context: Context): List<String> =
        forceGcRemovalLine(readAsset(context, "shared/${WanwenSpec.DEFAULT_SCHEMA_ID}.schema.yaml"))
            ?.let { listOf(it) }
            .orEmpty()

    private fun insertLines(
        context: Context,
        cfg: WanwenConfig,
        id: String,
        on: Boolean,
    ): List<String>? =
        when {
            id == InsertRegistry.FUZZY_PINYIN -> if (on) fuzzyLines(cfg) else null
            id == InsertRegistry.TRANSCRIPTION_CC -> switchResetLines(context, "transcription", on)
            // 联想是**纯客户端**开关（`wanwen/predict/PredictionEngine`）：只记在 config.json，
            // 不往方案里写一行。历史版本写过 `predictor` / `predict_translator` / `prediction`
            // 的 `insert:predict` 段，重生成时由 `CustomYaml.owns()` 按 `insert:` 前缀整段摘掉。
            id == InsertRegistry.PREDICT -> null
            id == InsertRegistry.EMOJI_SUGGESTION -> switchResetLines(context, InsertRegistry.EMOJI_SUGGESTION, on)
            id in InsertRegistry.LUA_TOOL_IDS -> if (on) null else luaToolNullLines(context, id)
            InsertRegistry.isModel(id) -> if (on) modelLines(context, InsertRegistry.modelId(id)) else null
            else -> null
        }

    /** 用 `switches/@<下标>/reset` 表达开关默认态；下标每次从随包方案本体现算（不写死） */
    private fun switchResetLines(
        context: Context,
        name: String,
        on: Boolean,
    ): List<String>? {
        val index = switchIndex(context, name) ?: run {
            Timber.w("方案本体里找不到 switches 项 %s，本次不写该段", name)
            return null
        }
        return listOf("${CustomYaml.INDENT}\"switches/@$index/reset\": ${if (on) 1 else 0}")
    }

    private fun fuzzyLines(cfg: WanwenConfig): List<String> {
        val lines = ArrayList<String>()
        fuzzyRulesFor(cfg.fuzzyGroups).forEachIndexed { index, rule ->
            lines += "${CustomYaml.INDENT}\"speller/algebra/@before $index\": \"$rule\""
        }
        return lines
    }

    /**
     * alpha75 双拼 speller/algebra（与 rime-double-pinyin 官方小鹤 / 自然码规则同源）。
     * 返回 null 表示 FULL（不需要补丁段）。
     */
    internal fun doublePinyinAlgebra(scheme: PinyinScheme): List<String>? {
        val prelude =
            listOf(
                "xlit/āáǎàōóǒòēéěèīíǐìūúǔùǖǘǚǜü/aaaaooooeeeeiiiiuuuuvvvvv/",
                "erase/^xx\$/",
                "derive/^([jqxy])u\$/\$1v/",
                "derive/^([aoe])([ioun])\$/\$1\$1\$2/",
                "xform/^([aoe])(ng)?\$/\$1\$1\$2/",
            )
        val xiaohe =
            listOf(
                "xform/iu\$/Q/",
                "xform/(.)ei\$/\$1W/",
                "xform/uan\$/R/",
                "xform/[uv]e\$/T/",
                "xform/un\$/Y/",
                "xform/^sh/U/",
                "xform/^ch/I/",
                "xform/^zh/V/",
                "xform/uo\$/O/",
                "xform/ie\$/P/",
                "xform/i?ong\$/S/",
                "xform/ing\$|uai\$/K/",
                "xform/(.)ai\$/\$1D/",
                "xform/(.)en\$/\$1F/",
                "xform/(.)eng\$/\$1G/",
                "xform/[iu]ang\$/L/",
                "xform/(.)ang\$/\$1H/",
                "xform/ian\$/M/",
                "xform/(.)an\$/\$1J/",
                "xform/(.)ou\$/\$1Z/",
                "xform/[iu]a\$/X/",
                "xform/iao\$/N/",
                "xform/(.)ao\$/\$1C/",
                "xform/ui\$/V/",
                "xform/in\$/B/",
                "xlit/QWRTYUIOPSDFGHJKLZXCVBNM/qwrtyuiopsdfghjklzxcvbnm/",
            )
        val ziranma =
            listOf(
                "xform/iu\$/Q/",
                "xform/[iu]a\$/W/",
                "xform/[uv]an\$/R/",
                "xform/[uv]e\$/T/",
                "xform/ing\$|uai\$/Y/",
                "xform/^sh/U/",
                "xform/^ch/I/",
                "xform/^zh/V/",
                "xform/uo\$/O/",
                "xform/[uv]n\$/P/",
                "xform/i?ong\$/S/",
                "xform/[iu]ang\$/D/",
                "xform/(.)en\$/\$1F/",
                "xform/(.)eng\$/\$1G/",
                "xform/(.)ang\$/\$1H/",
                "xform/ian\$/M/",
                "xform/(.)an\$/\$1J/",
                "xform/iao\$/C/",
                "xform/(.)ao\$/\$1K/",
                "xform/(.)ai\$/\$1L/",
                "xform/(.)ei\$/\$1Z/",
                "xform/ie\$/X/",
                "xform/ui\$/V/",
                "xform/(.)ou\$/\$1B/",
                "xform/in\$/N/",
                "xlit/QWRTYUIOPSDFGHMJCKLZXVBN/qwrtyuiopsdfghmjcklzxvbn/",
            )
        val body =
            when (scheme) {
                PinyinScheme.FULL -> return null
                PinyinScheme.XIAOHE -> xiaohe
                PinyinScheme.ZIRANMA -> ziranma
            }
        return prelude + body + listOf("abbrev/^([a-z]).+\$/\$1/")
    }

    /** 双拼补丁段（覆盖 speller/algebra）：只在非 FULL 时生成，切回全拼时整段消失 */
    internal fun doublePinyinLines(scheme: PinyinScheme): List<String>? {
        val rules = doublePinyinAlgebra(scheme) ?: return null
        val lines = ArrayList<String>(rules.size + 3)
        lines += "${CustomYaml.INDENT}# alpha75 双拼方案 ${scheme.label}：覆盖 speller/algebra（不改随包方案本体）"
        lines += "${CustomYaml.INDENT}speller/algebra:"
        rules.forEach { rule -> lines += "${CustomYaml.INDENT}  - ${CustomYaml.literal(rule)}" }
        return lines
    }

    /** 保存拼音方案并重建配置；调用方随后 deploy（与模糊音同一流程） */
    fun setPinyinScheme(
        scheme: PinyinScheme,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            val cfg = current(context)
            cfg.pinyinScheme = scheme
            ConfigStore.write(baseDir(context), cfg)
            regenerate(context)
            Result.success(Unit)
        }

    /** 保存用户的模糊音分组选择，并重建 custom.yaml（至少保留 1 组） */
    fun setFuzzyGroups(
        groups: Set<String>,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            val valid = groups.filterTo(LinkedHashSet()) { FuzzyGroup.byId(it) != null }
            if (valid.isEmpty()) {
                return Result.failure(IllegalArgumentException("请至少保留一组模糊音"))
            }
            val cfg = current(context)
            cfg.fuzzyGroups.clear()
            cfg.fuzzyGroups.addAll(valid)
            ConfigStore.write(baseDir(context), cfg)
            regenerate(context)
            Result.success(Unit)
        }

    private fun modelLines(
        context: Context,
        modelId: String,
    ): List<String>? {
        val pkg = ModelPackageLoader.load({ path -> readAsset(context, path) }, modelId) ?: run {
            Timber.e("模型包 %s 清单缺失或格式不对，不写段", modelId)
            return null
        }
        return pkg.segmentLines()
    }

    // ---- 参数 API ----

    fun setParam(
        key: String,
        raw: String,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            val spec = ParamRegistry.byKey(key)
                ?: return Result.failure(IllegalArgumentException("未登记的参数：$key"))
            val value = ParamRegistry.validate(spec, raw).getOrElse { return Result.failure(it) }
            val cfg = current(context)
            cfg.putParam(key, value)
            ConfigStore.write(baseDir(context), cfg)
            regenerate(context)
            Result.success(Unit)
        }

    /** 恢复默认＝删掉这个键的值 ⇒ 回到 [ConfigDefaults] 的表值（不是回到薄荷、不是回到 schema） */
    fun resetParam(
        key: String,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            if (ParamRegistry.byKey(key) == null) {
                return Result.failure(IllegalArgumentException("未登记的参数：$key"))
            }
            val cfg = current(context)
            if (!cfg.params.containsKey(key)) {
                regenerate(context)
                return Result.success(Unit)
            }
            cfg.params.remove(key)
            ConfigStore.write(baseDir(context), cfg)
            regenerate(context)
            Result.success(Unit)
        }

    // ---- 插入项 API ----

    fun setInsert(
        id: String,
        on: Boolean,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            val spec = InsertRegistry.byId(id)
                ?: return Result.failure(IllegalArgumentException("未登记的插入项：$id"))
            if (on) {
                checkPrerequisites(context, spec)?.let { return Result.failure(it) }
            }
            val cfg = current(context)
            cfg.putInsert(id, on)
            ConfigStore.write(baseDir(context), cfg)
            regenerate(context)
            Result.success(Unit)
        }

    /**
     * 挂 / 摘语法模型（导入的 `.gram`）。
     *
     * 只改 `config.json` 的 `grammar` 字段并重建生成物；复制 `.gram`、部署、回滚由
     * [com.osfans.trime.wanwen.plugins.GrammarPluginManager] 负责。`null` = 摘掉。
     */
    fun setGrammar(
        language: String?,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            val cfg = current(context)
            val next = language?.takeIf { it.isNotBlank() }
            if (cfg.grammar == next) return Result.success(Unit)
            cfg.grammar = next
            ConfigStore.write(baseDir(context), cfg)
            regenerate(context)
            Result.success(Unit)
        }

    /** Rime 自带按键纠错（`translator/enable_correction`） */
    fun setCorrection(
        on: Boolean,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            val cfg = current(context)
            cfg.correction = on
            ConfigStore.write(baseDir(context), cfg)
            regenerate(context)
            Result.success(Unit)
        }
    /** 中英混输开关：写 config.json 并重建 userDir 补丁（不改 assets/shared） */
    fun setMixedInput(
        on: Boolean,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            val cfg = current(context)
            if (cfg.mixedInput == on) {
                regenerate(context)
                return Result.success(Unit)
            }
            cfg.mixedInput = on
            ConfigStore.write(baseDir(context), cfg)
            regenerate(context)
            Result.success(Unit)
        }

    fun setModel(
        id: String,
        on: Boolean,
        context: Context = requireContext(),
    ): Result<Unit> {
        if (!InsertRegistry.isModel(InsertRegistry.model(id))) {
            return Result.failure(IllegalArgumentException("未登记的模型：$id"))
        }
        return setInsert(InsertRegistry.model(id), on, context)
    }

    fun setDict(
        id: String,
        on: Boolean,
        context: Context = requireContext(),
    ): Result<Unit> =
        synchronized(engineLock) {
            runCatching {
                val base = baseDir(context)
                val entry =
                    DictCatalog.scan(base).firstOrNull { it.id == id }
                        ?: throw IllegalArgumentException("没有这个词库：$id")
                val cfg = current(context)
                val available = DictCatalog.available(base)
                if (on) {
                    // 内置基础词库只在随包 shared/ 里；外部词库落 rime/——两处都查（见 DictCatalog.fileIn）
                    if (DictCatalog.fileIn(base, entry.dictName) == null) {
                        throw IllegalStateException(
                            "${entry.dictName}.dict.yaml 不在 ${File(base, DictCatalog.DIR_RIME)} 或 " +
                                "${File(base, DictCatalog.DIR_SHARED)}，拒绝启用（部署会找不到词库）",
                        )
                    }
                } else {
                    DictPlanBuilder
                        .blockDisable(available, enabledDictIds(cfg, available), id)
                        ?.let { throw IllegalStateException(it) }
                }
                cfg.putInsert(entry.insertId, on)
                ConfigStore.write(base, cfg)
                regenerate(context)
                Unit
            }
        }

    /** 前置条件检查：返回 null＝可以启用；否则返回失败原因 */
    private fun checkPrerequisites(
        context: Context,
        spec: InsertSpec,
    ): Throwable? {
        when {
            // 联想没有前置条件：候选由客户端 `PredictionEngine` 给，不依赖任何本体文件。
            // 历史版本在这里要求 `predict.db`，插件下线后那道门一起删掉（不再因为缺
            // db 拒绝启用）。
            InsertRegistry.isModel(spec.id) -> {
                val modelId = InsertRegistry.modelId(spec.id)
                val pkg = ModelPackageLoader.load({ path -> readAsset(context, path) }, modelId)
                    ?: return IllegalStateException("模型包 $modelId 清单缺失或格式不对，拒绝启用")
                ModelStore.verify(baseDir(context), pkg).onFailure { return it }
            }

            spec.id == InsertRegistry.TRANSCRIPTION_CC -> {
                if (switchIndex(context, "transcription") == null) {
                    return IllegalStateException("随包方案本体里没有 transcription 开关，拒绝启用")
                }
            }

            spec.id == InsertRegistry.EMOJI_SUGGESTION -> {
                if (switchIndex(context, InsertRegistry.EMOJI_SUGGESTION) == null) {
                    return IllegalStateException("随包方案本体里没有 emoji_suggestion 开关，拒绝启用")
                }
            }
        }
        return null
    }

    // ---- 自检快照（界面与诊断共用） ----

    data class ParamRow(
        val spec: ParamSpec,
        val value: String?,
        val effective: String,
        val default: String,
        val source: String,
    )

    data class InsertRow(
        val spec: InsertSpec,
        val on: Boolean,
        val defaultOn: Boolean,
        /** 启用不了的原因（缺本体等）；null＝可切换 */
        val blocked: String?,
    )

    data class Snapshot(
        val params: List<ParamRow>,
        val inserts: List<InsertRow>,
        val configPath: String,
        val generatedPath: String,
    )

    fun snapshot(context: Context = requireContext()): Snapshot {
        val cfg = current(context)
        return Snapshot(
            params =
                ParamRegistry.ALL.map { spec ->
                    ParamRow(
                        spec = spec,
                        value = cfg.param(spec.key),
                        effective = cfg.paramOr(spec.key) ?: spec.defaultValue,
                        default = spec.defaultValue,
                        source = spec.defaultSource,
                    )
                },
            inserts =
                InsertRegistry.ALL.map { spec ->
                    InsertRow(
                        spec = spec,
                        on = cfg.isInsertOn(spec.id),
                        defaultOn = InsertRegistry.defaultOn(spec.id),
                        blocked = snapshotBlocked(context, spec),
                    )
                },
            configPath = configFile(context).absolutePath,
            generatedPath = generatedFile(context).absolutePath,
        )
    }

    /** 快照用的「能不能用」判断：**不哈希**（418 MB 的 sha256 不能每帧算），只查在不在、够不够大 */
    private fun snapshotBlocked(
        context: Context,
        spec: InsertSpec,
    ): String? =
        if (InsertRegistry.isModel(spec.id)) {
            val pkg = ModelPackageLoader.load({ path -> readAsset(context, path) }, InsertRegistry.modelId(spec.id))
                ?: return "模型包清单缺失或格式不对"
            ModelStore.presenceError(baseDir(context), pkg)
        } else {
            checkPrerequisites(context, spec)?.message
        }

    /** 诊断用：把快照拍成一行 JSON（logcat / adb 抓取） */
    fun snapshotJson(context: Context = requireContext()): String =
        org.json.JSONObject().apply {
            val s = snapshot(context)
            put(
                "params",
                org.json.JSONArray().apply {
                    s.params.forEach { r ->
                        put(
                            org.json.JSONObject().apply {
                                put("key", r.spec.key)
                                put("value", r.value ?: org.json.JSONObject.NULL)
                                put("effective", r.effective)
                                put("default", r.default)
                                put("source", r.source)
                            },
                        )
                    }
                },
            )
            put(
                "inserts",
                org.json.JSONArray().apply {
                    s.inserts.forEach { r ->
                        put(
                            org.json.JSONObject().apply {
                                put("id", r.spec.id)
                                put("on", r.on)
                                put("defaultOn", r.defaultOn)
                                put("blocked", r.blocked ?: org.json.JSONObject.NULL)
                            },
                        )
                    }
                },
            )
        }.toString()

    /** 测试/诊断用：清掉内存缓存（进程内改了磁盘文件后重新加载） */
    fun invalidate() {
        synchronized(engineLock) {
            config = null
            switchEntries = null
        }
    }
}
