/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

/**
 * **我们自己的默认值表**（`docs/设计-配置规范-v2.md` §2.2）。
 *
 * 规矩（v2 §〇.1）：
 * 1. 默认值写在这里，**不从任何 schema / 补丁文件解析**——薄荷方案升级不会悄悄改掉我们的默认；
 * 2. 每一条都在注释里写出出处（薄荷 `rime_mint.schema.yaml` 行号 / 本项目推荐值），
 *    出处是给复核用的，运行时**不读**它；
 * 3. 「恢复默认」＝回到这张表的值（不是回到薄荷、也不是回到部署后的 `build/` 副本——那份
 *    是打过补丁的，拿它当默认就永远恢复不了）。
 *
 * 这张表同时是参数的**范围**来源与开关默认状态的来源：数值只在这里出现一次，
 * 界面、校验、生成三处都引用它，避免「两处写 9、一处写 6」这类事故。
 */
object ConfigDefaults {
    /** 一个默认值项：`params`（可调数值/枚举）或 `switches`（开关默认态） */
    enum class Kind { PARAM, SWITCH }

    data class Entry(
        val key: String,
        val value: String,
        val kind: Kind,
        val min: Int?,
        val max: Int?,
        /** 出处（`文件:行号` 或「本项目推荐值」）；只用于复核与界面标注 */
        val source: String,
    )

    const val PAGE_SIZE = "menu/page_size"
    const val CODE_LENGTH_LIMIT = "codeLengthLimit_processor"
    const val SPELLING_HINTS = "translator/spelling_hints"
    const val EMOJI_RESET = "switches/emoji_suggestion/reset"

    val ALL: List<Entry> =
        listOf(
            // 候选数量 = 9。薄荷本体是 6（rime_mint.schema.yaml:432 `page_size: 6`），
            // 9 是本项目推荐值：长词多时 6 容易把词挤掉，与主流输入法一屏密度也更接近。
            Entry(PAGE_SIZE, "9", Kind.PARAM, 1, 20, "本项目推荐值（薄荷 rime_mint.schema.yaml:432 = 6）"),
            // 最长码数 = 50。薄荷 rime_mint.schema.yaml:162 为 25（只够 7–8 个汉字，L2 实测 26–35 码
            // 的日常长句会被直接吞掉半截）；50 码可覆盖 15–16 字完整长句，上限仍为 1..200。
            Entry(CODE_LENGTH_LIMIT, "50", Kind.PARAM, 1, 200, "本项目推荐值（薄荷 rime_mint.schema.yaml:162 = 25）"),
            // 拼音提示位数 = 8。薄荷 rime_mint.schema.yaml:214 `spelling_hints: 8`。
            Entry(SPELLING_HINTS, "8", Kind.PARAM, 0, 20, "薄荷 rime_mint.schema.yaml:214"),
            // 表情候选默认开 = 1。薄荷 rime_mint.schema.yaml:28-30 的 `switches` 里
            // emoji_suggestion 的 `reset: 1`。它是「插入项」但默认值是开，见 Inserts.kt：
            // 开＝不写段、关＝写 `switches/@<i>/reset: 0`（v2 §2.3 的例外写法）。
            Entry(EMOJI_RESET, "1", Kind.SWITCH, 0, 1, "薄荷 rime_mint.schema.yaml:28-30"),
        )

    private val byKey: Map<String, Entry> = ALL.associateBy { it.key }

    fun entry(key: String): Entry? = byKey[key]

    /** 默认值；未登记返回 null（调用方必须报错，不许猜） */
    fun value(key: String): String? = byKey[key]?.value

    fun intValue(key: String): Int? = byKey[key]?.value?.toIntOrNull()

    /** 数值型默认值（`params`）；`switches` 那几条在这里不出现 */
    fun params(): List<Entry> = ALL.filter { it.kind == Kind.PARAM }
}
