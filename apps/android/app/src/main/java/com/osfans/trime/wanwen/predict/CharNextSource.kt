/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.predict

import java.io.BufferedReader

/**
 * 单字补全：上屏**恰好一个汉字**时，给出词库里最常跟着它的几个字。
 *
 * 数据是随包的 `assets/shared/predict/char-next.tsv`（由 `tools/predict/build_char_next.py`
 * 从 `rime_mint.base.dict.yaml` 统计出来），格式一行一条：
 *
 * ```
 * 首字<TAB>第二字1 第二字2 第二字3 第二字4
 * 中	国 的 间 心
 * ```
 *
 * ## 它不是语言模型
 *
 * 统计口径只有一个字：`bucket[词[0]][词[1]] += 权重`（词长 2–4、全汉字、排除叠字）。
 * 所以「中 → 国」的意思是**「以『中』开头的词里，第二个字最常见的是『国』」**，
 * 不是「『中』后面接『国』的概率」。没有句子语料，也没有跨词上下文。
 *
 * ## 为什么只认单字
 *
 * 这是**前缀补全**而不是「下一词」：用户打的「中国」是一个完整的词，再补「国家」
 * 就变成「中国国家」。所以 [predict] 对长度 ≠ 1 的 `previous` 一律返回空——
 * 多字上下文交给 [LocalBigramSource]（本机学到的 `前 → 后`）。
 *
 * ## 位置
 *
 * 注册在符号之后、[LocalBigramSource] 之前：同一格候选里「词库能续的字」比
 * 「用户自己的词对」更可能被点（前者冷启动就有，后者要先用过）。自己最多给
 * [MAX_CANDIDATES] 条，剩下的格子留给本机词对。
 *
 * 纯 Kotlin + `java.io`，不依赖 Android：单测直接喂字符串就能跑。
 */
class CharNextSource private constructor(
    private val table: Map<String, List<String>>,
) : PredictionSource {
    override val id: String = ID

    /**
     * [previous] 恰好一个汉字时，返回表里前 [MAX_CANDIDATES] 个后继字。
     *
     * 过滤三条：**不返回 previous 本身**（表里已按生成规则排除，读表时再兜一层）、
     * **不重复**、只留单个汉字（手改过的表可能有脏值）。
     */
    override fun predict(
        previous: String,
        limit: Int,
    ): List<String> {
        if (limit <= 0) return emptyList()
        val key = singleHanChar(previous) ?: return emptyList()
        val row = table[key] ?: return emptyList()
        val cap = minOf(limit, MAX_CANDIDATES)
        val out = ArrayList<String>(cap)
        for (candidate in row) {
            if (out.size >= cap) break
            if (candidate == key) continue
            if (candidate in out) continue
            out += candidate
        }
        return out
    }

    /** 表里有多少个首字（诊断 / 测试用） */
    val size: Int get() = table.size

    companion object {
        const val ID = "char-next"

        /** 这一路最多给四条：补满候选栏靠它（符号仍由合并层限两条） */
        const val MAX_CANDIDATES = 4

        /** 随包资产路径（相对 `assets/`） */
        const val ASSET_PATH = "shared/predict/char-next.tsv"

        /** 一行最多收几个候选（生成器写 4 个；读表时按这个上限截） */
        private const val MAX_ROW = 4

        /** 空表：资产缺失 / 读失败时的降级对象，`predict` 永远返回空 */
        fun empty(): CharNextSource = CharNextSource(emptyMap())

        /**
         * 读 TSV。**容忍**空行、注释行（`#`）、缺列 / 多列的坏行、重复首字；
         * 首字与候选都只留**单个汉字**，其余当没看见——表是生成物，但用户可能手改。
         *
         * 重复首字按「先到先得 + 追加新候选」合并，顺序稳定，不依赖行的先后以外的东西。
         */
        fun load(reader: BufferedReader): CharNextSource {
            val table = LinkedHashMap<String, MutableList<String>>()
            reader.forEachLine { raw ->
                val line = raw.trim('\r', '\n')
                if (line.isBlank() || line.startsWith("#")) return@forEachLine
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) return@forEachLine
                val head = singleHanChar(line.substring(0, tab)) ?: return@forEachLine
                val row = table.getOrPut(head) { ArrayList(MAX_ROW) }
                for (token in line.substring(tab + 1).split(' ', '\t')) {
                    if (row.size >= MAX_ROW) break
                    val candidate = singleHanChar(token) ?: continue
                    if (candidate == head) continue
                    if (candidate in row) continue
                    row += candidate
                }
            }
            table.entries.removeAll { it.value.isEmpty() }
            return CharNextSource(table)
        }

        /** 恰好一个汉字 → 它本身；空白 / 多个字 / 非汉字 → null */
        fun singleHanChar(raw: String?): String? {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return null
            if (text.codePointCount(0, text.length) != 1) return null
            return if (ChineseWord.isHan(text.codePointAt(0))) text else null
        }
    }
}
