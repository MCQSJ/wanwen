/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

/**
 * 符号搜索：用户不必先判断「这个符号在哪一类」，输入「逗号 / 箭头 / 人民币 / 摄氏度」
 * 就能直接找到。纯数据、不碰 Android，面板只负责画结果。
 *
 * 匹配优先级：
 * 1. 符号本身精确命中（输入 `，` 就给它自己）；
 * 2. 别名精确命中（`逗号` → `，`、`,`）；
 * 3. 分类名精确命中（`括号` → 整类括号）；
 * 4. 符号包含 / 别名包含 / 分类名包含。
 *
 * 不做拼音检索：中文别名已经覆盖常用叫法，引拼音表会让包体与维护成本翻倍；
 * 真要做，应该由输入法引擎的拼音反查提供，而不是在这里手写一张拼音表。
 */
data class SymbolHit(
    val symbol: String,
    val category: String,
    val score: Int,
)

object SymbolSearch {
    /** 结果上限：面板一次显示 24 格，再多要滚动，不适合「第一时间找到」 */
    const val MAX_RESULTS = 24

    /** 常用叫法 → 符号；同一叫法可以对应多个（全角 / 半角） */
    private val ALIASES: Map<String, List<String>> =
        buildMap {
            fun put(
                name: String,
                vararg symbols: String,
            ) {
                this[name] = symbols.toList()
            }
            put("逗号", "，", ",")
            put("句号", "。", ".")
            put("问号", "？", "?")
            put("感叹号", "！", "!")
            put("叹号", "！", "!")
            put("顿号", "、")
            put("分号", "；", ";")
            put("冒号", "：", ":")
            put("省略号", "…", "……")
            put("破折号", "—", "——")
            put("波浪号", "～", "~")
            put("括号", "（", "）", "(", ")", "【", "】", "[", "]", "《", "》", "「", "」")
            put("引号", "“", "”", "‘", "’", "\"", "'")
            put("书名号", "《", "》")
            put("人民币", "￥", "¥")
            put("元", "￥", "¥")
            put("美元", "$")
            put("欧元", "€")
            put("英镑", "£")
            put("日元", "¥")
            put("摄氏度", "℃")
            put("华氏度", "℉")
            put("度", "°")
            put("百分号", "%", "％")
            put("千分号", "‰")
            put("乘号", "×")
            put("除号", "÷")
            put("加号", "+", "＋")
            put("减号", "−", "-", "－")
            put("等号", "=", "＝")
            put("不等于", "≠")
            put("约等于", "≈")
            put("小于等于", "≤", "≦")
            put("大于等于", "≥", "≧")
            put("无穷", "∞")
            put("根号", "√")
            put("求和", "∑")
            put("积分", "∫")
            put("箭头", "←", "→", "↑", "↓", "↔", "↕", "⇐", "⇒", "⇑", "⇓")
            put("左箭头", "←", "⇐", "⬅")
            put("右箭头", "→", "⇒", "➡")
            put("上箭头", "↑", "⇑", "⬆")
            put("下箭头", "↓", "⇓", "⬇")
            put("勾", "✓", "✔")
            put("对号", "✓", "✔")
            put("叉", "✕", "✖", "✗", "✘")
            put("星", "★", "☆", "✦", "✧")
            put("爱心", "♥", "♡")
            put("心", "♥", "♡")
            put("音乐", "♪", "♫", "♬")
            put("电话", "☎")
            put("邮件", "✉")
            put("版权", "©")
            put("注册", "®")
            put("商标", "™")
            put("警告", "⚠")
            put("太阳", "☀")
            put("月亮", "☾", "☽")
            put("下雨", "☂", "☔")
            put("雪", "❄", "❅", "❆")
            put("男", "♂")
            put("女", "♀")
            put("序号", "①", "②", "③", "④", "⑤", "⑥", "⑦", "⑧", "⑨", "⑩")
        }

    /** 分类别名：用户说「标点」时找中文页，「货币」时找单位页 */
    private val CATEGORY_ALIASES: Map<String, String> =
        mapOf(
            "标点" to "中文",
            "中文标点" to "中文",
            "英文标点" to "英文",
            "符号" to "特殊",
            "小符号" to "特殊",
            "货币" to "单位",
            "计量" to "单位",
            "天气" to "星座",
            "几何" to "图形",
            "形状" to "图形",
            "制表" to "框线",
            "表格" to "框线",
            "数字" to "数字",
            "数学" to "数学",
            "箭头" to "箭头",
            "括号" to "括号",
        )

    /** 分类名 → 该类符号（保持面板顺序） */
    private val BY_CATEGORY: Map<String, SymbolCatalog.Category> =
        SymbolCatalog.CATEGORIES.associateBy { it.title }

    /**
     * 搜索符号。
     *
     * @param query 用户输入的中文叫法 / 符号本身 / 分类名
     * @return 去重后的结果，按分数降序；空查询返回空表
     */
    fun search(
        query: String,
        limit: Int = MAX_RESULTS,
    ): List<SymbolHit> {
        val q = query.trim()
        if (q.isEmpty() || limit <= 0) return emptyList()
        val out = LinkedHashMap<String, SymbolHit>()
        val categoryOrder = SymbolCatalog.CATEGORIES.withIndex().associate { it.value.title to it.index }

        fun add(
            symbol: String,
            category: String,
            score: Int,
        ) {
            val previous = out[symbol]
            if (previous == null || score > previous.score) {
                out[symbol] = SymbolHit(symbol, category, score)
            }
        }

        // 1) 符号本身精确命中
        for (category in SymbolCatalog.CATEGORIES) {
            for (symbol in category.symbols) {
                if (symbol == q) add(symbol, category.title, 100)
            }
        }
        // 2) 别名精确命中
        ALIASES[q]?.forEach { symbol ->
            val category = categoryOf(symbol)
            if (category != null) add(symbol, category, 90)
        }
        // 3) 分类名精确命中：整类按面板顺序给
        val categoryName = BY_CATEGORY[q]?.title ?: CATEGORY_ALIASES[q]
        if (categoryName != null) {
            BY_CATEGORY[categoryName]?.symbols?.forEach { symbol ->
                add(symbol, categoryName, 80)
            }
        }
        // 4) 包含匹配：符号 / 别名 / 分类名
        for (category in SymbolCatalog.CATEGORIES) {
            for (symbol in category.symbols) {
                if (symbol.contains(q)) add(symbol, category.title, 70)
            }
        }
        for ((name, symbols) in ALIASES) {
            if (!name.contains(q)) continue
            for (symbol in symbols) {
                val category = categoryOf(symbol) ?: continue
                add(symbol, category, 60)
            }
        }
        for (category in SymbolCatalog.CATEGORIES) {
            if (!category.title.contains(q)) continue
            for (symbol in category.symbols) add(symbol, category.title, 50)
        }

        return out.values
            .sortedWith(
                compareByDescending<SymbolHit> { it.score }
                    .thenBy { categoryOrder[it.category] ?: Int.MAX_VALUE },
            ).take(limit)
    }

    /** 符号属于哪一类：按面板顺序找第一个包含它的类（重复符号以先出现的类为准） */
    fun categoryOf(symbol: String): String? {
        val matches = SymbolCatalog.CATEGORIES.filter { symbol in it.symbols }
        // 「常用」是跨类快捷入口，不是语义分类；能归到中文/箭头等具体类时优先具体类。
        return matches.firstOrNull { it.title != "常用" }?.title ?: matches.firstOrNull()?.title
    }

    /** 诊断：别名条数 */
    val aliasCount: Int get() = ALIASES.size
}
