/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

/**
 * 插入项（inserts）注册表：**一整块能力**，开＝整段插入、关＝整段移除（v2 §2.3）。
 *
 * 与 [ParamRegistry] 的分工判据（v2 §1）：能用**一个数**说清的是参数；是**一整块能力**的
 * 是插入项。所以「同音候选上限」「语法模型参数」这类**不在这里**——它们随模型包整段进出。
 *
 * 默认开/关（v2 §2.3 例外写法）：
 * - 默认**关**的项：开＝写段、关＝不写（段消失）；
 * - 默认**开**的项（当前只有表情候选，默认值登记在 [ConfigDefaults.EMOJI_RESET]）：
 *   开＝不写段、关＝写覆盖值。判据是「以我们的默认值为准」，不套字面。
 *
 * 需要本体文件的项（缺本体**拒绝启用**，不制造「开关开着但不生效」）：
 * - `model:<id>` 需要模型包本体（`.gram`）且 **sha256 与清单一致**（v2 §3）。
 *
 * [PREDICT] 例外：它是**纯客户端**开关（`wanwen/predict/PredictionEngine`），不写任何
 * 方案段、也没有本体文件——状态只决定联想显示与本机词对学习。历史版本由它生成
 * `predictor` / `predict_translator` / `prediction` 的 `insert:predict` 段，插件下线后
 * 那些行随重生成整段消失，开关本身保留（用户不该为一次实现变更重新打开一次联想）。
 */
data class InsertSpec(
    val id: String,
    val title: String,
    val note: String,
    /** 我们的默认状态；表情候选那条不写死，取 [ConfigDefaults] 的数值 */
    val defaultOn: Boolean = false,
)

object InsertRegistry {
    const val FUZZY_PINYIN = "fuzzy_pinyin"
    const val TRANSCRIPTION_CC = "transcription_cc"
    const val PREDICT = "predict"
    const val EMOJI_SUGGESTION = "emoji_suggestion"
    const val LUA_DATETIME = "lua_datetime"
    const val LUA_LUNAR = "lua_lunar"
    const val LUA_CALCULATOR = "lua_calculator"
    const val LUA_NUMBER_UNICODE = "lua_number_unicode"
    const val LUA_CORRECTOR = "lua_corrector"

    /** Lua 输入工具：默认开；关＝在 userDir 补丁里把对应组件置 null（绝不改 assets/shared） */
    val LUA_TOOL_IDS: List<String> =
        listOf(LUA_DATETIME, LUA_LUNAR, LUA_CALCULATOR, LUA_NUMBER_UNICODE, LUA_CORRECTOR)

    /** 模型包的插入项 id 前缀：`model:wanxiang` → 段标记 `wanwen:insert:model:wanxiang` */
    const val MODEL_PREFIX = "model:"

    /**
     * 词库的插入项 id 前缀：`dict:rime-mint` → 段标记 `wanwen:insert:dict:rime-mint`。
     *
     * 词库不在静态 [ALL] 里——装了哪些外部词库是运行期才知道的（`packs/dict/<id>/`），
     * 所以词库的登记项由 [com.osfans.trime.wanwen.config.DictCatalog] 扫盘给出；
     * 这里只留命名规则与默认值。
     */
    const val DICT_PREFIX = "dict:"

    /** 随包的模型包 id（`assets/models/<id>/model.json`） */
    val MODEL_IDS: List<String> = listOf("wanxiang", "wanwen")

    val ALL: List<InsertSpec> =
        listOf(
            InsertSpec(
                id = FUZZY_PINYIN,
                title = "模糊拼音",
                note = "zh/z、ch/c、sh/s、n/l、an/ang、en/eng、in/ing 双向；写进方案补丁，切换后重建词库。",
            ),
            InsertSpec(
                id = TRANSCRIPTION_CC,
                title = "简繁转换",
                note = "方案本体已带 simplifier@transcription_cc，插入项＝把 transcription 开关默认打开（简→繁）。",
            ),
            InsertSpec(
                id = PREDICT,
                title = "联想",
                note = "上屏后接着给出下一词：本机记下的词对（只在设备上，不联网、不上传）。关掉既不显示也不学习。",
                defaultOn = true,
            ),
            InsertSpec(
                id = EMOJI_SUGGESTION,
                title = "候选表情",
                note = "候选里附带 emoji 变体。默认开（薄荷 switches 里 emoji_suggestion 的 reset: 1）。",
                defaultOn = true,
            ),
            InsertSpec(
                id = LUA_DATETIME,
                title = "日期与时间",
                note = "薄荷内置 shijian：/rq 日期、/sj 时间、/xq 星期、/dt 日期时间、/tt 时间戳。",
                defaultOn = true,
            ),
            InsertSpec(
                id = LUA_LUNAR,
                title = "农历与节气",
                note = "薄荷内置 chineseLunarCalendar_translator：/nl 农历、/jq 节气、/jr 节日。",
                defaultOn = true,
            ),
            InsertSpec(
                id = LUA_CALCULATOR,
                title = "快捷计算器",
                note = "薄荷内置 mint_calculator_translator：= 表达式前缀计算；与后缀 = 计算统一控制。",
                defaultOn = true,
            ),
            InsertSpec(
                id = LUA_NUMBER_UNICODE,
                title = "金额与编码",
                note = "薄荷内置 number_translator 与 unicode_translator：金额大写与 Unicode 编码转换。",
                defaultOn = true,
            ),
            InsertSpec(
                id = LUA_CORRECTOR,
                title = "错音错字提示",
                note = "薄荷内置 corrector_filter：常见易错读音与别字实时提示。",
                defaultOn = true,
            ),
            InsertSpec(
                id = model(MODEL_IDS.first()),
                title = "万象语法模型",
                note = "整段插入 grammar 与 translator 参数；停用后整段移除（同音候选回落到引擎默认 1，候选会变少）。",
            ),
        )

    fun model(id: String): String = "$MODEL_PREFIX$id"

    fun dict(id: String): String = "$DICT_PREFIX$id"

    fun isDict(id: String): Boolean = id.startsWith(DICT_PREFIX)

    fun dictId(id: String): String = id.removePrefix(DICT_PREFIX)

    fun isModel(id: String): Boolean = id.startsWith(MODEL_PREFIX)

    fun modelId(id: String): String = id.removePrefix(MODEL_PREFIX)

    /** 我们登记过的插入项；未登记返回 null（调用方报错，不猜） */
    fun byId(id: String): InsertSpec? = ALL.firstOrNull { it.id == id }

    /**
     * 默认状态：表情候选取 [ConfigDefaults] 的数值；词库按 v2 §2.3「以我们的默认值为准」——
     * **基础词库默认开**（随包方案本体本来就引用它）、外部词库默认关（用户导入不等于启用）；
     * 其余取登记项。
     */
    fun defaultOn(id: String): Boolean =
        when {
            id == EMOJI_SUGGESTION -> ConfigDefaults.intValue(ConfigDefaults.EMOJI_RESET) == 1
            isDict(id) -> dictId(id) == DictCatalog.BASE_ID
            else -> byId(id)?.defaultOn ?: false
        }

    /** 属于插入项命名空间的段（含已下线的 id，用于把历史残留段清干净） */
    fun ownsSegmentOwner(owner: String): Boolean = owner.startsWith("insert:")
}
