/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

/**
 * 可编辑参数的**注册表**：一个参数在这里登记一次，界面、校验、生成三处都用它。
 *
 * 三条硬规矩（v2 §2.2 / §2.4）：
 * 1. **默认值不在本文件**，一律取 [ConfigDefaults]（我们的硬编码表，带出处）；
 * 2. **这里只有全局参数**。模型参数（`grammar/` 下那七项、`translator/contextual_suggestions`、
 *    `max_homophones`、`max_homographs`）属于模型包，模型停用时一行都不出现——
 *    它们不在这个列表里，也不可能有「全局默认值」；
 * 3. 范围也取 [ConfigDefaults.Entry]（同一个数值只写一次）。
 */
data class ParamSpec(
    /** Rime 补丁路径，也是写进 `config.json` 的键 */
    val key: String,
    val title: String,
    val note: String,
) {
    private val entry: ConfigDefaults.Entry
        get() = ConfigDefaults.entry(key) ?: error("参数 $key 没有登记默认值")

    /** 我们的默认值（不是薄荷的、不是部署后副本里的） */
    val defaultValue: String get() = entry.value

    val min: Int get() = entry.min ?: 0

    val max: Int get() = entry.max ?: 0

    /** 默认值出处，界面上标注「默认 9」（薄荷 6）时用 */
    val defaultSource: String get() = entry.source
}

object ParamRegistry {
    const val PAGE_SIZE = ConfigDefaults.PAGE_SIZE
    const val CODE_LENGTH_LIMIT = ConfigDefaults.CODE_LENGTH_LIMIT
    const val SPELLING_HINTS = ConfigDefaults.SPELLING_HINTS

    val ALL: List<ParamSpec> =
        listOf(
            ParamSpec(
                key = PAGE_SIZE,
                title = "候选数量",
                note = "一屏候选个数。薄荷默认为 6，我们取 9：长词多时 6 容易把词挤掉。",
            ),
            ParamSpec(
                key = CODE_LENGTH_LIMIT,
                title = "最长输入长度",
                note = "超过这个码数不再接收按键（薄荷 25，防长串卡顿）。调大后长串输入会明显变慢。",
            ),
            ParamSpec(
                key = SPELLING_HINTS,
                title = "拼音提示位数",
                note = "候选注释里显示几位拼音码（薄荷 8）。改成 0 等于不显示拼音提示。",
            ),
        )

    fun byKey(key: String): ParamSpec? = ALL.firstOrNull { it.key == key }

    /** 校验并返回规范化后的字符串值；越界**拒绝**，不静默改成合法值 */
    fun validate(
        spec: ParamSpec,
        raw: String,
    ): Result<String> {
        val trimmed = raw.trim()
        val int = trimmed.toIntOrNull()
            ?: return Result.failure(IllegalArgumentException("「${spec.title}」要整数，收到「$raw」"))
        if (int < spec.min || int > spec.max) {
            return Result.failure(
                IllegalArgumentException("「${spec.title}」允许 ${spec.min}–${spec.max}，收到 $int"),
            )
        }
        return Result.success(int.toString())
    }
}
